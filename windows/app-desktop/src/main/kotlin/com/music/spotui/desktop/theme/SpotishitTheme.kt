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

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.spotui.desktop.domain.model.LookStyle
import com.music.spotui.desktop.domain.model.ThemePreset

data class SpotishitPalette(
    val background: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val surfaceSoft: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val highlight: Color,
    val outline: Color,
    val isDark: Boolean,
)

data class SpotishitStyleTokens(
    val lookStyle: LookStyle,
    val paneRadius: Dp,
    val cardRadius: Dp,
    val controlRadius: Dp,
    val artworkRadius: Dp,
    val cardPadding: Dp,
    val isGlass: Boolean,
    val retroBevel: Boolean = false,
    val borderWidthDp: Dp = 1.dp,
)

fun styleTokensFor(look: LookStyle): SpotishitStyleTokens = when (look) {
    LookStyle.CLASSIC -> SpotishitStyleTokens(
        lookStyle = look,
        paneRadius = 8.dp,
        cardRadius = 10.dp,
        controlRadius = 50.dp,
        artworkRadius = 6.dp,
        cardPadding = 20.dp,
        isGlass = false,
    )
    LookStyle.ROUNDED -> SpotishitStyleTokens(
        lookStyle = look,
        paneRadius = 18.dp,
        cardRadius = 20.dp,
        controlRadius = 50.dp,
        artworkRadius = 12.dp,
        cardPadding = 22.dp,
        isGlass = false,
    )
    LookStyle.LIQUID_GLASS -> SpotishitStyleTokens(
        lookStyle = look,
        paneRadius = 16.dp,
        cardRadius = 18.dp,
        controlRadius = 50.dp,
        artworkRadius = 10.dp,
        cardPadding = 20.dp,
        isGlass = true,
    )
    LookStyle.COMPACT -> SpotishitStyleTokens(
        lookStyle = look,
        paneRadius = 6.dp,
        cardRadius = 6.dp,
        controlRadius = 8.dp,
        artworkRadius = 4.dp,
        cardPadding = 14.dp,
        isGlass = false,
    )
    LookStyle.SHARP -> SpotishitStyleTokens(
        lookStyle = look,
        paneRadius = 2.dp,
        cardRadius = 2.dp,
        controlRadius = 3.dp,
        artworkRadius = 0.dp,
        cardPadding = 18.dp,
        isGlass = false,
    )
}

val LocalSpotishitPalette = staticCompositionLocalOf { spotifyDarkPalette() }
val LocalSpotishitStyle = staticCompositionLocalOf { styleTokensFor(LookStyle.CLASSIC) }
val LocalSpotishitSkin = staticCompositionLocalOf<LoadedSkin?> { null }

private fun Modifier.drawRetroBevel(isDark: Boolean): Modifier = this.drawWithContent {
    drawContent()
    val stroke = 2f
    val light = Color.White.copy(alpha = if (isDark) 0.28f else 0.90f)
    val dark = Color.Black.copy(alpha = if (isDark) 0.70f else 0.55f)
    drawLine(light, Offset(0f, stroke / 2f), Offset(size.width, stroke / 2f), strokeWidth = stroke)
    drawLine(light, Offset(stroke / 2f, 0f), Offset(stroke / 2f, size.height), strokeWidth = stroke)
    drawLine(dark, Offset(0f, size.height - stroke / 2f), Offset(size.width, size.height - stroke / 2f), strokeWidth = stroke)
    drawLine(dark, Offset(size.width - stroke / 2f, 0f), Offset(size.width - stroke / 2f, size.height), strokeWidth = stroke)
}

fun Modifier.spotishitPaneSurface(
    palette: SpotishitPalette,
    style: SpotishitStyleTokens,
    hasWallpaper: Boolean = false,
): Modifier {
    val shape = RoundedCornerShape(style.paneRadius)
    val base = when {
        style.isGlass -> {
            val fill = palette.surface.copy(alpha = if (palette.isDark) 0.72f else 0.78f)
            val borderBrush = if (palette.isDark) {
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.06f)))
            } else {
                Brush.verticalGradient(listOf(palette.outline.copy(alpha = 0.6f), palette.outline.copy(alpha = 0.35f)))
            }
            this.clip(shape).background(fill).border(style.borderWidthDp, borderBrush, shape)
        }
        hasWallpaper -> {
            val fill = palette.surface.copy(alpha = 0.84f)
            this.clip(shape).background(fill).border(style.borderWidthDp, palette.outline.copy(alpha = 0.65f), shape)
        }
        style.retroBevel -> {
            this.clip(shape).background(palette.surface).drawRetroBevel(palette.isDark)
        }
        style.lookStyle == LookStyle.SHARP || style.borderWidthDp > 1.2.dp -> {
            this.clip(shape).background(palette.surface).border(style.borderWidthDp, palette.outline.copy(alpha = if (style.borderWidthDp > 1.2.dp) 1f else 0.5f), shape)
        }
        else -> {
            this.clip(shape).background(palette.surface)
        }
    }
    return if (style.retroBevel && (style.isGlass || hasWallpaper)) base.drawRetroBevel(palette.isDark) else base
}

