package app.nogarbo.leflac

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nogarbo.leflac.data.MixSegmentHeat
import app.nogarbo.leflac.service.SpectrumState
import app.nogarbo.leflac.ui.components.GlitchText
import app.nogarbo.leflac.ui.components.HeadphonesIcon
import app.nogarbo.leflac.ui.components.MixtapeIcon
import app.nogarbo.leflac.ui.skins.LocalFieldSkin

// The raster, hardware illustration, credits and cue keys each own a measured
// rectangle. In particular the CRT transform cannot paint across the next row.
@Composable
internal fun PlaybackPlate(
    modifier: Modifier, title: String, artist: String, album: String,
    hasMedia: Boolean, mix: Boolean, playing: Boolean, headphones: Boolean,
    spectrum: SpectrumState, progress: Float, bpm: Int, position: Long, duration: Long,
    cues: List<Long>, hot: List<MixSegmentHeat>, onSeek: (Long) -> Unit
) {
    val skin = LocalFieldSkin.current
    val label = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Bold, fontSize = 10.sp, lineHeight = 12.sp, letterSpacing = 0.sp)
    val credits = remember(artist, album) {
        listOf(artist, album).map { it.trim().uppercase() }
            .filter { it.isNotEmpty() && it.trim('<', '>') != "UNKNOWN" }.distinctBy { it.filterNot(Char::isWhitespace) }.joinToString(" · ")
    }
    BoxWithConstraints(modifier.clipToBounds().padding(horizontal = 16.dp)) {
        val low = maxHeight < 138.dp
        val tiny = maxHeight < 97.dp
        val showCues = mix && cues.isNotEmpty() && !tiny
        val artWidth = minOf(maxWidth * .27f, maxHeight * .56f, 116.dp)
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).fillMaxHeight().padding(vertical = 4.dp)) {
                    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).clipToBounds()
                        .testTag("raster").padding(vertical = 3.dp), contentAlignment = Alignment.CenterStart) {
                        val type = MaterialTheme.typography.displayLarge
                        val measurer = rememberTextMeasurer()
                        val upper = remember(title) { title.uppercase() }
                        val bounds = constraints
                        val lines = if (maxHeight < 39.dp) 1 else 2
                        val style = remember(measurer, upper, bounds, lines, type) {
                            val steps = listOf(48, 42, 38, 34, 32, 30, 28, 26, 24, 22, 20, 18, 16)
                            val size = steps.firstOrNull { size ->
                                val candidate = type.copy(fontSize = size.sp, lineHeight = (size+2).sp, letterSpacing = 1.sp)
                                !measurer.measure(upper, candidate, maxLines = lines,
                                    constraints = bounds.copy(minWidth = 0, minHeight = 0)).hasVisualOverflow
                            } ?: 16
                            type.copy(fontSize = size.sp, lineHeight = (size+2).sp, letterSpacing = 0.sp)
                        }
                        GlitchText(text = upper, style = style, idle = !playing, straining = progress < .97f,
                            spectrum = if (playing) spectrum else SpectrumState(), maxLines = lines,
                            overflow = TextOverflow.Ellipsis)
                    }
                    if (credits.isNotBlank() && !tiny) Text(credits, Modifier.testTag("credits"),
                        color = skin.dim, style = label.copy(fontSize = 11.sp, lineHeight = 14.sp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                // One accessory bay. The connected HomePod takes the place of
                // the local cassette or headphones without hiding the lettering.
                val bay = Modifier.size(artWidth).clipToBounds().testTag("accessory")
                OutputWatermark(bay) {
                    if (mix) MixtapeIcon(bay.graphicsLayer { rotationZ = -4f }, skin.accent,
                        spinning = playing, label = "mix_${duration / 60000L}m")
                    else if (headphones) HeadphonesIcon(modifier = bay, color = skin.watermark)
                }
            }
            if (showCues) {
                val idx = cues.count { it <= position }
                val keys = remember(idx, hot, cues) {
                    buildList {
                        add(idx to (cues.getOrNull(idx - 1) ?: 0L))
                        if (idx < cues.size) add(idx + 1 to cues[idx])
                        val best = hot.filterNot { it.index == idx || it.index == idx + 1 }.maxByOrNull { it.relativeHeat }
                        if (best != null) add(best.index to best.startMs)
                        else if (idx + 1 < cues.size) add(idx + 2 to cues[idx + 1])
                    }
                }
                Row(Modifier.fillMaxWidth().height(if (low) 34.dp else 42.dp).testTag("cueKeys")
                    .drawBehind { drawLine(skin.dim, Offset.Zero, Offset(size.width, 0f)) }) {
                    keys.forEachIndexed { i, (n, ms) ->
                        val isHot = hot.any { it.index == n }
                        val ink = when { i == 0 -> skin.accent; isHot -> skin.rng; else -> skin.dim }
                        val tag = (if (i == 0) "▸ " else "") + (if (isHot) "HOT " else "") + "CUE %02d".format(n)
                        val time = if (ms >= 3600000) "%d:%02d:%02d".format(ms/3600000, ms/60000%60, ms/1000%60)
                            else "%02d:%02d".format(ms/60000, ms/1000%60)
                        Column(Modifier.weight(1f).fillMaxHeight().clipToBounds().clickable(
                            role = Role.Button, onClickLabel = "Seek to cue $n at $time") { onSeek(ms) }
                            .drawBehind { if (i > 0) drawLine(skin.dim, Offset(0f, 6.dp.toPx()), Offset(0f, size.height - 6.dp.toPx())) }
                            .padding(start = if (i > 0) 10.dp else 0.dp), verticalArrangement = Arrangement.Center) {
                            Text(tag, color = ink, style = label, maxLines = 1)
                            Text(time, color = ink, style = label.copy(fontSize = 12.sp, lineHeight = 14.sp), maxLines = 1)
                        }
                    }
                }
            }
            if (!low || !showCues && !tiny) {
                val telemetry = if (mix) {
                    (if (bpm > 0) "BPM:$bpm · " else "") + "CUES:${cues.size} · HOT:${hot.size}"
                } else with(spectrum) {
                    "K:${(kick*10).toInt()} B:${(bassGuitar*10).toInt()} S:${(snare*10).toInt()} G:${(guitar*10).toInt()} V:${(vocal*10).toInt()} Y:${(synth*10).toInt()} C:${(cymbals*10).toInt()}"
                }
                val state = when {
                    !hasMedia -> "STANDBY"
                    progress < 0f -> "ANALYSIS FAILED"
                    progress < .97f -> "ANALYZING ${(progress*100).toInt()}%"
                    mix -> "MIX MAP"
                    else -> "ANALYZED"
                }
                val color = if (progress < .97f) skin.accent else skin.dim
                Row(Modifier.fillMaxWidth().testTag("telemetry").padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(telemetry, Modifier.weight(1f), color = skin.rng, style = label, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(state, Modifier.border(1.dp, color).padding(horizontal = 6.dp, vertical = 2.dp),
                        color = color, style = label.copy(fontSize = 9.sp), maxLines = 1)
                }
            }
        }
    }
}
