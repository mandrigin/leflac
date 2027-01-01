package app.nogarbo.leflac

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePodTest {
    private val room = Speaker("Listening Room", "192.0.2.1", 7000)

    @Test fun roomNamesUseTheAdvertisedModel() {
        listOf("AudioAccessory1,1", "AudioAccessory1,2", "AudioAccessory6,1", "AudioAccessory5,1").forEach {
            assertTrue(Route(room.copy(model = it)).onHomePod)
        }
        assertFalse(Route(room.copy(name = "HomePod", model = "AppleTV14,1")).onHomePod)
        assertFalse(Route(room.copy(model = "AudioAccessory1,10")).onHomePod)
    }

    @Test fun markerRequiresAConnectedHomePod() {
        val named = room.copy(name = "Study HomePod")
        assertFalse(Route().onHomePod)
        assertFalse(Route(room).onHomePod)
        assertFalse(Route(named, connecting = true).onHomePod)
        assertTrue(Route(named).onHomePod)
        assertFalse(Route(named.copy(name = "NotAHomePod")).onHomePod)
    }
}
