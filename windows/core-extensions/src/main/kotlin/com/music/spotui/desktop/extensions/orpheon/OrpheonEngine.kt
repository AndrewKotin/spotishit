/*
 * Spotishit - an open music player framework.
 * Copyright (C) 2026 Spotishit contributors. Portions are derived from the
 * upstream projects listed in NOTICE.md, whose authors retain their copyright.
 *
 * This file is part of Spotishit and is distributed under the terms of the
 * GNU Affero General Public License version 3. See LICENSE and NOTICE.md in
 * the project root. Spotishit is not affiliated with, endorsed by, or
 * sponsored by any music streaming service.
 */

package com.music.spotui.desktop.extensions.orpheon

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Context as RhinoContext
import org.mozilla.javascript.Function
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.NativeObject
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import java.io.Closeable
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Mozilla Rhino 1.8.1 runtime for Orpheon JavaScript extensions — engine-compatible with
 * Spotishit Android's OrpheonEngine.kt.
 *
 * Exposes the sandboxed `myspoti` host API:
 * - `myspoti.registerHook(name, fn)` (`audio-source`, `lyrics`, `search`, `trackinfo`)
 * - `myspoti.on(event, fn)` (`track`, `playback`, `setting`)
 * - `myspoti.http.get/post/request` (strictly guarded by `manifest.hostAllowed`)
 * - `myspoti.storage.get/set/remove` (isolated per-extension JSON file)
 * - `myspoti.settings.get`
 * - `myspoti.log` / `myspoti.notify`
 */
