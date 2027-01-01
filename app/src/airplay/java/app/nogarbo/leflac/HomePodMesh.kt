package app.nogarbo.leflac

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.nogarbo.leflac.ui.skins.LocalFieldSkin
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun OutputWatermark(modifier: Modifier, local: @Composable () -> Unit) {
    val route by OutputRouter.route.collectAsState()
    when {
        route.speaker == null || route.connecting -> local()
        route.onHomePod -> HomePodMesh(modifier, route.speaker!!.name)
    }
}

@Composable
private fun HomePodMesh(modifier: Modifier, name: String) {
    val skin = LocalFieldSkin.current
    val outline = if (skin.isLcd) skin.dim else skin.accent.copy(alpha = 0.52f)
    val weave = if (skin.isLcd) skin.watermark else skin.accent.copy(alpha = 0.34f)
    Spacer(modifier.semantics { contentDescription = "AirPlay · HomePod · $name" }.drawWithCache {
        // A rounded enclosure viewed from above. Cross two families of
        // helical threads, compressing the diamonds at the silhouette.
        val body = Path().apply {
            moveTo(50f, 7f)
            cubicTo(19f, 7f, 15f, 20f, 15f, 39f)
            lineTo(15f, 66f)
            cubicTo(15f, 85f, 24f, 94f, 50f, 94f)
            cubicTo(76f, 94f, 85f, 85f, 85f, 66f)
            lineTo(85f, 39f)
            cubicTo(85f, 20f, 81f, 7f, 50f, 7f)
            close()
        }
        val threads = Path().apply {
            for (direction in listOf(-1, 1)) {
                for (strand in -20..20) {
                    for (step in 0..40) {
                        val theta = -PI / 2 + step * PI / 40
                        val x = 50f + 35f * sin(theta).toFloat()
                        val y = 47f + strand * 8f + direction * (theta * 30).toFloat() + 9f * cos(theta).toFloat()
                        if (step == 0) moveTo(x, y) else lineTo(x, y)
                    }
                }
            }
        }
        val cap = Path().apply { addOval(Rect(26f, 7f, 74f, 24f)) }
        val unit = size.minDimension / 100f
        onDrawBehind {
            scale(unit, unit, Offset.Zero) {
                clipPath(body) { drawPath(threads, weave, style = Stroke(0.65f)) }
                drawPath(body, outline, style = Stroke(1.2f))
                drawPath(cap, skin.chassis)
                drawPath(cap, outline, style = Stroke(1.3f))
                drawLine(outline, Offset(33f, 15.5f), Offset(40f, 15.5f), 1.45f)
                drawLine(outline, Offset(60f, 15.5f), Offset(67f, 15.5f), 1.45f)
                drawLine(outline, Offset(63.5f, 13f), Offset(63.5f, 18f), 1.45f)
            }
        }
    })
}
