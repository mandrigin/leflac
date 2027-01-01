package app.nogarbo.tx

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.withRotation
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import kotlin.math.roundToInt
import kotlin.math.sqrt

private val digitSegments = intArrayOf(0x3F, 0x06, 0x5B, 0x4F, 0x66, 0x6D, 0x7D, 0x07, 0x7F, 0x6F)

internal enum class Face { SHUFFLE, ORBIT, TAPE, RELAY }

internal data class Shift(val slot: Int = 0, val tape: Boolean = false, val repeated: Boolean = false) {
    fun next(change: Boolean): Shift {
        val swap = change || repeated
        return Shift((slot + 1) % 17, tape xor swap, !swap)
    }
    // Both sequences are permutations of 17 slots, centered on entry.
    val x get() = (slot * 7 + 8) % 17 - 8
    val y get() = (slot * 11 + 8) % 17 - 8
}

internal enum class Phosphor(val main: Int, val accent: Int, val marks: Int) {
    RGB(Color.GREEN, Color.RED, Color.BLUE),
    GREEN(Color.GREEN, Color.GREEN, 0xff006400.toInt()),
    RED(Color.RED, Color.RED, 0xff770000.toInt()),
    BLUE(Color.BLUE, Color.BLUE, 0xff000090.toInt()),
    MINT(0xff8affdc.toInt(), 0xffff673e.toInt(), 0xff347263.toInt()),
    AMBER(0xffffbc65.toInt(), 0xffff6a41.toInt(), 0xff996137.toInt()),
    ICE(0xff9ae4ff.toInt(), 0xffe8f7ff.toInt(), 0xff406989.toInt())
}

internal fun routingHeight(s: Status): Int = 24 + 39 * maxOf(2, s.speakers.size)
internal fun panelHeight(s: Status, face: Face) = routingHeight(s) + if (face == Face.RELAY) 92 else 253

// One 300-unit coordinate system for the printed legends, vectors and signal paths.
// All unmarked pixels stay black. No bitmaps, shaders or continuous frame loop.
internal class NightDisplay(phosphor: Phosphor) {
    private val green = phosphor.main
    private val red = phosphor.accent
    private val blue = phosphor.marks
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

    private fun ink(c: Int, pen: Float = 0f) = paint.apply {
        color = c
        style = if (pen > 0) Paint.Style.STROKE else Paint.Style.FILL
        strokeWidth = pen
    }
    private fun Canvas.label(value: String, x: Float, y: Float, size: Float = 11f,
                             c: Int = green, align: Paint.Align = Paint.Align.LEFT, width: Float = 300f) {
        val p = ink(c)
        p.textSize = size
        p.textAlign = align
        val fits = p.breakText(value, true, width, null)
        val line = if (fits >= value.length) value else {
            val count = p.breakText(value, true, width - p.measureText("…"), null)
            value.take(count) + "…"
        }
        drawText(line, x, y, p)
    }

    private fun Canvas.ticks(n: Int, r: Float, length: Float) {
        repeat(n) { i ->
            withRotation(i * 360f / n) {
                val major = i % 5 == 0
                drawLine(0f, -r, 0f, -r + if (major) length else length * .45f,
                    ink(if (major) green else blue, if (major) 1.1f else 1.4f))
            }
        }
    }

