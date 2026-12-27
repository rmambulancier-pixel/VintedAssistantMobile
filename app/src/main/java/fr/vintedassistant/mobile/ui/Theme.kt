package fr.vintedassistant.mobile.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.domain.SalePlatform

/** Couleurs d'Étal, celles du logo : vert sapin, corail, crème, ambre. */
object EtalColors {
    val Sapin = Color(0xFF145250)
    val SapinDeep = Color(0xFF0E3B3A)
    val Corail = Color(0xFFE76F51)
    val Creme = Color(0xFFFFF4E0)
    val Ambre = Color(0xFFF4A261)

    /** Teinte de chaque plateforme, la même partout (pastilles, cartes, notifications). */
    fun platform(p: SalePlatform): Color = when (p) {
        SalePlatform.VINTED -> Color(0xFF1C8C8C)
        SalePlatform.LEBONCOIN -> Color(0xFFEC5A13)
        SalePlatform.EBAY -> Color(0xFF3665F3)
        SalePlatform.OPLA -> Color(0xFF8E4FD0)
        SalePlatform.DEPOP -> Color(0xFFE5261F)
        SalePlatform.DIRECT -> Color(0xFF6E7F3C)
        SalePlatform.OTHER -> Color(0xFF7A7A7A)
    }
}

private val Light = lightColorScheme(
    primary = EtalColors.Sapin, onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEBE6), onPrimaryContainer = EtalColors.SapinDeep,
    secondary = EtalColors.Corail, onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDBD1), onSecondaryContainer = Color(0xFF3A0B00),
    tertiary = Color(0xFFA35A1F), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDCC2), onTertiaryContainer = Color(0xFF331200),
    background = Color(0xFFFBF8F3), onBackground = Color(0xFF1B1C1A),
    surface = Color(0xFFFBF8F3), onSurface = Color(0xFF1B1C1A),
    surfaceVariant = Color(0xFFE9E3D9), onSurfaceVariant = Color(0xFF4A4740),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF6F1E9),
    surfaceContainer = Color(0xFFF1ECE3), surfaceContainerHigh = Color(0xFFEBE5DC), surfaceContainerHighest = Color(0xFFE5DFD5),
    outline = Color(0xFF7B776E), outlineVariant = Color(0xFFCCC6BB),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8ED3C9), onPrimary = Color(0xFF003733),
    primaryContainer = EtalColors.Sapin, onPrimaryContainer = Color(0xFFCDEBE6),
    secondary = Color(0xFFFFB4A1), onSecondary = Color(0xFF5C1A0A),
    secondaryContainer = Color(0xFF7E2C17), onSecondaryContainer = Color(0xFFFFDBD1),
    tertiary = Color(0xFFFFB77C), onTertiary = Color(0xFF4F2500),
    tertiaryContainer = Color(0xFF703700), onTertiaryContainer = Color(0xFFFFDCC2),
    background = Color(0xFF111614), onBackground = Color(0xFFE1E3DF),
    surface = Color(0xFF111614), onSurface = Color(0xFFE1E3DF),
    surfaceVariant = Color(0xFF3F4945), onSurfaceVariant = Color(0xFFBEC9C4),
    surfaceContainerLowest = Color(0xFF0C110F), surfaceContainerLow = Color(0xFF181E1C),
    surfaceContainer = Color(0xFF1C2220), surfaceContainerHigh = Color(0xFF262D2A), surfaceContainerHighest = Color(0xFF313835),
    outline = Color(0xFF89938F), outlineVariant = Color(0xFF3F4945),
)

/** Arrondis plus doux que ceux de Material par défaut : cartes et boîtes de dialogue plus « objet ». */
private val EtalShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

/**
 * Typographie d'Étal : chiffres à chasse fixe (« tnum ») partout, pour que montants et compteurs s'alignent et ne
 * sautent pas en changeant ; titres plus marqués pour lire un écran en diagonale.
 */
private val EtalType = Typography().run {
    fun TextStyle.tnum(weight: FontWeight? = null) = copy(fontFeatureSettings = "tnum", fontWeight = weight ?: fontWeight)
    Typography(
        displayLarge = displayLarge.tnum(FontWeight.Bold), displayMedium = displayMedium.tnum(FontWeight.Bold),
        displaySmall = displaySmall.tnum(FontWeight.Bold),
        headlineLarge = headlineLarge.tnum(FontWeight.Bold), headlineMedium = headlineMedium.tnum(FontWeight.Bold),
        headlineSmall = headlineSmall.tnum(FontWeight.SemiBold),
        titleLarge = titleLarge.tnum(FontWeight.SemiBold), titleMedium = titleMedium.tnum(FontWeight.SemiBold),
        titleSmall = titleSmall.tnum(FontWeight.SemiBold),
        bodyLarge = bodyLarge.tnum(), bodyMedium = bodyMedium.tnum(), bodySmall = bodySmall.tnum(),
        labelLarge = labelLarge.tnum(), labelMedium = labelMedium.tnum(), labelSmall = labelSmall.tnum(),
    )
}

/**
 * Thème d'Étal : couleurs du logo en clair et en sombre. Réglages, Apparence : suivre le téléphone, forcer clair
 * ou sombre, ou prendre les couleurs du fond d'écran (Android 12 et plus).
 */
@Composable
fun VintedTheme(themeMode: Int = 0, dynamicColor: Boolean = false, content: @Composable () -> Unit) {
    val dark = when (themeMode) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    val context = LocalContext.current
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, shapes = EtalShapes, typography = EtalType, content = content)
}

/** Pastille d'une plateforme (même couleur partout dans l'appli). */
@Composable
fun PlatformBadge(platform: String, modifier: Modifier = Modifier) {
    val p = SalePlatform.of(platform)
    val c = fr.vintedassistant.mobile.ui.screens.platformTint(p)
    Surface(color = c.copy(alpha = 0.14f), contentColor = c, shape = RoundedCornerShape(50), modifier = modifier) {
        Text(p.label, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
    }
}