fun Modifier.spotishitCardSurface(
    palette: SpotishitPalette,
    style: SpotishitStyleTokens,
): Modifier {
    val shape = RoundedCornerShape(style.cardRadius)
    return when {
        style.isGlass -> {
            val fill = palette.surfaceRaised.copy(alpha = if (palette.isDark) 0.56f else 0.72f)
            val borderBrush = if (palette.isDark) {
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.05f)))
            } else {
                Brush.verticalGradient(listOf(palette.outline.copy(alpha = 0.55f), palette.outline.copy(alpha = 0.28f)))
            }
            this.clip(shape).background(fill).border(style.borderWidthDp, borderBrush, shape)
        }
        style.retroBevel -> {
            this.clip(shape).background(palette.surfaceRaised).drawRetroBevel(palette.isDark)
        }
        else -> {
            this.clip(shape).background(palette.surfaceRaised).border(style.borderWidthDp, palette.outline, shape)
        }
    }
}

/** Modern Spotify Desktop pure-black & #121212 dark palette with #1ED760 accent. */
fun spotifyDarkPalette(accentOverride: Color? = null) = SpotishitPalette(
    background = Color(0xFF000000),
    surface = Color(0xFF121212),
    surfaceRaised = Color(0xFF1F1F1F),
    surfaceSoft = Color(0xFF2A2A2A),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFFB3B3B3),
    accent = accentOverride ?: Color(0xFF1ED760),
    highlight = Color(0xFFE91429),
    outline = Color(0xFF2A2A2A),
    isDark = true,
)

/** Default Spotishit Ziro palette ported directly from android/app/.../ui/theme/Color.kt. */
fun ziroDarkPalette(accentOverride: Color? = null) = SpotishitPalette(
    background = Color(0xFF182225),
    surface = Color(0xFF202B2F),
    surfaceRaised = Color(0xFF2B363A),
    surfaceSoft = Color(0xFF344044),
    textPrimary = Color(0xFFC8ECFA),
    textSecondary = Color(0xFF829AA5),
    accent = accentOverride ?: Color(0xFFBEEBFF),
    highlight = Color(0xFFFF5364),
    outline = Color(0xFF405158),
    isDark = true,
)

fun paletteFor(preset: ThemePreset, customAccentHex: String? = null): SpotishitPalette {
    val accent = customAccentHex?.let(::parseHexColor)
    return when (preset) {
        ThemePreset.SPOTIFY_DARK -> spotifyDarkPalette(accent)
        ThemePreset.ZIRO_DARK -> ziroDarkPalette(accent)
        ThemePreset.AMOLED_BLACK -> SpotishitPalette(
            background = Color(0xFF000000),
            surface = Color(0xFF0C0F11),
            surfaceRaised = Color(0xFF161B1F),
            surfaceSoft = Color(0xFF21282D),
            textPrimary = Color(0xFFEAF6FC),
            textSecondary = Color(0xFF8B9DA6),
            accent = accent ?: Color(0xFFBEEBFF),
            highlight = Color(0xFFFF5364),
            outline = Color(0xFF2B343A),
            isDark = true,
        )
        ThemePreset.MIDNIGHT_SLATE -> SpotishitPalette(
            background = Color(0xFF101522),
            surface = Color(0xFF171E30),
            surfaceRaised = Color(0xFF222C44),
            surfaceSoft = Color(0xFF2C3854),
            textPrimary = Color(0xFFE2E9FF),
            textSecondary = Color(0xFF8F9DC0),
            accent = accent ?: Color(0xFF8AB4FF),
            highlight = Color(0xFFFF6B81),
            outline = Color(0xFF354364),
            isDark = true,
        )
        ThemePreset.CRIMSON_STUDIO -> SpotishitPalette(
            background = Color(0xFF171114),
            surface = Color(0xFF21181C),
            surfaceRaised = Color(0xFF2E2227),
            surfaceSoft = Color(0xFF3A2B31),
            textPrimary = Color(0xFFFCE8EC),
            textSecondary = Color(0xFFB38E97),
            accent = accent ?: Color(0xFFFF7588),
            highlight = Color(0xFFFFB347),
            outline = Color(0xFF4D3840),
            isDark = true,
        )
        ThemePreset.DAYLIGHT -> SpotishitPalette(
            background = Color(0xFFF3F7F9),
            surface = Color(0xFFFFFFFF),
            surfaceRaised = Color(0xFFE7EFF3),
            surfaceSoft = Color(0xFFD8E4EA),
            textPrimary = Color(0xFF142126),
            textSecondary = Color(0xFF536973),
            accent = accent ?: Color(0xFF006D8F),
            highlight = Color(0xFFE5394D),
            outline = Color(0xFFBDD0D9),
            isDark = false,
        )
    }
}

