package com.capsopasme.scanner.core.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The green light of a flatbed scanner's lamp. It marks the page wherever the app has found one. */
val ScanLight = Color(0xFF5CF2C8)

private val LightColors = lightColorScheme(
    primary = Color(0xFF0B6B58),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEEE4),
    onPrimaryContainer = Color(0xFF00382D),
    secondary = Color(0xFF4A635B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE7E3),
    onSecondaryContainer = Color(0xFF1B2925),
    background = Color(0xFFF3F6F5),
    onBackground = Color(0xFF131917),
    surface = Color(0xFFF3F6F5),
    onSurface = Color(0xFF131917),
    surfaceVariant = Color(0xFFE2E8E6),
    onSurfaceVariant = Color(0xFF55605C),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFECF0EF),
    surfaceContainer = Color(0xFFE6EBE9),
    surfaceContainerHigh = Color(0xFFFCFDFD),
    surfaceContainerHighest = Color(0xFFDCE2E0),
    outline = Color(0xFF8A9591),
    outlineVariant = Color(0xFFCED6D3),
    inverseSurface = Color(0xFF26302D),
    inverseOnSurface = Color(0xFFEDF2F0),
    inversePrimary = Color(0xFF7BE3C6),
    error = Color(0xFFB3261E),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF63DDBD),
    onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF0C4F42),
    onPrimaryContainer = Color(0xFFBFF5E5),
    secondary = Color(0xFFB2CCC3),
    onSecondary = Color(0xFF1D352E),
    secondaryContainer = Color(0xFF2B3A35),
    onSecondaryContainer = Color(0xFFD5E5DF),
    background = Color(0xFF0D1110),
    onBackground = Color(0xFFE3E9E6),
    surface = Color(0xFF0D1110),
    onSurface = Color(0xFFE3E9E6),
    surfaceVariant = Color(0xFF27302D),
    onSurfaceVariant = Color(0xFF9FABA7),
    surfaceContainerLowest = Color(0xFF080B0A),
    surfaceContainerLow = Color(0xFF151A18),
    surfaceContainer = Color(0xFF1A201E),
    surfaceContainerHigh = Color(0xFF222927),
    surfaceContainerHighest = Color(0xFF2C3431),
    outline = Color(0xFF72807B),
    outlineVariant = Color(0xFF333D39),
    inverseSurface = Color(0xFFE3E9E6),
    inverseOnSurface = Color(0xFF1B2220),
    inversePrimary = Color(0xFF0B6B58),
    error = Color(0xFFF2B8B5),
)

/** Only weights and sizes are set, so the phone's own font is used, whichever that is. */
private val ScannerTypography = Typography().run {
    copy(
        headlineLarge = TextStyle(fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = titleSmall.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
        labelLarge = labelLarge.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    )
}

private val ScannerShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun ScannerTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = ScannerTypography,
        shapes = ScannerShapes,
        content = content,
    )
}
