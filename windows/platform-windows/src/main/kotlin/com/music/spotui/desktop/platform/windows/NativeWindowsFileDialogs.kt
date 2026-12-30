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

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.platform.win32.COM.COMUtils
import com.sun.jna.platform.win32.COM.Unknown
import com.sun.jna.platform.win32.Guid
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WTypes
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.awt.Window
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Native Windows 10/11 modern Explorer file & folder dialogs backed directly by Win32 COM
 * `IFileOpenDialog` and `IFileSaveDialog` (replaces Swing's legacy JFileChooser).
 *
 * Runs each dialog on a dedicated STA COM thread so COM apartment initialization never conflicts
 * with AWT/Compose threads and the UI stays responsive.
 */
internal object NativeWindowsFileDialogs {

    private val CLSID_FILE_OPEN_DIALOG = Guid.CLSID("{DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7}")
    private val IID_IFILE_OPEN_DIALOG = Guid.IID("{D57C7288-D4AD-4768-BE02-9D969532D960}")
    private val CLSID_FILE_SAVE_DIALOG = Guid.CLSID("{C0B4E2F3-BA21-4773-8DBA-335EC946EB8B}")
    private val IID_IFILE_SAVE_DIALOG = Guid.IID("{84BCCD23-5FDE-4CDB-AEA4-AF64B83D78AB}")

    private const val CLSCTX_INPROC_SERVER = 0x1
    private const val COINIT_APARTMENTTHREADED = 0x2
    private const val COINIT_DISABLE_OLE1DDE = 0x4

    private const val FOS_OVERWRITEPROMPT = 0x00000002
    private const val FOS_PICKFOLDERS = 0x00000020
    private const val FOS_FORCEFILESYSTEM = 0x00000040
    private const val FOS_PATHMUSTEXIST = 0x00000800
    private const val FOS_FILEMUSTEXIST = 0x00001000
    private const val SIGDN_FILESYSPATH = 0x80058000.toInt()

    @Structure.FieldOrder("pszName", "pszSpec")
    class ComDlgFilterSpec : Structure() {
        @JvmField var pszName: WString? = null
        @JvmField var pszSpec: WString? = null
    }

    /** Minimal COM vtable proxy for `IFileDialog` / `IFileOpenDialog` / `IFileSaveDialog`. */
    private class IFileDialogProxy(pvInstance: Pointer) : Unknown(pvInstance) {
        fun show(hwndOwner: WinDef.HWND?): WinNT.HRESULT =
            _invokeNativeObject(3, arrayOf(pointer, hwndOwner), WinNT.HRESULT::class.java) as WinNT.HRESULT

        fun setFileTypes(count: Int, filterSpec: ComDlgFilterSpec): WinNT.HRESULT =
            _invokeNativeObject(4, arrayOf(pointer, count, filterSpec), WinNT.HRESULT::class.java) as WinNT.HRESULT

        fun setOptions(options: Int): WinNT.HRESULT =
            _invokeNativeObject(9, arrayOf(pointer, options), WinNT.HRESULT::class.java) as WinNT.HRESULT

        fun getOptions(outOptions: IntByReference): WinNT.HRESULT =
            _invokeNativeObject(10, arrayOf(pointer, outOptions), WinNT.HRESULT::class.java) as WinNT.HRESULT

        fun setFileName(name: WString): WinNT.HRESULT =
            _invokeNativeObject(15, arrayOf(pointer, name), WinNT.HRESULT::class.java) as WinNT.HRESULT

        fun setTitle(title: WString): WinNT.HRESULT =
            _invokeNativeObject(17, arrayOf(pointer, title), WinNT.HRESULT::class.java) as WinNT.HRESULT

        fun getResult(outItem: PointerByReference): WinNT.HRESULT =
            _invokeNativeObject(20, arrayOf(pointer, outItem), WinNT.HRESULT::class.java) as WinNT.HRESULT

        fun setDefaultExtension(ext: WString): WinNT.HRESULT =
            _invokeNativeObject(22, arrayOf(pointer, ext), WinNT.HRESULT::class.java) as WinNT.HRESULT
    }

    /** Minimal COM vtable proxy for `IShellItem`. */
    private class IShellItemProxy(pvInstance: Pointer) : Unknown(pvInstance) {
        fun getDisplayName(sigdnName: Int, outName: PointerByReference): WinNT.HRESULT =
            _invokeNativeObject(5, arrayOf(pointer, sigdnName, outName), WinNT.HRESULT::class.java) as WinNT.HRESULT
    }

    fun pickFolder(title: String, owner: Window?): File? = runOnStaThread {
        showOpenDialog(
            title = title,
            pickFolders = true,
            filterDescription = null,
            extensions = emptyList(),
            ownerHwnd = hwndOf(owner),
        )
    }

    fun pickFile(
        title: String,
        filterDescription: String,
        extensions: List<String>,
        owner: Window?,
    ): File? = runOnStaThread {
        showOpenDialog(
            title = title,
            pickFolders = false,
            filterDescription = filterDescription,
            extensions = extensions,
            ownerHwnd = hwndOf(owner),
        )
    } ?: fallbackAwtFileDialog(title, save = false, defaultFileName = "", owner = owner)

    fun saveFile(
        title: String,
        defaultFileName: String,
        filterDescription: String,
        extensions: List<String>,
        owner: Window?,
    ): File? = runOnStaThread {
        showSaveDialog(
            title = title,
            defaultFileName = defaultFileName,
            filterDescription = filterDescription,
            extensions = extensions,
            ownerHwnd = hwndOf(owner),
        )
    } ?: fallbackAwtFileDialog(title, save = true, defaultFileName = defaultFileName, owner = owner)

    private fun fallbackAwtFileDialog(title: String, save: Boolean, defaultFileName: String, owner: Window?): File? {
        return runCatching {
            val frame = (owner as? java.awt.Frame)
            val dlg = java.awt.FileDialog(frame, title, if (save) java.awt.FileDialog.SAVE else java.awt.FileDialog.LOAD)
            if (defaultFileName.isNotBlank()) dlg.file = defaultFileName
            dlg.isVisible = true
            val dir = dlg.directory
            val file = dlg.file
            if (dir != null && file != null) File(dir, file) else null
        }.onFailure {
            System.err.println("[FileDialog] AWT fallback failed: ${it.message}")
        }.getOrNull()
    }

    private fun showOpenDialog(
        title: String,
        pickFolders: Boolean,
        filterDescription: String?,
        extensions: List<String>,
        ownerHwnd: WinDef.HWND?,
    ): File? {
        val ptrRef = PointerByReference()
        val hrCreate = Ole32.INSTANCE.CoCreateInstance(
            CLSID_FILE_OPEN_DIALOG,
            null,
            CLSCTX_INPROC_SERVER,
            IID_IFILE_OPEN_DIALOG,
            ptrRef,
        )
        if (COMUtils.FAILED(hrCreate) || ptrRef.value == null) {
            System.err.println("[FileDialog] CoCreateInstance(IFileOpenDialog) failed: 0x${Integer.toHexString(hrCreate.toInt())}")
            return null
        }

        val dialog = IFileDialogProxy(ptrRef.value)
        try {
            dialog.setTitle(WString(title))
            val optsRef = IntByReference()
            dialog.getOptions(optsRef)
            var flags = optsRef.value or FOS_FORCEFILESYSTEM or FOS_PATHMUSTEXIST
            flags = if (pickFolders) flags or FOS_PICKFOLDERS else flags or FOS_FILEMUSTEXIST
            dialog.setOptions(flags)

            if (!pickFolders && !filterDescription.isNullOrBlank() && extensions.isNotEmpty()) {
                val spec = ComDlgFilterSpec().apply {
                    pszName = WString(filterDescription)
                    pszSpec = WString(extensions.joinToString(";") { "*.${it.removePrefix("*.")}" })
                    write()
                }
                dialog.setFileTypes(1, spec)
            }

            val hrShow = dialog.show(ownerHwnd)
            if (COMUtils.FAILED(hrShow)) return null
            return extractResultFile(dialog)
        } finally {
            dialog.Release()
        }
    }

    private fun showSaveDialog(
        title: String,
        defaultFileName: String,
        filterDescription: String,
        extensions: List<String>,
        ownerHwnd: WinDef.HWND?,
    ): File? {
        val ptrRef = PointerByReference()
        val hrCreate = Ole32.INSTANCE.CoCreateInstance(
            CLSID_FILE_SAVE_DIALOG,
            null,
            CLSCTX_INPROC_SERVER,
            IID_IFILE_SAVE_DIALOG,
            ptrRef,
        )
        if (COMUtils.FAILED(hrCreate) || ptrRef.value == null) {
            System.err.println("[FileDialog] CoCreateInstance(IFileSaveDialog) failed: 0x${Integer.toHexString(hrCreate.toInt())}")
            return null
        }

        val dialog = IFileDialogProxy(ptrRef.value)
        try {
            dialog.setTitle(WString(title))
            val optsRef = IntByReference()
            dialog.getOptions(optsRef)
            dialog.setOptions(optsRef.value or FOS_FORCEFILESYSTEM or FOS_OVERWRITEPROMPT)
            if (defaultFileName.isNotBlank()) {
                dialog.setFileName(WString(defaultFileName))
            }
            if (extensions.isNotEmpty()) {
                val firstExt = extensions.first().removePrefix("*.")
                dialog.setDefaultExtension(WString(firstExt))
                val spec = ComDlgFilterSpec().apply {
                    pszName = WString(filterDescription)
                    pszSpec = WString(extensions.joinToString(";") { "*.${it.removePrefix("*.")}" })
                    write()
                }
                dialog.setFileTypes(1, spec)
            }

            val hrShow = dialog.show(ownerHwnd)
            if (COMUtils.FAILED(hrShow)) return null
            return extractResultFile(dialog)
        } finally {
            dialog.Release()
        }
    }

    private fun extractResultFile(dialog: IFileDialogProxy): File? {
        val itemRef = PointerByReference()
        if (COMUtils.FAILED(dialog.getResult(itemRef)) || itemRef.value == null) return null
        val item = IShellItemProxy(itemRef.value)
        try {
            val pathRef = PointerByReference()
            if (COMUtils.FAILED(item.getDisplayName(SIGDN_FILESYSPATH, pathRef)) || pathRef.value == null) return null
            val pathPtr = pathRef.value
            try {
                val path = pathPtr.getWideString(0)
                return path.takeIf { it.isNotBlank() }?.let(::File)
            } finally {
                Ole32.INSTANCE.CoTaskMemFree(pathPtr)
            }
        } finally {
            item.Release()
        }
    }

    private fun hwndOf(window: Window?): WinDef.HWND? {
        if (window == null) return null
        return runCatching { WinDef.HWND(Native.getComponentPointer(window)) }.getOrNull()
    }

    private fun <T> runOnStaThread(block: () -> T): T? {
        val exec = Executors.newSingleThreadExecutor { r ->
            Thread(r, "spotishit-win32-filedialog").apply { isDaemon = true }
        }
        return try {
            exec.submit(Callable {
                val hrInit = Ole32.INSTANCE.CoInitializeEx(null, COINIT_APARTMENTTHREADED or COINIT_DISABLE_OLE1DDE)
                val shouldUninit = COMUtils.SUCCEEDED(hrInit)
                try {
                    block()
                } finally {
                    if (shouldUninit) Ole32.INSTANCE.CoUninitialize()
                }
            }).get()
        } catch (t: Throwable) {
            System.err.println("[FileDialog] COM STA call failed: ${t.javaClass.simpleName}: ${t.message}")
            null
        } finally {
            exec.shutdownNow()
        }
    }
}
