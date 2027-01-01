package app.nogarbo.leflac.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import android.app.Activity
import androidx.compose.ui.platform.LocalView
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable

val DeepVoid = Color(0xFF111111)

// Low-brightness theme: an old GameBoy LCD screen.
val DarkFieldColorScheme = darkColorScheme(
    primary = LcdInk,
    onPrimary = LcdGlass,
    background = LcdGlass,
    onBackground = LcdInk,
    surface = LcdGlass,
    onSurface = LcdInk,
    secondary = LcdGlassDim
)

val FieldColorScheme = lightColorScheme(
    primary = FieldAccent,
    onPrimary = Color.White,
    background = FieldChassis,
    onBackground = InkGrey,
    surface = FieldChassis,
    onSurface = InkGrey,
    secondary = MechGrey
)

// Typography - Placeholder for custom fonts (Segment7/Univers)
// Using Monospace as fallback for now to maintain the "Technical" look
// Text color is left unspecified so it resolves per color scheme
// (InkGrey on beige in light mode, FieldChassis on void in dark mode).
val FieldTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold,
        fontSize = 57.sp,
        lineHeight = 64.sp,
        letterSpacing = (-0.25).sp
    ),
    headlineMedium = TextStyle( // For "STEP 2: OPERATOR" style labels
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        letterSpacing = 2.sp, // Wide tracking
        color = FieldAccent
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp
    )
)

// LCD-mode typography: same metrics, but rendered with the GameBoy pixel font.
val LcdFontFamily = FontFamily(
    androidx.compose.ui.text.font.Font(app.nogarbo.leflac.R.font.lcd_font)
)

val LcdFieldTypography = Typography(
    displayLarge = FieldTypography.displayLarge.copy(fontFamily = LcdFontFamily),
    headlineMedium = FieldTypography.headlineMedium.copy(fontFamily = LcdFontFamily, color = LcdInk),
    bodyLarge = FieldTypography.bodyLarge.copy(fontFamily = LcdFontFamily)
)

@Composable
fun FieldTheme(
    isDark: Boolean = false, // Default to light
    content: @Composable () -> Unit
) {
    val colorScheme = if (isDark) DarkFieldColorScheme else FieldColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            window.statusBarColor = colorScheme.background.toArgb()
            window.navigationBarColor = colorScheme.background.toArgb()
            // Both chassis and glass are light backgrounds: dark icons always.
            androidx.core.view.WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = true
        }
    }

    androidx.compose.runtime.CompositionLocalProvider(
        app.nogarbo.leflac.ui.skins.LocalFieldSkin provides
            if (isDark) app.nogarbo.leflac.ui.skins.LcdFieldSkin
            else app.nogarbo.leflac.ui.skins.LightFieldSkin
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = if (isDark) LcdFieldTypography else FieldTypography,
            content = content
        )
    }
}
