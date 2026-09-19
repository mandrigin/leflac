package app.nogarbo.leflac.service

import android.os.Bundle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import app.nogarbo.leflac.data.AudioTrack
import app.nogarbo.leflac.data.LocalAudioLibrarySnapshot
import java.util.UUID

enum class QueuePool {
    SONG,
    MIX
}

data class UpNextEntry(
    val entryId: String,
    val mediaId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val origin: QueueEntryOrigin = QueueEntryOrigin.MANUAL
)

enum class QueueEntryOrigin {
    MANUAL,
    GENERATED
}

enum class ScheduleUpNextResult {
    ADDED,
    ARMED,
    ALREADY_QUEUED,
    WRONG_POOL,
    UNAVAILABLE
}

/** Result plus the number of tracks that actually changed the physical queue. */
data class ScheduleUpNextOutcome(
    val result: ScheduleUpNextResult,
    val changedCount: Int = 0
) {
    val shouldClearSelection: Boolean
        get() = result != ScheduleUpNextResult.WRONG_POOL &&
            result != ScheduleUpNextResult.UNAVAILABLE
}

fun AudioTrack.queuePool(): QueuePool =
    if (duration >= LocalAudioLibrarySnapshot.MIX_DURATION_THRESHOLD_MS) {
        QueuePool.MIX
    } else {
        QueuePool.SONG
    }

fun playbackPool(allTracks: List<AudioTrack>, selected: AudioTrack): List<AudioTrack> {
    val pool = selected.queuePool()
    return allTracks.filter { it.queuePool() == pool }
}

fun AudioTrack.toPlaybackMediaItem(): MediaItem = UpNextQueue.identify(
    MediaItem.Builder()
        .setMediaId(uri.toString())
        .setUri(uri)
        .setMimeType(mimeType)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(folderName)
                .setDurationMs(duration)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .build()
        )
        .build()
)

object UpNextQueue {
    private const val EXTRA_QUEUE_ORIGIN = "app.nogarbo.leflac.queue_origin"
    private const val EXTRA_QUEUE_TOKEN = "app.nogarbo.leflac.queue_token"
    private const val ORIGIN_UP_NEXT = "up_next"

    /** Gives one physical timeline occurrence a stable identity without making it manual. */
    fun identify(mediaItem: MediaItem, occurrenceId: String = UUID.randomUUID().toString()): MediaItem {
        if (!entryId(mediaItem).isNullOrBlank()) return mediaItem
        val extras = Bundle(mediaItem.mediaMetadata.extras ?: Bundle.EMPTY).apply {
            putString(EXTRA_QUEUE_TOKEN, occurrenceId)
        }
        val metadata = mediaItem.mediaMetadata.buildUpon()
            .setExtras(extras)
            .build()
        return mediaItem.buildUpon().setMediaMetadata(metadata).build()
    }

    fun mark(mediaItem: MediaItem, entryId: String = UUID.randomUUID().toString()): MediaItem {
        val extras = Bundle(mediaItem.mediaMetadata.extras ?: Bundle.EMPTY).apply {
            putString(EXTRA_QUEUE_ORIGIN, ORIGIN_UP_NEXT)
            putString(EXTRA_QUEUE_TOKEN, entryId)
        }
        val metadata = mediaItem.mediaMetadata.buildUpon()
            .setExtras(extras)
            .build()
        return mediaItem.buildUpon().setMediaMetadata(metadata).build()
    }

    fun isMarked(mediaItem: MediaItem): Boolean =
        mediaItem.mediaMetadata.extras?.getString(EXTRA_QUEUE_ORIGIN) == ORIGIN_UP_NEXT

    fun entryId(mediaItem: MediaItem): String? =
        mediaItem.mediaMetadata.extras?.getString(EXTRA_QUEUE_TOKEN)

    /** Exact identity for a published snapshot, including legacy un-tokened items. */
    fun occurrenceId(mediaItem: MediaItem, timelineIndex: Int): String =
        entryId(mediaItem) ?: "timeline-$timelineIndex-${mediaItem.mediaId}"

    fun pendingIndices(player: Player): List<Int> {
        val flags = (0 until player.mediaItemCount).map { index ->
            isMarked(player.getMediaItemAt(index))
        }
        return upNextPendingIndices(player.currentMediaItemIndex, flags)
    }

