package com.example.ui.theme

import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.R

enum class AppThemeOption(
    @StringRes val labelRes: Int,
    val previewBg: Color,
    val previewSurface: Color,
    val previewPrimary: Color,
    val previewAccent: Color
) {
    SYSTEM(
        labelRes = R.string.theme_system,
        previewBg = KyroColors.LightBackground,
        previewSurface = KyroColors.DarkSurface,
        previewPrimary = KyroColors.BrandBlue,
        previewAccent = KyroColors.AccentCyan
    ),
    WHITE_BLUE(
        labelRes = R.string.theme_white_blue,
        previewBg = KyroColors.LightBackground,
        previewSurface = KyroColors.LightSurface,
        previewPrimary = KyroColors.BrandBlue,
        previewAccent = KyroColors.AccentCyan
    ),
    WHITE_DARK_BLUE(
        labelRes = R.string.theme_white_dark_blue,
        previewBg = KyroColors.WhiteIvoryBackground,
        previewSurface = KyroColors.LightSurface,
        previewPrimary = KyroColors.DeepBluePrimary,
        previewAccent = KyroColors.DeepBlueSecondary
    ),
    BLACK_BLUE(
        labelRes = R.string.theme_black_blue,
        previewBg = KyroColors.TrueBlackBackground,
        previewSurface = KyroColors.CarbonSurface,
        previewPrimary = KyroColors.ElectricBlue,
        previewAccent = KyroColors.ElectricCyan
    ),
    BLACK_DARK_BLUE(
        labelRes = R.string.theme_black_dark_blue,
        previewBg = KyroColors.AbyssBackground,
        previewSurface = KyroColors.AbyssSurface,
        previewPrimary = KyroColors.DeepOceanBlue,
        previewAccent = Color(0xFF1D4ED8)
    ),
    MIDNIGHT_EMERALD(
        labelRes = R.string.theme_midnight_emerald,
        previewBg = KyroColors.EmeraldNightBg,
        previewSurface = KyroColors.EmeraldNightSurface,
        previewPrimary = KyroColors.EmeraldBright,
        previewAccent = KyroColors.MintCyan
    ),
    ROYAL_AURORA(
        labelRes = R.string.theme_royal_aurora,
        previewBg = KyroColors.AuroraBg,
        previewSurface = KyroColors.AuroraSurface,
        previewPrimary = KyroColors.AuroraIndigo,
        previewAccent = KyroColors.AuroraSky
    ),
    PEARL_TEAL(
        labelRes = R.string.theme_pearl_teal,
        previewBg = KyroColors.PearlBg,
        previewSurface = KyroColors.PearlSurface,
        previewPrimary = KyroColors.PearlTeal,
        previewAccent = KyroColors.PearlOcean
    );

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        WHITE_BLUE, WHITE_DARK_BLUE, PEARL_TEAL -> false
        BLACK_BLUE, BLACK_DARK_BLUE, MIDNIGHT_EMERALD, ROYAL_AURORA -> true
    }

    companion object {
        fun fromRaw(raw: String?): AppThemeOption =
            entries.firstOrNull { it.name == raw } ?: SYSTEM
    }
}

private val WhiteBlueColorScheme = lightColorScheme(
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

private val WhiteDarkBlueColorScheme = lightColorScheme(
    primary = KyroColors.DeepBluePrimary,
    onPrimary = Color.White,
    primaryContainer = KyroColors.DeepBlueContainer,
    onPrimaryContainer = KyroColors.DeepBluePrimary,
    secondary = KyroColors.DeepBlueSecondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0E7FF),
    onSecondaryContainer = Color(0xFF1E3A8A),
    tertiary = KyroColors.EmeraldSuccess,
    onTertiary = Color.White,
    tertiaryContainer = KyroColors.EmeraldContainer,
    onTertiaryContainer = Color(0xFF065F46),
    background = KyroColors.WhiteIvoryBackground,
    onBackground = KyroColors.LightOnBackground,
    surface = KyroColors.LightSurface,
    onSurface = KyroColors.LightOnBackground,
    surfaceVariant = Color(0xFFE6ECF7),
    onSurfaceVariant = Color(0xFF334155),
    outline = Color(0xFFCBD5E1),
    error = KyroColors.ErrorRed,
    onError = Color.White
)

private val SystemNightColorScheme = darkColorScheme(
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

private val BlackBlueColorScheme = darkColorScheme(
    primary = KyroColors.ElectricBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0E295E),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = KyroColors.ElectricCyan,
    onSecondary = Color(0xFF00232B),
    secondaryContainer = Color(0xFF083344),
    onSecondaryContainer = Color(0xFFCFFAFE),
    tertiary = KyroColors.EmeraldSuccess,
    onTertiary = Color(0xFF00281C),
    tertiaryContainer = Color(0xFF064E3B),
    onTertiaryContainer = Color(0xFFA7F3D0),
    background = KyroColors.TrueBlackBackground,
    onBackground = Color(0xFFF8FAFC),
    surface = KyroColors.CarbonSurface,
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = KyroColors.CarbonSurfaceVariant,
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = KyroColors.CarbonOutline,
    error = KyroColors.ErrorRedDark,
    onError = Color(0xFF2E0505)
)

