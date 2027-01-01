package app.nogarbo.tx

import kotlin.math.hypot
import org.junit.Assert.*
import org.junit.Test

class OrbitModelTest {
    @Test fun everyRouteRemainsReadableThroughClosePasses() {
        val model = OrbitModel()
        for (a in 0..2) for (b in 0..4) {
            val slots = (0 until a) + (2 until 2+b)
            repeat(720) { frame ->
                model.position(frame / 4.0, a, b)
                for (i in slots) {
                    assertTrue(model.x[i] in 73f..285f)
                    assertTrue(model.y[i] in 22f..156f)
                    for (j in slots) if (j < i) {
                        val gap = hypot(model.x[i] - model.x[j], model.y[i] - model.y[j])
                        assertTrue("slots $i and $j at $frame, gap $gap", gap > 23f)
                    }
                }
            }
        }
    }

    @Test fun eachPlanetHasItsOwnPeriod() {
        val model = OrbitModel()
        val periods = (0..5).map { i ->
            model.position(0.0, 0, 0)
            val x = model.x[i]
            val y = model.y[i]
            (1..60).first {
                model.position(it.toDouble(), 0, 0)
                hypot(model.x[i] - x, model.y[i] - y) < .01f
            }
        }
        assertEquals(6, periods.toSet().size)
    }
}
