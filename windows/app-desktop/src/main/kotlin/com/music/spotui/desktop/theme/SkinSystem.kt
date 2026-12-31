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

package com.music.spotui.desktop.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.music.spotui.desktop.domain.model.LookStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jetbrains.skia.Image as SkiaImage
import java.io.File
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.imageio.ImageIO

@Serializable
data class SkinManifest(
    val id: String,
    val name: String,
    val author: String = "Custom",
    val description: String = "",
    val background: String = "#000000",
    val surface: String = "#121212",
    val surfaceRaised: String = "#1F1F1F",
    val surfaceSoft: String = "#2A2A2A",
    val textPrimary: String = "#FFFFFF",
    val textSecondary: String = "#B3B3B3",
    val accent: String = "#1ED760",
    val highlight: String = "#E91429",
    val outline: String = "#2A2A2A",
    val isDark: Boolean = true,
    val lookStyle: String = "SHARP",
    val fontFamily: String = "SANS",
    val retroBevel: Boolean = false,
    val borderWidthDp: Float = 1f,
    val wallpaperFile: String? = null,
    val wallpaperAlpha: Float = 0.28f,
    val playerBarFile: String? = null,
    val playerBarAlpha: Float = 0.85f,
    val visualizerStyle: String = "BARS",
    val visualizerColors: List<String> = emptyList(),
    val visualizerPeakColor: String? = null,
    val isWinamp: Boolean = false,
)

data class LoadedSkin(
    val id: String,
    val manifest: SkinManifest,
    val palette: SpotishitPalette,
    val styleTokens: SpotishitStyleTokens,
    val fontFamily: FontFamily,
    val isBuiltIn: Boolean,
    val isWinampWsz: Boolean,
    val directory: File?,
    val wallpaperPath: String?,
    val playerBarPath: String?,
    val visualizerColors: List<Color>,
    val visualizerPeakColor: Color?,
    val winampLedVisualizer: Boolean,
)

fun parseSkinHexColor(hex: String?): Color? {
    if (hex.isNullOrBlank()) return null
    val clean = hex.trim().removePrefix("#")
    if (clean.length != 6 && clean.length != 8) return null
    val value = clean.toLongOrNull(16) ?: return null
    val argb = if (clean.length == 6) (0xFF000000L or value) else value
    return Color(argb.toInt())
}

private fun resolveFontFamily(name: String): FontFamily = when (name.uppercase(Locale.ROOT)) {
    "MONO", "MONOSPACE" -> FontFamily.Monospace
    "SERIF" -> FontFamily.Serif
    "CURSIVE" -> FontFamily.Cursive
    else -> FontFamily.SansSerif
}

private fun resolveLookStyle(name: String): LookStyle =
    LookStyle.entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) } ?: LookStyle.SHARP