class OrpheonEngine(
    val manifest: OrpheonManifest,
    val directory: File,
    private val dataDir: File,
    private val settingsProvider: (String) -> String?,
    private val onNotify: (String) -> Unit = {},
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
) : Closeable {

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "orpheon-${manifest.id}").apply { isDaemon = true }
    }
    private val hooks = ConcurrentHashMap<String, Function>()
    private val listeners = ConcurrentHashMap<String, CopyOnWriteArrayList<Function>>()
    private val logs = CopyOnWriteArrayList<String>()
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    private val storageFile = File(dataDir, "${manifest.id}/storage.json")
    private val storageMap = ConcurrentHashMap<String, JsonElement>()

    private var rhinoCx: RhinoContext? = null
    private var scope: Scriptable? = null

    @Volatile
    var loadError: String? = null
        private set

    @Volatile
    private var loaded = false

    @Volatile
    private var closed = false

    init {
        loadStorage()
    }

    fun recentLogs(): List<String> = logs.toList()

    fun hasHook(name: String): Boolean = hooks.containsKey(name)

    fun ensureLoaded(timeoutMs: Long = 5_000L): Boolean {
        if (loaded) return loadError == null
        if (closed) return false
        return try {
            executor.submit<Boolean> {
                if (loaded) return@submit loadError == null
                initRhinoAndEval()
                loaded = true
                loadError == null
            }.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            loadError = t.message ?: "Extension load timed out"
            appendLog("ERROR load: $loadError")
            false
        }
    }

    /** Calls a registered hook (e.g., `audio-source`, `lyrics`, `search`) with a strict timeout. */
    fun callHook(hookName: String, arg: Map<String, Any?>, timeoutMs: Long = 6_000L): Any? {
        if (closed || !ensureLoaded()) return null
        val fn = hooks[hookName] ?: return null
        val future = executor.submit<Any?> {
            val cx = rhinoCx ?: return@submit null
            val sc = scope ?: return@submit null
            val jsArg = toJsValue(cx, sc, arg)
            val result = fn.call(cx, sc, sc, arrayOf(jsArg))
            fromJsValue(result)
        }
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            future.cancel(true)
            appendLog("WARN hook '$hookName' timed out after ${timeoutMs}ms")
            null
        } catch (t: Throwable) {
            appendLog("ERROR hook '$hookName': ${t.cause?.message ?: t.message}")
            null
        }
    }

    /** Emits an asynchronous event (`track`, `playback`, `setting`) to registered listeners. */
    fun emit(eventName: String, payload: Map<String, Any?>) {
        if (closed || !loaded) return
        val fns = listeners[eventName] ?: return
        if (fns.isEmpty()) return
        executor.execute {
            val cx = rhinoCx ?: return@execute
            val sc = scope ?: return@execute
            val jsArg = toJsValue(cx, sc, payload)
            for (fn in fns) {
                runCatching { fn.call(cx, sc, sc, arrayOf(jsArg)) }
                    .onFailure { appendLog("ERROR event '$eventName': ${it.message}") }
            }
        }
    }

    private fun initRhinoAndEval() {
        try {
            val cx = RhinoContext.enter()
            cx.languageVersion = RhinoContext.VERSION_ES6
            @Suppress("DEPRECATION")
            cx.optimizationLevel = -1 // Interpreted mode: safer & no dynamic bytecode leaks
            // Prevent arbitrary Java reflection from inside sandboxed scripts
            cx.setClassShutter { false }
            val sc = cx.initSafeStandardObjects()
            rhinoCx = cx
            scope = sc

            val myspoti = buildHostApi(cx, sc)
            ScriptableObject.putProperty(sc, "myspoti", myspoti)
            ScriptableObject.putProperty(sc, "console", buildConsole(cx, sc))

            val mainFile = File(directory, manifest.main)
            if (!mainFile.isFile) {
                loadError = "Entry script not found: ${manifest.main}"
                return
            }
            val code = mainFile.readText(Charsets.UTF_8)
            cx.evaluateString(sc, code, "${manifest.id}/${manifest.main}", 1, null)
            appendLog("INFO loaded ${manifest.name} v${manifest.version} (hooks=${hooks.keys})")
        } catch (t: Throwable) {
            loadError = t.message ?: t::class.simpleName
            appendLog("ERROR eval: $loadError")
        }
    }

    private fun buildHostApi(cx: RhinoContext, sc: Scriptable): NativeObject {
        val api = cx.newObject(sc) as NativeObject

        api.put("id", api, manifest.id)
        api.put("version", api, manifest.version)
        api.put("platform", api, "desktop")
        api.put("apiVersion", api, 1)
        api.put("locale", api, Locale.getDefault().toLanguageTag())
        api.put(
            "features",
            api,
            toJsValue(cx, sc, listOf("audio-source", "download-source", "lyrics", "http", "storage", "settings", "util")),
        )
        val extInfo = cx.newObject(sc) as NativeObject
        extInfo.put("id", extInfo, manifest.id)
        extInfo.put("name", extInfo, manifest.name)
        extInfo.put("version", extInfo, manifest.version)
        api.put("extension", api, extInfo)

        // myspoti.provide(name, fn) & legacy myspoti.registerHook(name, fn)
        val registerHookFn = jsFn { args ->
            val name = args.getOrNull(0)?.toString()?.trim().orEmpty()
            val fn = args.getOrNull(1) as? Function
            if (name.isNotEmpty() && fn != null) {
                hooks[name] = fn
                appendLog("DEBUG registered hook '$name'")
            }
            Undefined.instance
        }
        api.put("provide", api, registerHookFn)
        api.put("registerHook", api, registerHookFn)

        // myspoti.query(map)
        api.put("query", api, jsFn { args ->
            val map = fromJsValue(args.getOrNull(0)) as? Map<*, *> ?: return@jsFn ""
            map.entries.mapNotNull { (k, v) ->
                if (k == null || v == null) return@mapNotNull null
                val ek = URLEncoder.encode(k.toString(), StandardCharsets.UTF_8).replace("+", "%20")
                val ev = URLEncoder.encode(v.toString(), StandardCharsets.UTF_8).replace("+", "%20")
                "$ek=$ev"
            }.joinToString("&")
        })

        // myspoti.on(event, fn)
        api.put("on", api, jsFn { args ->
            val event = args.getOrNull(0)?.toString()?.trim().orEmpty()
            val fn = args.getOrNull(1) as? Function
            if (event.isNotEmpty() && fn != null) {
                listeners.getOrPut(event) { CopyOnWriteArrayList() }.add(fn)
            }
            Undefined.instance
        })

        // myspoti.log(message)
        api.put("log", api, jsFn { args ->
            appendLog("JS: ${args.joinToString(" ") { it?.toString() ?: "null" }}")
            Undefined.instance
        })

        // myspoti.notify(message)
        api.put("notify", api, jsFn { args ->
            val msg = args.getOrNull(0)?.toString().orEmpty()
            if (msg.isNotBlank()) onNotify("${manifest.name}: $msg")
            Undefined.instance
        })

        // myspoti.storage
        val storage = cx.newObject(sc) as NativeObject
        storage.put("get", storage, jsFn { args ->
            val key = args.getOrNull(0)?.toString() ?: return@jsFn Undefined.instance
            val el = storageMap[key] ?: return@jsFn Undefined.instance
            jsonElementToJs(cx, sc, el)
        })
        storage.put("set", storage, jsFn { args ->
            val key = args.getOrNull(0)?.toString() ?: return@jsFn Undefined.instance
            val value = fromJsValue(args.getOrNull(1))
            storageMap[key] = toJsonElement(value)
            saveStorage()
            Undefined.instance
        })
        storage.put("remove", storage, jsFn { args ->
            val key = args.getOrNull(0)?.toString() ?: return@jsFn Undefined.instance
            storageMap.remove(key)
            saveStorage()
            Undefined.instance
        })
        api.put("storage", api, storage)

        // myspoti.util
        val utilObj = cx.newObject(sc) as NativeObject
        utilObj.put("sleep", utilObj, jsFn { args ->
            val ms = ((args.getOrNull(0) as? Number)?.toLong() ?: 0L).coerceIn(0L, 2_000L)
            Thread.sleep(ms)
            Undefined.instance
        })
        utilObj.put("base64Encode", utilObj, jsFn { args ->
            val text = args.getOrNull(0)?.toString().orEmpty()
            Base64.getEncoder().encodeToString(text.toByteArray(StandardCharsets.UTF_8))
        })
        utilObj.put("base64Decode", utilObj, jsFn { args ->
            val text = args.getOrNull(0)?.toString().orEmpty().trim()
            runCatching {
                String(Base64.getDecoder().decode(text), StandardCharsets.UTF_8)
            }.getOrElse {
                throw RhinoContext.reportRuntimeError("base64Decode: not base64")
            }
        })
        utilObj.put("md5", utilObj, jsFn { args -> digestHex("MD5", args.getOrNull(0)?.toString().orEmpty()) })
        utilObj.put("sha1", utilObj, jsFn { args -> digestHex("SHA-1", args.getOrNull(0)?.toString().orEmpty()) })
        utilObj.put("sha256", utilObj, jsFn { args -> digestHex("SHA-256", args.getOrNull(0)?.toString().orEmpty()) })
        utilObj.put("hmacSha256", utilObj, jsFn { args ->
            val key = args.getOrNull(0)?.toString().orEmpty()
            val text = args.getOrNull(1)?.toString().orEmpty()
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
            mac.doFinal(text.toByteArray(StandardCharsets.UTF_8)).joinToString("") { "%02x".format(it) }
        })
        api.put("util", api, utilObj)

        // myspoti.work
        val workObj = cx.newObject(sc) as NativeObject
        workObj.put("whenOnline", workObj, jsFn {
            emit("online", emptyMap())
            Undefined.instance
        })
        api.put("work", api, workObj)

        // myspoti.settings
        val settingsObj = cx.newObject(sc) as NativeObject
        settingsObj.put("get", settingsObj, jsFn { args ->
            val key = args.getOrNull(0)?.toString() ?: return@jsFn null
            settingsProvider(key) ?: manifest.settings.firstOrNull { it.key == key }?.defaultValue
        })
        api.put("settings", api, settingsObj)

        // myspoti.http (enforces manifest host allowlist!)
        val httpObj = cx.newObject(sc) as NativeObject
        httpObj.put("get", httpObj, jsFn { args ->
            val url = args.getOrNull(0)?.toString().orEmpty()
            val opts = fromJsValue(args.getOrNull(1)) as? Map<*, *> ?: emptyMap<String, Any?>()
            executeHttp(cx, sc, "GET", url, null, opts)
        })
        httpObj.put("post", httpObj, jsFn { args ->
            val url = args.getOrNull(0)?.toString().orEmpty()
            val bodyArg = args.getOrNull(1)
            val opts = fromJsValue(args.getOrNull(2)) as? Map<*, *> ?: emptyMap<String, Any?>()
            executeHttp(cx, sc, "POST", url, bodyArg, opts)
        })
        httpObj.put("request", httpObj, jsFn { args ->
            val opts = fromJsValue(args.getOrNull(0)) as? Map<*, *> ?: emptyMap<String, Any?>()
            val method = opts["method"]?.toString()?.uppercase() ?: "GET"
            val url = opts["url"]?.toString().orEmpty()
            executeHttp(cx, sc, method, url, opts["body"], opts)
        })
        httpObj.put("all", httpObj, jsFn { args ->
            val specs = (fromJsValue(args.getOrNull(0)) as? List<*>) ?: emptyList<Any?>()
            if (specs.size > 4) {
                throw RhinoContext.reportRuntimeError("http.all: at most 4 requests at once")
            }
            val arr = cx.newArray(sc, specs.size)
            specs.forEachIndexed { idx, spec ->
                val map = spec as? Map<*, *> ?: emptyMap<String, Any?>()
                val method = map["method"]?.toString()?.uppercase() ?: "GET"
                val url = map["url"]?.toString().orEmpty()
                val res = executeHttp(cx, sc, method, url, map["body"], map)
                arr.put(idx, arr, res)
            }
            arr
        })
        api.put("http", api, httpObj)

        return api
    }

    private fun buildConsole(cx: RhinoContext, sc: Scriptable): NativeObject {
        val console = cx.newObject(sc) as NativeObject
        val logger = jsFn { args ->
            appendLog("CONSOLE: ${args.joinToString(" ") { it?.toString() ?: "null" }}")
            Undefined.instance
        }
        console.put("log", console, logger)
        console.put("info", console, logger)
        console.put("warn", console, logger)
        console.put("error", console, logger)
        return console
    }

    private fun executeHttp(
        cx: RhinoContext,
        sc: Scriptable,
        method: String,
        url: String,
        bodyArg: Any?,
        opts: Map<*, *>,
    ): Scriptable {
        val uri = runCatching { URI(url) }.getOrNull()
        val host = uri?.host.orEmpty().lowercase()
        val scheme = uri?.scheme?.lowercase().orEmpty()
        val explicitlyAllowedLocal = manifest.networkHosts.any { entry ->
            val clean = entry.lowercase().trim()
            !clean.startsWith("*") && clean == host
        }
        val allowed = when {
            scheme != "https" && scheme != "http" -> false
            isLocalOrPrivateHost(host) && !explicitlyAllowedLocal -> false
            scheme == "https" -> manifest.hostAllowed(host, exactOnly = false)
            else -> manifest.hostAllowed(host, exactOnly = true)
        }
        if (!allowed) {
            appendLog("BLOCKED HTTP $method $url (host '$host' not allowed by manifest / SSRF policy)")
            return buildResponseObject(cx, sc, 403, emptyMap(), "", "Host not allowed by manifest")
        }

        val serializedBody: String? = when (bodyArg) {
            null, Undefined.instance -> null
            is String -> bodyArg
            else -> toJsonElement(fromJsValue(bodyArg)).toString()
        }

        return runCatching {
            val builder = Request.Builder().url(url)
            val headers = opts["headers"] as? Map<*, *>
            headers?.forEach { (k, v) ->
                if (k != null && v != null) builder.header(k.toString(), v.toString())
            }
            val contentType = headers?.entries
                ?.firstOrNull { it.key.toString().equals("content-type", ignoreCase = true) }
                ?.value?.toString() ?: "application/json; charset=utf-8"
            when (method) {
                "POST", "PUT", "PATCH" -> builder.method(method, (serializedBody ?: "").toRequestBody(contentType.toMediaTypeOrNull()))
                "DELETE" -> builder.delete()
                else -> builder.get()
            }
            httpClient.newCall(builder.build()).execute().use { resp ->
                val text = readBoundedBody(resp)
                val respHeaders = LinkedHashMap<String, String>()
                for (name in resp.headers.names()) {
                    respHeaders[name.lowercase()] = resp.headers[name].orEmpty()
                }
                buildResponseObject(cx, sc, resp.code, respHeaders, text, null)
            }
        }.getOrElse { err ->
            appendLog("HTTP error $url: ${err.message}")
            buildResponseObject(cx, sc, 0, emptyMap(), "", err.message ?: "Network error")
        }
    }

    private fun buildResponseObject(
        cx: RhinoContext,
        sc: Scriptable,
        status: Int,
        headers: Map<String, String>,
        body: String,
        error: String?,
    ): Scriptable {
        val obj = cx.newObject(sc) as NativeObject
        obj.put("status", obj, status)
        obj.put("ok", obj, status in 200..299)
        obj.put("body", obj, body)
        obj.put("headers", obj, toJsValue(cx, sc, headers))
        if (error != null) obj.put("error", obj, error)
        obj.put("json", obj, jsFn {
            runCatching {
                val parsed = json.parseToJsonElement(body)
                jsonElementToJs(cx, sc, parsed)
            }.getOrElse { Undefined.instance }
        })
        return obj
    }

    private fun digestHex(algorithm: String, text: String): String {
        val digest = MessageDigest.getInstance(algorithm)
        return digest.digest(text.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun toJsonElement(value: Any?): JsonElement = when (value) {
        null, Undefined.instance -> JsonNull
        is JsonElement -> value
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is String -> JsonPrimitive(value)
        is Map<*, *> -> JsonObject(
            value.entries.filter { it.key != null }.associate { (k, v) -> k.toString() to toJsonElement(v) },
        )
        is List<*> -> JsonArray(value.map(::toJsonElement))
        else -> JsonPrimitive(value.toString())
    }

    private fun jsonElementToJs(cx: RhinoContext, sc: Scriptable, element: JsonElement): Any? = when (element) {
        is JsonNull -> null
        is JsonPrimitive -> when {
            element.isString -> element.content
            element.booleanOrNull != null -> element.booleanOrNull
            element.longOrNull != null -> element.longOrNull
            element.doubleOrNull != null -> element.doubleOrNull
            else -> element.content
        }
        is JsonArray -> {
            val arr = cx.newArray(sc, element.size)
            element.forEachIndexed { idx, item -> arr.put(idx, arr, jsonElementToJs(cx, sc, item)) }
            arr
        }
        is JsonObject -> {
            val obj = cx.newObject(sc) as NativeObject
            element.forEach { (k, v) -> obj.put(k, obj, jsonElementToJs(cx, sc, v)) }
            obj
        }
    }

    private fun jsFn(body: (Array<out Any?>) -> Any?): BaseFunction = object : BaseFunction() {
        override fun call(cx: RhinoContext, scope: Scriptable, thisObj: Scriptable, args: Array<out Any?>): Any? = body(args)
    }

    private fun toJsValue(cx: RhinoContext, sc: Scriptable, value: Any?): Any? = when (value) {
        null -> null
        is String, is Number, is Boolean -> value
        is Map<*, *> -> {
            val obj = cx.newObject(sc) as NativeObject
            value.forEach { (k, v) ->
                if (k != null) obj.put(k.toString(), obj, toJsValue(cx, sc, v))
            }
            obj
        }
        is List<*> -> {
            val arr = cx.newArray(sc, value.size)
            value.forEachIndexed { i, item -> arr.put(i, arr, toJsValue(cx, sc, item)) }
            arr
        }
        else -> value.toString()
    }

    private fun fromJsValue(value: Any?): Any? = when (value) {
        null, Undefined.instance -> null
        is String, is Boolean, is Int, is Long, is Double, is Float -> value
        is NativeArray -> (0 until value.length.toInt()).map { idx -> fromJsValue(value.get(idx, value)) }
        is Scriptable -> {
            val map = LinkedHashMap<String, Any?>()
            for (id in value.ids) {
                map[id.toString()] = fromJsValue(ScriptableObject.getProperty(value, id.toString()))
            }
            map
        }
        else -> value
    }

    private fun loadStorage() {
        if (!storageFile.isFile) return
        runCatching {
            val obj = json.parseToJsonElement(storageFile.readText(Charsets.UTF_8)) as? JsonObject ?: return
            obj.forEach { (k, v) -> storageMap[k] = v }
        }
    }

    private fun saveStorage() {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val obj = JsonObject(storageMap.toMap())
            storageFile.writeText(json.encodeToString(JsonObject.serializer(), obj), Charsets.UTF_8)
        }
    }

    private fun appendLog(line: String) {
        logs.add(line)
        while (logs.size > 200) logs.removeAt(0)
    }

    private fun readBoundedBody(resp: okhttp3.Response): String {
        val body = resp.body ?: return ""
        val stream = body.byteStream()
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n <= 0) break
            total += n
            if (total > MAX_RESPONSE_BYTES) {
                throw java.io.IOException("Response exceeds 5 MB limit")
            }
            out.write(buf, 0, n)
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    override fun close() {
        closed = true
        runCatching {
            executor.submit {
                if (rhinoCx != null) {
                    RhinoContext.exit()
                    rhinoCx = null
                    scope = null
                }
            }.get(1, TimeUnit.SECONDS)
        }
        executor.shutdownNow()
    }

    companion object {
        private const val MAX_RESPONSE_BYTES = 5 * 1024 * 1024

        internal fun isLocalOrPrivateHost(host: String): Boolean {
            val name = host.lowercase().trim('[', ']')
            if (name.isEmpty()) return true
            if (name == "localhost" || name.endsWith(".localhost") || name.endsWith(".local")) return true
            if (name.contains(':')) return true
            val parts = name.split('.')
            if (parts.size == 4 && parts.all { it.toIntOrNull() != null }) {
                val first = parts[0].toInt()
                val second = parts[1].toInt()
                return first == 0 || first == 10 || first == 127 ||
                    (first == 169 && second == 254) ||
                    (first == 172 && second in 16..31) ||
                    (first == 192 && second == 168)
            }
            return false
        }
    }
}
