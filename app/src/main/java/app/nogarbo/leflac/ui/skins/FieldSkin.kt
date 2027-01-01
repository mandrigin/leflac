package app.nogarbo.leflac.ui.skins

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import app.nogarbo.leflac.ui.theme.*

/** Each edition has a printed FIELD chassis and a four-shade POCKET LCD. */
@Immutable
data class FieldSkin(
    val isLcd: Boolean,
    val accent: Color,        // hero accent: play button, progress, playing markers
    val rng: Color,           // RNG / telemetry cyan
    val chassis: Color,       // content on accent surfaces
    val buttonBase: Color,    // neutral button face
    val buttonContent: Color, // glyph on neutral buttons
    val dim: Color,           // faint lines / secondary text
    val tile: Color,          // album tile face
    val alert: Color,         // drama / warning
    val flash: Color,         // strobe flash (LCD inverts to bright glass)
    val watermark: Color,     // headphones ghost
    val spectroBass: Color,
    val spectroMid: Color,
    val spectroTreble: Color,
    val cubeFront: Color,     // 3D scrubber thumb
    val cubeTop: Color,
    val cubeSide: Color,
    val display: Color,       // segmented Casio readout
    // 2-bit tone ramp between background and ink. On a DMG there are exactly
    // four shades; these are the two in the middle, always SOLID — anything
    // that used to be "ink at some alpha" snaps to one of them.
    val shadeLight: Color,
    val shadeMid: Color
)

val LightFieldSkin = FieldSkin(
    isLcd = false,
    accent = FieldAccent,
    rng = Telemetry,
    chassis = FieldChassis,
    buttonBase = GridLines,
    buttonContent = FieldChassis,
    dim = FieldDim,
    tile = MechGrey,
    alert = FieldAccent,
    flash = Color.White,
    watermark = Telemetry.copy(alpha = 0.30f),
    spectroBass = FieldAccent,
    spectroMid = Color(0xFF008B8B),
    spectroTreble = Telemetry,
    cubeFront = Color(0xFF008B8B),
    cubeTop = Color(0xFF20B2AA),
    cubeSide = Color(0xFF006060),
    display = Telemetry,
    shadeLight = GridLines,
    shadeMid = MechGrey
)

val LcdFieldSkin = FieldSkin(
    isLcd = true,
    accent = LcdInk,
    rng = LcdInk,
    chassis = LcdGlass,
    buttonBase = LcdGlassDim,
    buttonContent = LcdInk,
    dim = LcdShadeMid,
    tile = LcdGlassDim,
    alert = LcdInk,
    flash = LcdGlass, // a passive LCD "flashes" by clearing to bare glass
    watermark = LcdShadeLight,
    spectroBass = LcdInk,
    spectroMid = LcdShadeMid,
    spectroTreble = LcdShadeLight,
    cubeFront = LcdInk,
    cubeTop = LcdGlassDim,
    cubeSide = LcdShadow,
    display = LcdInk,
    shadeLight = LcdShadeLight,
    shadeMid = LcdShadeMid
)

val LocalFieldSkin = staticCompositionLocalOf { LightFieldSkin }
