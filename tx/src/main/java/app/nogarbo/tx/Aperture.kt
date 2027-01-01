package app.nogarbo.tx

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color as InkColor
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.withRotation
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.nogarbo.leflac.Speaker
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.*

@Composable
internal fun Aperture(
    status: Status, inputs: List<Input>, rooms: List<Speaker>, levels: Levels, settings: NightSettings,
    height: Dp, message: String
) {
    val clock = remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val start = remember { clock.longValue }
    val live = status.stage == Stage.LIVE
    val motion = settings.motion && ValueAnimator.areAnimatorsEnabled() && (inputs.isNotEmpty() || rooms.isNotEmpty())
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, motion, live) {
        if (live || motion) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                clock.longValue = SystemClock.elapsedRealtime()
                delay(if (motion) 50 else 1000)
            }
        }
    }
    val dial = remember { Planetarium() }
    val shape = RoundedCornerShape(32.dp, 32.dp, 27.dp, 13.dp)
    val route = inputs.joinToString { it.label } + " to " + rooms.joinToString { it.name }
    Box(Modifier.fillMaxWidth().height(height).clip(shape).background(InkColor(0xff061110))
        .border(3.dp, InkColor(0xff0a0c0c), shape).padding(4.dp)) {
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Signal map · $route" }) {
            val now = clock.longValue
            val t = if (motion) (now - start) / 1000.0 else 0.0
            drawContext.canvas.nativeCanvas.withScale(size.width / 358, size.height / 247, 0f, 0f) {
                dial.draw(this, status, inputs, rooms, levels, now, t, settings.rockets)
            }
        }
        if (message.isNotBlank()) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(InkColor(0xff14211e))
                .padding(horizontal = 12.dp, vertical = 8.dp)) {
                Print(message, color = Paper, size = 12, lines = 3)
            }
        }
    }
}

private class Planetarium {
    private val model = OrbitModel()
    private val paths = Array(6) { i ->
        Path().apply {
            for (j in 0..120) {
                model.point(i, j * PI / 60)
                if (j == 0) moveTo(model.x[i], model.y[i]) else lineTo(model.x[i], model.y[i])
            }
            close()
        }
    }
    private val mint = 0xff9cfdd2.toInt()
    private val sky = 0xff92dfff.toInt()
    private val white = 0xfff4e5ba.toInt()
    private val orange = 0xffff794b.toInt()
    private val black = 0xff061110.toInt()
    private val palette = intArrayOf(mint, sky, white, 0xffe2b9fe.toInt(), 0xffffbd91.toInt(), 0xffe4f6a2.toInt())
    private val halo = FloatArray(2)
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val ship = Path().apply {
        moveTo(-8f,-3f); quadTo(1f,-6.5f,12f,0f); quadTo(1f,6.5f,-8f,3f); close()
    }
    private val fins = Path().apply {
        moveTo(2f,0f); lineTo(-11f,-8f); lineTo(-8f,0f); lineTo(-11f,8f); close()
    }
    private var elapsed = -1L
    private var timer = ""
    private val dashed = android.graphics.DashPathEffect(floatArrayOf(3f, 3f), 0f)

    private fun ink(color: Int, width: Float = 0f, alpha: Int = 255) = pen.apply {
        this.color = color
        this.alpha = alpha
        style = if (width == 0f) Paint.Style.FILL else Paint.Style.STROKE
        strokeWidth = width
        pathEffect = null
    }
    private fun Canvas.text(s: String, x: Float, y: Float, c: Int, size: Float,
                            align: Paint.Align = Paint.Align.LEFT, max: Float = 150f) {
        val p = ink(c)
        p.textAlign = align
        p.textSize = size
        val count = p.breakText(s, true, max, null)
        if (count == s.length) {
            drawText(s, x, y, p)
        } else {
            val end = p.breakText(s, true, max - p.measureText("…"), null)
            drawText(s.take(end) + "…", x, y, p)
        }
    }

