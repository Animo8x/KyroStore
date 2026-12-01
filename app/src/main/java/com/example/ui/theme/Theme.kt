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

private val LightColorScheme = lightColorScheme(
    primary = KyroColors.BrandBlue,
    onPrimary = Color.White,
    primaryContainer = KyroColors.BrandBlueContainer,
    onPrimaryContainer = KyroColors.BrandBlue,
    secondary = KyroColors.AccentCyan,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F7FA),
    onSecondaryContainer = Color(0xFF005B73),
    tertiary = KyroColors.EmeraldSuccess,
    onTertiary = Color.White,
    tertiaryContainer = KyroColors.EmeraldContainer,
    onTertiaryContainer = Color(0xFF065F46),
    background = KyroColors.LightBackground,
    onBackground = KyroColors.LightOnBackground,
    surface = KyroColors.LightSurface,
    onSurface = KyroColors.LightOnBackground,
    surfaceVariant = KyroColors.LightSurfaceVariant,
    onSurfaceVariant = KyroColors.LightOnSurfaceVariant,
    outline = KyroColors.LightOutline,
    error = KyroColors.ErrorRed,
    onError = Color.White
)

private val DarkColorScheme = darkColorScheme(
    primary = KyroColors.BrandBlueDark,
    onPrimary = Color(0xFF061433),
    primaryContainer = KyroColors.BrandBlueContainerDark,
    onPrimaryContainer = Color(0xFFD6E4FF),
    secondary = KyroColors.AccentCyanDark,
    onSecondary = Color(0xFF002633),
    secondaryContainer = Color(0xFF003B4D),
    onSecondaryContainer = Color(0xFFB8F2FF),
    tertiary = KyroColors.EmeraldSuccess,
    onTertiary = Color(0xFF00281C),
    tertiaryContainer = Color(0xFF064E3B),
    onTertiaryContainer = Color(0xFFA7F3D0),
    background = KyroColors.DarkBackground,
    onBackground = KyroColors.DarkOnBackground,
    surface = KyroColors.DarkSurface,
    onSurface = KyroColors.DarkOnBackground,
    surfaceVariant = KyroColors.DarkSurfaceVariant,
    onSurfaceVariant = KyroColors.DarkOnSurfaceVariant,
    outline = KyroColors.DarkOutline,
    error = KyroColors.ErrorRedDark,
    onError = Color(0xFF2E0505)
)

val KyroShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun KyroStoreTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = KyroTypography,
        shapes = KyroShapes,
        content = content
    )
}
