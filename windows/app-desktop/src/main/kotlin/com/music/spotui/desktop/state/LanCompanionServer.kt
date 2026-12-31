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

package com.music.spotui.desktop.state

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.URLDecoder
import java.util.concurrent.Executors

@Serializable
data class LanQueueItem(
    val title: String,
    val artist: String,
)

@Serializable
data class LanPlaybackState(
    val title: String = "Ничего не играет",
    val artist: String = "",
    val album: String = "",
    val artworkUrl: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 0.85f,
    val queue: List<LanQueueItem> = emptyList(),
)

/**
 * Lightweight embedded HTTP web remote allowing any phone/tablet on the same LAN to control
 * Spotishit Desktop (play/pause, skip, seek, volume, and upcoming queue) with zero extra dependencies.
 */
class LanCompanionServer(
    private val stateProvider: () -> LanPlaybackState,
    private val onPlayPause: () -> Unit,
    private val onNext: () -> Unit,
    private val onPrevious: () -> Unit,
    private val onSeekMs: (Long) -> Unit,
    private val onSetVolume: (Float) -> Unit,
) : Closeable {
    private val json = Json { encodeDefaults = true }
    private var server: HttpServer? = null

    private val _runningUrl = MutableStateFlow<String?>(null)
    val runningUrl: StateFlow<String?> = _runningUrl.asStateFlow()

    @Synchronized
    fun start(port: Int = 18472): String? {
        if (server != null) return _runningUrl.value
        return runCatching {
            val s = HttpServer.create(InetSocketAddress("0.0.0.0", port), 0)
            s.executor = Executors.newFixedThreadPool(3) { r ->
                Thread(r, "spotishit-lan-remote").apply { isDaemon = true }
            }
            s.createContext("/") { ex -> handleRoot(ex) }
            s.createContext("/api/state") { ex -> handleState(ex) }
            s.createContext("/api/control") { ex -> handleControl(ex) }
            s.start()
            server = s
            val ip = detectLanIp()
            "http://$ip:$port".also { _runningUrl.value = it }
        }.onFailure { err ->
            System.err.println("[LanRemote] Start failed: ${err.message}")
        }.getOrNull()
    }

    @Synchronized
    fun stop() {
        runCatching { server?.stop(0) }
        server = null
        _runningUrl.value = null
    }

    private fun handleRoot(ex: HttpExchange) {
        if (ex.requestURI.path != "/") {
            sendBytes(ex, 404, "text/plain", "Not found".toByteArray())
            return
        }
        sendBytes(ex, 200, "text/html; charset=utf-8", REMOTE_HTML.toByteArray(Charsets.UTF_8))
    }

    private fun handleState(ex: HttpExchange) {
        val body = json.encodeToString(stateProvider()).toByteArray(Charsets.UTF_8)
        sendBytes(ex, 200, "application/json; charset=utf-8", body)
    }

    private fun handleControl(ex: HttpExchange) {
        val params = parseQuery(ex.requestURI.rawQuery.orEmpty())
        val action = params["action"].orEmpty()
        val value = params["value"].orEmpty()
        when (action) {
            "playpause" -> onPlayPause()
            "next" -> onNext()
            "prev" -> onPrevious()
            "seek" -> value.toLongOrNull()?.let { onSeekMs(it.coerceAtLeast(0L)) }
            "volume" -> value.toFloatOrNull()?.let { onSetVolume(it.coerceIn(0f, 1f)) }
        }
        sendBytes(ex, 200, "application/json", """{"ok":true}""".toByteArray())
    }

    private fun parseQuery(raw: String): Map<String, String> =
        raw.split('&')
            .filter { it.contains('=') }
            .associate {
                val k = URLDecoder.decode(it.substringBefore('='), "UTF-8")
                val v = URLDecoder.decode(it.substringAfter('='), "UTF-8")
                k to v
            }

    private fun sendBytes(ex: HttpExchange, code: Int, contentType: String, body: ByteArray) {
        ex.responseHeaders.set("Content-Type", contentType)
        ex.responseHeaders.set("Cache-Control", "no-store")
        ex.sendResponseHeaders(code, body.size.toLong())
        ex.responseBody.use { it.write(body) }
    }

    override fun close() = stop()

    companion object {
        fun detectLanIp(): String = runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val ni = interfaces.nextElement()
                if (!ni.isUp || ni.isLoopback || ni.isVirtual) continue
                val addrs = ni.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        return@runCatching addr.hostAddress
                    }
                }
            }
            "127.0.0.1"
        }.getOrDefault("127.0.0.1")

        private val REMOTE_HTML = """
            <!doctype html>
            <html lang="ru">
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width,initial-scale=1">
              <title>Spotishit Remote</title>
              <style>
                body{margin:0;background:#0a0a0c;color:#fff;font-family:-apple-system,Segoe UI,Roboto,sans-serif;display:flex;justify-content:center;padding:20px}
                .card{width:100%;max-width:400px;background:#16161a;border:1px solid #2a2a32;border-radius:20px;padding:22px;box-sizing:border-box}
                .art{width:100%;aspect-ratio:1/1;border-radius:14px;background:#222;object-fit:cover;margin-bottom:16px}
                h1{font-size:20px;margin:0 0 4px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
                .sub{color:#a8a8b3;font-size:14px;margin-bottom:16px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
                input[type=range]{width:100%;accent-color:#1ed760}
                .times{display:flex;justify-content:space-between;font-size:11px;color:#8e8e98;margin:2px 0 14px}
                .btns{display:flex;justify-content:center;align-items:center;gap:18px;margin:12px 0 18px}
                button{background:#24242b;color:#fff;border:none;border-radius:999px;width:52px;height:52px;font-size:20px;cursor:pointer}
                button.play{background:#1ed760;color:#000;width:64px;height:64px;font-size:24px;font-weight:bold}
                .vol{display:flex;align-items:center;gap:10px;font-size:12px;color:#a8a8b3}
                .q{margin-top:18px;border-top:1px solid #26262e;padding-top:12px}
                .qi{padding:6px 0;font-size:13px;color:#d8d8df;border-bottom:1px solid #1e1e24}
                .qi span{color:#8e8e98;font-size:11px;display:block}
              </style>
            </head>
            <body>
              <div class="card">
                <img id="art" class="art" src="" alt="">
                <h1 id="title">Spotishit</h1>
                <div id="artist" class="sub">Ожидание…</div>
                <input id="seek" type="range" min="0" max="1000" value="0">
                <div class="times"><span id="pos">0:00</span><span id="dur">0:00</span></div>
                <div class="btns">
                  <button onclick="cmd('prev')">&#9664;&#9664;</button>
                  <button id="playBtn" class="play" onclick="cmd('playpause')">&#9654;</button>
                  <button onclick="cmd('next')">&#9654;&#9654;</button>
                </div>
                <div class="vol"><span>Громкость</span><input id="vol" type="range" min="0" max="100" value="85"></div>
                <div id="queue" class="q"></div>
              </div>
              <script>
                let durMs=0,seeking=false;
                function fmt(ms){let s=Math.max(0,Math.floor(ms/1000));return Math.floor(s/60)+':'+String(s%60).padStart(2,'0')}
                function cmd(a,v){fetch('/api/control?action='+a+(v!==undefined?'&value='+encodeURIComponent(v):''),{method:'POST'}).then(poll)}
                const seek=document.getElementById('seek'),vol=document.getElementById('vol');
                seek.addEventListener('pointerdown',()=>seeking=true);
                seek.addEventListener('change',()=>{seeking=false;if(durMs>0)cmd('seek',Math.floor(seek.value/1000*durMs))});
                vol.addEventListener('change',()=>cmd('volume',(vol.value/100).toFixed(2)));
                async function poll(){
                  try{
                    const d=await (await fetch('/api/state')).json();
                    document.getElementById('title').textContent=d.title||'Spotishit';
                    document.getElementById('artist').textContent=d.artist+(d.album?' · '+d.album:'');
                    if(d.artworkUrl) document.getElementById('art').src=d.artworkUrl;
                    document.getElementById('playBtn').innerHTML=d.isPlaying?'&#10074;&#10074;':'&#9654;';
                    durMs=d.durationMs||0;
                    document.getElementById('pos').textContent=fmt(d.positionMs);
                    document.getElementById('dur').textContent=fmt(durMs);
                    if(!seeking && durMs>0) seek.value=Math.floor(d.positionMs/durMs*1000);
                    vol.value=Math.round((d.volume??0.85)*100);
                    const q=document.getElementById('queue');
                    q.innerHTML=(d.queue||[]).length?'<div style="font-size:12px;color:#8e8e98;margin-bottom:6px">Далее в очереди</div>'+d.queue.map(i=>'<div class="qi">'+i.title+'<span>'+i.artist+'</span></div>').join(''):'';
                  }catch(e){}
                }
                poll(); setInterval(poll,1200);
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}
