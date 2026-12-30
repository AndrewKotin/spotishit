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

import com.music.spotui.desktop.domain.model.RepeatMode
import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.platform.MediaKeyAction
import com.sun.jna.CallbackReference
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.ptr.ByteByReference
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
import kotlin.math.abs

/**
 * Pure-JNA WinRT COM integration with Windows 10/11 System Media Transport Controls (SMTC v1 + v2).
 *
 * Displays live artwork, track title, artist, album, live seekbar/timeline, shuffle, repeat,
 * and transport controls in the Windows volume overlay, Quick Settings (`Win+A`), and lock screen
 * without requiring C++/CLI or an external helper process.
 *
 * All WinRT calls are serialized onto a single MTA-initialized daemon thread (`RoInitialize(1)`).
 */
class WindowsSmtcController(
    private val onMediaAction: (MediaKeyAction) -> Unit,
    private val onSeekToMs: (Long) -> Unit = {},
    private val onSetShuffle: (Boolean) -> Unit = {},
    private val onSetRepeatMode: (RepeatMode) -> Unit = {},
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

    private interface EventInvokeCb : StdCallLibrary.StdCallCallback {
        fun invoke(thisPtr: Pointer, sender: Pointer?, args: Pointer?): Int
    }

    /** Retains strong JNA callback & native memory references for the lifetime of a WinRT event subscription. */
    private class ComHandlerRegistration(
        val handlerObject: Memory,
        @Suppress("unused") val handlerVtable: Memory,
        @Suppress("unused") val qiCallback: QueryInterfaceCb,
        @Suppress("unused") val addRefCallback: AddRefCb,
        @Suppress("unused") val releaseCallback: ReleaseCb,
        @Suppress("unused") val invokeCallback: EventInvokeCb,
        var token: Long = 0L,
        var registered: Boolean = false,
    )

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "spotishit-winrt-smtc").apply { isDaemon = true }
    }

    private val closed = AtomicBoolean(false)
    private val enabled = AtomicBoolean(true)

    @Volatile
    var isAttached: Boolean = false
        private set

    @Volatile
    var lastError: String? = null
        private set

    private var boundHwnd: WinDef.HWND? = null
    private var smtcPtr: Pointer? = null
    private var smtc2Ptr: Pointer? = null
    private var displayUpdaterPtr: Pointer? = null

    private var buttonHandler: ComHandlerRegistration? = null
    private var positionHandler: ComHandlerRegistration? = null
    private var shuffleHandler: ComHandlerRegistration? = null
    private var repeatHandler: ComHandlerRegistration? = null

    private var lastTrackKey: String? = null
    private var lastPlayingState: Boolean? = null
    private var lastShuffleState: Boolean? = null
    private var lastRepeatMode: RepeatMode? = null
    private var lastTimelinePosMs: Long = -1L
    private var lastTimelineDurMs: Long = -1L
    private var lastTimelineWallMs: Long = 0L

    private var pendingTrack: Track? = null
    private var pendingPlaying: Boolean = false
    private var pendingArtworkFile: File? = null
    private var pendingPositionMs: Long = 0L
    private var pendingDurationMs: Long = 0L
    private var pendingShuffle: Boolean = false
    private var pendingRepeat: RepeatMode = RepeatMode.OFF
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
                    lastTrackKey = null
                    applyStateInternal(
                        pendingTrack,
                        pendingPlaying,
                        pendingArtworkFile,
                        pendingPositionMs,
                        pendingDurationMs,
                        pendingShuffle,
                        pendingRepeat,
                    )
                }
            }
        }
    }

    fun updateNowPlaying(
        track: Track?,
        isPlaying: Boolean,
        artworkFile: File? = null,
        positionMs: Long = 0L,
        durationMs: Long = 0L,
        shuffleEnabled: Boolean = false,
        repeatMode: RepeatMode = RepeatMode.OFF,
    ) {
        pendingTrack = track
        pendingPlaying = isPlaying
        pendingArtworkFile = artworkFile
        pendingPositionMs = positionMs
        pendingDurationMs = durationMs
        pendingShuffle = shuffleEnabled
        pendingRepeat = repeatMode
        if (closed.get() || !isAttached) return
        executor.execute {
            if (!enabled.get()) return@execute
            runCatching {
                applyStateInternal(track, isPlaying, artworkFile, positionMs, durationMs, shuffleEnabled, repeatMode)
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

        // Query ISystemMediaTransportControls2 for timeline, seekbar, shuffle & repeat
        val smtc2Ref = PointerByReference()
        if (comCallInt(smtc, SLOT_IUNKNOWN_QI, IID_SMTC_2.pointer, smtc2Ref) >= 0) {
            val smtc2 = smtc2Ref.value
            if (smtc2 != null) {
                smtc2Ptr = smtc2
                comCallInt(smtc2, SLOT_SMTC2_PUT_PLAYBACK_RATE, 1.0)
            }
        }

        // Register ButtonPressed event handler
        buttonHandler = registerTypedHandler(
            target = smtc,
            handlerIid = IID_BUTTON_PRESSED_HANDLER,
            addSlot = SLOT_SMTC_ADD_BUTTON_PRESSED,
            label = "add_ButtonPressed",
        ) { args ->
            val btnRef = IntByReference()
            if (comCallInt(args, SLOT_ARGS_GET_VALUE, btnRef) >= 0) {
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

        // Register SMTC2 event handlers (seek, shuffle, repeat)
        smtc2Ptr?.let { smtc2 ->
            positionHandler = registerTypedHandler(
                target = smtc2,
                handlerIid = IID_POS_HANDLER,
                addSlot = SLOT_SMTC2_ADD_POS_CHANGE,
                label = "add_PlaybackPositionChangeRequested",
            ) { args ->
                val ticksRef = LongByReference()
                if (comCallInt(args, SLOT_ARGS_GET_VALUE, ticksRef) >= 0) {
                    val ms = (ticksRef.value / TICKS_PER_MS).coerceAtLeast(0L)
                    onSeekToMs(ms)
                }
            }
            shuffleHandler = registerTypedHandler(
                target = smtc2,
                handlerIid = IID_SHUF_HANDLER,
                addSlot = SLOT_SMTC2_ADD_SHUFFLE_CHANGE,
                label = "add_ShuffleEnabledChangeRequested",
            ) { args ->
                val valRef = ByteByReference()
                if (comCallInt(args, SLOT_ARGS_GET_VALUE, valRef) >= 0) {
                    onSetShuffle(valRef.value.toInt() != 0)
                }
            }
            repeatHandler = registerTypedHandler(
                target = smtc2,
                handlerIid = IID_REP_HANDLER,
                addSlot = SLOT_SMTC2_ADD_REPEAT_CHANGE,
                label = "add_AutoRepeatModeChangeRequested",
            ) { args ->
                val modeRef = IntByReference()
                if (comCallInt(args, SLOT_ARGS_GET_VALUE, modeRef) >= 0) {
                    val mode = when (modeRef.value) {
                        REPEAT_MODE_TRACK -> RepeatMode.TRACK
                        REPEAT_MODE_LIST -> RepeatMode.CONTEXT
                        else -> RepeatMode.OFF
                    }
                    onSetRepeatMode(mode)
                }
            }
        }

        isAttached = true
        lastError = null
        lastTrackKey = null
        lastPlayingState = null
        lastShuffleState = null
        lastRepeatMode = null
        lastTimelinePosMs = -1L
        lastTimelineDurMs = -1L

        // Push any track that arrived before HWND was ready
        if (pendingTrack != null && enabled.get()) {
            applyStateInternal(
                pendingTrack,
                pendingPlaying,
                pendingArtworkFile,
                pendingPositionMs,
                pendingDurationMs,
                pendingShuffle,
                pendingRepeat,
            )
        }
    }

    private fun registerTypedHandler(
        target: Pointer,
        handlerIid: Guid.IID,
        addSlot: Int,
        label: String,
        onEvent: (Pointer) -> Unit,
    ): ComHandlerRegistration {
        val ptrSize = Native.POINTER_SIZE.toLong()
        val handlerMem = Memory(ptrSize)
        val vtableMem = Memory(ptrSize * 4L)
        val refCount = AtomicInteger(1)

        val expectedHandlerBytes = guidToBytes(handlerIid)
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
        val invoke = object : EventInvokeCb {
            override fun invoke(thisPtr: Pointer, sender: Pointer?, args: Pointer?): Int {
                if (args == null || !enabled.get()) return S_OK
                runCatching { onEvent(args) }
                return S_OK
            }
        }

        vtableMem.setPointer(0L * ptrSize, CallbackReference.getFunctionPointer(qi))
        vtableMem.setPointer(1L * ptrSize, CallbackReference.getFunctionPointer(addRef))
        vtableMem.setPointer(2L * ptrSize, CallbackReference.getFunctionPointer(release))
        vtableMem.setPointer(3L * ptrSize, CallbackReference.getFunctionPointer(invoke))
        handlerMem.setPointer(0L, vtableMem)

        val reg = ComHandlerRegistration(handlerMem, vtableMem, qi, addRef, release, invoke)
        val tokenRef = LongByReference()
        val hr = comCallInt(target, addSlot, handlerMem, tokenRef)
        if (hr >= 0) {
            reg.token = tokenRef.value
            reg.registered = true
        } else {
            System.err.println("[SMTC] $label HRESULT=0x${hr.toUInt().toString(16)}")
        }
        return reg
    }

    private fun applyStateInternal(
        track: Track?,
        isPlaying: Boolean,
        artworkFile: File?,
        positionMs: Long,
        durationMs: Long,
        shuffleEnabled: Boolean,
        repeatMode: RepeatMode,
    ) {
        val smtc = smtcPtr ?: return
        val combase = CombaseApi.INSTANCE ?: return

        val status = when {
            track == null -> PLAYBACK_STATUS_STOPPED
            isPlaying -> PLAYBACK_STATUS_PLAYING
            else -> PLAYBACK_STATUS_PAUSED
        }
        val playingChanged = lastPlayingState != isPlaying || (track == null && lastTrackKey != null)
        if (playingChanged) {
            comCallInt(smtc, SLOT_SMTC_PUT_PLAYBACK_STATUS, status)
            lastPlayingState = isPlaying
        }

        // Sync shuffle & repeat on SMTC2
        smtc2Ptr?.let { smtc2 ->
            if (lastShuffleState != shuffleEnabled) {
                comCallInt(smtc2, SLOT_SMTC2_PUT_SHUFFLE_ENABLED, if (shuffleEnabled) 1.toByte() else 0.toByte())
                lastShuffleState = shuffleEnabled
            }
            if (lastRepeatMode != repeatMode) {
                val winRepeat = when (repeatMode) {
                    RepeatMode.OFF -> REPEAT_MODE_NONE
                    RepeatMode.TRACK -> REPEAT_MODE_TRACK
                    RepeatMode.CONTEXT -> REPEAT_MODE_LIST
                }
                comCallInt(smtc2, SLOT_SMTC2_PUT_AUTO_REPEAT_MODE, winRepeat)
                lastRepeatMode = repeatMode
            }
        }

        val trackKey = track?.let {
            "${it.id}|${it.title}|${it.displayArtist}|${it.displayAlbum}|${artworkFile?.absolutePath}|${it.artworkUrl}|${it.artworkPath}"
        }
        val trackChanged = trackKey != lastTrackKey
        if (trackChanged) {
            lastTrackKey = trackKey
            val updater = displayUpdaterPtr
            if (updater != null) {
                if (track == null) {
                    comCallInt(updater, SLOT_UPDATER_CLEAR_ALL)
                    comCallInt(updater, SLOT_UPDATER_UPDATE)
                } else {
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

                    val thumbUriCandidates = resolveArtworkUris(track, artworkFile)
                    for (thumbUri in thumbUriCandidates) {
                        val thumbRef = createStreamRefFromUri(combase, thumbUri)
                        if (thumbRef != null) {
                            val hrThumb = try {
                                comCallInt(updater, SLOT_UPDATER_PUT_THUMBNAIL, thumbRef)
                            } finally {
                                comRelease(thumbRef)
                            }
                            if (hrThumb >= 0) break
                        }
                    }

                    comCallInt(updater, SLOT_UPDATER_UPDATE)
                }
            }
        }

        // Update SMTC2 timeline seekbar
        val now = System.currentTimeMillis()
        if (track == null) {
            if (lastTimelineDurMs != 0L) {
                updateTimelineInternal(combase, 0L, 0L)
                lastTimelinePosMs = 0L
                lastTimelineDurMs = 0L
                lastTimelineWallMs = now
            }
        } else if (durationMs > 0L) {
            val safePos = positionMs.coerceIn(0L, durationMs)
            val expectedPos = if (lastPlayingState == true && lastTimelinePosMs >= 0L) {
                lastTimelinePosMs + (now - lastTimelineWallMs)
            } else {
                lastTimelinePosMs
            }
            val shouldPushTimeline = trackChanged ||
                playingChanged ||
                durationMs != lastTimelineDurMs ||
                lastTimelinePosMs < 0L ||
                abs(safePos - expectedPos) > 1_200L ||
                (isPlaying && now - lastTimelineWallMs >= 4_000L)

            if (shouldPushTimeline) {
                updateTimelineInternal(combase, safePos, durationMs)
                lastTimelinePosMs = safePos
                lastTimelineDurMs = durationMs
                lastTimelineWallMs = now
            }
        }
    }

    private fun updateTimelineInternal(combase: CombaseApi, positionMs: Long, durationMs: Long) {
        val smtc2 = smtc2Ptr ?: return
        val hClass = createHString(combase, TIMELINE_CLASS_NAME) ?: return
        val inspectableRef = PointerByReference()
        val inspectable = try {
            val hr = combase.RoActivateInstance(hClass, inspectableRef)
            if (hr >= 0) inspectableRef.value else null
        } finally {
            combase.WindowsDeleteString(hClass)
        } ?: return

        try {
            val tlRef = PointerByReference()
            if (comCallInt(inspectable, SLOT_IUNKNOWN_QI, IID_TIMELINE_PROPS.pointer, tlRef) >= 0) {
                val tl = tlRef.value
                if (tl != null) {
                    try {
                        val endTicks = durationMs.coerceAtLeast(0L) * TICKS_PER_MS
                        val posTicks = positionMs.coerceIn(0L, durationMs.coerceAtLeast(0L)) * TICKS_PER_MS
                        comCallInt(tl, SLOT_TL_PUT_START_TIME, 0L)
                        comCallInt(tl, SLOT_TL_PUT_END_TIME, endTicks)
                        comCallInt(tl, SLOT_TL_PUT_MIN_SEEK_TIME, 0L)
                        comCallInt(tl, SLOT_TL_PUT_MAX_SEEK_TIME, endTicks)
                        comCallInt(tl, SLOT_TL_PUT_POSITION, posTicks)
                        comCallInt(smtc2, SLOT_SMTC2_UPDATE_TIMELINE, tl)
                    } finally {
                        comRelease(tl)
                    }
                }
            }
        } finally {
            comRelease(inspectable)
        }
    }

    private fun resolveArtworkUris(track: Track, artworkFile: File?): List<String> = buildList {
        // Prefer HTTPS/HTTP artwork URL first because WinRT RandomAccessStreamReference.CreateFromUri
        // natively accepts remote HTTP(S) URIs, whereas file:/// can fail with E_INVALIDARG on some builds.
        track.artworkUrl?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let(::add)
        if (artworkFile != null && artworkFile.isFile && artworkFile.length() > 0L) {
            add(fileToWinRtUri(artworkFile))
        }
        val local = track.artworkPath?.takeIf { it.isNotBlank() }?.let { File(it) }
        if (local != null && local.isFile && local.length() > 0L) {
            add(fileToWinRtUri(local))
        }
    }.distinct()

    /** Java's `File.toURI()` emits `file:/C:/...`; WinRT/Toast require `file:///C:/...`. */
    private fun fileToWinRtUri(file: File): String {
        val rawPath = file.toURI().rawPath
        return if (rawPath.startsWith("/")) "file://$rawPath" else "file:///$rawPath"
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

    private fun unregisterHandler(target: Pointer?, reg: ComHandlerRegistration?, removeSlot: Int) {
        if (target != null && reg != null && reg.registered) {
            runCatching { comCallInt(target, removeSlot, reg.token) }
            reg.registered = false
        }
    }

    private fun releaseComObjects() {
        unregisterHandler(smtcPtr, buttonHandler, SLOT_SMTC_REMOVE_BUTTON_PRESSED)
        unregisterHandler(smtc2Ptr, positionHandler, SLOT_SMTC2_REMOVE_POS_CHANGE)
        unregisterHandler(smtc2Ptr, shuffleHandler, SLOT_SMTC2_REMOVE_SHUFFLE_CHANGE)
        unregisterHandler(smtc2Ptr, repeatHandler, SLOT_SMTC2_REMOVE_REPEAT_CHANGE)
        buttonHandler = null
        positionHandler = null
        shuffleHandler = null
        repeatHandler = null

        comRelease(displayUpdaterPtr)
        displayUpdaterPtr = null
        comRelease(smtc2Ptr)
        smtc2Ptr = null
        comRelease(smtcPtr)
        smtcPtr = null
        boundHwnd = null
        isAttached = false
        lastTrackKey = null
        lastPlayingState = null
        lastShuffleState = null
        lastRepeatMode = null
        lastTimelinePosMs = -1L
        lastTimelineDurMs = -1L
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
        private const val TICKS_PER_MS = 10_000L

        private const val SMTC_CLASS_NAME = "Windows.Media.SystemMediaTransportControls"
        private const val TIMELINE_CLASS_NAME = "Windows.Media.SystemMediaTransportControlsTimelineProperties"
        private const val URI_CLASS_NAME = "Windows.Foundation.Uri"
        private const val RAS_REF_CLASS_NAME = "Windows.Storage.Streams.RandomAccessStreamReference"

        private val IID_IUNKNOWN = Guid.IID("00000000-0000-0000-c000-000000000046")
        private val IID_IAGILE_OBJECT = Guid.IID("94ea2b94-e9cc-49e0-c0ff-ee64ca8f5b90")
        private val IID_SMTC_INTEROP = Guid.IID("ddb0472d-c911-4a1f-86d9-dc3d71a95f5a")
        private val IID_SMTC = Guid.IID("99fa3ff4-1742-42a6-902e-087d41f965ec")
        private val IID_SMTC_2 = Guid.IID("ea98d2f6-7f3c-4af2-a586-72889808efb1")
        private val IID_TIMELINE_PROPS = Guid.IID("5125316a-c3a2-475b-8507-93534dc88f15")
        private val IID_MUSIC_PROPS_2 = Guid.IID("00368462-97d3-44b9-b00f-008afcefaf18")
        private val IID_BUTTON_PRESSED_HANDLER = Guid.IID("0557e996-7b23-5bae-aa81-ea0d671143a4")
        private val IID_POS_HANDLER = Guid.IID("44e34f15-bdc0-50a7-ace4-39e91fb753f1")
        private val IID_SHUF_HANDLER = Guid.IID("17ecea80-27e4-5dae-abb4-c858ad1c5307")
        private val IID_REP_HANDLER = Guid.IID("a6214bde-02d5-55b3-ab0d-c6031be70da1")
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

        // ISystemMediaTransportControls2 slots
        private const val SLOT_SMTC2_PUT_AUTO_REPEAT_MODE = 7
        private const val SLOT_SMTC2_PUT_SHUFFLE_ENABLED = 9
        private const val SLOT_SMTC2_PUT_PLAYBACK_RATE = 11
        private const val SLOT_SMTC2_UPDATE_TIMELINE = 12
        private const val SLOT_SMTC2_ADD_POS_CHANGE = 13
        private const val SLOT_SMTC2_REMOVE_POS_CHANGE = 14
        private const val SLOT_SMTC2_ADD_SHUFFLE_CHANGE = 17
        private const val SLOT_SMTC2_REMOVE_SHUFFLE_CHANGE = 18
        private const val SLOT_SMTC2_ADD_REPEAT_CHANGE = 19
        private const val SLOT_SMTC2_REMOVE_REPEAT_CHANGE = 20

        // ISystemMediaTransportControlsTimelineProperties slots
        private const val SLOT_TL_PUT_START_TIME = 7
        private const val SLOT_TL_PUT_END_TIME = 9
        private const val SLOT_TL_PUT_MIN_SEEK_TIME = 11
        private const val SLOT_TL_PUT_MAX_SEEK_TIME = 13
        private const val SLOT_TL_PUT_POSITION = 15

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
        private const val SLOT_ARGS_GET_VALUE = 6
        private const val SLOT_URI_FACTORY_CREATE = 6
        private const val SLOT_RAS_REF_CREATE_FROM_URI = 7

        // WinRT enum values
        private const val PLAYBACK_STATUS_CLOSED = 0
        private const val PLAYBACK_STATUS_STOPPED = 2
        private const val PLAYBACK_STATUS_PLAYING = 3
        private const val PLAYBACK_STATUS_PAUSED = 4
        private const val MEDIA_PLAYBACK_TYPE_MUSIC = 1

        private const val REPEAT_MODE_NONE = 0
        private const val REPEAT_MODE_TRACK = 1
        private const val REPEAT_MODE_LIST = 2

        private const val SMTC_BTN_PLAY = 0
        private const val SMTC_BTN_PAUSE = 1
        private const val SMTC_BTN_STOP = 2
        private const val SMTC_BTN_NEXT = 6
        private const val SMTC_BTN_PREVIOUS = 7
    }
}
