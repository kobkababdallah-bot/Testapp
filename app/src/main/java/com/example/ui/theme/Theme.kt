package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val InkFlowDarkScheme = darkColorScheme(
    primary = InkCobalt,
    onPrimary = Color.White,
    primaryContainer = InkCobaltContainer,
    onPrimaryContainer = InkCobaltSoft,
    secondary = InkCobaltBright,
    onSecondary = InkObsidian,
    tertiary = InkMint,
    onTertiary = InkObsidian,
    background = InkObsidian,
    onBackground = InkDarkText,
    surface = InkCharcoal,
    onSurface = InkDarkText,
    surfaceVariant = InkSurfaceElevated,
    onSurfaceVariant = InkMutedText,
    error = InkCoral,
    onError = InkObsidian,
    outline = Color(0x38FFFFFF),
)

private val InkFlowLightScheme = lightColorScheme(
    primary = InkCobalt,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = InkCobaltContainer,
    secondary = Color(0xFF1D4ED8),
    onSecondary = Color.White,
    tertiary = Color(0xFF059669),
    onTertiary = Color.White,
    background = InkPaperWhite,
    onBackground = InkLightText,
    surface = InkLightSurface,
    onSurface = InkLightText,
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF475569),
    error = Color(0xFFDC2626),
    onError = Color.White,
    outline = Color(0xFFE2E8F0),
)

@Composable
fun InkFlowTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> InkFlowDarkScheme
        else -> InkFlowLightScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = InkFlowTypography,
        content = content,
    )
}
