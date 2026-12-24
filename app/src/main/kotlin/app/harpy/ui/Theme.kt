package app.harpy.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harpy.R
import app.harpy.data.BookingType

/*
 * The look comes from the harp itself. Harpists find their place by coloured strings: every C is
 * red and every F is blue. Blue leads, red is for what needs attention, and each kind of booking
 * has its own string colour.
 */

@Immutable
data class StringColors(
    val wedding: Color,
    val event: Color,
    val funeral: Color,
    val lesson: Color,
    val other: Color,
    /** Money received, things done. */
    val good: Color,
    /** Needs a look soon. */
    val warning: Color,
    /** The next-booking card on Home. */
    val hero: Color,
    val onHero: Color,
) {
    fun of(type: BookingType): Color = when (type) {
        BookingType.WEDDING -> wedding
        BookingType.EVENT -> event
        BookingType.FUNERAL -> funeral
        BookingType.LESSON -> lesson
        BookingType.OTHER -> other
    }
}

private val LightStrings = StringColors(
    wedding = Color(0xFFC23B32), event = Color(0xFFA9711A), funeral = Color(0xFF6B5B95),
    lesson = Color(0xFF2C69B0), other = Color(0xFF6A7683), good = Color(0xFF25704A), warning = Color(0xFF8F5B00),
    hero = Color(0xFF1E4E86), onHero = Color.White,
)
private val DarkStrings = StringColors(
    wedding = Color(0xFFF2867C), event = Color(0xFFE3B261), funeral = Color(0xFFB9A8E0),
    lesson = Color(0xFF8CBBF2), other = Color(0xFFA9B4C0), good = Color(0xFF84D3A6), warning = Color(0xFFF0BE6A),
    hero = Color(0xFF214A78), onHero = Color(0xFFE8F0FA),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1E4E86), onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E5F7), onPrimaryContainer = Color(0xFF0E2A4A),
    secondary = Color(0xFF4A5D73), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDDE6F0), onSecondaryContainer = Color(0xFF1B2B3C),
    tertiary = Color(0xFFA9711A), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF6E6C8), onTertiaryContainer = Color(0xFF3D2700),
    error = Color(0xFFB3261E), onError = Color.White,
    errorContainer = Color(0xFFFADCD8), onErrorContainer = Color(0xFF5C110B),
    background = Color(0xFFF4F6F8), onBackground = Color(0xFF17212B),
    surface = Color(0xFFF4F6F8), onSurface = Color(0xFF17212B),
    surfaceVariant = Color(0xFFE1E7ED), onSurfaceVariant = Color(0xFF4B5865),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFEAEEF2), surfaceContainerHigh = Color(0xFFE4E9EE), surfaceContainerHighest = Color(0xFFDDE3E9),
    outline = Color(0xFF75828F), outlineVariant = Color(0xFFCBD3DB),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF9CC4F2), onPrimary = Color(0xFF0B2A4B),
    primaryContainer = Color(0xFF214A78), onPrimaryContainer = Color(0xFFD6E5F7),
    secondary = Color(0xFFB5C4D4), onSecondary = Color(0xFF203040),
    secondaryContainer = Color(0xFF33445A), onSecondaryContainer = Color(0xFFDDE6F0),
    tertiary = Color(0xFFE3B261), onTertiary = Color(0xFF3D2700),
    tertiaryContainer = Color(0xFF5A3E0A), onTertiaryContainer = Color(0xFFF6E6C8),
    error = Color(0xFFF2B8B2), onError = Color(0xFF5C110B),
    errorContainer = Color(0xFF7D241C), onErrorContainer = Color(0xFFFADCD8),
    background = Color(0xFF10161D), onBackground = Color(0xFFE1E7ED),
    surface = Color(0xFF10161D), onSurface = Color(0xFFE1E7ED),
    surfaceVariant = Color(0xFF3A4652), onSurfaceVariant = Color(0xFFB6C1CC),
    surfaceContainerLowest = Color(0xFF0B1016), surfaceContainerLow = Color(0xFF19212A),
    surfaceContainer = Color(0xFF1D2630), surfaceContainerHigh = Color(0xFF26313C), surfaceContainerHighest = Color(0xFF303C48),
    outline = Color(0xFF8593A0), outlineVariant = Color(0xFF3A4652),
)

private val Alegreya = FontFamily(
    Font(R.font.alegreya_sans_regular, FontWeight.Normal),
    Font(R.font.alegreya_sans_medium, FontWeight.Medium),
    Font(R.font.alegreya_sans_bold, FontWeight.Bold),
)

// Lining, equal-width figures, so amounts and times line up in lists.
private fun type(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Alegreya, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, fontFeatureSettings = "lnum, tnum")

private val HarpyType = Typography(
    displayLarge = type(52, 58, FontWeight.Bold), displayMedium = type(44, 50, FontWeight.Bold), displaySmall = type(36, 42, FontWeight.Bold),
    headlineLarge = type(32, 38, FontWeight.Bold), headlineMedium = type(28, 34, FontWeight.Bold), headlineSmall = type(25, 30, FontWeight.Bold),
    titleLarge = type(23, 28, FontWeight.Bold), titleMedium = type(19, 24, FontWeight.Bold), titleSmall = type(17, 22, FontWeight.Medium),
    bodyLarge = type(18, 25), bodyMedium = type(16, 22), bodySmall = type(14, 19),
    labelLarge = type(16, 20, FontWeight.Medium), labelMedium = type(14, 18, FontWeight.Medium), labelSmall = type(13, 16, FontWeight.Medium),
)

private val LocalStringColors = staticCompositionLocalOf { LightStrings }

val MaterialTheme.strings: StringColors @Composable get() = LocalStringColors.current

@Composable
fun HarpyTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalStringColors provides if (dark) DarkStrings else LightStrings) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            typography = HarpyType,
            shapes = Shapes(small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(16.dp)),
            content = content,
        )
    }
}
