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
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.WinDef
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
 * Pure-JNA WinRT COM integration with Windows 10/11 System Media Transport Controls (SMTC).
 *
 * Displays live artwork, track title, artist, album, and transport controls in the Windows
 * volume overlay, Action Center media widget, and lock screen without requiring C++/CLI or
 * an external helper process.
 *
 * All WinRT calls are serialized onto a single MTA-initialized daemon thread (`RoInitialize(1)`).
 */
class WindowsSmtcController(
    private val onMediaAction: (MediaKeyAction) -> Unit,
) : Closeable {

    private interface CombaseApi : StdCallLibrary {
        fun RoInitialize(initType: Int): Int
        fun RoUninitialize()
        fun WindowsCreateString(sourceString: WString, length: Int, outString: PointerByReference): Int
        fun WindowsDeleteString(hstring: Pointer?): Int
        fun RoGetActivationFactory(
            activatableClassId: Pointer,
            iid: Guid.REFIID,
            factory: PointerByReference,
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

    private interface ButtonPressedCb : StdCallLibrary.StdCallCallback {
        fun invoke(thisPtr: Pointer, sender: Pointer?, args: Pointer?): Int
    }

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "spotishit-winrt-smtc").apply { isDaemon = true }
    }

    private val closed = AtomicBoolean(false)
    private val enabled = AtomicBoolean(true)
    private val refCount = AtomicInteger(1)

    @Volatile
    var isAttached: Boolean = false
        private set

    @Volatile
    var lastError: String? = null
        private set

    private var boundHwnd: WinDef.HWND? = null
    private var smtcPtr: Pointer? = null
    private var displayUpdaterPtr: Pointer? = null
    private var buttonPressedToken: Long = 0L
    private var hasButtonToken: Boolean = false

    // Strong references retained for the lifetime of the COM event registration
    private var handlerObject: Memory? = null
    private var handlerVtable: Memory? = null
    private var qiCallback: QueryInterfaceCb? = null
    private var addRefCallback: AddRefCb? = null
    private var releaseCallback: ReleaseCb? = null
    private var invokeCallback: ButtonPressedCb? = null

    private var lastTrackKey: String? = null
    private var lastPlayingState: Boolean? = null
    private var pendingTrack: Track? = null
    private var pendingPlaying: Boolean = false
    private var roInitialized: Boolean = false

    /** Binds SMTC to the given top-level Win32 window handle (idempotent per HWND). */
    fun attach(hwnd: WinDef.HWND) {
        if (closed.get() || !WindowsDesktopPlatform.isWindowsOs()) return
        if (isAttached && boundHwnd == hwnd) return
        executor.execute {
            runCatching {
                attachInternal(hwnd)
            }.onFailure { err ->
                lastError = err.message ?: err.javaClass.simpleName
                System.err.println("[SMTC] Attach failed: $lastError")
            }
        }
    }

    /** Blocks briefly until queued SMTC tasks finish (useful in tests & clean shutdown). */
    fun awaitIdle(timeoutMs: Long = 3_000L): Boolean {
        if (closed.get()) return true
        return runCatching {
            executor.submit {}.get(timeoutMs, TimeUnit.MILLISECONDS)
            true
        }.getOrDefault(false)
    }

    fun setEnabled(isEnabled: Boolean) {
        enabled.set(isEnabled)
        if (closed.get()) return
        executor.execute {
            val smtc = smtcPtr ?: return@execute
            runCatching {
                comCallInt(smtc, SLOT_SMTC_PUT_IS_ENABLED, if (isEnabled) 1.toByte() else 0.toByte())
                if (!isEnabled) {
                    comCallInt(smtc, SLOT_SMTC_PUT_PLAYBACK_STATUS, PLAYBACK_STATUS_CLOSED)
                    lastPlayingState = null
                } else {
                    lastPlayingState = null
                    applyStateInternal(pendingTrack, pendingPlaying)
                }
            }
        }
    }

    fun updateNowPlaying(track: Track?, isPlaying: Boolean) {
        pendingTrack = track
        pendingPlaying = isPlaying
        if (closed.get() || !isAttached) return
        executor.execute {
            if (!enabled.get()) return@execute
            runCatching {
                applyStateInternal(track, isPlaying)
            }.onFailure { err ->
                lastError = err.message
                System.err.println("[SMTC] Update failed: ${err.message}")
            }
        }
    }

    private fun attachInternal(hwnd: WinDef.HWND) {
        val combase = CombaseApi.INSTANCE ?: error("combase.dll unavailable")
        if (!roInitialized) {
            val hrInit = combase.RoInitialize(RO_INIT_MULTITHREADED)
            // S_OK (0), S_FALSE (1) or RPC_E_CHANGED_MODE (0x80010106) are all safe to proceed
            if (hrInit == 0 || hrInit == 1) roInitialized = true
        }

        if (isAttached && boundHwnd != hwnd) {
            releaseComObjects()
        }

        val interopPtr = getActivationFactory(combase, SMTC_CLASS_NAME, IID_SMTC_INTEROP)
            ?: error("Failed to activate ISystemMediaTransportControlsInterop")
        val smtcRef = PointerByReference()
        val hrGet = try {
            comCallInt(interopPtr, SLOT_INTEROP_GET_FOR_WINDOW, hwnd.pointer, IID_SMTC.pointer, smtcRef)
        } finally {
            comRelease(interopPtr)
        }
        checkHr(hrGet, "GetForWindow")
        val smtc = smtcRef.value ?: error("GetForWindow returned null SMTC pointer")
        smtcPtr = smtc
        boundHwnd = hwnd

        // Enable transport controls & buttons
        comCallInt(smtc, SLOT_SMTC_PUT_IS_ENABLED, if (enabled.get()) 1.toByte() else 0.toByte())
        comCallInt(smtc, SLOT_SMTC_PUT_IS_PLAY_ENABLED, 1.toByte())
        comCallInt(smtc, SLOT_SMTC_PUT_IS_PAUSE_ENABLED, 1.toByte())
        comCallInt(smtc, SLOT_SMTC_PUT_IS_STOP_ENABLED, 1.toByte())
        comCallInt(smtc, SLOT_SMTC_PUT_IS_PREVIOUS_ENABLED, 1.toByte())
        comCallInt(smtc, SLOT_SMTC_PUT_IS_NEXT_ENABLED, 1.toByte())

        // Cache DisplayUpdater pointer
        val updaterRef = PointerByReference()
        if (comCallInt(smtc, SLOT_SMTC_GET_DISPLAY_UPDATER, updaterRef) >= 0) {
            displayUpdaterPtr = updaterRef.value
        }

        // Register ButtonPressed event handler
        registerButtonPressedHandler(smtc)

        isAttached = true
        lastError = null
        lastTrackKey = null
        lastPlayingState = null

        // Push any track that arrived before HWND was ready
        if (pendingTrack != null && enabled.get()) {
            applyStateInternal(pendingTrack, pendingPlaying)
        }
    }

    private fun registerButtonPressedHandler(smtc: Pointer) {
        val ptrSize = Native.POINTER_SIZE.toLong()
        val handlerMem = Memory(ptrSize)
        val vtableMem = Memory(ptrSize * 4L)

        val expectedHandlerBytes = guidToBytes(IID_BUTTON_PRESSED_HANDLER)
        val expectedUnknownBytes = guidToBytes(IID_IUNKNOWN)
        val expectedAgileBytes = guidToBytes(IID_IAGILE_OBJECT)

        val qi = object : QueryInterfaceCb {
            override fun invoke(thisPtr: Pointer, riid: Pointer, ppvObject: PointerByReference): Int {
                val requested = riid.getByteArray(0, 16)
                return if (
                    requested.contentEquals(expectedHandlerBytes) ||
                    requested.contentEquals(expectedUnknownBytes) ||
                    requested.contentEquals(expectedAgileBytes)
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
        val onButton = object : ButtonPressedCb {
            override fun invoke(thisPtr: Pointer, sender: Pointer?, args: Pointer?): Int {
                if (args == null || !enabled.get()) return S_OK
                runCatching {
                    val btnRef = IntByReference()
                    val hr = comCallInt(args, SLOT_ARGS_GET_BUTTON, btnRef)
                    if (hr >= 0) {
                        val action = when (btnRef.value) {
                            SMTC_BTN_PLAY -> MediaKeyAction.PLAY
                            SMTC_BTN_PAUSE -> MediaKeyAction.PAUSE
                            SMTC_BTN_STOP -> MediaKeyAction.STOP
                            SMTC_BTN_NEXT -> MediaKeyAction.NEXT
                            SMTC_BTN_PREVIOUS -> MediaKeyAction.PREVIOUS
                            else -> null
                        }
                        if (action != null) onMediaAction(action)
                    }
                }
                return S_OK
            }
        }

        // Retain strong references so JNA callback trampolines cannot be GC'd
        qiCallback = qi
        addRefCallback = addRef
        releaseCallback = release
        invokeCallback = onButton

        // Write native function pointers into the delegate vtable
        vtableMem.setPointer(0L * ptrSize, com.sun.jna.CallbackReference.getFunctionPointer(qi))
        vtableMem.setPointer(1L * ptrSize, com.sun.jna.CallbackReference.getFunctionPointer(addRef))
        vtableMem.setPointer(2L * ptrSize, com.sun.jna.CallbackReference.getFunctionPointer(release))
        vtableMem.setPointer(3L * ptrSize, com.sun.jna.CallbackReference.getFunctionPointer(onButton))
        handlerMem.setPointer(0L, vtableMem)

        handlerVtable = vtableMem
        handlerObject = handlerMem

        val tokenRef = LongByReference()
        val hr = comCallInt(smtc, SLOT_SMTC_ADD_BUTTON_PRESSED, handlerMem, tokenRef)
        if (hr >= 0) {
            buttonPressedToken = tokenRef.value
            hasButtonToken = true
        } else {
            System.err.println("[SMTC] add_ButtonPressed HRESULT=0x${hr.toUInt().toString(16)}")
        }
    }

    private fun applyStateInternal(track: Track?, isPlaying: Boolean) {
        val smtc = smtcPtr ?: return
        val combase = CombaseApi.INSTANCE ?: return

        val status = when {
            track == null -> PLAYBACK_STATUS_STOPPED
            isPlaying -> PLAYBACK_STATUS_PLAYING
            else -> PLAYBACK_STATUS_PAUSED
        }
        if (lastPlayingState != isPlaying || (track == null && lastTrackKey != null)) {
            comCallInt(smtc, SLOT_SMTC_PUT_PLAYBACK_STATUS, status)
            lastPlayingState = isPlaying
        }

        val trackKey = track?.let { "${it.id}|${it.title}|${it.displayArtist}|${it.displayAlbum}|${it.artworkUrl}|${it.artworkPath}" }
        if (trackKey == lastTrackKey) return
        lastTrackKey = trackKey

        val updater = displayUpdaterPtr ?: return
        if (track == null) {
            comCallInt(updater, SLOT_UPDATER_CLEAR_ALL)
            comCallInt(updater, SLOT_UPDATER_UPDATE)
            return
        }

        comCallInt(updater, SLOT_UPDATER_CLEAR_ALL)
        comCallInt(updater, SLOT_UPDATER_PUT_TYPE, MEDIA_PLAYBACK_TYPE_MUSIC)

        val musicRef = PointerByReference()
        if (comCallInt(updater, SLOT_UPDATER_GET_MUSIC_PROPS, musicRef) >= 0) {
            val music = musicRef.value
            if (music != null) {
                try {
                    putHStringProp(combase, music, SLOT_MUSIC_PUT_TITLE, track.title)
                    putHStringProp(combase, music, SLOT_MUSIC_PUT_ARTIST, track.displayArtist)
                    putHStringProp(combase, music, SLOT_MUSIC_PUT_ALBUM_ARTIST, track.albumArtist.ifBlank { track.displayArtist })
                    val music2Ref = PointerByReference()
                    if (comCallInt(music, SLOT_IUNKNOWN_QI, IID_MUSIC_PROPS_2.pointer, music2Ref) >= 0) {
                        val music2 = music2Ref.value
                        if (music2 != null) {
                            try {
                                putHStringProp(combase, music2, SLOT_MUSIC2_PUT_ALBUM_TITLE, track.displayAlbum)
                            } finally {
                                comRelease(music2)
                            }
                        }
                    }
                } finally {
                    comRelease(music)
                }
            }
        }

        // Attach artwork thumbnail via URI (remote HTTPS artwork or local file URI)
        val thumbUri = resolveArtworkUri(track)
        if (thumbUri != null) {
            val thumbRef = createStreamRefFromUri(combase, thumbUri)
            if (thumbRef != null) {
                try {
                    comCallInt(updater, SLOT_UPDATER_PUT_THUMBNAIL, thumbRef)
                } finally {
                    comRelease(thumbRef)
                }
            }
        }

        comCallInt(updater, SLOT_UPDATER_UPDATE)
    }

    private fun resolveArtworkUri(track: Track): String? {
        val local = track.artworkPath?.takeIf { it.isNotBlank() }?.let { File(it) }
        if (local != null && local.isFile) {
            return local.toURI().toString()
        }
        return track.artworkUrl?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    }

    private fun createStreamRefFromUri(combase: CombaseApi, uriString: String): Pointer? {
        val uriFactory = getActivationFactory(combase, URI_CLASS_NAME, IID_URI_FACTORY) ?: return null
        val hUri = createHString(combase, uriString)
        val uriInstanceRef = PointerByReference()
        val uriPtr = try {
            if (hUri == null) return null
            val hr = comCallInt(uriFactory, SLOT_URI_FACTORY_CREATE, hUri, uriInstanceRef)
            if (hr >= 0) uriInstanceRef.value else null
        } finally {
            combase.WindowsDeleteString(hUri)
            comRelease(uriFactory)
        } ?: return null

        val rasStatics = getActivationFactory(combase, RAS_REF_CLASS_NAME, IID_RAS_REF_STATICS)
        if (rasStatics == null) {
            comRelease(uriPtr)
            return null
        }
        val thumbRef = PointerByReference()
        return try {
            val hr = comCallInt(rasStatics, SLOT_RAS_REF_CREATE_FROM_URI, uriPtr, thumbRef)
            if (hr >= 0) thumbRef.value else null
        } finally {
            comRelease(rasStatics)
            comRelease(uriPtr)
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

    private fun checkHr(hr: Int, op: String) {
        if (hr < 0) error("$op failed with HRESULT 0x${hr.toUInt().toString(16)}")
    }

    private fun releaseComObjects() {
        val smtc = smtcPtr
        if (smtc != null && hasButtonToken) {
            runCatching { comCallInt(smtc, SLOT_SMTC_REMOVE_BUTTON_PRESSED, buttonPressedToken) }
            hasButtonToken = false
        }
        comRelease(displayUpdaterPtr)
        displayUpdaterPtr = null
        comRelease(smtcPtr)
        smtcPtr = null
        boundHwnd = null
        isAttached = false
        lastTrackKey = null
        lastPlayingState = null

        qiCallback = null
        addRefCallback = null
        releaseCallback = null
        invokeCallback = null
        handlerObject = null
        handlerVtable = null
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching {
            executor.submit {
                releaseComObjects()
                if (roInitialized) {
                    runCatching { CombaseApi.INSTANCE?.RoUninitialize() }
                    roInitialized = false
                }
            }.get(2, TimeUnit.SECONDS)
        }
        executor.shutdownNow()
    }

    private fun guidToBytes(iid: Guid.IID): ByteArray = iid.pointer.getByteArray(0, 16)

    companion object {
        private const val RO_INIT_MULTITHREADED = 1
        private const val S_OK = 0
        private const val E_NOINTERFACE = -0x7fffbffe // 0x80004002

        private const val SMTC_CLASS_NAME = "Windows.Media.SystemMediaTransportControls"
        private const val URI_CLASS_NAME = "Windows.Foundation.Uri"
        private const val RAS_REF_CLASS_NAME = "Windows.Storage.Streams.RandomAccessStreamReference"

        private val IID_IUNKNOWN = Guid.IID("00000000-0000-0000-c000-000000000046")
        private val IID_IAGILE_OBJECT = Guid.IID("94ea2b94-e9cc-49e0-c0ff-ee64ca8f5b90")
        private val IID_SMTC_INTEROP = Guid.IID("ddb0472d-c911-4a1f-86d9-dc3d71a95f5a")
        private val IID_SMTC = Guid.IID("99fa3ff4-1742-42a6-902e-087d41f965ec")
        private val IID_MUSIC_PROPS_2 = Guid.IID("00368462-97d3-44b9-b00f-008afcefaf18")
        private val IID_BUTTON_PRESSED_HANDLER = Guid.IID("0557e996-7b23-5bae-aa81-ea0d671143a4")
        private val IID_URI_FACTORY = Guid.IID("44a9796f-723e-4fdf-a218-033e75b0c084")
        private val IID_RAS_REF_STATICS = Guid.IID("857309dc-3fbf-4e7d-986f-ef3b1a07a964")

        // IUnknown slots
        private const val SLOT_IUNKNOWN_QI = 0
        private const val SLOT_IUNKNOWN_RELEASE = 2

        // ISystemMediaTransportControlsInterop slots
        private const val SLOT_INTEROP_GET_FOR_WINDOW = 6

        // ISystemMediaTransportControls slots
        private const val SLOT_SMTC_PUT_PLAYBACK_STATUS = 7
        private const val SLOT_SMTC_GET_DISPLAY_UPDATER = 8
        private const val SLOT_SMTC_PUT_IS_ENABLED = 11
        private const val SLOT_SMTC_PUT_IS_PLAY_ENABLED = 13
        private const val SLOT_SMTC_PUT_IS_STOP_ENABLED = 15
        private const val SLOT_SMTC_PUT_IS_PAUSE_ENABLED = 17
        private const val SLOT_SMTC_PUT_IS_PREVIOUS_ENABLED = 25
        private const val SLOT_SMTC_PUT_IS_NEXT_ENABLED = 27
        private const val SLOT_SMTC_ADD_BUTTON_PRESSED = 32
        private const val SLOT_SMTC_REMOVE_BUTTON_PRESSED = 33

        // ISystemMediaTransportControlsDisplayUpdater slots
        private const val SLOT_UPDATER_PUT_TYPE = 7
        private const val SLOT_UPDATER_PUT_THUMBNAIL = 11
        private const val SLOT_UPDATER_GET_MUSIC_PROPS = 12
        private const val SLOT_UPDATER_CLEAR_ALL = 16
        private const val SLOT_UPDATER_UPDATE = 17

        // IMusicDisplayProperties & IMusicDisplayProperties2 slots
        private const val SLOT_MUSIC_PUT_TITLE = 7
        private const val SLOT_MUSIC_PUT_ALBUM_ARTIST = 9
        private const val SLOT_MUSIC_PUT_ARTIST = 11
        private const val SLOT_MUSIC2_PUT_ALBUM_TITLE = 7

        // EventArgs / UriFactory / RandomAccessStreamReferenceStatics slots
        private const val SLOT_ARGS_GET_BUTTON = 6
        private const val SLOT_URI_FACTORY_CREATE = 6
        private const val SLOT_RAS_REF_CREATE_FROM_URI = 7

        // WinRT enum values
        private const val PLAYBACK_STATUS_CLOSED = 0
        private const val PLAYBACK_STATUS_STOPPED = 2
        private const val PLAYBACK_STATUS_PLAYING = 3
        private const val PLAYBACK_STATUS_PAUSED = 4
        private const val MEDIA_PLAYBACK_TYPE_MUSIC = 1

        private const val SMTC_BTN_PLAY = 0
        private const val SMTC_BTN_PAUSE = 1
        private const val SMTC_BTN_STOP = 2
        private const val SMTC_BTN_NEXT = 6
        private const val SMTC_BTN_PREVIOUS = 7
    }
}
