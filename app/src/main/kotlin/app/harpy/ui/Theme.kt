package app.harpy.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harpy.R
import app.harpy.data.BookingType

/*
 * A harp in its green-lined case. Deep green leads and gilt is kept for the harp itself. Harpists
 * find their place by coloured strings, every C red and every F blue, so those two colours are used
 * the same way: an octave is seven strings, a week is seven days, and red marks where each begins.
 *
 * Alegreya, a serif with a pen's movement, sets names, headings and large amounts, like a concert
 * programme. Alegreya Sans sets everything that is read quickly or typed.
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
    /** The deep green cover at the top of Home, and anything else that is always dark. */
    val hero: Color,
    val onHero: Color,
    /** Less important text on [hero]. */
    val onHeroQuiet: Color,
    /** The harp's gilding, on [hero] only. */
    val gilt: Color,
    /** The harp's C and F strings, on [hero] only. */
    val cString: Color,
    val fString: Color,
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
    wedding = Color(0xFFB0386A), event = Color(0xFF9C6A12), funeral = Color(0xFF6A5A96),
    lesson = Color(0xFF2A66AE), other = Color(0xFF5F6F68), good = Color(0xFF38701A), warning = Color(0xFF8A5800),
    hero = Color(0xFF123B33), onHero = Color(0xFFF6F1E4), onHeroQuiet = Color(0xFFBFD0C8),
    gilt = Color(0xFFE2B75E), cString = Color(0xFFFF8272), fString = Color(0xFF78B6FF),
)
private val DarkStrings = LightStrings.copy(
    wedding = Color(0xFFF291BB), event = Color(0xFFE3B55F), funeral = Color(0xFFBBA9E6),
    lesson = Color(0xFF8DBDF5), other = Color(0xFFA6B5AE), good = Color(0xFFA3D67C), warning = Color(0xFFF0BE6A),
)

/** Booking colours for the green cover, which is dark in both themes. */
val HeroTypes: StringColors = DarkStrings

private val LightColors = lightColorScheme(
    primary = Color(0xFF17493F), onPrimary = Color.White,
    primaryContainer = Color(0xFF17493F), onPrimaryContainer = Color(0xFFF6F1E4),
    inversePrimary = Color(0xFF92D3BF),
    secondary = Color(0xFF45594F), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD9E6DF), onSecondaryContainer = Color(0xFF12332B),
    tertiary = Color(0xFF85600F), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF3E3BC), onTertiaryContainer = Color(0xFF3A2800),
    error = Color(0xFFB3271E), onError = Color.White,
    errorContainer = Color(0xFFFADCD8), onErrorContainer = Color(0xFF5C110B),
    background = Color(0xFFF1F4F1), onBackground = Color(0xFF14211C),
    surface = Color(0xFFF1F4F1), onSurface = Color(0xFF14211C),
    surfaceVariant = Color(0xFFDFE6E1), onSurfaceVariant = Color(0xFF4B5A53),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFE6ECE8), surfaceContainerHigh = Color(0xFFF7F9F7), surfaceContainerHighest = Color(0xFFD7DFDA),
    surfaceTint = Color(0xFF17493F), inverseSurface = Color(0xFF25332D), inverseOnSurface = Color(0xFFEDF2EE),
    outline = Color(0xFF6F7F77), outlineVariant = Color(0xFFC6D1CB),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF92D3BF), onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF2A6455), onPrimaryContainer = Color(0xFFE6F4ED),
    inversePrimary = Color(0xFF17493F),
    secondary = Color(0xFFB4C8BE), onSecondary = Color(0xFF20342B),
    secondaryContainer = Color(0xFF2B3D36), onSecondaryContainer = Color(0xFFDCE9E2),
    tertiary = Color(0xFFE2B75E), onTertiary = Color(0xFF3A2800),
    tertiaryContainer = Color(0xFF573E08), onTertiaryContainer = Color(0xFFF3E3BC),
    error = Color(0xFFFFB4A9), onError = Color(0xFF5C110B),
    errorContainer = Color(0xFF7D241C), onErrorContainer = Color(0xFFFADCD8),
    background = Color(0xFF0D1412), onBackground = Color(0xFFE2EAE5),
    surface = Color(0xFF0D1412), onSurface = Color(0xFFE2EAE5),
    surfaceVariant = Color(0xFF3A4943), onSurfaceVariant = Color(0xFFB1BFB8),
    surfaceContainerLowest = Color(0xFF090E0C), surfaceContainerLow = Color(0xFF17211D),
    surfaceContainer = Color(0xFF1B2622), surfaceContainerHigh = Color(0xFF24312C), surfaceContainerHighest = Color(0xFF2E3C36),
    surfaceTint = Color(0xFF92D3BF), inverseSurface = Color(0xFFE2EAE5), inverseOnSurface = Color(0xFF25332D),
    outline = Color(0xFF82938B), outlineVariant = Color(0xFF3A4943),
)

private val Sans = FontFamily(
    Font(R.font.alegreya_sans_regular, FontWeight.Normal),
    Font(R.font.alegreya_sans_medium, FontWeight.Medium),
    Font(R.font.alegreya_sans_bold, FontWeight.Bold),
)
private val Serif = FontFamily(
    Font(R.font.alegreya_medium, FontWeight.Medium),
    Font(R.font.alegreya_bold, FontWeight.Bold),
    Font(R.font.alegreya_medium_italic, FontWeight.Medium, FontStyle.Italic),
)

// The fonts' digits are lining and of equal width (scripts/bake-figures.py), so amounts line up in lists.
private fun type(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, family: FontFamily = Sans) =
    TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, lineHeightStyle = WHOLE_LINES)

/** Keeps the space above the first line and under the last. Without it a title and the line under it nearly touch. */
private val WHOLE_LINES = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

/** Names and headings that need two lines share the words out evenly. */
private fun serif(size: Int, line: Int, weight: FontWeight = FontWeight.Medium) = type(size, line, weight, Serif).copy(lineBreak = LineBreak.Heading)

private val HarpyType = Typography(
    displayLarge = serif(54, 58), displayMedium = serif(46, 50), displaySmall = serif(38, 42),
    headlineLarge = serif(34, 38), headlineMedium = serif(30, 34), headlineSmall = serif(27, 31),
    titleLarge = serif(25, 30, FontWeight.Bold), titleMedium = serif(21, 26, FontWeight.Bold), titleSmall = type(18, 23, FontWeight.Medium),
    bodyLarge = type(18, 25), bodyMedium = type(16, 22), bodySmall = type(15, 20),
    labelLarge = type(17, 21, FontWeight.Medium), labelMedium = type(15, 19, FontWeight.Medium), labelSmall = type(13, 16, FontWeight.Medium),
)

/**
 * When something happens, in the slanted hand a score uses for "a tempo" or "rit.": "Tomorrow, Friday
 * 25 December". Use it for that and nothing else, so the slant keeps its meaning.
 */
val Typography.tempo: TextStyle
    get() = titleMedium.copy(fontWeight = FontWeight.Medium, fontStyle = FontStyle.Italic)

private val LocalStringColors = staticCompositionLocalOf { LightStrings }

val MaterialTheme.strings: StringColors @Composable get() = LocalStringColors.current

@Composable
fun HarpyTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalStringColors provides if (dark) DarkStrings else LightStrings) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            typography = HarpyType,
            shapes = Shapes(
                extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp),
                large = RoundedCornerShape(18.dp), extraLarge = RoundedCornerShape(24.dp),
            ),
            content = content,
        )
    }
}
