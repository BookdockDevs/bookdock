package app.bookdock.android.ui.theme

import android.app.Activity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import app.bookdock.android.model.ThemeMode
import kotlinx.coroutines.launch

@Immutable
data class BookdockColors(
    val isDark: Boolean,
    val canvas: Color,
    val groupedCanvas: Color,
    val surface: Color,
    val surfaceMuted: Color,
    val glassSurface: Color,
    val ink: Color,
    val inkSecondary: Color,
    val inkTertiary: Color,
    val hairline: Color,
    val cardBorder: Color,
    val destructive: Color,
)

private val LightBookdockColors = BookdockColors(
    isDark = false,
    canvas = Color(0xFFFBFBFB),
    groupedCanvas = Color(0xFFF2F2F5),
    surface = Color(0xFFFFFFFF),
    surfaceMuted = Color(0xFFECECEF),
    glassSurface = Color(0xFFFFFFFF),
    ink = Color(0xFF1C1C1E),
    inkSecondary = Color(0xFF6E6E73),
    inkTertiary = Color(0xFF9A9AA0),
    hairline = Color(0x1E000000),
    cardBorder = Color(0x12000000),
    destructive = Color(0xFFD93830),
)

private val DarkBookdockColors = BookdockColors(
    isDark = true,
    canvas = Color(0xFF121214),
    groupedCanvas = Color(0xFF101012),
    surface = Color(0xFF1C1C1F),
    surfaceMuted = Color(0xFF2A2A2E),
    glassSurface = Color(0xFF222226),
    ink = Color(0xFFF2F2F5),
    inkSecondary = Color(0xFF98989F),
    inkTertiary = Color(0xFF68686F),
    hairline = Color(0x1FFFFFFF),
    cardBorder = Color(0x1AFFFFFF),
    destructive = Color(0xFFFF5A52),
)

val LocalBookdockColors = staticCompositionLocalOf { LightBookdockColors }

object BookdockTheme {
    val colors: BookdockColors
        @Composable
        get() = LocalBookdockColors.current
}

private val BookdockLightColorScheme = lightColorScheme(
    primary = Color(0xFF1C1C1E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE5E5EA),
    onPrimaryContainer = Color(0xFF1C1C1E),
    inversePrimary = Color(0xFFE5E5EA),
    secondary = Color(0xFF6E6E73),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFECECEF),
    onSecondaryContainer = Color(0xFF1C1C1E),
    tertiary = Color(0xFF565656),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFECECEF),
    onTertiaryContainer = Color(0xFF1C1C1E),
    background = Color(0xFFFBFBFB),
    onBackground = Color(0xFF1C1C1E),
    surface = Color(0xFFFBFBFB),
    onSurface = Color(0xFF1C1C1E),
    surfaceVariant = Color(0xFFECECEF),
    onSurfaceVariant = Color(0xFF6E6E73),
    surfaceTint = Color.Transparent,
    inverseSurface = Color(0xFF2C2C2E),
    inverseOnSurface = Color(0xFFF5F5F7),
    outline = Color(0xFF8E8E93),
    outlineVariant = Color(0xFFDCDCE0),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE5E5EA),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F7F9),
    surfaceContainer = Color(0xFFF2F2F5),
    surfaceContainerHigh = Color(0xFFECECEF),
    surfaceContainerHighest = Color(0xFFE5E5EA),
    error = Color(0xFFD93830),
    onError = Color(0xFFFFFFFF),
)