private fun parseHexColor(hex: String): Color? = parseSkinHexColor(hex)

private fun buildColorScheme(p: SpotishitPalette): ColorScheme = if (p.isDark) {
    darkColorScheme(
        primary = p.accent,
        onPrimary = p.background,
        primaryContainer = p.surfaceRaised,
        onPrimaryContainer = p.textPrimary,
        secondary = p.textSecondary,
        onSecondary = p.background,
        secondaryContainer = p.surfaceSoft,
        onSecondaryContainer = p.textPrimary,
        tertiary = p.highlight,
        onTertiary = p.background,
        background = p.background,
        onBackground = p.textPrimary,
        surface = p.surface,
        onSurface = p.textPrimary,
        surfaceVariant = p.surfaceRaised,
        onSurfaceVariant = p.textSecondary,
        outline = p.outline,
        error = p.highlight,
    )
} else {
    lightColorScheme(
        primary = p.accent,
        onPrimary = Color.White,
        primaryContainer = p.surfaceRaised,
        onPrimaryContainer = p.textPrimary,
        secondary = p.textSecondary,
        onSecondary = Color.White,
        secondaryContainer = p.surfaceSoft,
        onSecondaryContainer = p.textPrimary,
        tertiary = p.highlight,
        onTertiary = Color.White,
        background = p.background,
        onBackground = p.textPrimary,
        surface = p.surface,
        onSurface = p.textPrimary,
        surfaceVariant = p.surfaceRaised,
        onSurfaceVariant = p.textSecondary,
        outline = p.outline,
        error = p.highlight,
    )
}

private fun shapesFor(look: LookStyle): Shapes {
    val k = look.cornerScale
    return Shapes(
        extraSmall = RoundedCornerShape((4f * k).dp),
        small = RoundedCornerShape((6f * k).dp),
        medium = RoundedCornerShape((10f * k).dp),
        large = RoundedCornerShape((14f * k).dp),
        extraLarge = RoundedCornerShape((18f * k).dp),
    )
}

private fun typographyFor(family: FontFamily) = Typography(
    headlineMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = 24.sp, letterSpacing = (-0.4).sp),
    titleLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 15.sp),
    bodyLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 14.sp),
    bodyMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.Normal, fontSize = 13.sp),
    labelMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.Medium, fontSize = 12.sp),
    labelSmall = TextStyle(fontFamily = family, fontWeight = FontWeight.Medium, fontSize = 11.sp),
)

@Composable
fun SpotishitDesktopTheme(
    preset: ThemePreset,
    lookStyle: LookStyle,
    customAccentHex: String? = null,
    activeSkin: LoadedSkin? = null,
    content: @Composable () -> Unit,
) {
    val palette = activeSkin?.palette ?: paletteFor(preset, customAccentHex)
    val styleTokens = activeSkin?.styleTokens ?: styleTokensFor(lookStyle)
    val fontFamily = activeSkin?.fontFamily ?: FontFamily.SansSerif
    CompositionLocalProvider(
        LocalSpotishitPalette provides palette,
        LocalSpotishitStyle provides styleTokens,
        LocalSpotishitSkin provides activeSkin,
    ) {
        MaterialTheme(
            colorScheme = buildColorScheme(palette),
            shapes = shapesFor(styleTokens.lookStyle),
            typography = typographyFor(fontFamily),
            content = content,
        )
    }
}