private fun buildLoadedSkin(
    manifest: SkinManifest,
    isBuiltIn: Boolean,
    directory: File?,
): LoadedSkin {
    val fallback = if (manifest.isDark) spotifyDarkPalette() else paletteFor(com.music.spotui.desktop.domain.model.ThemePreset.DAYLIGHT)
    val palette = SpotishitPalette(
        background = parseSkinHexColor(manifest.background) ?: fallback.background,
        surface = parseSkinHexColor(manifest.surface) ?: fallback.surface,
        surfaceRaised = parseSkinHexColor(manifest.surfaceRaised) ?: fallback.surfaceRaised,
        surfaceSoft = parseSkinHexColor(manifest.surfaceSoft) ?: fallback.surfaceSoft,
        textPrimary = parseSkinHexColor(manifest.textPrimary) ?: fallback.textPrimary,
        textSecondary = parseSkinHexColor(manifest.textSecondary) ?: fallback.textSecondary,
        accent = parseSkinHexColor(manifest.accent) ?: fallback.accent,
        highlight = parseSkinHexColor(manifest.highlight) ?: fallback.highlight,
        outline = parseSkinHexColor(manifest.outline) ?: fallback.outline,
        isDark = manifest.isDark,
    )
    val baseTokens = styleTokensFor(resolveLookStyle(manifest.lookStyle))
    val styleTokens = baseTokens.copy(
        retroBevel = manifest.retroBevel,
        borderWidthDp = manifest.borderWidthDp.coerceIn(0.5f, 4f).dp,
    )
    val wallpaperPath = directory?.let { dir ->
        manifest.wallpaperFile?.takeIf { it.isNotBlank() }?.let { File(dir, it) }?.takeIf { it.isFile }?.absolutePath
            ?: File(dir, "wallpaper.png").takeIf { it.isFile }?.absolutePath
            ?: File(dir, "wallpaper.jpg").takeIf { it.isFile }?.absolutePath
    }
    val playerBarPath = directory?.let { dir ->
        manifest.playerBarFile?.takeIf { it.isNotBlank() }?.let { File(dir, it) }?.takeIf { it.isFile }?.absolutePath
            ?: File(dir, "player_bar.png").takeIf { it.isFile }?.absolutePath
    }
    val ledColors = manifest.visualizerColors.mapNotNull(::parseSkinHexColor).ifEmpty {
        DEFAULT_WINAMP_LED_COLORS
    }
    return LoadedSkin(
        id = manifest.id,
        manifest = manifest,
        palette = palette,
        styleTokens = styleTokens,
        fontFamily = resolveFontFamily(manifest.fontFamily),
        isBuiltIn = isBuiltIn,
        isWinampWsz = manifest.isWinamp,
        directory = directory,
        wallpaperPath = wallpaperPath,
        playerBarPath = playerBarPath,
        visualizerColors = ledColors,
        visualizerPeakColor = parseSkinHexColor(manifest.visualizerPeakColor),
        winampLedVisualizer = manifest.visualizerStyle.equals("WINAMP_LED", ignoreCase = true),
    )
}

private val DEFAULT_WINAMP_LED_COLORS = listOf(
    Color(0xFF00E640), Color(0xFF00FF00), Color(0xFF66FF00), Color(0xFFCCFF00),
    Color(0xFFFFEE00), Color(0xFFFFAA00), Color(0xFFFF5500), Color(0xFFFF0000),
)

/**
 * Parses classic Winamp `pledit.txt` INI key/value pairs (`Normal`, `Current`, `NormalBG`, `SelectedBG`, `Font`).
 */
internal fun parseWinampPledit(text: String): Map<String, String> {
    val result = LinkedHashMap<String, String>()
    for (rawLine in text.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("[") || line.startsWith(";") || line.startsWith("#")) continue
        val eq = line.indexOf('=')
        if (eq <= 0) continue
        val key = line.substring(0, eq).trim().lowercase(Locale.ROOT)
        val value = line.substring(eq + 1).trim()
        if (key.isNotEmpty() && value.isNotEmpty()) {
            result[key] = value
        }
    }
    return result
}

/**
 * Parses classic Winamp `viscolor.txt`: lines 2..17 (top->bottom RGB) reversed into bottom->top
 * LED bar hex colors, plus line 23 (peak dot RGB).
 */
internal fun parseWinampViscolor(text: String): Pair<List<String>, String?> {
    val rgbRegex = Regex("^(\\d{1,3})\\s*,\\s*(\\d{1,3})\\s*,\\s*(\\d{1,3})")
    val parsed = text.lineSequence().mapNotNull { line ->
        val m = rgbRegex.find(line.trim()) ?: return@mapNotNull null
        val r = m.groupValues[1].toInt().coerceIn(0, 255)
        val g = m.groupValues[2].toInt().coerceIn(0, 255)
        val b = m.groupValues[3].toInt().coerceIn(0, 255)
        String.format(Locale.ROOT, "#%02X%02X%02X", r, g, b)
    }.toList()

    val barColorsTopToBottom = if (parsed.size >= 18) parsed.subList(2, 18) else emptyList()
    val peakColor = parsed.getOrNull(23)
    return barColorsTopToBottom.reversed() to peakColor
}

/**
 * Manages built-in retro/meme skins, custom Spotishit skin folders (`skin.json` + images),
 * and classic Winamp `.wsz` skin archive imports.
 */