private val BookdockDarkColorScheme = darkColorScheme(
    primary = Color(0xFFF2F2F5),
    onPrimary = Color(0xFF121214),
    primaryContainer = Color(0xFF2C2C30),
    onPrimaryContainer = Color(0xFFF2F2F5),
    inversePrimary = Color(0xFF1C1C1E),
    secondary = Color(0xFF98989F),
    onSecondary = Color(0xFF121214),
    secondaryContainer = Color(0xFF2A2A2E),
    onSecondaryContainer = Color(0xFFF2F2F5),
    tertiary = Color(0xFF98989F),
    onTertiary = Color(0xFF121214),
    tertiaryContainer = Color(0xFF2A2A2E),
    onTertiaryContainer = Color(0xFFF2F2F5),
    background = Color(0xFF121214),
    onBackground = Color(0xFFF2F2F5),
    surface = Color(0xFF121214),
    onSurface = Color(0xFFF2F2F5),
    surfaceVariant = Color(0xFF2A2A2E),
    onSurfaceVariant = Color(0xFF98989F),
    surfaceTint = Color.Transparent,
    inverseSurface = Color(0xFFE5E5EA),
    inverseOnSurface = Color(0xFF1C1C1E),
    outline = Color(0xFF68686F),
    outlineVariant = Color(0xFF333338),
    surfaceBright = Color(0xFF1C1C1F),
    surfaceDim = Color(0xFF101012),
    surfaceContainerLowest = Color(0xFF0C0C0E),
    surfaceContainerLow = Color(0xFF161619),
    surfaceContainer = Color(0xFF1C1C1F),
    surfaceContainerHigh = Color(0xFF242428),
    surfaceContainerHighest = Color(0xFF2C2C31),
    error = Color(0xFFFF5A52),
    onError = Color(0xFF1C1C1E),
)

private val BookdockShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(9.dp),
    medium = RoundedCornerShape(11.dp),
    large = RoundedCornerShape(15.dp),
    extraLarge = RoundedCornerShape(20.dp),
)

/**
 * Restrained SwiftUI-style press highlight replacing Material's expanding ink ripple:
 * subtle transient overlay on press with quick fade-out on release.
 */
private data class BookdockPressIndication(private val isDark: Boolean) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        BookdockPressIndicationNode(interactionSource, isDark)
}

private class BookdockPressIndicationNode(
    private val interactionSource: InteractionSource,
    private val isDark: Boolean,
) : Modifier.Node(), DrawModifierNode {
    private val alpha = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        launch { alpha.animateTo(1f, tween(durationMillis = 60)) }
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        launch { alpha.animateTo(0f, tween(durationMillis = 150)) }
                    }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val a = alpha.value
        if (a > 0f) {
            val baseColor = if (isDark) Color.White else Color.Black
            val maxAlpha = if (isDark) 0.08f else 0.055f
            drawRect(color = baseColor.copy(alpha = maxAlpha * a))
        }
    }
}

// Override Material 3's default bodyLarge (24.sp lineHeight, +0.5.sp letterSpacing)
// so compact SwiftUI-calibrated text renders with natural font metrics and tracking.
private fun compactStyle(size: Float, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontSize = size.sp,
    fontWeight = weight,
    lineHeight = TextUnit.Unspecified,
    letterSpacing = 0.sp,
)

private val BookdockTypography = Typography(
    displayLarge = compactStyle(34f, FontWeight.Bold),
    displayMedium = compactStyle(28f, FontWeight.Bold),
    displaySmall = compactStyle(24f, FontWeight.Bold),
    headlineLarge = compactStyle(26f, FontWeight.Bold),
    headlineMedium = compactStyle(22f, FontWeight.Bold),
    headlineSmall = compactStyle(20f, FontWeight.SemiBold),
    titleLarge = compactStyle(20f, FontWeight.SemiBold),
    titleMedium = compactStyle(17f, FontWeight.SemiBold),
    titleSmall = compactStyle(15f, FontWeight.Medium),
    bodyLarge = compactStyle(15f),
    bodyMedium = compactStyle(14f),
    bodySmall = compactStyle(12f),
    labelLarge = compactStyle(15f, FontWeight.Medium),
    labelMedium = compactStyle(13f, FontWeight.Medium),
    labelSmall = compactStyle(11f, FontWeight.Medium),
)

@Composable
fun BookdockTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val dark = themeMode.isDarkTheme()
    val colors = if (dark) DarkBookdockColors else LightBookdockColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }

    CompositionLocalProvider(LocalBookdockColors provides colors) {
        MaterialTheme(
            colorScheme = if (dark) BookdockDarkColorScheme else BookdockLightColorScheme,
            shapes = BookdockShapes,
            typography = BookdockTypography,
        ) {
            // Override MaterialTheme's default ripple AFTER MaterialTheme installs it.
            CompositionLocalProvider(
                LocalIndication provides BookdockPressIndication(isDark = dark),
                content = content,
            )
        }
    }
}

@Composable
internal fun ThemeMode.isDarkTheme(): Boolean = when (this) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}
