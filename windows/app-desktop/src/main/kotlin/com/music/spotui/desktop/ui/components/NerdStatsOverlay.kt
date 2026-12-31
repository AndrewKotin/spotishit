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

package com.music.spotui.desktop.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.desktop.audio.dsp.LosslessVerdict
import com.music.spotui.desktop.audio.mixer.AudioEngineTelemetry
import com.music.spotui.desktop.theme.LocalSpotishitPalette
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/**
 * Translucent technical telemetry HUD (`Ctrl+I`) showing codec/source, sample rate,
 * output device, buffer latency, LUFS, L/R peaks, DSP chain, Automix BPM, and Lossless check.
 */
@Composable
fun NerdStatsOverlay(
    telemetryFlow: StateFlow<AudioEngineTelemetry>,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val t by telemetryFlow.collectAsState()
    val palette = LocalSpotishitPalette.current

    Column(
        modifier = modifier
            .width(332.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xEB0E0F12))
            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text("Статистика для гиков", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = palette.accent)
                Text("Ctrl+I чтобы скрыть", fontSize = 10.sp, color = palette.textSecondary)
            }
            IconButton(onClick = onClose, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Закрыть", tint = palette.textSecondary, modifier = Modifier.size(16.dp))
            }
        }

        HorizontalDivider(color = Color(0x1FFFFFFF))

        TelemetryRow("Источник", t.sourceLabel.ifBlank { "Ожидание" })
        TelemetryRow("Формат", "${t.codec.ifBlank { "PCM" }} · ${t.sampleRateHz} Гц / ${t.bitDepth}-bit / ${t.channels}ch")
        if (t.bitrateKbps > 0) {
            TelemetryRow("Битрейт", "${t.bitrateKbps} kbps")
        }
        TelemetryRow("Устройство", t.outputDeviceName)
        TelemetryRow("Буфер", "~${t.bufferLatencyMs} мс")
        TelemetryRow("DSP", t.dspSummary)
        val lufsStr = if (!t.measuredLufs.isNaN()) "%.1f LUFS".format(t.measuredLufs) else "Измерение…"
        TelemetryRow("Громкость", lufsStr)
        if (t.automixBpm != null) {
            TelemetryRow("Automix BPM", "${t.automixBpm!!.roundToInt()} BPM")
        }
        if (t.crossfadeActive) {
            TelemetryRow("Микшер", "Идёт кроссфейд…", valueColor = palette.accent)
        }

        // Peak meters L / R
        PeakBarRow("L", t.peakLeftDb, palette.accent)
        PeakBarRow("R", t.peakRightDb, palette.accent)

        HorizontalDivider(color = Color(0x1FFFFFFF))

        val verdictColor = when (t.losslessVerdict) {
            LosslessVerdict.TRUE_LOSSLESS -> Color(0xFF1ED760)
            LosslessVerdict.HIGH_BITRATE -> Color(0xFFF5B700)
            LosslessVerdict.LOSSY_SHELF -> Color(0xFFE95C5C)
            LosslessVerdict.ANALYZING -> palette.textSecondary
        }
        val cutoffStr = if (t.estimatedCutoffKhz > 0f) " (~%.1f кГц)".format(t.estimatedCutoffKhz) else ""
        TelemetryRow("Lossless Check", t.losslessVerdict.label + cutoffStr, valueColor = verdictColor)
    }
}

@Composable
private fun TelemetryRow(
    label: String,
    value: String,
    valueColor: Color = Color(0xFFF0F0F0),
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 11.sp, color = Color(0xFF9A9A9A), modifier = Modifier.width(96.dp))
        Text(
            value,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PeakBarRow(channel: String, db: Float, accent: Color) {
    val frac = ((db + 60f) / 60f).coerceIn(0f, 1f)
    val barColor = when {
        db > -1f -> Color(0xFFE95C5C)
        db > -6f -> Color(0xFFF5B700)
        else -> accent
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(channel, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = Color(0xFF9A9A9A), modifier = Modifier.width(12.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(0x28FFFFFF)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(frac)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(barColor),
            )
        }
        Text(
            "%+.0f dB".format(db),
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            color = Color(0xFFB3B3B3),
            modifier = Modifier.width(44.dp),
        )
    }
}