private val BlackDarkBlueColorScheme = darkColorScheme(
    primary = KyroColors.DeepOceanBlue,
    onPrimary = Color.White,
    primaryContainer = KyroColors.DeepOceanContainer,
    onPrimaryContainer = Color(0xFFBFDBFE),
    secondary = Color(0xFF60A5FA),
    onSecondary = Color(0xFF061B3A),
    secondaryContainer = Color(0xFF102A5C),
    onSecondaryContainer = Color(0xFFDBEAFE),
    tertiary = KyroColors.EmeraldSuccess,
    onTertiary = Color(0xFF00281C),
    tertiaryContainer = Color(0xFF064E3B),
    onTertiaryContainer = Color(0xFFA7F3D0),
    background = KyroColors.AbyssBackground,
    onBackground = Color(0xFFE2E8F0),
    surface = KyroColors.AbyssSurface,
    onSurface = Color(0xFFE2E8F0),
    surfaceVariant = KyroColors.AbyssSurfaceVariant,
    onSurfaceVariant = Color(0xFF93A8C7),
    outline = KyroColors.AbyssOutline,
    error = KyroColors.ErrorRedDark,
    onError = Color(0xFF2E0505)
)

private val MidnightEmeraldColorScheme = darkColorScheme(
    primary = KyroColors.EmeraldBright,
    onPrimary = Color(0xFF022117),
    primaryContainer = Color(0xFF084231),
    onPrimaryContainer = Color(0xFFA7F3D0),
    secondary = KyroColors.MintCyan,
    onSecondary = Color(0xFF022622),
    secondaryContainer = Color(0xFF0B3B35),
    onSecondaryContainer = Color(0xFFCCFBF1),
    tertiary = Color(0xFF38BDF8),
    onTertiary = Color(0xFF042230),
    tertiaryContainer = Color(0xFF0C4A6E),
    onTertiaryContainer = Color(0xFFE0F2FE),
    background = KyroColors.EmeraldNightBg,
    onBackground = Color(0xFFECFDF5),
    surface = KyroColors.EmeraldNightSurface,
    onSurface = Color(0xFFECFDF5),
    surfaceVariant = KyroColors.EmeraldNightVariant,
    onSurfaceVariant = Color(0xFF8FB8AC),
    outline = KyroColors.EmeraldNightOutline,
    error = KyroColors.ErrorRedDark,
    onError = Color(0xFF2E0505)
)

private val RoyalAuroraColorScheme = darkColorScheme(
    primary = KyroColors.AuroraIndigo,
    onPrimary = Color(0xFF130F3A),
    primaryContainer = Color(0xFF2B246B),
    onPrimaryContainer = Color(0xFFE0E7FF),
    secondary = KyroColors.AuroraSky,
    onSecondary = Color(0xFF032336),
    secondaryContainer = Color(0xFF0C3B59),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = KyroColors.EmeraldSuccess,
    onTertiary = Color(0xFF00281C),
    tertiaryContainer = Color(0xFF064E3B),
    onTertiaryContainer = Color(0xFFA7F3D0),
    background = KyroColors.AuroraBg,
    onBackground = Color(0xFFF3F4FF),
    surface = KyroColors.AuroraSurface,
    onSurface = Color(0xFFF3F4FF),
    surfaceVariant = KyroColors.AuroraVariant,
    onSurfaceVariant = Color(0xFFA5A6D6),
    outline = KyroColors.AuroraOutline,
    error = KyroColors.ErrorRedDark,
    onError = Color(0xFF2E0505)
)

private val PearlTealColorScheme = lightColorScheme(
    primary = KyroColors.PearlTeal,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCCFBF1),
    onPrimaryContainer = Color(0xFF115E59),
    secondary = KyroColors.PearlOcean,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF075985),
    tertiary = KyroColors.EmeraldSuccess,
    onTertiary = Color.White,
    tertiaryContainer = KyroColors.EmeraldContainer,
    onTertiaryContainer = Color(0xFF065F46),
    background = KyroColors.PearlBg,
    onBackground = Color(0xFF0F2925),
    surface = KyroColors.PearlSurface,
    onSurface = Color(0xFF0F2925),
    surfaceVariant = KyroColors.PearlVariant,
    onSurfaceVariant = Color(0xFF3E635D),
    outline = KyroColors.PearlOutline,
    error = KyroColors.ErrorRed,
    onError = Color.White
)

fun colorSchemeFor(option: AppThemeOption, systemDark: Boolean): ColorScheme = when (option) {
    AppThemeOption.SYSTEM -> if (systemDark) SystemNightColorScheme else WhiteBlueColorScheme
    AppThemeOption.WHITE_BLUE -> WhiteBlueColorScheme
    AppThemeOption.WHITE_DARK_BLUE -> WhiteDarkBlueColorScheme
    AppThemeOption.BLACK_BLUE -> BlackBlueColorScheme
    AppThemeOption.BLACK_DARK_BLUE -> BlackDarkBlueColorScheme
    AppThemeOption.MIDNIGHT_EMERALD -> MidnightEmeraldColorScheme
    AppThemeOption.ROYAL_AURORA -> RoyalAuroraColorScheme
    AppThemeOption.PEARL_TEAL -> PearlTealColorScheme
}

val KyroShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun KyroStoreTheme(
    themeOption: AppThemeOption = AppThemeOption.SYSTEM,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = colorSchemeFor(themeOption, darkTheme)

    MaterialTheme(
        colorScheme = colorScheme,
        typography = KyroTypography,
        shapes = KyroShapes,
        content = content
    )
}