    fun pendingItems(player: Player): List<MediaItem> =
        pendingIndices(player).map(player::getMediaItemAt)

    fun pendingEntries(player: Player): List<UpNextEntry> =
        pendingIndices(player).map { index ->
            entry(player.getMediaItemAt(index), index, QueueEntryOrigin.MANUAL)
        }

    /**
     * The queue the listener will actually hear after the current item. A manual
     * promotion leaves its natural rail occurrence in the physical timeline
     * until it is consumed, so the projection hides that one future duplicate.
     */
    fun effectiveEntries(player: Player): List<UpNextEntry> {
        val items = (0 until player.mediaItemCount).map(player::getMediaItemAt)
        val marked = items.map(::isMarked)
        return effectiveFutureIndices(
            currentIndex = player.currentMediaItemIndex,
            timelineIds = items.map(MediaItem::mediaId),
            marked = marked
        ).map { index ->
            entry(
                mediaItem = items[index],
                timelineIndex = index,
                origin = if (marked[index]) QueueEntryOrigin.MANUAL else QueueEntryOrigin.GENERATED
            )
        }
    }

    private fun entry(
        mediaItem: MediaItem,
        timelineIndex: Int,
        origin: QueueEntryOrigin
    ): UpNextEntry = UpNextEntry(
        // All app/service construction paths identify occurrences. The guarded
        // legacy key remains exact within this published timeline snapshot.
        entryId = occurrenceId(mediaItem, timelineIndex),
        mediaId = mediaItem.mediaId,
        title = mediaItem.mediaMetadata.title?.toString().orEmpty().ifBlank { "Unknown track" },
        artist = mediaItem.mediaMetadata.artist?.toString().orEmpty().ifBlank { "Unknown artist" },
        durationMs = mediaItem.mediaMetadata.durationMs ?: C.TIME_UNSET,
        origin = origin
    )
}

internal fun upNextInsertionIndex(currentIndex: Int, marked: List<Boolean>): Int {
    if (marked.isEmpty()) return 0
    var index = if (currentIndex == C.INDEX_UNSET) 0 else (currentIndex + 1).coerceIn(0, marked.size)
    while (index < marked.size && marked[index]) index++
    return index
}

internal fun upNextPendingIndices(currentIndex: Int, marked: List<Boolean>): List<Int> {
    val start = if (currentIndex == C.INDEX_UNSET) 0 else (currentIndex + 1).coerceIn(0, marked.size)
    return (start until marked.size).filter { marked[it] }
}

/**
 * Projects the physical timeline into effective playback order. For every
 * pending marked promotion, claim and hide the first later unmarked occurrence
 * with the same media ID. Any additional repeats remain visible.
 */
internal fun effectiveFutureIndices(
    currentIndex: Int,
    timelineIds: List<String>,
    marked: List<Boolean>
): List<Int> {
    require(timelineIds.size == marked.size)
    val start = if (currentIndex == C.INDEX_UNSET) {
        0
    } else {
        (currentIndex + 1).coerceIn(0, timelineIds.size)
    }
    val hiddenNaturalDuplicates = mutableSetOf<Int>()
    for (markedIndex in start until timelineIds.size) {
        if (!marked[markedIndex]) continue
        val duplicateIndex = ((markedIndex + 1) until timelineIds.size).firstOrNull { index ->
            index !in hiddenNaturalDuplicates &&
                !marked[index] &&
                timelineIds[index] == timelineIds[markedIndex]
        }
        if (duplicateIndex != null) hiddenNaturalDuplicates += duplicateIndex
    }
    return (start until timelineIds.size).filterNot(hiddenNaturalDuplicates::contains)
}

internal data class PlannedUpNextItem(
    val mediaId: String,
    val sourceIndex: Int?
)

internal data class UpNextSchedulePlan(
    val insertionIndex: Int,
    val items: List<PlannedUpNextItem>
)

