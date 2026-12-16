package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val UnknownDarkColorScheme = darkColorScheme(
    primary = PhosphorAmber,
    onPrimary = VoidBlack,
    secondary = OxidizedTeal,
    onSecondary = VoidBlack,
    tertiary = EmergencyRed,
    onTertiary = ConcreteText,
    background = VoidBlack,
    onBackground = ConcreteText,
    surface = BunkerSurface,
    onSurface = ConcreteText,
    surfaceVariant = BunkerSurfaceElevated,
    onSurfaceVariant = MutedSteel,
    outline = WireBorder,
    error = EmergencyRed
)

@Composable
fun ProjectUnknownTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = UnknownDarkColorScheme,
        typography = Typography,
        content = content
    )
}
