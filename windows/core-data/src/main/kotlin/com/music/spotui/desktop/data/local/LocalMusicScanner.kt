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

package com.music.spotui.desktop.data.local

import com.music.spotui.desktop.domain.model.Track
import com.music.spotui.desktop.domain.model.TrackSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File
import java.security.MessageDigest
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Recursively scans local music folders and extracts metadata (ID3, Vorbis, FLAC, MP4 tags),
 * codec quality info, and embedded album artwork cached to disk.
 */
class LocalMusicScanner(
    private val artworkCacheDir: File,
) {
    init {
        artworkCacheDir.mkdirs()
        // Silence jaudiotagger's verbose JUL logging
        Logger.getLogger("org.jaudiotagger").level = Level.OFF
    }

    suspend fun scanFolders(folders: List<File>): List<Track> = withContext(Dispatchers.IO) {
        val discovered = mutableListOf<Track>()
        for (root in folders) {
            if (!root.exists() || !root.isDirectory) continue
            root.walkTopDown()
                .filter { it.isFile && it.extension.lowercase() in SUPPORTED_EXTENSIONS }
                .forEach { file ->
                    readTrackMetadata(file)?.let(discovered::add)
                }
        }
        discovered
    }

    fun readTrackMetadata(file: File): Track? {
        val canonical = file.canonicalFile
        val id = "local:" + sha1Hex(canonical.absolutePath)
        val ext = canonical.extension.lowercase()
        val isLosslessExt = ext in setOf("flac", "wav", "alac", "aiff", "aif")

        return runCatching {
            val audioFile = AudioFileIO.read(canonical)
            val tag = audioFile.tag
            val header = audioFile.audioHeader

            val title = tag?.getFirst(FieldKey.TITLE)?.trim().orEmpty()
                .ifBlank { canonical.nameWithoutExtension }
            val artist = tag?.getFirst(FieldKey.ARTIST)?.trim().orEmpty()
                .ifBlank { "Unknown Artist" }
            val album = tag?.getFirst(FieldKey.ALBUM)?.trim().orEmpty()
            val albumArtist = tag?.getFirst(FieldKey.ALBUM_ARTIST)?.trim().orEmpty()
            val isrc = tag?.getFirst(FieldKey.ISRC)?.trim()?.takeIf { it.isNotBlank() }
            val trackNo = tag?.getFirst(FieldKey.TRACK)?.substringBefore("/")?.toIntOrNull() ?: 0
            val discNo = tag?.getFirst(FieldKey.DISC_NO)?.substringBefore("/")?.toIntOrNull() ?: 1
            val year = tag?.getFirst(FieldKey.YEAR)?.take(4)?.toIntOrNull() ?: 0

            val artworkPath = extractArtwork(tag?.firstArtwork?.binaryData, album.ifBlank { id })
                ?: findFolderCover(canonical.parentFile)

            val durationMs = (header?.trackLength ?: 0).toLong() * 1000L
            val bitrate = header?.bitRateAsNumber?.toInt() ?: 0
            val sampleRate = header?.sampleRateAsNumber ?: 0
            val bitDepth = header?.bitsPerSample ?: if (isLosslessExt) 16 else 0
            val lossless = header?.isLossless == true || isLosslessExt

            Track(
                id = id,
                title = title,
                artist = artist,
                album = album,
                albumArtist = albumArtist,
                durationMs = durationMs,
                sourceUri = canonical.toURI().toString(),
                sourceType = TrackSourceType.LOCAL,
                artworkPath = artworkPath,
                isrc = isrc,
                trackNumber = trackNo,
                discNumber = discNo,
                year = year,
                codec = ext.uppercase(),
                bitrateKbps = bitrate,
                sampleRateHz = sampleRate,
                bitDepth = bitDepth,
                lossless = lossless,
                addedAtMs = canonical.lastModified(),
                providerId = "local",
                providerLabel = "Local",
            )
        }.getOrElse {
            // Fallback when file has no parseable tag header (e.g., raw WAV)
            Track(
                id = id,
                title = canonical.nameWithoutExtension,
                artist = "Unknown Artist",
                album = canonical.parentFile?.name.orEmpty(),
                durationMs = 0L,
                sourceUri = canonical.toURI().toString(),
                sourceType = TrackSourceType.LOCAL,
                artworkPath = findFolderCover(canonical.parentFile),
                codec = ext.uppercase(),
                lossless = isLosslessExt,
                addedAtMs = canonical.lastModified(),
                providerId = "local",
                providerLabel = "Local",
            )
        }
    }

    private fun extractArtwork(bytes: ByteArray?, cacheKey: String): String? {
        if (bytes == null || bytes.isEmpty()) return null
        val target = File(artworkCacheDir, "${sha1Hex(cacheKey)}.img")
        if (!target.exists()) {
            runCatching { target.writeBytes(bytes) }.onFailure { return null }
        }
        return target.absolutePath
    }

    private fun findFolderCover(dir: File?): String? {
        if (dir == null || !dir.isDirectory) return null
        val names = listOf("cover.jpg", "cover.png", "folder.jpg", "folder.png", "front.jpg", "album.jpg")
        return names.map { File(dir, it) }.firstOrNull { it.isFile }?.absolutePath
    }

    private fun sha1Hex(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }

    companion object {
        val SUPPORTED_EXTENSIONS = setOf("mp3", "flac", "wav", "ogg", "m4a", "aac", "opus", "aiff", "aif")
    }
}
