package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val RoomlyDarkColorScheme = darkColorScheme(
    primary = SignalEmerald,
    onPrimary = SignalEmeraldDark,
    primaryContainer = SignalEmeraldContainer,
    onPrimaryContainer = SignalEmeraldSoft,
    secondary = TacticalSage,
    onSecondary = Obsidian,
    secondaryContainer = TacticalSageContainer,
    onSecondaryContainer = TextPrimary,
    tertiary = TransmitAmber,
    onTertiary = Obsidian,
    tertiaryContainer = TransmitAmberContainer,
    onTertiaryContainer = TransmitAmberSoft,
    error = AlertCrimson,
    onError = TextPrimary,
    errorContainer = AlertCrimsonContainer,
    onErrorContainer = TextPrimary,
    background = Obsidian,
    onBackground = TextPrimary,
    surface = CharcoalBase,
    onSurface = TextPrimary,
    surfaceVariant = CharcoalRaised,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = Obsidian,
    surfaceContainerLow = CharcoalBase,
    surfaceContainer = CharcoalRaised,
    surfaceContainerHigh = CharcoalHigh,
    surfaceContainerHighest = CharcoalHighest,
    outline = TacticalOutline,
    outlineVariant = TacticalOutlineSubtle
)

val RoomlyShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun RoomlyTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = RoomlyDarkColorScheme,
        typography = RoomlyTypography,
        shapes = RoomlyShapes,
        content = content
    )
}
