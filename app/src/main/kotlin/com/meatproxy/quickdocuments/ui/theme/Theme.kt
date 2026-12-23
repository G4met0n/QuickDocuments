package com.meatproxy.quickdocuments.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.meatproxy.quickdocuments.core.model.AppThemeMode
import com.meatproxy.quickdocuments.core.model.ReaderThemeMode

private val WhiteColorScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF1D4ED8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = Color(0xFF0284C7),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0C4A6E),
    tertiary = Color(0xFF0D9488),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF111318),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111318),
    surfaceVariant = Color(0xFFF3F4F6),
    onSurfaceVariant = Color(0xFF4B5563),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = Color(0xFFF1F5F9),
    surfaceContainerHigh = Color(0xFFE2E8F0),
    outline = Color(0xFFD1D5DB),
    outlineVariant = Color(0xFFE5E7EB),
    error = Color(0xFFDC2626)
)

private val BlackColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFF60A5FA),
    onPrimary = Color(0xFF0B1F3A),
    primaryContainer = Color(0xFF1E3A5F),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFF38BDF8),
    onSecondary = Color(0xFF082F49),
    secondaryContainer = Color(0xFF16374A),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = Color(0xFF2DD4BF),
    background = Color(0xFF121216),
    onBackground = Color(0xFFF1F3F5),
    surface = Color(0xFF121216),
    onSurface = Color(0xFFF1F3F5),
    surfaceVariant = Color(0xFF1E1E26),
    onSurfaceVariant = Color(0xFFA1A1AA),
    surfaceContainerLowest = Color(0xFF0D0D11),
    surfaceContainerLow = Color(0xFF18181F),
    surfaceContainer = Color(0xFF1E1E27),
    surfaceContainerHigh = Color(0xFF272733),
    outline = Color(0xFF3F3F4E),
    outlineVariant = Color(0xFF2A2A36),
    error = Color(0xFFF87171)
)

private val AmoledColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFF60A5FA),
    onPrimary = Color(0xFF001428),
    primaryContainer = Color(0xFF0E2440),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFF38BDF8),
    onSecondary = Color(0xFF001E2E),
    secondaryContainer = Color(0xFF0A2433),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = Color(0xFF2DD4BF),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF5F5F7),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFF5F5F7),
    surfaceVariant = Color(0xFF0D0D10),
    onSurfaceVariant = Color(0xFF9CA3AF),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF08080A),
    surfaceContainer = Color(0xFF0E0E12),
    surfaceContainerHigh = Color(0xFF16161C),
    outline = Color(0xFF2D2D36),
    outlineVariant = Color(0xFF1C1C24),
    error = Color(0xFFF87171)
)

data class ReaderPalette(
    val background: Color,
    val surface: Color,
    val text: Color,
    val secondaryText: Color,
    val codeBackground: Color,
    val divider: Color,
    val accent: Color,
    val highlightBackground: Color,
    val highlightText: Color,
    val isDark: Boolean
)

fun resolveReaderPalette(appTheme: AppThemeMode, readerTheme: ReaderThemeMode): ReaderPalette {
    val effective = if (readerTheme == ReaderThemeMode.FOLLOW_APP) {
        when (appTheme) {
            AppThemeMode.WHITE -> ReaderThemeMode.WHITE
            AppThemeMode.BLACK -> ReaderThemeMode.BLACK
            AppThemeMode.AMOLED -> ReaderThemeMode.AMOLED
        }
    } else {
        readerTheme
    }

    return when (effective) {
        ReaderThemeMode.WHITE -> ReaderPalette(
            background = Color(0xFFFFFFFF),
            surface = Color(0xFFF8FAFC),
            text = Color(0xFF111827),
            secondaryText = Color(0xFF4B5563),
            codeBackground = Color(0xFFF1F5F9),
            divider = Color(0xFFE5E7EB),
            accent = Color(0xFF1D4ED8),
            highlightBackground = Color(0xFFFFEB3B),
            highlightText = Color(0xFF111827),
            isDark = false
        )
        ReaderThemeMode.SEPIA -> ReaderPalette(
            background = Color(0xFFF4ECD8),
            surface = Color(0xFFEBE1C8),
            text = Color(0xFF3E3022),
            secondaryText = Color(0xFF6B5742),
            codeBackground = Color(0xFFE5D9BD),
            divider = Color(0xFFD6C7A9),
            accent = Color(0xFF9A5B13),
            highlightBackground = Color(0xFFFFEB3B),
            highlightText = Color(0xFF111827),
            isDark = false
        )
        ReaderThemeMode.AMOLED -> ReaderPalette(
            background = Color(0xFF000000),
            surface = Color(0xFF0A0A0D),
            text = Color(0xFFECEEF2),
            secondaryText = Color(0xFF9CA3AF),
            codeBackground = Color(0xFF111116),
            divider = Color(0xFF1F1F28),
            accent = Color(0xFF60A5FA),
            highlightBackground = Color(0xFFFFEB3B),
            highlightText = Color(0xFF111827),
            isDark = true
        )
        ReaderThemeMode.BLACK, ReaderThemeMode.FOLLOW_APP -> ReaderPalette(
            background = Color(0xFF121216),
            surface = Color(0xFF1A1A22),
            text = Color(0xFFE5E7EB),
            secondaryText = Color(0xFF9CA3AF),
            codeBackground = Color(0xFF1E1E28),
            divider = Color(0xFF2B2B38),
            accent = Color(0xFF60A5FA),
            highlightBackground = Color(0xFFFFEB3B),
            highlightText = Color(0xFF111827),
            isDark = true
        )
    }
}

val LocalAppThemeMode = staticCompositionLocalOf { AppThemeMode.BLACK }

private val QuickDocsTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 32.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 23.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

@Composable
fun QuickDocumentsTheme(
    themeMode: AppThemeMode = AppThemeMode.BLACK,
    content: @Composable () -> Unit
) {
    val colorScheme = when (themeMode) {
        AppThemeMode.WHITE -> WhiteColorScheme
        AppThemeMode.BLACK -> BlackColorScheme
        AppThemeMode.AMOLED -> AmoledColorScheme
    }

    CompositionLocalProvider(LocalAppThemeMode provides themeMode) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = QuickDocsTypography,
            content = content
        )
    }
}
