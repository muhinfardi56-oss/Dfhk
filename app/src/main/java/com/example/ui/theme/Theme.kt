package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val AuraLightColorScheme = lightColorScheme(
    primary = IndigoPrimary,
    onPrimary = Color.White,
    primaryContainer = IndigoContainerLight,
    onPrimaryContainer = OnIndigoContainerLight,
    secondary = TealSecondary,
    onSecondary = Color.White,
    secondaryContainer = TealContainerLight,
    onSecondaryContainer = OnTealContainerLight,
    tertiary = AmberTertiary,
    onTertiary = Color.White,
    tertiaryContainer = AmberContainerLight,
    onTertiaryContainer = OnAmberContainerLight,
    background = WarmPearl,
    onBackground = TextPrimaryLight,
    surface = WarmPearl,
    onSurface = TextPrimaryLight,
    surfaceVariant = StoneSurface,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLowest = SoftIvory,
    surfaceContainerLow = Color(0xFFFDFCFA),
    surfaceContainer = StoneSurface,
    surfaceContainerHigh = StoneSurfaceHigh,
    surfaceContainerHighest = Color(0xFFE0DDD4),
    outline = OutlineSand,
    outlineVariant = OutlineSubtle,
    error = RoseError,
    onError = Color.White,
    errorContainer = RoseContainerLight,
    onErrorContainer = OnRoseContainerLight,
)

private val AuraDarkColorScheme = darkColorScheme(
    primary = IndigoBright,
    onPrimary = Color(0xFF0E0B38),
    primaryContainer = IndigoContainerDark,
    onPrimaryContainer = OnIndigoContainerDark,
    secondary = TealBright,
    onSecondary = Color(0xFF042F2E),
    secondaryContainer = TealContainerDark,
    onSecondaryContainer = OnTealContainerDark,
    tertiary = AmberBright,
    onTertiary = Color(0xFF3E1C00),
    tertiaryContainer = AmberContainerDark,
    onTertiaryContainer = OnAmberContainerDark,
    background = ObsidianBg,
    onBackground = TextPrimaryDark,
    surface = ObsidianBg,
    onSurface = TextPrimaryDark,
    surfaceVariant = ObsidianSurfaceHigh,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = Color(0xFF070C17),
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianSurfaceHigh,
    surfaceContainerHigh = ObsidianSurfaceHighest,
    surfaceContainerHighest = Color(0xFF2B3F63),
    outline = ObsidianOutline,
    outlineVariant = Color(0xFF1D2C47),
    error = RoseErrorDark,
    onError = Color(0xFF4C0519),
    errorContainer = RoseContainerDark,
    onErrorContainer = OnRoseContainerDark,
)

val AuraShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun AuraTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) AuraDarkColorScheme else AuraLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = AuraTypography,
        shapes = AuraShapes,
        content = content,
    )
}