    fun draw(canvas: Canvas, status: Status, inputs: List<Input>, rooms: List<Speaker>,
             levels: Levels, now: Long, t: Double, rockets: Boolean) = with(canvas) {
        val live = status.stage == Stage.LIVE
        val seconds = if (live && status.startedMs > 0) ((now - status.startedMs) / 1000).coerceAtLeast(0) else 0L
        if (elapsed != seconds) {
            elapsed = seconds
            timer = String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600 % 100, seconds / 60 % 60, seconds % 60)
        }
        val tint = if (live) orange else if (inputs.isEmpty()) 0xff789282.toInt() else mint
        val legend = 0xff97c9b5.toInt()
        text("IN × ${inputs.size}", 14f, 24f, mint, 11f)
        text(timer, 179f, 26f, mint, 20f, Paint.Align.CENTER)
        text("OUT × ${rooms.size}", 344f, 24f, mint, 11f, Paint.Align.RIGHT)
        drawLine(15f, 36f, 343f, 36f, ink(mint, 1f, 70))
        drawLine(15f, 212f, 343f, 212f, ink(mint, 1f, 70))
        val format = status.pcm.ifBlank { when {
            inputs.isEmpty() -> "NO INPUT"
            inputs.any { it.direct } -> "DIRECT"
            else -> "APP PCM"
        } }
        val out = when {
            !live -> "OUTPUT OFF"
            rooms.none { it.isBluetooth } -> "ALAC 44.1"
            rooms.size == 1 -> "BT"
            else -> "ALAC 44.1 + BT"
        }
        text(format, 15f, 234f, legend, 11f, max = 126f)
        text(if (rooms.isEmpty()) "" else "Σ ${levels.out}%",
            179f, 234f, legend, 11f, Paint.Align.CENTER)
        text(out, 343f, 234f, legend, 11f, Paint.Align.RIGHT)
        withTranslation(0f, 35f) {
            for (i in 1..85) {
                val x = (i * 47.47f) % 328 + 15
                val y = (i * 74.53f) % 167 + 6
                drawCircle(x, y, if (i % 7 == 0) 1f else .58f, ink(mint, alpha = 75))
            }
            repeat(60) { i ->
                withRotation(i * 6f, 179f, 89f) {
                    drawLine(179f, 13f, 179f, if (i % 5 == 0) 8f else 11f, ink(mint, 1f, if (i % 5 == 0) 125 else 50))
                }
            }
            model.position(t, inputs.size, rooms.size)
            for (i in paths.indices) {
                val configured = if (i < 2) i < inputs.size else i - 2 < rooms.size
                if (!configured) continue
                val c = if (i >= 2 && rooms[i-2].isBluetooth) sky else palette[i]
                drawPath(paths[i], ink(c, 1f, if (i < 2) 150 else 120).apply { if (i >= 2) pathEffect = dashed })
            }
            globe(tint)
            if (rockets && live) for (i in inputs.indices) rocket(i, t)
            for (i in 0..1) {
                val input = inputs.getOrNull(i)
                val name = if (input?.direct == true) "LF-1" else input?.label
                val gain = if (i == 0) levels.a else levels.b
                val v = 43f + i * 92f
                text(if (i == 0) "IN A" else "IN B",14f,v-12, palette[i], 9f)
                text(name?.uppercase() ?: "—",14f,v+1,palette[i],if ((name?.length ?: 0) > 6) 10f else 11f,max=45f)
                if (input != null) {
                    text("$gain%",14f,v+15,white,12f)
                    val peak = sqrt((status.peaks.getOrNull(i) ?: 0f).coerceIn(0f,1f))
                    halo[i] = if (gain == 0 || peak == 0f) 0f else max(peak, halo[i] * .83f)
                    planet(i, palette[i], gain, halo[i])
                } else halo[i] = 0f
            }
            if (rooms.isEmpty()) text("OUT —",344f,91f,legend,11f,Paint.Align.RIGHT)
            rooms.forEachIndexed { i, room ->
                val v = when (rooms.size) {
                    1 -> 89f
                    2 -> 43f + i * 92f
                    3 -> 33f + i * 56f
                    else -> 25f + i * 43f
                }
                val c = if (room.isBluetooth) sky else palette[2+i]
                text("OUT ${i+1}",344f,v-12,c,9f,Paint.Align.RIGHT)
                text(room.name.uppercase(),344f,v+1,c,if (room.name.length > 6) 10f else 11f,Paint.Align.RIGHT,45f)
                text("${levels.volume(i)}%",344f,v+15,white,12f,Paint.Align.RIGHT)
                planet(i+2,c,levels.volume(i),0f)
            }
        }
        for (y in 0..246 step 3) drawLine(0f,y.toFloat(),358f,y.toFloat(),ink(Color.BLACK,.8f,42))
    }

    private fun Canvas.globe(c: Int) = withTranslation(179f,89f) {
        drawCircle(0f,0f,30f,ink(black))
        withRotation(18f) {
            for (i in 1..4) drawOval(-7f*i,-28f,7f*i,28f,ink(c,1f))
            for (i in -3..3) {
                val y = i * 7f
                val x = sqrt(784 - y*y)
                drawOval(-x,y-x/8,x,y+x/8,ink(c,.9f))
            }
        }
        withRotation(-25f) {
            drawOval(-41f,-7f,41f,7f,ink(white,1.4f))
            drawArc(-41f,-7f,41f,7f,0f,180f,false,ink(black,5f))
            drawArc(-41f,-7f,41f,7f,0f,180f,false,ink(white,2f))
            drawCircle(34f,4f,2.8f,ink(white))
        }
    }

    private fun Canvas.planet(i: Int, c: Int, level: Int, signal: Float) = withTranslation(model.x[i],model.y[i]) {
        val r = 9.5f + level * .022f
        drawCircle(0f,0f,r+2,ink(black))
        if (i < 2) {
            for (j in 1..3) drawCircle(0f,0f,r+j*(3.6f+signal*3.6f),ink(c,1f,((60+195*signal)/j).toInt()))
        } else {
            drawCircle(0f,0f,r+4,ink(c,1f,110))
            withRotation(-28f) { drawOval(-19f,-5f,19f,5f,ink(c,1.5f)) }
        }
        drawCircle(0f,0f,r,ink(c,if (level > 0) 0f else 1.2f))
        text("AB1234"[i].toString(),0f,4f,if (level>0) black else c,12f,Paint.Align.CENTER)
    }

    private fun Canvas.rocket(i: Int, t: Double) {
        val sign = if (i == 0) 1 else -1
        val a = if (i == 0) t*.62 - 1.26 else 3.95 - t*.62
        val dx = (112*cos(a)).toFloat()
        val dy = (39*sin(a)).toFloat()
        val angle = atan2(39*cos(a)*sign, -112*sin(a)*sign)*180/PI
        withRotation(sign*24.35f,179f,89f) {
            withTranslation(179+dx,89+dy) {
                withRotation(angle.toFloat()) {
                    drawLine(-9f,0f,-18f,0f,ink(palette[i],2f))
                    drawPath(fins,ink(orange))
                    drawPath(ship,ink(black,2f))
                    drawPath(ship,ink(white))
                    drawCircle(0f,0f,1.9f,ink(black))
                    drawCircle(8f,0f,1.6f,ink(orange))
                }
            }
        }
    }
}