    private fun Canvas.orbit(second: Long, live: Boolean, bt: Boolean) {
        withTranslation(150f, 70f) {
            ticks(60, 65f, 6f)
            drawCircle(0f, 0f, 53f, ink(blue, 1f))
            withRotation(17f) {
                drawCircle(0f, 0f, 39f, ink(green, .9f))
                repeat(5) {
                    val x = 7f + it * 7.3f
                    drawOval(-x, -39f, x, 39f, ink(green, .67f))
                }
                for (i in -3..3) {
                    val y = i * 10f
                    val x = sqrt(39f * 39f - y * y)
                    drawOval(-x, y - x / 8, x, y + x / 8, ink(green, .65f))
                }
            }
            withRotation(-26f) {
                drawOval(-88f, -13.5f, 88f, 13.5f, ink(red, 1.4f))
                drawArc(-88f, -13.5f, 88f, 13.5f, 0f, 180f, false, ink(Color.BLACK, 5f))
                drawArc(-88f, -13.5f, 88f, 13.5f, 0f, 180f, false, ink(red, 1.7f))
                drawCircle(75f, 7f, 4.5f, ink(red))
            }
            withRotation((second % 60) * 6f) { drawCircle(0f, -53f, 3f, ink(green)) }
        }
        for (x in listOf(3f, 297f)) for (y in listOf(26f, 114f)) {
            drawLine(x, y, x + if (x < 150) 9 else -9, y, ink(blue, 1f))
            drawLine(x, y, x, y + if (y < 70) 9 else -9, ink(blue, 1f))
        }
        label("PCM", 4f, 54f, 10f)
        label("16", 4f, 69f, 14f)
        label("BIT", 4f, 83f, 9f)
        drawLine(4f, 93f, 22f, 93f, ink(red, 2f))
        label(if (!live) "LOCAL" else if (bt) "BT" else "ALAC", 296f, 54f, 10f, align = Paint.Align.RIGHT)
        label(if (live && !bt) "44.1" else "OUT", 296f, 69f, 14f, align = Paint.Align.RIGHT)
        label(if (!live) "OFF" else if (bt) "ON" else "kHz", 296f, 83f, 9f, align = Paint.Align.RIGHT)
        repeat(5) { drawLine(295f - it * 4, 90f, 295f - it * 4, 96f, ink(red, 1.6f)) }
    }

    private fun Canvas.tape(second: Long) {
        drawRoundRect(6f, 4f, 294f, 128f, 16f, 16f, ink(blue, 1f))
        for (x in listOf(20f, 254f)) for (y in listOf(14f, 116f))
            drawLine(x, y, x + 26, y, ink(green, 1.3f))
        repeat(2) { side ->
            withTranslation(73f + 154 * side, 59f) {
                drawCircle(0f, 0f, 41f, ink(blue, 1f))
                drawCircle(0f, 0f, if (side == 0) 27f else 34f, ink(green, 1f))
                drawCircle(0f, 0f, 19f, ink(green, 1f))
                drawCircle(0f, 0f, 6f, ink(red, 1f))
                withRotation((second * (if (side == 0) 17 else 11) % 360).toFloat()) {
                    ticks(30, 38f, 3f)
                    repeat(6) { k ->
                        withRotation(60f * k) {
                            drawRect(-2.6f, -16f, 2.6f, -9f, ink(if (k % 2 == 0) red else green, 1.3f))
                        }
                    }
                }
            }
        }
        drawLine(47f, 53f, 30f, 98f, ink(red, 1.6f))
        drawArc(30f, 91f, 44f, 105f, 90f, 90f, false, ink(red, 1.6f))
        drawLine(37f, 105f, 263f, 105f, ink(red, 1.6f))
        drawArc(256f, 91f, 270f, 105f, 0f, 90f, false, ink(red, 1.6f))
        drawLine(270f, 98f, 260f, 52f, ink(red, 1.6f))
        for (x in listOf(37f, 263f)) drawCircle(x, 98f, 5f, ink(red, 1f))
        label("SIDE A", 150f, 29f, 11f, align = Paint.Align.CENTER)
        label("▶▶", 150f, 65f, 14f, red, Paint.Align.CENTER)
        label("TYPE II", 150f, 92f, 10f, align = Paint.Align.CENTER)
        repeat(13) { drawLine(115f + it * 6, 113f, 112f + it * 6, 120f, ink(red, 1f)) }
    }

    private fun Canvas.timer(second: Long) {
        var x = 0f
        val groups = intArrayOf((second / 3600 % 100).toInt(), (second / 60 % 60).toInt(), (second % 60).toInt())
        for ((index, group) in groups.withIndex()) {
            if (index != 0) {
                drawCircle(x + 4f, 14f, 2f, ink(red))
                drawCircle(x + 4f, 28f, 2f, ink(red))
                x += 15f
            }
            for (digit in intArrayOf(group / 10, group % 10)) {
                val bits = digitSegments[digit]
                fun line(bit: Int, ax: Float, ay: Float, bx: Float, by: Float) {
                    if (bits and (1 shl bit) != 0) drawLine(x + ax, ay, x + bx, by, ink(green, 3.5f))
                }
                line(0, 4f, 2f, 20f, 2f)
                line(1, 22f, 4f, 22f, 19f)
                line(2, 22f, 23f, 22f, 38f)
                line(3, 20f, 40f, 4f, 40f)
                line(4, 2f, 38f, 2f, 23f)
                line(5, 2f, 19f, 2f, 4f)
                line(6, 4f, 21f, 20f, 21f)
                x += 31f
            }
        }
    }

