package app.nogarbo.tx

import org.junit.Assert.*
import org.junit.Test

class ShiftTest {
    @Test fun everyPositionChangesBothAxesAndRepeatIsBounded() {
        val positions = generateSequence(Shift()) { it.next(false) }.take(18).toList()
        assertEquals(17, positions.take(17).map { it.x }.distinct().size)
        assertEquals(17, positions.take(17).map { it.y }.distinct().size)
        assertEquals(0, positions.last().slot)
        assertTrue(positions.all { it.x in -8..8 && it.y in -8..8 })
        assertTrue(positions.windowed(3).all { three -> three.distinctBy { it.tape }.size == 2 })
        assertTrue(Shift().next(true).tape)
    }
}