class SkinManager(val skinsDir: File) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val _skins = MutableStateFlow<List<LoadedSkin>>(BUILT_IN_SKINS)
    val skins: StateFlow<List<LoadedSkin>> = _skins.asStateFlow()

    init {
        runCatching { skinsDir.mkdirs() }
        reload()
    }

    fun reload() {
        val loaded = ArrayList<LoadedSkin>(BUILT_IN_SKINS)
        val dirs = skinsDir.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name.lowercase(Locale.ROOT) }.orEmpty()
        for (dir in dirs) {
            runCatching {
                val manifestFile = File(dir, "skin.json")
                if (manifestFile.isFile) {
                    val parsed = json.decodeFromString<SkinManifest>(manifestFile.readText(Charsets.UTF_8))
                    loaded.add(buildLoadedSkin(parsed, isBuiltIn = false, directory = dir))
                } else if (File(dir, "pledit.txt").isFile || File(dir, "main.bmp").isFile) {
                    val converted = convertWinampFolder(dir, dir.name)
                    loaded.add(buildLoadedSkin(converted, isBuiltIn = false, directory = dir))
                }
            }.onFailure { err ->
                System.err.println("[SkinManager] Failed to load skin '${dir.name}': ${err.message}")
            }
        }
        _skins.value = loaded
    }

    fun findSkin(skinId: String?): LoadedSkin? {
        if (skinId.isNullOrBlank()) return null
        return _skins.value.firstOrNull { it.id == skinId }
    }

    fun importArchive(archiveFile: File): Result<LoadedSkin> = runCatching {
        require(archiveFile.isFile) { "Файл скина не найден" }
        skinsDir.mkdirs()
        val rawName = archiveFile.nameWithoutExtension.ifBlank { "skin" }
        val slug = sanitizeSlug(rawName)
        var targetDir = File(skinsDir, slug)
        var suffix = 2
        while (targetDir.exists()) {
            targetDir = File(skinsDir, "$slug-$suffix")
            suffix++
        }
        targetDir.mkdirs()

        val canonicalTarget = targetDir.canonicalFile
        val maxTotalBytes = 50L * 1024L * 1024L
        var extractedBytes = 0L
        val buffer = ByteArray(16 * 1024)
        ZipInputStream(archiveFile.inputStream().buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.isDirectory) {
                    zis.closeEntry()
                    continue
                }
                val outFile = File(targetDir, entry.name.replace('\\', '/')).canonicalFile
                if (!outFile.path.startsWith(canonicalTarget.path + File.separator)) {
                    zis.closeEntry()
                    continue // Guard against zip-slip path traversal
                }
                outFile.parentFile?.mkdirs()
                outFile.outputStream().buffered().use { out ->
                    while (true) {
                        val n = zis.read(buffer)
                        if (n <= 0) break
                        extractedBytes += n
                        if (extractedBytes > maxTotalBytes) {
                            targetDir.deleteRecursively()
                            throw IllegalArgumentException("Архив скина превышает лимит 50 МБ")
                        }
                        out.write(buffer, 0, n)
                    }
                }
                zis.closeEntry()
            }
        }

        // Unwrap a single nested folder if the archive packaged everything inside one root directory
        val rootDir = resolveSkinRoot(targetDir)
        if (rootDir != targetDir) {
            rootDir.listFiles()?.forEach { child ->
                val dest = File(targetDir, child.name)
                if (!dest.exists()) child.renameTo(dest)
            }
            runCatching { rootDir.deleteRecursively() }
        }

        val manifestFile = File(targetDir, "skin.json")
        val manifest = if (manifestFile.isFile) {
            val decoded = json.decodeFromString<SkinManifest>(manifestFile.readText(Charsets.UTF_8))
            val ensuredId = if (decoded.id.isBlank() || decoded.id.startsWith("builtin:")) {
                decoded.copy(id = "custom:${targetDir.name}")
            } else decoded
            manifestFile.writeText(json.encodeToString(ensuredId), Charsets.UTF_8)
            ensuredId
        } else {
            val converted = convertWinampFolder(targetDir, rawName)
            manifestFile.writeText(json.encodeToString(converted), Charsets.UTF_8)
            converted
        }

        reload()
        findSkin(manifest.id) ?: buildLoadedSkin(manifest, isBuiltIn = false, directory = targetDir)
    }

    fun createTemplateSkin(name: String = "My Meme Skin"): Result<LoadedSkin> = runCatching {
        skinsDir.mkdirs()
        val slug = sanitizeSlug(name)
        var targetDir = File(skinsDir, slug)
        var suffix = 2
        while (targetDir.exists()) {
            targetDir = File(skinsDir, "$slug-$suffix")
            suffix++
        }
        targetDir.mkdirs()
        val id = "custom:${targetDir.name}"
        val manifest = SkinManifest(
            id = id,
            name = name,
            author = "You",
            description = "Свой мем-скин: правьте skin.json, добавьте wallpaper.png и player_bar.png!",
            background = "#120A1E",
            surface = "#1C102E",
            surfaceRaised = "#2B1847",
            surfaceSoft = "#3A2161",
            textPrimary = "#FFFFFF",
            textSecondary = "#C7B8E0",
            accent = "#FF4FD8",
            highlight = "#00F5D4",
            outline = "#5A388F",
            isDark = true,
            lookStyle = "ROUNDED",
            fontFamily = "SANS",
            retroBevel = false,
            borderWidthDp = 1.5f,
            wallpaperFile = "wallpaper.png",
            wallpaperAlpha = 0.28f,
            playerBarFile = "player_bar.png",
            playerBarAlpha = 0.85f,
            visualizerStyle = "WINAMP_LED",
            visualizerColors = listOf("#00F5D4", "#00BBF9", "#9B5DE5", "#F15BB5", "#FEE440"),
            visualizerPeakColor = "#FFFFFF",
        )
        File(targetDir, "skin.json").writeText(json.encodeToString(manifest), Charsets.UTF_8)
        File(targetDir, "README.txt").writeText(
            """
            Spotishit Custom Skin — инструкция
            ==================================
            1. Положите в эту папку wallpaper.png (или wallpaper.jpg) — он станет фоном плеера.
            2. Положите player_bar.png — он ляжет на нижнюю панель управления.
            3. Правьте цвета, шрифт (SANS / MONO / SERIF / CURSIVE), lookStyle (CLASSIC / ROUNDED / LIQUID_GLASS / COMPACT / SHARP),
               retroBevel (true для 3D-рамок Win98/Winamp), borderWidthDp и visualizerStyle (BARS / WINAMP_LED) в skin.json.
            4. Нажмите «Обновить» в Настройках → Скины, чтобы сразу увидеть изменения!
            """.trimIndent(),
            Charsets.UTF_8,
        )
        reload()
        findSkin(id) ?: buildLoadedSkin(manifest, isBuiltIn = false, directory = targetDir)
    }

    fun deleteSkin(skinId: String): Boolean {
        if (skinId.startsWith("builtin:")) return false
        val target = _skins.value.firstOrNull { it.id == skinId } ?: return false
        val dir = target.directory ?: return false
        val canonicalRoot = skinsDir.canonicalFile
        if (!dir.canonicalFile.path.startsWith(canonicalRoot.path + File.separator)) return false
        val ok = dir.deleteRecursively()
        if (ok) reload()
        return ok
    }

    private fun resolveSkinRoot(dir: File): File {
        val hasDirect = dir.listFiles()?.any {
            it.isFile && it.name.lowercase(Locale.ROOT) in WINAMP_SENTINELS
        } == true
        if (hasDirect) return dir
        val subDirs = dir.listFiles()?.filter { it.isDirectory }.orEmpty()
        return if (subDirs.size == 1) subDirs.first() else dir
    }

    private fun convertWinampFolder(dir: File, displayName: String): SkinManifest {
        val filesByLower = dir.listFiles()?.filter { it.isFile }?.associateBy { it.name.lowercase(Locale.ROOT) }.orEmpty()

        val pledit = filesByLower["pledit.txt"]?.let { runCatching { parseWinampPledit(it.readText(Charsets.ISO_8859_1)) }.getOrNull() }.orEmpty()
        val viscolor = filesByLower["viscolor.txt"]?.let { runCatching { parseWinampViscolor(it.readText(Charsets.ISO_8859_1)) }.getOrNull() }

        val normalBg = pledit["normalbg"]?.takeIf { parseSkinHexColor(it) != null } ?: "#191926"
        val selectedBg = pledit["selectedbg"]?.takeIf { parseSkinHexColor(it) != null } ?: "#2F3146"
        val normalText = pledit["normal"]?.takeIf { parseSkinHexColor(it) != null } ?: "#00FF00"
        val currentText = pledit["current"]?.takeIf { parseSkinHexColor(it) != null } ?: "#FFFFFF"

        // Convert classic BMP sprite to PNG so Skia decodes it reliably on all platforms.
        var playerBarFile: String? = null
        val mainBmp = filesByLower["main.bmp"]
        if (mainBmp != null) {
            runCatching {
                val img = ImageIO.read(mainBmp)
                if (img != null) {
                    val outPng = File(dir, "player_bar.png")
                    ImageIO.write(img, "png", outPng)
                    playerBarFile = "player_bar.png"
                }
            }
        }

        val bgColorObj = parseSkinHexColor(normalBg) ?: Color(0xFF191926)
        val luminance = 0.299f * bgColorObj.red + 0.587f * bgColorObj.green + 0.114f * bgColorObj.blue
        val isDark = luminance < 0.55f

        val ledHex = viscolor?.first?.takeIf { it.isNotEmpty() }
            ?: listOf("#00E640", "#00FF00", "#66FF00", "#CCFF00", "#FFEE00", "#FFAA00", "#FF5500", "#FF0000")

        return SkinManifest(
            id = "custom:${dir.name}",
            name = displayName.replace('_', ' ').replace('-', ' ').trim().ifBlank { dir.name },
            author = "Winamp .wsz",
            description = "Импортированный классический скин Winamp",
            background = normalBg,
            surface = normalBg,
            surfaceRaised = selectedBg,
            surfaceSoft = selectedBg,
            textPrimary = normalText,
            textSecondary = if (isDark) "#B3B3C6" else "#444455",
            accent = currentText,
            highlight = ledHex.lastOrNull() ?: "#FF5500",
            outline = selectedBg,
            isDark = isDark,
            lookStyle = "SHARP",
            fontFamily = "MONO",
            retroBevel = true,
            borderWidthDp = 1f,
            playerBarFile = playerBarFile,
            playerBarAlpha = 0.42f,
            visualizerStyle = "WINAMP_LED",
            visualizerColors = ledHex,
            visualizerPeakColor = viscolor?.second ?: "#FFFFFF",
            isWinamp = true,
        )
    }

    private fun sanitizeSlug(name: String): String =
        name.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9а-яё]+"), "-")
            .trim('-')
            .ifBlank { "custom-skin" }

    companion object {
        private val WINAMP_SENTINELS = setOf("skin.json", "pledit.txt", "viscolor.txt", "main.bmp", "eqmain.bmp")

        val BUILT_IN_SKINS: List<LoadedSkin> = listOf(
            buildLoadedSkin(
                SkinManifest(
                    id = "builtin:winamp-classic",
                    name = "Winamp Classic 2.91",
                    author = "Spotishit",
                    description = "Легендарный зелёный моноширинный плеер, 3D-рамки и LED-эквалайзер",
                    background = "#191926",
                    surface = "#232333",
                    surfaceRaised = "#2F3146",
                    surfaceSoft = "#3A3D58",
                    textPrimary = "#00FF00",
                    textSecondary = "#9AD99A",
                    accent = "#FFCC00",
                    highlight = "#FF3B30",
                    outline = "#505475",
                    isDark = true,
                    lookStyle = "SHARP",
                    fontFamily = "MONO",
                    retroBevel = true,
                    borderWidthDp = 1f,
                    visualizerStyle = "WINAMP_LED",
                    visualizerColors = listOf("#00C853", "#00FF00", "#76FF03", "#CCFF00", "#FFEE00", "#FFAB00", "#FF5500", "#FF0000"),
                    visualizerPeakColor = "#FFFFFF",
                    isWinamp = false,
                ),
                isBuiltIn = true,
                directory = null,
            ),
            buildLoadedSkin(
                SkinManifest(
                    id = "builtin:win98-retro",
                    name = "Windows 98 Retro",
                    author = "Spotishit",
                    description = "Бирюзовый рабочий стол, серые 3D-панели и синий акцент",
                    background = "#008080",
                    surface = "#C0C0C0",
                    surfaceRaised = "#DFDFDF",
                    surfaceSoft = "#D4D0C8",
                    textPrimary = "#000000",
                    textSecondary = "#404040",
                    accent = "#000080",
                    highlight = "#800000",
                    outline = "#808080",
                    isDark = false,
                    lookStyle = "SHARP",
                    fontFamily = "SANS",
                    retroBevel = true,
                    borderWidthDp = 1f,
                    visualizerStyle = "WINAMP_LED",
                    visualizerColors = listOf("#008000", "#00AA00", "#00DD00", "#CCCC00", "#FF8800", "#FF0000"),
                    visualizerPeakColor = "#000080",
                ),
                isBuiltIn = true,
                directory = null,
            ),
            buildLoadedSkin(
                SkinManifest(
                    id = "builtin:matrix-terminal",
                    name = "Matrix Terminal",
                    author = "Spotishit",
                    description = "Чёрный терминал с фосфорно-зелёным кодом и LED-спектром",
                    background = "#000400",
                    surface = "#051105",
                    surfaceRaised = "#0A1E0A",
                    surfaceSoft = "#112E11",
                    textPrimary = "#00FF41",
                    textSecondary = "#4CA863",
                    accent = "#00FF41",
                    highlight = "#B6FFCE",
                    outline = "#145224",
                    isDark = true,
                    lookStyle = "SHARP",
                    fontFamily = "MONO",
                    retroBevel = false,
                    borderWidthDp = 1f,
                    visualizerStyle = "WINAMP_LED",
                    visualizerColors = listOf("#003B00", "#006B1A", "#009928", "#00CC36", "#00FF41", "#9EFFB5"),
                    visualizerPeakColor = "#FFFFFF",
                ),
                isBuiltIn = true,
                directory = null,
            ),
            buildLoadedSkin(
                SkinManifest(
                    id = "builtin:vaporwave-95",
                    name = "Vaporwave 1995",
                    author = "Spotishit",
                    description = "Неоновый маджента, циан и стеклянные панели из 90-х",
                    background = "#140724",
                    surface = "#1D0B36",
                    surfaceRaised = "#2B114D",
                    surfaceSoft = "#3B1966",
                    textPrimary = "#FFF0FA",
                    textSecondary = "#C7A6E8",
                    accent = "#FF2A85",
                    highlight = "#00F0FF",
                    outline = "#6D35A8",
                    isDark = true,
                    lookStyle = "LIQUID_GLASS",
                    fontFamily = "SANS",
                    retroBevel = false,
                    borderWidthDp = 1f,
                    visualizerStyle = "WINAMP_LED",
                    visualizerColors = listOf("#00F0FF", "#00B8FF", "#6C5CE7", "#C84BFF", "#FF2A85", "#FFE66D"),
                    visualizerPeakColor = "#FFFFFF",
                ),
                isBuiltIn = true,
                directory = null,
            ),
            buildLoadedSkin(
                SkinManifest(
                    id = "builtin:comic-meme",
                    name = "Comic Pop-Art",
                    author = "Spotishit",
                    description = "Кремовый поп-арт, жирные чёрные рамки и сочный розовый акцент",
                    background = "#FFFDF0",
                    surface = "#FFFFFF",
                    surfaceRaised = "#FFF4B8",
                    surfaceSoft = "#FFE885",
                    textPrimary = "#111111",
                    textSecondary = "#4D4530",
                    accent = "#FF2E63",
                    highlight = "#00A8E8",
                    outline = "#111111",
                    isDark = false,
                    lookStyle = "ROUNDED",
                    fontFamily = "SANS",
                    retroBevel = false,
                    borderWidthDp = 2.0f,
                    visualizerStyle = "BARS",
                ),
                isBuiltIn = true,
                directory = null,
            ),
        )
    }
}

/** Loads a local skin image off the main thread, auto-reloading when the file's mtime changes. */
@Composable
fun rememberSkinBitmap(filePath: String?): ImageBitmap? {
    val key = remember(filePath) {
        filePath?.let { path ->
            val f = File(path)
            if (f.isFile) "$path|${f.lastModified()}" else null
        }
    }
    var bitmap by remember(key) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(key) {
        if (filePath == null || key == null) {
            bitmap = null
            return@LaunchedEffect
        }
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = File(filePath).readBytes()
                SkiaImage.makeFromEncoded(bytes).use { it.toComposeImageBitmap() }
            }.getOrNull()
        }
    }
    return bitmap
}
