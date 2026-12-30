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

package com.music.spotui.desktop.platform.windows

import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.platform.MediaKeyAction
import com.sun.jna.CallbackReference
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure-JNA WinRT integration with Windows 10/11 Toast Notifications (`ToastNotificationManager`).
 *
 * Maintains a single replaceable silent card (`tag = "now-playing"`, `group = "spotishit"`) in
 * the Windows 11 Notification Center (`Win+N`) with album artwork and interactive transport
 * buttons (`⏮ Назад`, `⏸ Пауза / ▶ Играть`, `⏭ Далее`).
 */
class WindowsToastController(
    private val onMediaAction: (MediaKeyAction) -> Unit,
    private val onShowMainWindow: () -> Unit,
) : Closeable {

    private interface CombaseApi : StdCallLibrary {
        fun RoInitialize(initType: Int): Int
        fun RoUninitialize()
        fun WindowsCreateString(sourceString: WString, length: Int, outString: PointerByReference): Int
        fun WindowsDeleteString(hstring: Pointer?): Int
        fun WindowsGetStringRawBuffer(hstring: Pointer?, length: IntByReference?): Pointer?
        fun RoGetActivationFactory(
            activatableClassId: Pointer,
            iid: Guid.REFIID,
            factory: PointerByReference,
        ): Int
        fun RoActivateInstance(
            activatableClassId: Pointer,
            instance: PointerByReference,
        ): Int

        companion object {
            val INSTANCE: CombaseApi? = runCatching { Native.load("combase", CombaseApi::class.java) }.getOrNull()
        }
    }

    private interface QueryInterfaceCb : StdCallLibrary.StdCallCallback {
        fun invoke(thisPtr: Pointer, riid: Pointer, ppvObject: PointerByReference): Int
    }

    private interface AddRefCb : StdCallLibrary.StdCallCallback {
        fun invoke(thisPtr: Pointer): Int
    }

    private interface ReleaseCb : StdCallLibrary.StdCallCallback {
        fun invoke(thisPtr: Pointer): Int
    }

    private interface ActivatedCb : StdCallLibrary.StdCallCallback {
        fun invoke(thisPtr: Pointer, sender: Pointer?, args: Pointer?): Int
    }

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "spotishit-winrt-toast").apply { isDaemon = true }
    }

    private val closed = AtomicBoolean(false)
    private val refCount = AtomicInteger(1)
    private var roInitialized = false
    private var notifierPtr: Pointer? = null
    private var lastToastPtr: Pointer? = null

    // Single reusable COM Activated handler retained for the entire lifetime of this controller
    private var handlerObject: Memory? = null
    @Suppress("unused")
    private var handlerVtable: Memory? = null
    @Suppress("unused")
    private var qiCallback: QueryInterfaceCb? = null
    @Suppress("unused")
    private var addRefCallback: AddRefCb? = null
    @Suppress("unused")
    private var releaseCallback: ReleaseCb? = null
    @Suppress("unused")
    private var activatedCallback: ActivatedCb? = null

    fun showNowPlaying(
        track: Track,
        isPlaying: Boolean,
        artworkFile: File?,
        suppressPopup: Boolean,
        onFailureFallback: () -> Unit = {},
    ) {
        if (closed.get() || !WindowsDesktopPlatform.isWindowsOs()) return
        executor.execute {
            val ok = runCatching {
                showNowPlayingInternal(track, isPlaying, artworkFile, suppressPopup)
            }.onFailure { err ->
                System.err.println("[Toast] Show failed: ${err.message}")
            }.getOrDefault(false)
            if (!ok && !suppressPopup) {
                onFailureFallback()
            }
        }
    }

    fun clearNowPlaying() {
        if (closed.get() || !WindowsDesktopPlatform.isWindowsOs()) return
        executor.execute {
            runCatching { clearNowPlayingInternal() }
        }
    }

    private fun ensureInitialized(combase: CombaseApi): Pointer? {
        if (!roInitialized) {
            val hr = combase.RoInitialize(RO_INIT_MULTITHREADED)
            if (hr == 0 || hr == 1) roInitialized = true
        }
        if (handlerObject == null) {
            initActivatedHandler(combase)
        }
        notifierPtr?.let { return it }

        val mgrFactory = getActivationFactory(combase, TOAST_MGR_CLASS, IID_TOAST_MGR_STATICS) ?: return null
        val hAppId = createHString(combase, WindowsAppIdentity.APP_USER_MODEL_ID)
        val outRef = PointerByReference()
        val notifier = try {
            if (hAppId == null) return null
            val hr = comCallInt(mgrFactory, SLOT_MGR_CREATE_NOTIFIER_WITH_ID, hAppId, outRef)
            if (hr >= 0) outRef.value else null
        } finally {
            combase.WindowsDeleteString(hAppId)
            comRelease(mgrFactory)
        }
        notifierPtr = notifier
        return notifier
    }

    private fun initActivatedHandler(combase: CombaseApi) {
        val ptrSize = Native.POINTER_SIZE.toLong()
        val objMem = Memory(ptrSize)
        val vtableMem = Memory(ptrSize * 4L)

        val expectedHandler = guidToBytes(IID_TOAST_ACTIVATED_HANDLER)
        val expectedUnknown = guidToBytes(IID_IUNKNOWN)
        val expectedAgile = guidToBytes(IID_IAGILE_OBJECT)

        val qi = object : QueryInterfaceCb {
            override fun invoke(thisPtr: Pointer, riid: Pointer, ppvObject: PointerByReference): Int {
                val req = riid.getByteArray(0, 16)
                return if (
                    req.contentEquals(expectedHandler) ||
                    req.contentEquals(expectedUnknown) ||
                    req.contentEquals(expectedAgile)
                ) {
                    refCount.incrementAndGet()
                    ppvObject.value = thisPtr
                    S_OK
                } else {
                    ppvObject.value = null
                    E_NOINTERFACE
                }
            }
        }
        val addRef = object : AddRefCb {
            override fun invoke(thisPtr: Pointer): Int = refCount.incrementAndGet()
        }
        val release = object : ReleaseCb {
            override fun invoke(thisPtr: Pointer): Int = refCount.decrementAndGet().coerceAtLeast(0)
        }
        val onActivated = object : ActivatedCb {
            override fun invoke(thisPtr: Pointer, sender: Pointer?, args: Pointer?): Int {
                if (args == null) return S_OK
                runCatching {
                    val actRef = PointerByReference()
                    if (comCallInt(args, SLOT_IUNKNOWN_QI, IID_TOAST_ACTIVATED_ARGS.pointer, actRef) >= 0) {
                        val actArgs = actRef.value
                        if (actArgs != null) {
                            try {
                                val hArgRef = PointerByReference()
                                if (comCallInt(actArgs, SLOT_ACTIVATED_ARGS_GET_ARGUMENTS, hArgRef) >= 0) {
                                    val hArg = hArgRef.value
                                    val argStr = try {
                                        val buf = combase.WindowsGetStringRawBuffer(hArg, null)
                                        buf?.getWideString(0L).orEmpty()
                                    } finally {
                                        combase.WindowsDeleteString(hArg)
                                    }
                                    when (argStr) {
                                        "action=prev" -> onMediaAction(MediaKeyAction.PREVIOUS)
                                        "action=playpause" -> onMediaAction(MediaKeyAction.PLAY_PAUSE)
                                        "action=next" -> onMediaAction(MediaKeyAction.NEXT)
                                        else -> onShowMainWindow()
                                    }
                                }
                            } finally {
                                comRelease(actArgs)
                            }
                        }
                    }
                }
                return S_OK
            }
        }

        qiCallback = qi
        addRefCallback = addRef
        releaseCallback = release
        activatedCallback = onActivated

        vtableMem.setPointer(0L * ptrSize, CallbackReference.getFunctionPointer(qi))
        vtableMem.setPointer(1L * ptrSize, CallbackReference.getFunctionPointer(addRef))
        vtableMem.setPointer(2L * ptrSize, CallbackReference.getFunctionPointer(release))
        vtableMem.setPointer(3L * ptrSize, CallbackReference.getFunctionPointer(onActivated))
        objMem.setPointer(0L, vtableMem)

        handlerVtable = vtableMem
        handlerObject = objMem
    }

    private fun showNowPlayingInternal(
        track: Track,
        isPlaying: Boolean,
        artworkFile: File?,
        suppressPopup: Boolean,
    ): Boolean {
        val combase = CombaseApi.INSTANCE ?: return false
        val notifier = ensureInitialized(combase) ?: return false

        val xml = buildToastXml(track, isPlaying, artworkFile)
        val xmlDoc = createXmlDocument(combase, xml) ?: return false

        val toast = try {
            val factory = getActivationFactory(combase, TOAST_CLASS, IID_TOAST_FACTORY) ?: return false
            val toastRef = PointerByReference()
            try {
                val hr = comCallInt(factory, SLOT_TOAST_FACTORY_CREATE, xmlDoc, toastRef)
                if (hr >= 0) toastRef.value else null
            } finally {
                comRelease(factory)
            }
        } finally {
            comRelease(xmlDoc)
        } ?: return false

        // Configure replaceable Tag/Group and optional silent Action Center update
        val toast2Ref = PointerByReference()
        if (comCallInt(toast, SLOT_IUNKNOWN_QI, IID_TOAST_NOTIF_2.pointer, toast2Ref) >= 0) {
            val toast2 = toast2Ref.value
            if (toast2 != null) {
                try {
                    putHStringProp(combase, toast2, SLOT_TOAST2_PUT_TAG, TOAST_TAG)
                    putHStringProp(combase, toast2, SLOT_TOAST2_PUT_GROUP, TOAST_GROUP)
                    comCallInt(toast2, SLOT_TOAST2_PUT_SUPPRESS_POPUP, if (suppressPopup) 1.toByte() else 0.toByte())
                } finally {
                    comRelease(toast2)
                }
            }
        }

        // Attach single reusable Activated callback handler
        handlerObject?.let { handler ->
            val tokenRef = LongByReference()
            comCallInt(toast, SLOT_TOAST_ADD_ACTIVATED, handler, tokenRef)
        }

        val hrShow = comCallInt(notifier, SLOT_NOTIFIER_SHOW, toast)
        if (hrShow < 0) {
            comRelease(toast)
            System.err.println("[Toast] Show HRESULT=0x${hrShow.toUInt().toString(16)}")
            return false
        }

        // Retain reference to latest toast so clearNowPlaying() can hide it cleanly on exit
        val prev = lastToastPtr
        lastToastPtr = toast
        comRelease(prev)
        return true
    }

    private fun clearNowPlayingInternal() {
        val toast = lastToastPtr ?: return
        val notifier = notifierPtr
        if (notifier != null) {
            runCatching { comCallInt(notifier, SLOT_NOTIFIER_HIDE, toast) }
        }
        comRelease(toast)
        lastToastPtr = null
    }

    private fun createXmlDocument(combase: CombaseApi, xml: String): Pointer? {
        val hClass = createHString(combase, XML_DOC_CLASS) ?: return null
        val docRef = PointerByReference()
        val xmlDoc = try {
            val hr = combase.RoActivateInstance(hClass, docRef)
            if (hr >= 0) docRef.value else null
        } finally {
            combase.WindowsDeleteString(hClass)
        } ?: return null

        val ioRef = PointerByReference()
        if (comCallInt(xmlDoc, SLOT_IUNKNOWN_QI, IID_XML_DOC_IO.pointer, ioRef) < 0) {
            comRelease(xmlDoc)
            return null
        }
        val xmlIo = ioRef.value
        if (xmlIo == null) {
            comRelease(xmlDoc)
            return null
        }
        val hXml = createHString(combase, xml)
        val ok = try {
            if (hXml == null) false else comCallInt(xmlIo, SLOT_XML_IO_LOAD_XML, hXml) >= 0
        } finally {
            combase.WindowsDeleteString(hXml)
            comRelease(xmlIo)
        }
        return if (ok) {
            xmlDoc
        } else {
            comRelease(xmlDoc)
            null
        }
    }

    private fun buildToastXml(track: Track, isPlaying: Boolean, artworkFile: File?): String {
        val title = escapeXml(track.title.ifBlank { "Spotishit" })
        val subtitleRaw = buildString {
            append(track.displayArtist)
            if (track.displayAlbum.isNotBlank()) {
                append(" · ")
                append(track.displayAlbum)
            }
        }
        val subtitle = escapeXml(subtitleRaw)
        val imageTag = artworkFile
            ?.takeIf {
                it.isFile && it.length() > 0L &&
                    it.extension.lowercase() in SUPPORTED_TOAST_IMAGE_EXTS
            }
            ?.let { file ->
                val uri = escapeXml(fileToWinRtUri(file))
                """<image placement="appLogoOverride" src="$uri"/>"""
            }
            .orEmpty()
        val playPauseLabel = if (isPlaying) "Пауза" else "Играть"
        val icons = WindowsAppIdentity.getToastActionIcons()

        fun actionTag(content: String, args: String, iconFile: File?): String {
            val imgAttr = iconFile
                ?.takeIf { it.isFile && it.length() > 0L }
                ?.let { """ imageUri="${escapeXml(fileToWinRtUri(it))}"""" }
                .orEmpty()
            return """<action content="$content" arguments="$args" activationType="foreground"$imgAttr/>"""
        }

        return buildString {
            append("""<toast launch="action=open">""")
            append("""<visual><binding template="ToastGeneric">""")
            append("<text>").append(title).append("</text>")
            append("<text>").append(subtitle).append("</text>")
            append(imageTag)
            append("</binding></visual>")
            append("<actions>")
            append(actionTag("Назад", "action=prev", icons?.prev))
            append(actionTag(playPauseLabel, "action=playpause", if (isPlaying) icons?.pause else icons?.play))
            append(actionTag("Далее", "action=next", icons?.next))
            append("</actions>")
            append("""<audio silent="true"/>""")
            append("</toast>")
        }
    }

    private fun fileToWinRtUri(file: File): String {
        val rawPath = file.toURI().rawPath
        return if (rawPath.startsWith("/")) "file://$rawPath" else "file:///$rawPath"
    }

    private fun escapeXml(input: String): String = buildString(input.length) {
        for (ch in input) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    private fun putHStringProp(combase: CombaseApi, target: Pointer, slot: Int, value: String) {
        val hstr = createHString(combase, value) ?: return
        try {
            comCallInt(target, slot, hstr)
        } finally {
            combase.WindowsDeleteString(hstr)
        }
    }

    private fun getActivationFactory(combase: CombaseApi, className: String, iid: Guid.IID): Pointer? {
        val hClass = createHString(combase, className) ?: return null
        val outRef = PointerByReference()
        return try {
            val hr = combase.RoGetActivationFactory(hClass, Guid.REFIID(iid.pointer), outRef)
            if (hr >= 0) outRef.value else null
        } finally {
            combase.WindowsDeleteString(hClass)
        }
    }

    private fun createHString(combase: CombaseApi, text: String): Pointer? {
        val outRef = PointerByReference()
        val hr = combase.WindowsCreateString(WString(text), text.length, outRef)
        return if (hr >= 0) outRef.value else null
    }

    private fun comCallInt(comObj: Pointer, slot: Int, vararg args: Any?): Int {
        val vtable = comObj.getPointer(0L)
        val fnPtr = vtable.getPointer(slot.toLong() * Native.POINTER_SIZE.toLong())
        val fn = Function.getFunction(fnPtr, Function.ALT_CONVENTION)
        val fullArgs = arrayOfNulls<Any>(args.size + 1)
        fullArgs[0] = comObj
        System.arraycopy(args, 0, fullArgs, 1, args.size)
        return fn.invokeInt(fullArgs)
    }

    private fun comRelease(comObj: Pointer?) {
        if (comObj == null) return
        runCatching { comCallInt(comObj, SLOT_IUNKNOWN_RELEASE) }
    }

    private fun guidToBytes(iid: Guid.IID): ByteArray = iid.pointer.getByteArray(0, 16)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching {
            executor.submit {
                runCatching { clearNowPlayingInternal() }
                comRelease(notifierPtr)
                notifierPtr = null
                if (roInitialized) {
                    runCatching { CombaseApi.INSTANCE?.RoUninitialize() }
                    roInitialized = false
                }
            }.get(2, TimeUnit.SECONDS)
        }
        executor.shutdownNow()
    }

    companion object {
        private const val RO_INIT_MULTITHREADED = 1
        private const val S_OK = 0
        private const val E_NOINTERFACE = -0x7fffbffe // 0x80004002

        private const val TOAST_TAG = "now-playing"
        private const val TOAST_GROUP = "spotishit"
        private val SUPPORTED_TOAST_IMAGE_EXTS = setOf("png", "jpg", "jpeg")

        private const val TOAST_MGR_CLASS = "Windows.UI.Notifications.ToastNotificationManager"
        private const val TOAST_CLASS = "Windows.UI.Notifications.ToastNotification"
        private const val XML_DOC_CLASS = "Windows.Data.Xml.Dom.XmlDocument"

        private val IID_IUNKNOWN = Guid.IID("00000000-0000-0000-c000-000000000046")
        private val IID_IAGILE_OBJECT = Guid.IID("94ea2b94-e9cc-49e0-c0ff-ee64ca8f5b90")
        private val IID_TOAST_MGR_STATICS = Guid.IID("50ac103f-d235-4598-bbef-98fe4d1a3ad4")
        private val IID_TOAST_FACTORY = Guid.IID("04124b20-82c6-4229-b109-fd9ed4662b53")
        private val IID_TOAST_NOTIF_2 = Guid.IID("9dfb9fd1-143a-490e-90bf-b9fba7132de7")
        private val IID_XML_DOC_IO = Guid.IID("6cd0e74e-ee65-4489-9ebf-ca43e87ba637")
        private val IID_TOAST_ACTIVATED_ARGS = Guid.IID("e3bf92f3-c197-436f-8265-0625824f8dac")
        private val IID_TOAST_ACTIVATED_HANDLER = Guid.IID("ab54de2d-97d9-5528-b6ad-105afe156530")

        private const val SLOT_IUNKNOWN_QI = 0
        private const val SLOT_IUNKNOWN_RELEASE = 2

        private const val SLOT_MGR_CREATE_NOTIFIER_WITH_ID = 7
        private const val SLOT_TOAST_FACTORY_CREATE = 6
        private const val SLOT_TOAST_ADD_ACTIVATED = 11
        private const val SLOT_TOAST2_PUT_TAG = 6
        private const val SLOT_TOAST2_PUT_GROUP = 8
        private const val SLOT_TOAST2_PUT_SUPPRESS_POPUP = 10
        private const val SLOT_NOTIFIER_SHOW = 6
        private const val SLOT_NOTIFIER_HIDE = 7
        private const val SLOT_XML_IO_LOAD_XML = 6
        private const val SLOT_ACTIVATED_ARGS_GET_ARGUMENTS = 6
    }
}
