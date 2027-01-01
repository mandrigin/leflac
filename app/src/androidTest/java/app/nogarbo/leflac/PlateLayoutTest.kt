package app.nogarbo.leflac

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.nogarbo.leflac.data.MixSegmentHeat
import app.nogarbo.leflac.service.SpectrumState
import app.nogarbo.leflac.ui.components.FieldScrubber
import app.nogarbo.leflac.ui.theme.FieldTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

open class PlateLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun compactMixDoesNotCollide() {
        val cues = List(40) { (it + 1) * 300000L }
        val hot = listOf(MixSegmentHeat(19,5106000,5400000,300000,1.5,.1,15.0,true))
        var large by mutableStateOf(false)
        var compact by mutableStateOf(true)
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, if (large) 1.3f else 1f)) {
                FieldTheme(isDark = large) {
                    Column(Modifier.width(if (large) 320.dp else 372.dp)
                        .background(MaterialTheme.colorScheme.background)) {
                        PlaybackPlate(Modifier.fillMaxWidth().height(if (compact) 160.dp else 200.dp),
                            "Even Predators Worry", "Nebula Breeze", "NebulaBreeze",
                            true, true, false, false, SpectrumState(), 1f, 0,
                            6030000, 11430000, cues, hot) {}
                        Box(Modifier.padding(horizontal = 16.dp)) {
                            FieldScrubber(6030000, 11430000, cuePoints = cues, hotSegments = hot, onSeek = {})
                        }
                    }
                }
            }
        }
        fun bounds(name: String) = compose.onNodeWithTag(name, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        for (mode in 0..2) {
            compose.runOnIdle { large = mode == 1; compact = mode < 2 }
            compose.waitForIdle()
            assertTrue(bounds("raster").right <= bounds("accessory").left)
            assertTrue(bounds("raster").bottom <= bounds("credits").top)
            assertTrue(bounds("credits").bottom <= bounds("cueKeys").top)
            assertTrue(bounds("cueKeys").bottom <= bounds("telemetry").top)
            assertTrue(bounds("telemetry").bottom <= bounds("clock").top)
            assertTrue(bounds("clock").bottom + 18 * compose.density.density <= bounds("waveform").top)
            if (InstrumentationRegistry.getArguments().getString("screens") == "1") {
                val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
                InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
                    .resolve("plate$mode.png").outputStream().use {
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
                    }
            }
        }
    }
}