internal fun planUpNextSchedule(
    currentIndex: Int,
    timelineIds: List<String>,
    marked: List<Boolean>,
    requestedIds: List<String>
): UpNextSchedulePlan {
    require(timelineIds.size == marked.size)
    val insertionIndex = upNextInsertionIndex(currentIndex, marked)
    val currentId = timelineIds.getOrNull(currentIndex)
    val pendingIds = upNextPendingIndices(currentIndex, marked)
        .map(timelineIds::get)
        .toSet()
    val freshIds = requestedIds.distinct().filter { it != currentId && it !in pendingIds }
    val claimed = mutableSetOf<Int>()
    val items = freshIds.map { requestedId ->
        val sourceIndex = (insertionIndex until timelineIds.size).firstOrNull { index ->
            index !in claimed && !marked[index] && timelineIds[index] == requestedId
        }
        if (sourceIndex != null) claimed += sourceIndex
        PlannedUpNextItem(requestedId, sourceIndex)
    }
    return UpNextSchedulePlan(insertionIndex, items)
}

internal fun firstUnmarkedFutureIndex(
    currentIndex: Int,
    timelineIds: List<String>,
    marked: List<Boolean>,
    targetId: String,
    excludedIndices: Set<Int> = emptySet()
): Int? {
    require(timelineIds.size == marked.size)
    val start = (currentIndex + 1).coerceIn(0, timelineIds.size)
    return (start until timelineIds.size).firstOrNull { index ->
        index !in excludedIndices && !marked[index] && timelineIds[index] == targetId
    }
}

/** A shelf-fenced timeline: [items] is the physical rail, [startIndex] the tapped row. */
internal data class FencedRail<T>(
    val items: List<T>,
    val startIndex: Int
)

/**
 * Keeps both rail modes inside one shelf (HOT, a workout profile). ORDER walks
 * the shelf exactly as listed from the tapped row, leaving the rows above it
 * reachable with PREV; RNG reshuffles every lap, spacing artists and never
 * repeating a track across a lap seam. Whole laps are materialized so a short
 * shelf still carries a long session and never borrows outside songs.
 */
internal fun <T> fencedRail(
    shelf: List<T>,
    start: T,
    shuffle: Boolean,
    idOf: (T) -> String,
    artistOf: (T) -> String,
    durationOf: (T) -> Long,
    random: kotlin.random.Random = kotlin.random.Random.Default,
    minItems: Int = 200,
    targetDurationMs: Long = 6L * 60L * 60L * 1_000L
): FencedRail<T> {
    val startId = idOf(start)
    val members = shelf.distinctBy(idOf)
    if (members.isEmpty()) return FencedRail(listOf(start), 0)
    val memberIndex = members.indexOfFirst { idOf(it) == startId }

    // An outside start (a manual pick during a session) plays once, then the
    // shelf takes over; it never becomes a member of later laps.
    val items = if (!shuffle && memberIndex >= 0) mutableListOf() else mutableListOf(start)
    var durationMs = 0L
    var firstLap = true
    while (firstLap || (items.size < minItems && durationMs < targetDurationMs)) {
        val lap = when {
            !shuffle -> members
            else -> {
                val remaining = members
                    .filterNot { firstLap && idOf(it) == startId }
                    .shuffled(random)
                    .toMutableList()
                val spaced = mutableListOf<T>()
                var previous = items.lastOrNull()
                while (remaining.isNotEmpty()) {
                    val last = previous
                    val pick = remaining.indexOfFirst { candidate ->
                        last == null || (
                            idOf(candidate) != idOf(last) &&
                                (artistOf(last).isBlank() ||
                                    !artistOf(candidate).equals(artistOf(last), ignoreCase = true))
                            )
                    }.takeIf { it >= 0 }
                        ?: remaining.indexOfFirst { last == null || idOf(it) != idOf(last) }
                            .takeIf { it >= 0 }
                        ?: 0
                    val next = remaining.removeAt(pick)
                    spaced += next
                    previous = next
                }
                spaced
            }
        }
        items += lap
        durationMs += lap.sumOf { durationOf(it).coerceAtLeast(60_000L) }
        firstLap = false
    }
    return FencedRail(items, if (!shuffle && memberIndex >= 0) memberIndex else 0)
}

/** Inserts explicit priority items without mutating the underlying rail. */
internal fun <T> insertPriorityAfterCurrent(
    base: List<T>,
    currentIndex: Int,
    priority: List<T>
): List<T> {
    if (priority.isEmpty()) return base
    val split = (currentIndex + 1).coerceIn(0, base.size)
    return base.take(split) + priority + base.drop(split)
}
