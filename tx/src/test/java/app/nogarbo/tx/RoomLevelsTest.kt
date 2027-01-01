package app.nogarbo.tx

import app.nogarbo.leflac.Speaker
import org.junit.Assert.*
import org.junit.Test

class RoomLevelsTest {
    private val rooms = List(5) { Speaker("Room $it", "192.0.2.${it+1}", 7000) }

    @Test fun routeIsBoundedAndRejectsEndpointAliases() {
        assertFalse(validRooms(emptyList()))
        for (count in 1..MAX_ROOMS) assertTrue(validRooms(rooms.take(count)))
        assertFalse(validRooms(rooms))
        val a = rooms.first()
        assertFalse(validRooms(listOf(a, a.copy(name = "Alias"))))
        assertTrue(validRooms(listOf(a, a.copy(port = 7001))))
    }

    @Test fun masterScalesEveryRoomWithIndependentMuteAndNoPcmGainChange() {
        val original = Levels(a = 30, b = 75, out = 25)
        val grouped = original.setTrim(1, 50).setTrim(2, -1).setTrim(3, 150)
        assertEquals(listOf(25, 13, 0, 25), (0..3).map(grouped::volume))
        val louder = grouped.set(Fader.OUT, 80)
        assertEquals(listOf(80, 40, 0, 80), (0..3).map(louder::volume))
        assertEquals(30, louder.a)
        assertEquals(75, louder.b)
        val muted = louder.set(Fader.OUT, 0)
        assertTrue((0..3).all { muted.volume(it) == 0 })
        assertEquals(25, original.volume(1))
    }

    @Test fun changingRoomsRebindsByIdentityAndCapsButNeverRaisesTheMaster() {
        val initial = Levels(out = 60, trims = listOf(25, 0))
        val old = rooms.take(2)
        val next = listOf(rooms[1], rooms[2], rooms[0])
        assertSame(initial, initial.route(old, old))
        assertEquals(Levels(out = 25, trims = listOf(0, 100, 25)), initial.route(old, next))
        assertEquals(0, initial.copy(out = 0).route(old, next).out)
        assertEquals(5, initial.copy(out = 5).route(old, next).out)
    }
}
