package io.github.legogit007.tvrouter.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

/**
 * TV Router's own dark scheme.
 *
 * Generated, not hand-picked: Material's colour algorithm (material-color-utilities,
 * Python port materialyoucolor 3.0.4, the same code Material Theme Builder uses;
 * Color system guide: "use the Material Theme Builder"), variant Tonal Spot, dark,
 * standard contrast, seeded from the launcher icon's blue #A8C7FA so the app and
 * its icon match. Tertiary is overridden with a green palette (HCT hue 150,
 * chroma 24, Tonal Spot's own tertiary chroma) and used only for "connected /
 * all clear" states; error stays Material's red for problems. Blue reads as
 * calm and trustworthy, green as "on / safe", red as "needs you" — always
 * paired with words or an icon (Color on TV: "avoid relying solely on color").
 *
 * WCAG contrast measured on these values: onBackground 14.4:1, onSurfaceVariant
 * 10.9:1, primary / tertiary / error text on background 10.9:1, focused list
 * items (inverseOnSurface on inverseSurface) 10.2:1, every on*Container pair
 * ≥ 7.2:1. Solid sRGB colours, dark background (Color on TV).
 * Roboto and the TV type scale stay the library defaults (Typography guide).
 */
private val TvRouterDark = darkColorScheme(
    primary = Color(0xFFB2C8ED),
    onPrimary = Color(0xFF1B314F),
    primaryContainer = Color(0xFF334766),
    onPrimaryContainer = Color(0xFFD5E3FF),
    inversePrimary = Color(0xFF4B5F7F),
    secondary = Color(0xFFBDC7DC),
    onSecondary = Color(0xFF273141),
    secondaryContainer = Color(0xFF3D4758),
    onSecondaryContainer = Color(0xFFD9E3F8),
    tertiary = Color(0xFFAECFAD),
    onTertiary = Color(0xFF1A361E),
    tertiaryContainer = Color(0xFF304D33),
    onTertiaryContainer = Color(0xFFC9EBC7),
    background = Color(0xFF121317),
    onBackground = Color(0xFFE2E2E7),
    surface = Color(0xFF121317),
    onSurface = Color(0xFFE2E2E7),
    surfaceVariant = Color(0xFF43474F),
    onSurfaceVariant = Color(0xFFC3C6D0),
    surfaceTint = Color(0xFFB2C8ED),
    inverseSurface = Color(0xFFE2E2E7),
    inverseOnSurface = Color(0xFF2F3034),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    // tv-material's names for Material's outline / outlineVariant.
    border = Color(0xFF8D919A),
    borderVariant = Color(0xFF43474F),
    scrim = Color(0xFF000000)
)

@Composable
fun TvRouterTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = TvRouterDark, content = content)
}
