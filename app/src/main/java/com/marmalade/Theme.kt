package com.marmalade

import android.content.Context
import android.graphics.Typeface
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import java.io.File

val SLOTS = listOf("sans", "serif", "mono")
val SLOT_NAMES = listOf("Sans", "Serif", "Mono")

fun fontFile(context: Context, slot: String) = File(context.filesDir, "fonts/$slot.ttf")

// Order: font picked in Settings, then font from GitHub, then system font
fun loadFonts(context: Context): List<FontFamily> {
    val fallback = listOf(FontFamily.SansSerif, FontFamily.Serif, FontFamily.Monospace)
    return SLOTS.mapIndexed { i, slot ->
        val custom = fontFile(context, slot)
        runCatching {
            if (custom.exists()) FontFamily(Typeface.createFromFile(custom))
            else FontFamily(Typeface.createFromAsset(context.assets, "fonts/$slot.ttf"))
        }.getOrDefault(fallback[i])
    }
}

@Composable
fun MarmaladeTheme(fonts: List<FontFamily>, content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) darkColorScheme(
        primary = Color(0xFFFF8A3D), onPrimary = Color(0xFF1F1A17),
        primaryContainer = Color(0xFF3D2616), onPrimaryContainer = Color(0xFFF7EEE8),
        background = Color(0xFF17120F), surface = Color(0xFF17120F),
        surfaceVariant = Color(0xFF231C17), onSurface = Color(0xFFF7EEE8)
    ) else lightColorScheme(
        primary = Color(0xFFC2500A), onPrimary = Color.White,
        primaryContainer = Color(0xFFF26B1D), onPrimaryContainer = Color(0xFF1F1A17),
        background = Color(0xFFFFFBF7), surface = Color(0xFFFFFBF7),
        surfaceVariant = Color(0xFFFFE8D6), onSurface = Color(0xFF1F1A17)
    )
    val base = Typography()
    val type = Typography(
        headlineSmall = base.headlineSmall.copy(fontFamily = fonts[1]),
        titleLarge = base.titleLarge.copy(fontFamily = fonts[1]),
        titleMedium = base.titleMedium.copy(fontFamily = fonts[1]),
        bodyLarge = base.bodyLarge.copy(fontFamily = fonts[0]),
        bodyMedium = base.bodyMedium.copy(fontFamily = fonts[0]),
        labelLarge = base.labelLarge.copy(fontFamily = fonts[0]),
        labelSmall = base.labelSmall.copy(fontFamily = fonts[2])
    )
    MaterialTheme(colorScheme = colors, typography = type, content = content)
}
