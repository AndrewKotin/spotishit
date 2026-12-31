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

import androidx.compose.ui.graphics.asSkiaBitmap
import com.music.spotui.desktop.audio.mixer.JavaSoundAudioSink
import com.music.spotui.desktop.domain.model.AppSettings
import com.music.spotui.desktop.domain.model.AudioPipelineConfig
import com.music.spotui.desktop.domain.model.CoverShape
import com.music.spotui.desktop.domain.model.PlayerBackdropStyle
import com.music.spotui.desktop.streaming.ResolvedVideoStream
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Wave3FeaturesTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun settingsDefaultsIncludeWave3CustomizationFields() {
        val defaults = AppSettings()
        assertEquals(CoverShape.ROUNDED, defaults.coverShape)
        assertEquals(PlayerBackdropStyle.ADAPTIVE_MESH, defaults.playerBackdropStyle)
        assertFalse(defaults.offlineMode)
        assertEquals("", defaults.audio.outputDeviceName)
    }

    @Test
    fun legacySettingsJsonDeserializesWithSafeWave3Defaults() {
        val legacyJson = """{"themePreset":"SPOTIFY_DARK","cacheLimitMb":512}"""
        val decoded = json.decodeFromString<AppSettings>(legacyJson)
        assertEquals(CoverShape.ROUNDED, decoded.coverShape)
        assertEquals(PlayerBackdropStyle.ADAPTIVE_MESH, decoded.playerBackdropStyle)
        assertFalse(decoded.offlineMode)
        assertEquals("", decoded.audio.outputDeviceName)
        assertTrue(decoded.audioSources.parallelDiscoveryEnabled)
        assertTrue(decoded.audioSources.personalServersEnabled)
        assertTrue(decoded.audioSources.audiusEnabled)
        assertTrue(decoded.audioSources.internetArchiveEnabled)
        assertTrue(decoded.audioSources.ytDlpFallbackEnabled)
    }

    @Test
    fun wave3SettingsRoundTripSerialization() {
        val original = AppSettings(
            coverShape = CoverShape.VINYL,
            playerBackdropStyle = PlayerBackdropStyle.RADIAL_GLOW,
            offlineMode = true,
            audio = AudioPipelineConfig(outputDeviceName = "Speakers (Realtek)"),
        )
        val encoded = json.encodeToString(original)
        val decoded = json.decodeFromString<AppSettings>(encoded)
        assertEquals(CoverShape.VINYL, decoded.coverShape)
        assertEquals(PlayerBackdropStyle.RADIAL_GLOW, decoded.playerBackdropStyle)
        assertTrue(decoded.offlineMode)
        assertEquals("Speakers (Realtek)", decoded.audio.outputDeviceName)
    }

    @Test
    fun listOutputDevicesNeverThrowsAndExcludesPorts() {
        val devices = JavaSoundAudioSink.listOutputDevices(44_100)
        assertTrue(devices.none { it.startsWith("Port ", ignoreCase = true) })
        assertEquals(devices.distinct().size, devices.size)
    }

    @Test
    fun musicVideoFfmpegArgsPutFlagsOnScaleAndUseUserAgentFlag() {
        val stream = ResolvedVideoStream(
            videoId = "abc123",
            url = "https://example.com/video.mp4",
            headers = mapOf("User-Agent" to "TestUA/1.0"),
            width = 1280,
            height = 720,
            fps = 24,
        )
        val args = MusicVideoPlayer.buildFfmpegArgs("ffmpeg", stream, 12_500L)
        val uaIdx = args.indexOf("-user_agent")
        assertTrue(uaIdx >= 0 && args[uaIdx + 1] == "TestUA/1.0")
        assertFalse(args.contains("-headers"))
        val vfIdx = args.indexOf("-vf")
        assertTrue(vfIdx >= 0)
        val vf = args[vfIdx + 1]
        assertTrue("scale should include flags=fast_bilinear: $vf", vf.contains("scale=854:480:force_original_aspect_ratio=increase:flags=fast_bilinear"))
        assertTrue("crop should NOT have flags option: $vf", vf.endsWith("crop=854:480"))
        assertTrue("should enable fast decoding flags2: $args", args.contains("-flags2"))
    }

    @Test
    fun musicVideoPllIntervalConvergesSmoothly() {
        val base = 1_000_000_000L / MusicVideoPlayer.VIDEO_FPS
        assertEquals(base, MusicVideoPlayer.computePllIntervalNs(0L))
        assertEquals(base, MusicVideoPlayer.computePllIntervalNs(150L))
        assertEquals(base, MusicVideoPlayer.computePllIntervalNs(-150L))
        assertTrue("Ahead video should slow down", MusicVideoPlayer.computePllIntervalNs(400L) > base)
        assertTrue("Behind video should speed up", MusicVideoPlayer.computePllIntervalNs(-400L) < base)
        assertTrue("Speedup must stay bounded", MusicVideoPlayer.computePllIntervalNs(-5_000L) >= 26_000_000L)
    }

    @Test
    fun uploadFrameBitmapCopiesPixelsIndependentlyOfSourceBuffer() {
        val info = org.jetbrains.skia.ImageInfo(
            4,
            4,
            org.jetbrains.skia.ColorType.BGRA_8888,
            org.jetbrains.skia.ColorAlphaType.OPAQUE,
        )
        val buf = ByteArray(4 * 4 * 4) { 0x7F.toByte() }
        val composeBitmap = MusicVideoPlayer.uploadFrameBitmap(info, buf)
        // Mutate the pooled buffer immediately to verify Skia holds its own pixel copy.
        buf.fill(0)
        val skiaBitmap = composeBitmap.asSkiaBitmap()
        try {
            assertEquals(4, skiaBitmap.width)
            assertEquals(4, skiaBitmap.height)
            assertEquals(0x7F7F7F7F, skiaBitmap.getColor(0, 0))
        } finally {
            skiaBitmap.close()
        }
    }

    @Test
    fun buildWaveQueueDeduplicatesExcludesAndSpreadsArtists() {
        fun track(id: String, title: String, artist: String) =
            com.music.spotui.desktop.domain.model.Track(
                id = id,
                title = title,
                artist = artist,
                sourceUri = "mem://$id",
            )

        val candidates = listOf(
            track("seed", "Seed", "Artist A"),
            track("a1", "Song 1", "Artist A"),
            track("a1_dup", "song 1", "artist a"),
            track("a2", "Song 2", "Artist A"),
            track("a3", "Song 3", "Artist A"),
            track("b1", "Track B1", "Artist B"),
            track("b2", "Track B2", "Artist B"),
            track("c1", "Track C1", "Artist C"),
        )
        val wave = buildWaveQueue(candidates, excludeIds = setOf("seed"), limit = 6)
        assertEquals(6, wave.size)
        assertFalse(wave.any { it.id == "seed" })
        // Duplicate (title, artist) must only appear once.
        assertEquals(wave.size, wave.map { "${it.title.lowercase()}|${it.displayArtist.lowercase()}" }.distinct().size)
        // First 3 tracks must come from 3 distinct artists (round-robin spreading).
        assertEquals(3, wave.take(3).map { it.displayArtist }.distinct().size)
    }

    @Test
    fun winampPleditAndViscolorParsersExtractColorsCorrectly() {
        val pledit = com.music.spotui.desktop.theme.parseWinampPledit(
            """
            [Text]
            Normal=#00FF00
            Current=#FFFFFF
            NormalBG=#191926
            SelectedBG=#000080
            Font=Courier New
            """.trimIndent(),
        )
        assertEquals("#00FF00", pledit["normal"])
        assertEquals("#FFFFFF", pledit["current"])
        assertEquals("#191926", pledit["normalbg"])
        assertEquals("#000080", pledit["selectedbg"])

        val visLines = buildString {
            repeat(2) { appendLine("0,0,0 // bg") }
            repeat(16) { idx -> appendLine("${idx * 16},${255 - idx * 16},0") }
            repeat(5) { appendLine("10,10,10") }
            appendLine("255,255,255 // peak")
        }
        val (barHex, peakHex) = com.music.spotui.desktop.theme.parseWinampViscolor(visLines)
        assertEquals(16, barHex.size)
        // Reversed from top->bottom to bottom->top, so bottom bar color is line 17 (240,15,0)
        assertEquals("#F00F00", barHex.first())
        assertEquals("#00FF00", barHex.last())
        assertEquals("#FFFFFF", peakHex)
    }

    @Test
    fun skinManagerImportsSyntheticWszAndManagesTemplates() {
        val tempRoot = java.nio.file.Files.createTempDirectory("spotishit-skins-test").toFile()
        try {
            val manager = com.music.spotui.desktop.theme.SkinManager(File(tempRoot, "skins"))
            assertTrue("Built-in skins should be populated", manager.skins.value.size >= 5)

            // Create synthetic Winamp .wsz archive with pledit.txt, viscolor.txt, and real BMP sprite
            val wszFile = File(tempRoot, "Retro_Winamp_Test.wsz")
            val bmpBytes = java.io.ByteArrayOutputStream().apply {
                val img = java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_RGB)
                img.setRGB(0, 0, 0x00336699)
                javax.imageio.ImageIO.write(img, "bmp", this)
            }.toByteArray()
            java.util.zip.ZipOutputStream(wszFile.outputStream()).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("pledit.txt"))
                zos.write("[Text]\nNormal=#00FF00\nCurrent=#FFCC00\nNormalBG=#101018\nSelectedBG=#222244\n".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(java.util.zip.ZipEntry("viscolor.txt"))
                val vis = (0..23).joinToString("\n") { i -> "${(i * 10) % 255},200,50" }
                zos.write(vis.toByteArray())
                zos.closeEntry()
                zos.putNextEntry(java.util.zip.ZipEntry("main.bmp"))
                zos.write(bmpBytes)
                zos.closeEntry()
            }

            val imported = manager.importArchive(wszFile).getOrThrow()
            assertTrue("Imported .wsz must be flagged as Winamp", imported.isWinampWsz)
            assertTrue("Imported .wsz must use WINAMP_LED visualizer", imported.winampLedVisualizer)
            assertTrue("main.bmp should be converted to player_bar.png", imported.playerBarPath != null && File(imported.playerBarPath!!).isFile)

            val created = manager.createTemplateSkin("Meme Pack").getOrThrow()
            assertTrue(File(created.directory!!, "skin.json").isFile)
            assertTrue(manager.deleteSkin(created.id))
            assertFalse("Built-in skins cannot be deleted", manager.deleteSkin("builtin:winamp-classic"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun singleInstanceGuardPreventsDuplicateAndForwardsActivation() {
        val tempRoot = java.nio.file.Files.createTempDirectory("spotishit-single-instance-").toFile()
        try {
            val sampleFile = File(tempRoot, "track.mp3").apply { writeText("audio") }
            val receivedLatch = java.util.concurrent.CountDownLatch(1)
            var receivedFiles: List<File> = emptyList()

            val primary = SingleInstanceGuard(tempRoot)
            assertTrue(
                "Primary instance should acquire lock",
                primary.tryAcquireOrNotify { files ->
                    receivedFiles = files
                    receivedLatch.countDown()
                },
            )

            val secondary = SingleInstanceGuard(tempRoot)
            assertFalse(
                "Secondary instance must not acquire lock while primary is alive",
                secondary.tryAcquireOrNotify(externalFiles = listOf(sampleFile)),
            )

            assertTrue("Primary should receive activation signal", receivedLatch.await(3, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(listOf(sampleFile.absolutePath), receivedFiles.map { it.absolutePath })

            primary.close()
            secondary.close()

            val tertiary = SingleInstanceGuard(tempRoot)
            assertTrue("Lock should be released cleanly after close()", tertiary.tryAcquireOrNotify())
            tertiary.close()
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
