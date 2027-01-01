package app.nogarbo.tx

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Coordinates in the 358 × 178 instrument display. No allocation per frame. */
internal class OrbitModel {
    private class Path(
        val major: Double, val minor: Double, degrees: Double, val phase: Double, val period: Int
    ) {
        val c = cos(degrees * PI / 180)
        val s = sin(degrees * PI / 180)
    }

    private val paths = arrayOf(
        Path(102.0, 49.0, 24.0, PI, 41), Path(85.0, 54.0, -29.0, PI, 33),
        Path(100.0, 51.0, -23.0, 0.0, 47), Path(81.0, 46.0, 37.0, 0.0, 29),
        Path(74.0, 56.0, 8.0, 1.32, 25), Path(108.0, 43.0, -6.0, 4.79, 53)
    )
    val x = FloatArray(paths.size)
    val y = FloatArray(paths.size)
    private val active = BooleanArray(paths.size)

    fun point(i: Int, angle: Double) {
        val p = paths[i]
        val dx = p.major * cos(angle)
        val dy = p.minor * sin(angle)
        x[i] = (179 + p.c * dx - p.s * dy).toFloat()
        y[i] = (89 + p.s * dx + p.c * dy).toFloat()
    }

    fun position(seconds: Double, inputs: Int, rooms: Int) {
        for (i in paths.indices) {
            active[i] = if (i < 2) i < inputs else i - 2 < rooms
            val p = paths[i]
            point(i, p.phase + 2 * PI * seconds / p.period)
        }
        // A close pass displaces only the plotted symbols, never the orbital clocks.
        repeat(28) {
            var settled = true
            for (i in paths.indices) {
                if (!active[i]) continue
                for (j in 0 until i) {
                    if (!active[j]) continue
                    val dx = x[i] - x[j]
                    val dy = y[i] - y[j]
                    val distance = hypot(dx, dy).coerceAtLeast(.01f)
                    if (distance < 32.95f) {
                        settled = false
                        val shift = (33 - distance) / (2 * distance)
                        x[i] += dx * shift
                        y[i] += dy * shift
                        x[j] -= dx * shift
                        y[j] -= dy * shift
                    }
                }
            }
            // A later pair can push either member, including earlier indices.
            for (i in paths.indices) {
                if (!active[i]) continue
                val dx = x[i] - 179
                val dy = y[i] - 89
                val radius = hypot(dx, dy)
                if (radius < 46) {
                    settled = false
                    x[i] = 179 + dx * 46 / radius
                    y[i] = 89 + dy * 46 / radius
                }
                if (x[i] !in 73f..285f || y[i] !in 22f..156f) settled = false
                x[i] = x[i].coerceIn(73f, 285f)
                y[i] = y[i].coerceIn(22f, 156f)
            }
            if (settled) return
        }
    }
}