    private fun Canvas.routes(s: Status) {
        val live = s.stage == Stage.LIVE
        val mid = routingHeight(s) / 2f + 7
        label("INPUT / %", 3f, 10f, 10f)
        label(if (live) "ROOM / %" else "OUTPUT", 297f, 10f, 10f, align = Paint.Align.RIGHT)
        fun port(input: Boolean, y: Float, name: String, setting: Int, signal: Float) {
            val x = if (input) 3f else 214f
            val c = if (input) green else red
            label(name.uppercase(), x, y - 2f, width = 60f)
            label(setting.toString(), x + 84, y - 2f, 11f, c, Paint.Align.RIGHT)
            val count = (signal.coerceIn(0f, 1f) * 16).roundToInt()
            repeat(16) {
                val left = x + 1 + it * 5.2f
                drawLine(left, y + 4, left, y + 9, ink(if (it < count) c else blue, 2.8f))
            }
            val sign = if (input) -1 else 1
            val tip = 150f + 56 * sign
            val elbow = 150f + 44 * sign
            val base = 150f + 27 * sign
            val wire = ink(if (setting == 0) blue else c, 1f)
            drawLine(tip, y, elbow, y, wire)
            drawLine(elbow, y, base, mid, wire)
            drawLine(base, mid, 150f + 20 * sign, mid, wire)
            drawCircle(tip, y, 1.8f, ink(c))
        }
        if (s.inputs.isEmpty()) label("NO INPUT", 3f, mid + 3)
        s.inputs.forEachIndexed { i, input ->
            val gain = if (i == 0) s.levels.a else s.levels.b
            port(true, mid + (i - (s.inputs.size - 1) / 2f) * 39, input.label, gain,
                sqrt(s.peaks.getOrNull(i) ?: 0f))
        }
        if (live) {
            s.speakers.forEachIndexed { i, room ->
                val volume = s.levels.volume(i)
                port(false, mid + (i - (s.speakers.size - 1) / 2f) * 39, room.name,
                    volume, volume / 100f)
            }
        } else label("OUT OFF", 297f, mid + 3, 11f, red, Paint.Align.RIGHT)
        drawCircle(150f, mid, 20f, ink(red, 1f))
        label(if (live) "MIX" else "MON", 150f, mid - 1, 10f, red, Paint.Align.CENTER)
        label(if (live) s.levels.out.toString() else "–", 150f, mid + 11, 12f, green, Paint.Align.CENTER)
    }

    fun draw(canvas: Canvas, status: Status, face: Face, seconds: Long) = with(canvas) {
        val live = status.stage == Stage.LIVE
        val preview = status.stage == Stage.MONITOR
        label("LF-1 TX", 3f, 11f, 12f)
        label(if (live) "● ON AIR" else if (preview) "● PREVIEW" else "TX OFF",
            150f, 11f, 12f, red, Paint.Align.CENTER)
        val count = status.speakers.size
        label(when {
            !live -> "LOCAL"
            status.speakers.any { it.isBluetooth } -> if (count == 1) "BT" else "${count - 1} AP+BT"
            count == 1 -> "1 ROOM"
            else -> "$count ROOMS"
        }, 297f, 11f, 12f, align = Paint.Align.RIGHT)
        val compact = face == Face.RELAY
        if (!compact) withTranslation(0f, 27f) {
            if (face == Face.TAPE) tape(seconds) else orbit(seconds, live, status.speakers.singleOrNull()?.isBluetooth == true)
        }
        val scale = if (compact) .90f else 1.075f
        withTranslation((300f - scale * 209f) / 2f, if (compact) 28f else 185f) {
            withScale(scale, scale) { timer(seconds) }
        }
        withTranslation(0f, if (compact) 85f else 246f) { routes(status) }
        // Sparse horizontal gaps give the digits the texture of a scanned CRT.
        for (line in 2 until panelHeight(status, face) step 3)
            drawLine(0f, line.toFloat(), 300f, line.toFloat(), ink(0x44000000, .8f))
    }
}
