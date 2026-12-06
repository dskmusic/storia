package com.dskmusic.storia.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.dskmusic.storia.StoriaApp

@Composable
fun StoriaTheme(content: @Composable () -> Unit) {
    val p = StoriaApp.prefs
    val dark = when (p.theme) { 1 -> false; 2, 3 -> true; else -> isSystemInDarkTheme() }
    val oled = p.theme == 3
    val accent = Color(p.accent)
    val onAccent = if (accent.luminance() > 0.5f) Color.Black else Color.White
    val scheme = if (dark) {
        val bg = if (oled) Color.Black else Color(0xFF111116)
        val surf = if (oled) Color(0xFF0A0A0C) else Color(0xFF1A1A21)
        darkColorScheme(
            primary = accent, onPrimary = onAccent, secondary = accent, onSecondary = onAccent,
            primaryContainer = accent.copy(alpha = 0.28f).compositeOver(surf), onPrimaryContainer = Color.White,
            secondaryContainer = accent.copy(alpha = 0.22f).compositeOver(surf), onSecondaryContainer = Color.White,
            background = bg, onBackground = Color(0xFFEDEDF2),
            surface = bg, onSurface = Color(0xFFEDEDF2),
            surfaceVariant = surf, onSurfaceVariant = Color(0xFFB8B8C4),
            surfaceContainer = surf, surfaceContainerHigh = Color(0xFF24242D), surfaceContainerHighest = Color(0xFF2C2C36),
            surfaceContainerLow = surf, outline = Color(0xFF5A5A68),
        )
    } else {
        val surf = Color(0xFFF1F1F6)
        lightColorScheme(
            primary = accent, onPrimary = onAccent, secondary = accent, onSecondary = onAccent,
            primaryContainer = accent.copy(alpha = 0.22f).compositeOver(Color.White), onPrimaryContainer = Color.Black,
            secondaryContainer = accent.copy(alpha = 0.18f).compositeOver(Color.White), onSecondaryContainer = Color.Black,
            background = Color(0xFFFAFAFD), surface = Color(0xFFFAFAFD),
            surfaceVariant = surf, surfaceContainer = surf, surfaceContainerHigh = Color(0xFFE8E8EF), surfaceContainerHighest = Color(0xFFDFDFE8),
            surfaceContainerLow = surf,
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
