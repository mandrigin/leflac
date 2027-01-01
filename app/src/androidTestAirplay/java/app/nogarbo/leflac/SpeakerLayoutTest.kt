package app.nogarbo.leflac

import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import app.nogarbo.leflac.ui.theme.FieldTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class SpeakerLayoutTest : PlateLayoutTest() {
    private val original = OutputRouter.route.value
    @Before fun connect() {
        OutputRouter.route.value = Route(Speaker("Studio", "127.0.0.1", 7000, "AudioAccessory1,1"))
    }

    @After fun close() { OutputRouter.route.value = original }

    @Test fun separateBufferAndVolumeKeys() {
        var seconds = 4
        var level = 25
        compose.setContent {
            FieldTheme {
                OutputControls(4, 25, StreamHealth(3050, 0, 0), { seconds = it }, { level = it })
            }
        }
        compose.onNodeWithContentDescription("Buffer 8 seconds").performClick()
        assertEquals(8, seconds)
        assertEquals(25, level)
        compose.onNodeWithContentDescription("Raise speaker volume by five").performClick()
        assertEquals(30, level)
    }
}
