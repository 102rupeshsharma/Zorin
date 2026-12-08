package com.ps2gamepad.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ps2gamepad.R

/**
 * 3.14.0 design: one friendly font (Nunito, bundled, SIL Open Font License: assets/licenses/nunito_OFL.txt),
 * a few text sizes that stay readable (nothing below [TextSize.Small]) and plain colours.
 */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun nunito(weight: Int) = Font(
    R.font.nunito, FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

/** Nunito in the weights the app uses (one variable font file). */
val Nunito = FontFamily(nunito(400), nunito(500), nunito(600), nunito(700), nunito(800), nunito(900))

/** The only text sizes the app uses. Help text is [Body] or [Small]; nothing is smaller than [Small]. */
object TextSize {
    val Hero = 28.sp     // the big status on the start screen
    val Title = 24.sp    // screen titles
    val Heading = 19.sp  // section titles
    val Body = 17.sp     // normal text and buttons
    val Small = 15.sp    // hints under a setting
}

/** Colours, chosen for contrast on the dark background (secondary text is light grey, not dim). */
object Brand {
    val Blue = Color(0xFF4C6FFF)
    val Purple = Color(0xFF8E5CFF)
    val Green = Color(0xFF22C55E)
    val GreenDark = Color(0xFF16A34A)
    val Amber = Color(0xFFF59E0B)
    val Card = Color(0xFF1A1F2E)
    val CardHigh = Color(0xFF242A3B)
    val Line = Color(0xFF323A52)
    val Text = Color(0xFFF3F4F8)
    val TextSoft = Color(0xFFC3C8D6)
    val Link = Color(0xFFA9B8FF)
    val main = Brush.horizontalGradient(listOf(Blue, Purple))
    val go = Brush.horizontalGradient(listOf(Green, GreenDark))
}

private val AppTypography = Typography().let { t ->
    fun TextStyle.n() = copy(fontFamily = Nunito)
    Typography(
        displayLarge = t.displayLarge.n(), displayMedium = t.displayMedium.n(), displaySmall = t.displaySmall.n(),
        headlineLarge = t.headlineLarge.n(), headlineMedium = t.headlineMedium.n(), headlineSmall = t.headlineSmall.n(),
        titleLarge = t.titleLarge.n(), titleMedium = t.titleMedium.n(), titleSmall = t.titleSmall.n(),
        bodyLarge = t.bodyLarge.n().copy(fontSize = TextSize.Body), bodyMedium = t.bodyMedium.n(), bodySmall = t.bodySmall.n(),
        labelLarge = t.labelLarge.n().copy(fontSize = TextSize.Body, fontWeight = FontWeight.Bold),
        labelMedium = t.labelMedium.n(), labelSmall = t.labelSmall.n(),
    )
}

/** The app's theme: dark, Nunito everywhere (Text without its own font picks it up from here). */
@Composable
fun ZorinTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Brand.Blue, onPrimary = Color.White, background = Palette.Background, surface = Palette.Surface,
            onSurface = Brand.Text, onBackground = Brand.Text,
        ),
        typography = AppTypography,
        content = content,
    )
}
