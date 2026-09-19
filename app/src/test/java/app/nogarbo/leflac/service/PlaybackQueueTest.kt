package app.nogarbo.leflac.service

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackQueueTest {

    @Test
    fun fifoInsertionFollowsExistingPrioritySegment() {
        assertEquals(3, upNextInsertionIndex(0, listOf(false, true, true, false)))
    }

    @Test
    fun emptyTimelineInsertsAtZero() {
        assertEquals(0, upNextInsertionIndex(C.INDEX_UNSET, emptyList()))
    }

    @Test
    fun pendingIndicesExcludeHistoryAndCurrent() {
        assertEquals(
            listOf(2, 4),
            upNextPendingIndices(1, listOf(true, true, true, false, true))
        )
    }

    @Test
    fun effectiveFutureIncludesManualAndGeneratedButHidesPromotedOccurrence() {
        assertEquals(
            listOf(2, 3, 5),
            effectiveFutureIndices(
                currentIndex = 1,
                timelineIds = listOf("history", "current", "manual-a", "rail-x", "manual-a", "rail-y"),
                marked = listOf(false, false, true, false, false, false)
            )
        )
    }

    @Test
    fun effectiveFutureHidesExactlyOneNaturalOccurrencePerPromotion() {
        assertEquals(
            listOf(1, 2, 5),
            effectiveFutureIndices(
                currentIndex = 0,
                timelineIds = listOf("current", "repeat", "repeat", "repeat", "repeat", "repeat"),
                marked = listOf(false, true, true, false, false, false)
            )
        )
    }

    @Test
    fun effectiveFutureDoesNotLetHistoryOrCurrentPromotionsHideFutureRepeats() {
        assertEquals(
            listOf(2, 3, 4),
            effectiveFutureIndices(
                currentIndex = 1,
                timelineIds = listOf("repeat", "repeat", "repeat", "rail", "repeat"),
                marked = listOf(true, true, false, false, false)
            )
        )
    }

    @Test
    fun effectiveFutureWithoutCurrentProjectsWholeTimeline() {
        assertEquals(
            listOf(0, 2),
            effectiveFutureIndices(
                currentIndex = C.INDEX_UNSET,
                timelineIds = listOf("manual-a", "manual-a", "rail"),
                marked = listOf(true, false, false)
            )
        )
    }

    @Test
    fun priorityItemsPrecedeRailWithoutDestroyingNaturalOccurrences() {
        val merged = insertPriorityAfterCurrent(
            base = listOf("history", "current", "a", "rail", "b", "a"),
            currentIndex = 1,
            priority = listOf("a", "b")
        )

        assertEquals(
            listOf("history", "current", "a", "b", "a", "rail", "b", "a"),
            merged
        )
    }

    @Test
    fun plannerPromotesFutureItemsInRequestedOrder() {
        val plan = planUpNextSchedule(
            currentIndex = 0,
            timelineIds = listOf("current", "rail", "a", "b"),
            marked = listOf(false, false, false, false),
            requestedIds = listOf("a", "b")
        )

        assertEquals(1, plan.insertionIndex)
        assertEquals(
            listOf(PlannedUpNextItem("a", 2), PlannedUpNextItem("b", 3)),
            plan.items
        )
    }

    @Test
    fun plannerIsIdempotentForPendingAndCurrentItems() {
        val plan = planUpNextSchedule(
            currentIndex = 0,
            timelineIds = listOf("current", "a", "rail"),
            marked = listOf(false, true, false),
            requestedIds = listOf("current", "a", "a")
        )

        assertEquals(2, plan.insertionIndex)
        assertEquals(emptyList<PlannedUpNextItem>(), plan.items)
    }

    @Test
    fun consumedPriorityFindsOnlyFirstUnmarkedNaturalDuplicate() {
        assertEquals(
            3,
            firstUnmarkedFutureIndex(
                currentIndex = 1,
                timelineIds = listOf("history", "a", "a", "a", "a"),
                marked = listOf(true, true, true, false, false),
                targetId = "a"
            )
        )
        assertEquals(
            4,
            firstUnmarkedFutureIndex(
                currentIndex = 1,
                timelineIds = listOf("history", "a", "a", "a", "a"),
                marked = listOf(true, true, true, false, false),
                targetId = "a",
                excludedIndices = setOf(3)
            )
        )
    }

    @Test
    fun queueOutcomeOnlyRetainsSelectionForRetryableFailures() {
        assertEquals(
            true,
            ScheduleUpNextOutcome(ScheduleUpNextResult.ADDED, changedCount = 2)
                .shouldClearSelection
        )
        assertEquals(
            false,
            ScheduleUpNextOutcome(ScheduleUpNextResult.WRONG_POOL)
                .shouldClearSelection
        )
        assertEquals(
            false,
            ScheduleUpNextOutcome(ScheduleUpNextResult.UNAVAILABLE)
                .shouldClearSelection
        )
    }

    private data class Song(val id: String, val artist: String = "", val durationMs: Long = 240_000L)

    private fun rail(
        shelf: List<Song>,
        start: Song,
        shuffle: Boolean,
        seed: Int = 7,
        minItems: Int = 200
    ) = fencedRail(
        shelf = shelf,
        start = start,
        shuffle = shuffle,
        idOf = Song::id,
        artistOf = Song::artist,
        durationOf = Song::durationMs,
        random = kotlin.random.Random(seed),
        minItems = minItems
    )

    @Test
    fun fencedOrderWalksShelfFromTappedRowAndKeepsRowsAboveForPrev() {
        val shelf = listOf("a", "b", "c", "d").map { Song(it) }
        val result = rail(shelf, shelf[2], shuffle = false, minItems = 8)

        assertEquals(2, result.startIndex)
        assertEquals(
            listOf("a", "b", "c", "d", "a", "b", "c", "d"),
            result.items.map(Song::id)
        )
    }

    @Test
    fun fencedRailNeverLeavesTheShelf() {
        val shelf = (1..9).map { Song("s$it", artist = "artist${it % 3}") }
        val allowed = shelf.map(Song::id).toSet()

        listOf(false, true).forEach { shuffle ->
            val result = rail(shelf, shelf[4], shuffle)
            assertEquals("s5", result.items[result.startIndex].id)
            assertEquals(emptySet<String>(), result.items.map(Song::id).toSet() - allowed)
            assert(result.items.size >= 90) { "a short shelf must still carry a long session" }
        }
    }

    @Test
    fun fencedRngPlaysEveryRowOncePerLapWithoutSeamRepeats() {
        val shelf = (1..6).map { Song("s$it", artist = "same") }
        val result = rail(shelf, shelf[0], shuffle = true)

        assertEquals(0, result.startIndex)
        assertEquals("s1", result.items.first().id)
        result.items.chunked(shelf.size).filter { it.size == shelf.size }.forEach { lap ->
            assertEquals(shelf.map(Song::id).toSet(), lap.map(Song::id).toSet())
        }
        result.items.zipWithNext().forEach { (left, right) ->
            assert(left.id != right.id) { "${left.id} repeated back to back" }
        }
    }

    @Test
    fun fencedRngSpacesArtistsWhenTheShelfAllowsIt() {
        val shelf = listOf("x", "y", "z").flatMap { artist ->
            (1..3).map { Song("$artist$it", artist = artist) }
        }
        val result = rail(shelf, shelf[0], shuffle = true)

        result.items.take(shelf.size * 3).zipWithNext().forEach { (left, right) ->
            assert(left.artist != right.artist) { "${left.id} -> ${right.id} shares an artist" }
        }
    }

    @Test
    fun outsideStartPlaysOnceThenTheShelfTakesOver() {
        val shelf = listOf("a", "b").map { Song(it) }
        val outsider = Song("album-pick")

        listOf(false, true).forEach { shuffle ->
            val result = rail(shelf, outsider, shuffle, minItems = 6)
            assertEquals(0, result.startIndex)
            assertEquals("album-pick", result.items.first().id)
            assertEquals(1, result.items.count { it.id == "album-pick" })
        }
    }

    @Test
    fun singleRowAndEmptyShelvesStillTerminate() {
        val only = Song("only")
        listOf(false, true).forEach { shuffle ->
            val single = rail(listOf(only), only, shuffle, minItems = 5)
            assertEquals(setOf("only"), single.items.map(Song::id).toSet())
            assert(single.items.size >= 5)
            assertEquals(listOf(only), rail(emptyList(), only, shuffle).items)
        }
    }
}
