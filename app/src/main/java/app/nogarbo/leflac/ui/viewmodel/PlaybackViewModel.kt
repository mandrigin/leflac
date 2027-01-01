package app.nogarbo.leflac.ui.viewmodel

import app.nogarbo.leflac.data.stamp
import android.app.Application
import android.content.ComponentName
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.nogarbo.leflac.service.AudioService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import java.io.ByteArrayOutputStream
import app.nogarbo.leflac.R
import app.nogarbo.leflac.service.QueuePool
import app.nogarbo.leflac.service.ScheduleUpNextOutcome
import app.nogarbo.leflac.service.ScheduleUpNextResult
import app.nogarbo.leflac.service.UpNextQueue
import app.nogarbo.leflac.service.insertPriorityAfterCurrent
import app.nogarbo.leflac.service.planUpNextSchedule
import app.nogarbo.leflac.service.playbackPool
import app.nogarbo.leflac.service.queuePool
import app.nogarbo.leflac.service.toPlaybackMediaItem
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch

class PlaybackViewModel(application: Application) : AndroidViewModel(application) {

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying = _isPlaying.asStateFlow()

    private val _mediaMetadata = MutableStateFlow(MediaMetadata.EMPTY)
    val mediaMetadata = _mediaMetadata.asStateFlow()

    private val prefs = application.getSharedPreferences("flac_prefs", android.content.Context.MODE_PRIVATE)

    private val _isShuffleEnabled = MutableStateFlow(prefs.getBoolean("is_shuffle", false))
    val isShuffleEnabled = _isShuffleEnabled.asStateFlow()

    private val _duration = MutableStateFlow(0L)
    val duration = _duration.asStateFlow()

    private val _position = MutableStateFlow(0L)
    val position = _position.asStateFlow()

    private val _currentMediaId = MutableStateFlow<String?>(null)
    val currentMediaId = _currentMediaId.asStateFlow()

    /** Service-fed effective future: held priority items plus ORDER/RNG rail. */
    val upNext = app.nogarbo.leflac.service.PlaybackBus.upNext.asStateFlow()

    // WORKOUT SESSION: the generated rail stays inside one qualified mode.
    private val _workoutMode = MutableStateFlow<app.nogarbo.leflac.data.WorkoutMode?>(null)
    val workoutMode = _workoutMode.asStateFlow()
    // SHELF SESSION: playing from a named shelf (HOT) fences the rail to the
    // rows that shelf showed, the same way a workout fences it to a profile.
    data class RailFence(val label: String, val mediaIds: List<String>)
    private val _railFence = MutableStateFlow<RailFence?>(null)
    val railFence = _railFence.asStateFlow()
    private var workoutLibraryTracks: List<app.nogarbo.leflac.data.AudioTrack> = emptyList()
    private var playSelectionJob: kotlinx.coroutines.Job? = null
    val gymMode = _workoutMode
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun startWorkout(mode: app.nogarbo.leflac.data.WorkoutMode) {
        _railFence.value = null
        _workoutMode.value = mode
    }

    fun setGymMode(on: Boolean) {
        if (!on) {
            _workoutMode.value = null
            _railFence.value = null
            val current = workoutLibraryTracks.firstOrNull {
                it.uri.toString() == _currentMediaId.value
            }
            if (current != null) {
                val playlist = if (_isShuffleEnabled.value) {
                    generateSmartQueue(workoutLibraryTracks, current)
                } else {
                    playbackPool(workoutLibraryTracks, current)
                }
                updateQueueInternal(playlist, playlist.indexOf(current).coerceAtLeast(0))
            }
        } else if (_workoutMode.value == null) {
            _workoutMode.value = app.nogarbo.leflac.data.WorkoutMode.WEIGHTS
        }
    }
    
    // Alias kept for call-site stability; the bus itself now lives with
    // playback (see service/PlaybackBus) and is fed by AudioService.
    object VisualizerBus {
        val spectrum get() = app.nogarbo.leflac.service.PlaybackBus.spectrum
        val mixProgress get() = app.nogarbo.leflac.service.PlaybackBus.mixProgress
        val mixHeat get() = app.nogarbo.leflac.service.PlaybackBus.mixHeat
        val isPlaying get() = app.nogarbo.leflac.service.PlaybackBus.isPlaying
    }
    
    val spectrum = VisualizerBus.spectrum.asStateFlow()
    val mixHeat = VisualizerBus.mixHeat.asStateFlow()

    private var mediaController: MediaController? = null

    init {
        initializeController()
        startPositionUpdater()
        observeWorkoutProfileUpdates()
    }

    private fun observeWorkoutProfileUpdates() {
        viewModelScope.launch {
            app.nogarbo.leflac.data.TrackProfileStore.revision
                .drop(1)
                .conflate()
                .collect {
                    val requestedMode = _workoutMode.value ?: return@collect
                    val requestedTracks = workoutLibraryTracks
                    if (requestedTracks.isEmpty()) return@collect
                    val requestedMediaId = _currentMediaId.value ?: return@collect
                    val current = requestedTracks.firstOrNull {
                        it.uri.toString() == requestedMediaId
                    } ?: return@collect
                    if (isMixTrack(current)) return@collect
                    val refreshed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        generateSmartQueue(requestedTracks, current)
                    }
                    if (_workoutMode.value == requestedMode &&
                        _currentMediaId.value == requestedMediaId
                    ) {
                        refreshWorkoutFuture(refreshed)
                    }
                    // New profiles join a live session promptly, but a large
                    // upgrade sweep cannot trigger a full-library rebuild for
                    // every individual track.
                    delay(10_000L)
                }
        }
    }

    private fun initializeController() {
        viewModelScope.launch {
            val sessionToken = SessionToken(
                getApplication(),
                ComponentName(getApplication(), AudioService::class.java)
            )
            
            try {
                val controller = MediaController.Builder(getApplication(), sessionToken)
                    .buildAsync()
                    .await()
                
                mediaController = controller
                setupPlayerListener(controller)
                
                // Initial Sync
                updateState(controller)
                
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun updateState(player: Player) {
        _isPlaying.value = player.isPlaying
        VisualizerBus.isPlaying.value = player.isPlaying
        // Decouple from native shuffle since we use custom Smart Shuffle
        // _isShuffleEnabled.value = player.shuffleModeEnabled
        val oldId = _currentMediaId.value
        _mediaMetadata.value = player.mediaMetadata
        _duration.value = player.duration.coerceAtLeast(0)
        _position.value = player.currentPosition.coerceAtLeast(0)
        
        player.currentMediaItem?.let {
            _currentMediaId.value = it.mediaId
            if (it.mediaId != oldId) {
                 it.localConfiguration?.uri?.let { uri -> analyzeTrack(uri) }
            }
        }
    }

    private fun setupPlayerListener(player: Player) {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _isPlaying.value = isPlaying
                VisualizerBus.isPlaying.value = isPlaying
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                _mediaMetadata.value = mediaMetadata
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    _duration.value = player.duration.coerceAtLeast(0)
                    analysisTimeline?.let(::updateTimelineFromFrames)
                }
            }

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                 _duration.value = player.duration.coerceAtLeast(0)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                _currentMediaId.value = mediaItem?.mediaId
                _duration.value = player.duration.coerceAtLeast(0)
                _spectralHistory.value = emptyList() // Reset history for new track
                _cuePoints.value = emptyList()
                
                // Trigger Analysis
                mediaItem?.localConfiguration?.uri?.let { uri -> analyzeTrack(uri) }
                
                // Dynamically generate and set LCD artwork
                if (mediaItem != null) {
                    generateAndSetArtwork(player, mediaItem)
                }
            }
            
            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                // Ignore native shuffle mode changes to preserve our UI state
            }
            
            override fun onEvents(player: Player, events: Player.Events) {
                // updates
            }
        })
    }

    // --- Analysis ---
    private var analysisJob: kotlinx.coroutines.Job? = null
    // Raw frames for visualization lookup
    private var analysisTimeline: List<app.nogarbo.leflac.service.AudioTrackAnalyzer.AnalysisFrame>? = null
    
    // We observe the repository
    private val repository by lazy { app.nogarbo.leflac.data.repository.AnalysisRepository.getInstance(getApplication()) }

    private val _fullTimeline = MutableStateFlow<List<SpectralPoint>>(emptyList())
    val fullTimeline = _fullTimeline.asStateFlow()

    // Track-boundary cue points inside long mixes (ms positions)
    private val _cuePoints = MutableStateFlow<List<Long>>(emptyList())
    val cuePoints = _cuePoints.asStateFlow()

    // 0..1 ramp over the 10s before the next epic segment: the UI knows
    // the drop is coming and holds its breath.
    private val _dropTension = MutableStateFlow(0f)
    val dropTension = _dropTension.asStateFlow()

    private val _isAnalysisComplete = MutableStateFlow(false)

    // 0..1 fraction of the track covered by analysis frames (1 = done)
    private val _analysisProgress = MutableStateFlow(1f)
    val analysisProgress = _analysisProgress.asStateFlow()

    // Trigger analysis when track changes
    private fun analyzeTrack(uri: android.net.Uri) {
        // Cancel previous job
        analysisJob?.cancel()
        
        // Reset State
        analysisTimeline = null
        _fullTimeline.value = emptyList()
        _isAnalysisComplete.value = false
        _analysisProgress.value = 0f
        
        analysisJob = viewModelScope.launch {
            try {
                repository.analyzeNowPlaying(uri, forceRegenerate = false)
                    .flowOn(kotlinx.coroutines.Dispatchers.IO)
                    .collect { frames ->
                        // Store Raw Frames for Viz
                        analysisTimeline = frames
                        
                        // Update UI
                        updateTimelineFromFrames(frames)
                        
                        _isAnalysisComplete.value = true
                    }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Track changed mid-analysis: the new track owns the progress
                // state now, so a cancelled sweep must not stamp FAILED on it.
                throw e
            } catch (e: Exception) {
                android.util.Log.e("FLAC_VM", "Analysis flow error", e)
                _analysisProgress.value = -1f // surfaced as ANALYSIS FAILED
            }
        }
    }

    fun regenerateCurrentTrack() {
        val currentUri = mediaController?.currentMediaItem?.localConfiguration?.uri
        if (currentUri != null) {
            android.util.Log.i("FLAC_VM", "Force Regenerating Cache for $currentUri")
             // Cancel previous job
            analysisJob?.cancel()
            
            // Reset State
            analysisTimeline = null
            _fullTimeline.value = emptyList()
            _isAnalysisComplete.value = false
            
            analysisJob = viewModelScope.launch {
                try {
                    repository.analyzeNowPlaying(currentUri, forceRegenerate = true)
                        .flowOn(kotlinx.coroutines.Dispatchers.IO)
                        .collect { frames ->
                            analysisTimeline = frames
                            updateTimelineFromFrames(frames)
                            _isAnalysisComplete.value = true
                        }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.e("FLAC_VM", "Analysis flow error", e)
                }
            }
        }
    }

    private fun updateTimelineFromFrames(frames: List<app.nogarbo.leflac.service.AudioTrackAnalyzer.AnalysisFrame>) {
        if (frames.isEmpty()) return
        run {
            val dur = _duration.value
            _analysisProgress.value =
                if (dur > 0) (frames.last().timestampMs.toFloat() / dur).coerceIn(0f, 1f) else 1f
        }
        
        // Use Duration from Player if avail, else estimate from frames
        val durationMs = _duration.value.coerceAtLeast(frames.last().timestampMs)
        val validDuration = if (durationMs > 0) durationMs else 1L
        
        val points = frames.map { frame ->
            SpectralPoint(
                relativePos = frame.timestampMs.toFloat() / validDuration.toFloat(),
                bass = frame.state.bass,
                mid = frame.state.mid,
                treble = frame.state.treble,
                isDramatic = frame.state.isDramatic
            )
        }
        _fullTimeline.value = points

        // Mixes: publish/install only a near-final cue map. Partial analysis
        // otherwise changes the top peaks repeatedly and corrupts segment stats.
        val playerDurationMs = _duration.value
        val cueMapReady = app.nogarbo.leflac.data.isMixCueMapReady(
            durationMs = playerDurationMs,
            mixDurationThresholdMs = MIX_DURATION_THRESHOLD_MS,
            analysisProgress = _analysisProgress.value
        )
        val cueMap = if (cueMapReady) {
            extractCuePoints(frames)
        } else {
            emptyList()
        }
        _cuePoints.value = cueMap
        // An empty *final* map is meaningful; an empty partial map is not.
        // Installing the latter would collapse provisional 30-second listening
        // buckets into one whole-mix segment before real cues are available.
        if (cueMapReady) {
            _currentMediaId.value?.let { mediaId ->
                app.nogarbo.leflac.service.AudioService.instance
                    ?.installMixCueMap(mediaId, playerDurationMs, cueMap)
            }
        }
    }

    /**
     * Track boundaries inside a DJ set show up as strong positive spectral
     * change. Take novelty peaks at least [minSpacingMs] apart, strongest
     * first, capped to a sane count.
     */
    private fun extractCuePoints(
        frames: List<app.nogarbo.leflac.service.AudioTrackAnalyzer.AnalysisFrame>,
        minSpacingMs: Long = 90_000L,
        maxCues: Int = 40
    ): List<Long> {
        val n = frames.size
        if (n < 10) return emptyList()
        val novelty = FloatArray(n)
        for (i in 1 until n) {
            val a = frames[i - 1].state
            val b = frames[i].state
            novelty[i] = maxOf(b.kick - a.kick, 0f) + maxOf(b.snare - a.snare, 0f) +
                maxOf(b.cymbals - a.cymbals, 0f) + maxOf(b.vocal - a.vocal, 0f) +
                maxOf(b.synth - a.synth, 0f) + maxOf(b.bassGuitar - a.bassGuitar, 0f)
        }
        val sortedNovelty = novelty.clone().also(FloatArray::sort)
        val median = sortedNovelty[sortedNovelty.size / 2]
        val deviations = FloatArray(n) { kotlin.math.abs(novelty[it] - median) }
            .also(FloatArray::sort)
        val mad = deviations[deviations.size / 2]
        val p90 = sortedNovelty[(sortedNovelty.lastIndex * 0.90f).toInt()]
        val threshold = maxOf(0.12f, median + 3f * mad, p90 * 0.75f)
        val candidates = (2 until n - 1)
            .filter { index ->
                novelty[index] >= threshold &&
                    novelty[index] > novelty[index - 1] &&
                    novelty[index] >= novelty[index + 1]
            }
            .sortedByDescending { novelty[it] }
        val chosen = mutableListOf<Long>()
        for (idx in candidates) {
            if (chosen.size >= maxCues) break
            val t = frames[idx].timestampMs
            if (t < 30_000L) continue // ignore the intro
            if (chosen.all { kotlin.math.abs(it - t) >= minSpacingMs }) chosen.add(t)
        }
        return chosen.sorted()
    }

    private var lastSeekTime = 0L

    data class SpectralPoint(
        val relativePos: Float,
        val bass: Float,
        val mid: Float,
        val treble: Float,
        val isDramatic: Boolean
    )

    private val _spectralHistory = MutableStateFlow<List<SpectralPoint>>(emptyList())
    val spectralHistory = _spectralHistory.asStateFlow()

    private fun startPositionUpdater() {
        viewModelScope.launch {
            while (true) {
                val controller = mediaController
                val timeSinceSeek = System.currentTimeMillis() - lastSeekTime
                
                if (controller != null && controller.isPlaying) {
                     val pos = (app.nogarbo.leflac.service.AudioService.instance?.outputs?.remotePositionMs()
                         ?: controller.currentPosition).coerceAtLeast(0)

                     // Pre-drop tension: ramp up during the 10s before the
                     // next epic segment begins (0 while inside one).
                     run {
                         val timelinePts = _fullTimeline.value
                         val dur = _duration.value
                         var tension = 0f
                         if (timelinePts.isNotEmpty() && dur > 0) {
                             val rel = pos.toFloat() / dur
                             var idx = timelinePts.binarySearchBy(rel) { it.relativePos }
                             if (idx < 0) idx = -idx - 1
                             val inside = timelinePts.getOrNull(idx)?.isDramatic == true
                             if (!inside) {
                                 var j = idx
                                 while (j < timelinePts.size && !timelinePts[j].isDramatic) j++
                                 if (j < timelinePts.size) {
                                     val msToDrop = (timelinePts[j].relativePos - rel) * dur
                                     if (msToDrop in 0f..10_000f) tension = 1f - msToDrop / 10_000f
                                 }
                             }
                         }
                         _dropTension.value = tension
                     }

                     if (timeSinceSeek > 2000) {
                        _position.value = pos
                     }
                     
                     // PRE-ANALYSIS INTERPOLATION
                     val timeline = analysisTimeline
                     if (timeline != null) {
                         // Find frame at current position
                         // Simple linear scan / binary search is fast enough for <10k frames
                         val frame = timeline.minByOrNull { kotlin.math.abs(it.timestampMs - pos) }
                         
                         if (frame != null) {
                             // Push to Bus
                             // Removed Drama Gating: Show partial results live since they now use look-ahead
                             VisualizerBus.spectrum.value = frame.state
                         }
                     }
                     
                     // History Tracking for Visualization
                     val spec = VisualizerBus.spectrum.value
                     val duration = controller.duration
                     if (duration > 0) {
                         val relativePos = pos.toFloat() / duration.toFloat()
                         val currentList = _spectralHistory.value.toMutableList()
                         
                         val totalEnergy = spec.bass + spec.mid + spec.treble
                         val hasEnergy = totalEnergy > 0.1f
                         
                         if (hasEnergy && (currentList.isEmpty() || kotlin.math.abs(currentList.last().relativePos - relativePos) > 0.005f)) {
                             currentList.add(SpectralPoint(
                                 relativePos = relativePos,
                                 bass = spec.bass,
                                 mid = spec.mid,
                                 treble = spec.treble,
                                 isDramatic = spec.isDramatic
                             ))
                             _spectralHistory.value = currentList
                         }
                     }
                }
                
                delay(30) // 30fps update
            }
        }
    }

    fun togglePlayPause() {
        if (mediaController?.isPlaying == true) app.nogarbo.leflac.util.MachineVoice.thunk()
        mediaController?.let {
            if (it.isPlaying) {
                it.pause()
            } else {
                it.play()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        lastSeekTime = System.currentTimeMillis()
        android.util.Log.d("FLAC_DEBUG", "VM: requesting seek to $positionMs")
        
        // Use Direct Singleton Access
        val service = app.nogarbo.leflac.service.AudioService.instance
        if (service != null) {
            service.forceSeek(positionMs)
        } else {
            // Fallback
            app.nogarbo.leflac.service.AudioCommandBus.triggerSeek(positionMs)
        }
        
        _position.value = positionMs // Immediate feedback
    }

    fun seekRelative(deltaMs: Long) {
        val newPos = (_position.value + deltaMs).coerceIn(0, _duration.value)
        seekTo(newPos)
    }

    fun setPlaybackSpeed(speed: Float) {
        mediaController?.setPlaybackSpeed(speed)
    }

    fun skipToNext() {
        mediaController?.seekToNext()
    }

    fun skipToPrevious() {
        mediaController?.seekToPrevious()
    }

    private fun isMixTrack(track: app.nogarbo.leflac.data.AudioTrack): Boolean =
        track.duration >= MIX_DURATION_THRESHOLD_MS

    /** Build potentially large smart/workout rails off-main, latest tap wins. */
    fun playTrackFromLibrary(
        libraryTracks: List<app.nogarbo.leflac.data.AudioTrack>,
        track: app.nogarbo.leflac.data.AudioTrack,
        shelf: RailFence? = null
    ) {
        playSelectionJob?.cancel()
        // The shelf a track is started from owns the rail: a named shelf
        // replaces any workout, and an ordinary start drops the last shelf.
        if (shelf != null) _workoutMode.value = null
        _railFence.value = shelf
        val requestedShuffle = _isShuffleEnabled.value
        playSelectionJob = viewModelScope.launch {
            val (playlist, startIndex) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val fenced = fencedRailFor(libraryTracks, track)
                when {
                    fenced != null -> fenced.items to fenced.startIndex
                    requestedShuffle -> generateSmartQueue(libraryTracks, track) to 0
                    else -> playbackPool(libraryTracks, track).let { pool ->
                        pool to pool.indexOf(track).coerceAtLeast(0)
                    }
                }
            }
            if (playlist.isEmpty()) return@launch
            val intent = android.content.Intent(
                getApplication<Application>(),
                AudioService::class.java
            ).apply {
                action = app.nogarbo.leflac.service.AudioCommandBus.ACTION_PLAY_LIST
                putParcelableArrayListExtra(
                    "URIS",
                    ArrayList<android.os.Parcelable>(playlist.map { it.uri })
                )
                putStringArrayListExtra("TITLES", ArrayList(playlist.map { it.title }))
                putStringArrayListExtra("ARTISTS", ArrayList(playlist.map { it.artist }))
                putExtra("DURATIONS", playlist.map { it.duration }.toLongArray())
                putExtra("START_INDEX", startIndex)
            }
            getApplication<Application>().startForegroundService(
                app.nogarbo.leflac.service.AudioCommandBus.authorize(intent)
            )
        }
    }

    /**
     * The rail for an active workout or shelf session, or null when playback
     * is unfenced. The visible catalog and playback share exactly this set;
     * a small set stays small and is never inflated with arbitrary songs.
     * Mixes are their own pool and are never fenced.
     */
    private fun fencedRailFor(
        libraryTracks: List<app.nogarbo.leflac.data.AudioTrack>,
        startTrack: app.nogarbo.leflac.data.AudioTrack
    ): app.nogarbo.leflac.service.FencedRail<app.nogarbo.leflac.data.AudioTrack>? {
        if (isMixTrack(startTrack)) return null
        val shelf = fencedTracks(libraryTracks) ?: return null
        workoutLibraryTracks = libraryTracks
        return app.nogarbo.leflac.service.fencedRail(
            shelf = shelf,
            start = startTrack,
            shuffle = _isShuffleEnabled.value,
            idOf = { it.uri.toString() },
            artistOf = { it.artist },
            durationOf = { it.duration }
        )
    }

    /** Songs inside the active workout profile or shelf, in their listed order. */
    private fun fencedTracks(
        libraryTracks: List<app.nogarbo.leflac.data.AudioTrack>
    ): List<app.nogarbo.leflac.data.AudioTrack>? {
        val songs = libraryTracks.filterNot(::isMixTrack)
        _workoutMode.value?.let { mode ->
            return app.nogarbo.leflac.data.workoutCandidates(
                context = getApplication<Application>(),
                tracks = songs,
                mode = mode
            ).map { it.track }
        }
        val fence = _railFence.value ?: return null
        val byId = songs.associateBy { it.uri.toString() }
        return fence.mediaIds.mapNotNull(byId::get).takeIf { it.isNotEmpty() }
    }

    private val isRailFenced: Boolean
        get() = _workoutMode.value != null || _railFence.value != null

    fun generateSmartQueue(libraryTracks: List<app.nogarbo.leflac.data.AudioTrack>, startTrack: app.nogarbo.leflac.data.AudioTrack): List<app.nogarbo.leflac.data.AudioTrack> {
        // Shuffle pools never cross: a mix start shuffles among mixes only,
        // a song start shuffles among songs only.
        val startIsMix = isMixTrack(startTrack)
        val pool = libraryTracks.filter { isMixTrack(it) == startIsMix }

        val now = System.currentTimeMillis()
        val ctx = getApplication<Application>()

        // A fenced rail starts at the tapped row; this future-only view keeps
        // the start track first for callers that rebuild around the current item.
        fencedRailFor(libraryTracks, startTrack)?.let { fenced ->
            return fenced.items.drop(fenced.startIndex)
        }

        val pool2 = pool

        // Favorites are ranked by recency-decayed hot score (plays minus
        // skips, halving every ~45 days) — or by gym drive in a session.
        val trackStats = pool2.map { track ->
            val hot = app.nogarbo.leflac.data.PlayStatsStore.hotScore(ctx, track.uri.toString(), now)
            val score = hot
            track to score.toDouble()
        }

        val sortedByPlays = trackStats.sortedByDescending { it.second }
        val topCount = (pool2.size * 0.2).toInt().coerceAtLeast(1)

        val topTracks = sortedByPlays.take(topCount)
            .filter { it.second > 0.0 }
            .map { it.first }
            
        val megaPlaylist = mutableListOf<app.nogarbo.leflac.data.AudioTrack>()
        megaPlaylist.add(startTrack)
        
        for (cycle in 0..2) {
            val baseQueue = pool2.shuffled().toMutableList()
            if (cycle == 0) {
                baseQueue.remove(startTrack)
            }
            
            var tracksSinceLastTop = 0
            var nextInsertAt = kotlin.random.Random.nextInt(5, 21)
            
            for (track in baseQueue) {
                megaPlaylist.add(track)
                tracksSinceLastTop++
                
                if (topTracks.isNotEmpty() && tracksSinceLastTop >= nextInsertAt) {
                    var chosenTopTrack: app.nogarbo.leflac.data.AudioTrack? = null
                    val candidates = topTracks.shuffled()
                    for (candidate in candidates) {
                        val last1 = megaPlaylist.lastOrNull()
                        val last2 = if (megaPlaylist.size >= 2) megaPlaylist[megaPlaylist.size - 2] else null
                        
                        val isSameTrack = candidate.uri == last1?.uri || candidate.uri == last2?.uri
                        val isSameArtist = candidate.artist.isNotBlank() && (candidate.artist == last1?.artist || candidate.artist == last2?.artist)
                        
                        if (!isSameTrack && !isSameArtist) {
                            chosenTopTrack = candidate
                            break
                        }
                    }
                    
                    if (chosenTopTrack == null) {
                         chosenTopTrack = candidates.firstOrNull { it.uri != megaPlaylist.lastOrNull()?.uri }
                    }
                    if (chosenTopTrack == null) {
                        chosenTopTrack = candidates.first()
                    }
                    
                    megaPlaylist.add(chosenTopTrack)
                    tracksSinceLastTop = 0
                    nextInsertAt = kotlin.random.Random.nextInt(5, 21)
                }
            }
        }
        return megaPlaylist
    }

    fun refreshRailSetting() {
        _isShuffleEnabled.value = prefs.getBoolean("is_shuffle", false)
    }

    fun setAutoMode(isRng: Boolean, libraryTracks: List<app.nogarbo.leflac.data.AudioTrack>) {
        if (_isShuffleEnabled.value == isRng) return
        _isShuffleEnabled.value = isRng
        prefs.edit().stamp("is_shuffle").putBoolean("is_shuffle", isRng).apply()
        
        val currentTrackId = _currentMediaId.value
        val currentTrack = libraryTracks.find { it.uri.toString() == currentTrackId } ?: libraryTracks.firstOrNull() ?: return
        
        val fenced = fencedRailFor(libraryTracks, currentTrack)
        if (fenced != null) {
            // ORDER and RNG both stay on the shelf; only the walk changes.
            updateQueueInternal(fenced.items, fenced.startIndex)
        } else if (isRng) {
            // Pool selection (mixes vs songs) happens inside generateSmartQueue.
            val playlist = generateSmartQueue(libraryTracks, currentTrack)
            updateQueueInternal(playlist, 0)
        } else {
            val playlist = playbackPool(libraryTracks, currentTrack)
            val startIndex = playlist.indexOf(currentTrack).coerceAtLeast(0)
            updateQueueInternal(playlist, startIndex)
        }
    }

    fun scheduleUpNext(
        requestedTracks: List<app.nogarbo.leflac.data.AudioTrack>,
        libraryTracks: List<app.nogarbo.leflac.data.AudioTrack>
    ): ScheduleUpNextOutcome {
        val controller = mediaController
            ?: return ScheduleUpNextOutcome(ScheduleUpNextResult.UNAVAILABLE)
        if (!controller.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) {
            return ScheduleUpNextOutcome(ScheduleUpNextResult.UNAVAILABLE)
        }

        val requested = requestedTracks.distinctBy { it.uri.toString() }
        if (requested.isEmpty()) {
            return ScheduleUpNextOutcome(ScheduleUpNextResult.ALREADY_QUEUED)
        }
        val requestedPool = requested.first().queuePool()
        if (requested.any { it.queuePool() != requestedPool }) {
            return ScheduleUpNextOutcome(ScheduleUpNextResult.WRONG_POOL)
        }

        val current = controller.currentMediaItem
        if (current == null || controller.mediaItemCount == 0) {
            val prepared = requested.mapIndexed { index, track ->
                val item = track.toPlaybackMediaItem()
                if (index == 0) item else UpNextQueue.mark(item)
            }
            controller.setMediaItems(prepared, 0, 0L)
            controller.prepare()
            return ScheduleUpNextOutcome(
                ScheduleUpNextResult.ARMED,
                changedCount = prepared.size
            )
        }

        val currentTrack = libraryTracks.firstOrNull { it.uri.toString() == current.mediaId }
        val currentPool = currentTrack?.queuePool() ?: controller.duration
            .takeIf { it > 0L }
            ?.let { if (it >= MIX_DURATION_THRESHOLD_MS) QueuePool.MIX else QueuePool.SONG }
        if (currentPool != null && currentPool != requestedPool) {
            return ScheduleUpNextOutcome(ScheduleUpNextResult.WRONG_POOL)
        }

        val timelineItems = (0 until controller.mediaItemCount).map(controller::getMediaItemAt)
        val plan = planUpNextSchedule(
            currentIndex = controller.currentMediaItemIndex,
            timelineIds = timelineItems.map(MediaItem::mediaId),
            marked = timelineItems.map(UpNextQueue::isMarked),
            requestedIds = requested.map { it.uri.toString() }
        )
        if (plan.items.isEmpty()) {
            return ScheduleUpNextOutcome(ScheduleUpNextResult.ALREADY_QUEUED)
        }

        val requestedById = requested.associateBy { it.uri.toString() }
        val markedItems = plan.items.map { planned ->
            val item = if (planned.sourceIndex == null) {
                requestedById.getValue(planned.mediaId).toPlaybackMediaItem()
            } else {
                timelineItems[planned.sourceIndex]
            }
            UpNextQueue.mark(item)
        }

        controller.addMediaItems(plan.insertionIndex, markedItems)
        return ScheduleUpNextOutcome(
            ScheduleUpNextResult.ADDED,
            changedCount = markedItems.size
        )
    }

    fun removeFromUpNext(entryId: String) {
        val controller = mediaController ?: return
        val start = (controller.currentMediaItemIndex + 1).coerceAtLeast(0)
        val index = (start until controller.mediaItemCount).firstOrNull { itemIndex ->
            UpNextQueue.occurrenceId(controller.getMediaItemAt(itemIndex), itemIndex) == entryId
        } ?: return
        controller.removeMediaItem(index)
    }

    fun clearUpNext() {
        val controller = mediaController ?: return
        UpNextQueue.pendingIndices(controller)
            .sortedDescending()
            .forEach(controller::removeMediaItem)
    }

    /** Refresh only the qualified workout future; played history stays navigable. */
    private fun refreshWorkoutFuture(
        playlist: List<app.nogarbo.leflac.data.AudioTrack>
    ) {
        val controller = mediaController ?: return
        val currentIndex = controller.currentMediaItemIndex
        val current = controller.currentMediaItem ?: return
        if (currentIndex !in 0 until controller.mediaItemCount ||
            playlist.firstOrNull()?.uri?.toString() != current.mediaId
        ) return

        val generated = playlist.map { it.toPlaybackMediaItem() }
        val rebuilt = insertPriorityAfterCurrent(
            base = generated,
            currentIndex = 0,
            priority = UpNextQueue.pendingItems(controller)
        )
        if (controller.mediaItemCount > currentIndex + 1) {
            controller.removeMediaItems(currentIndex + 1, controller.mediaItemCount)
        }
        if (rebuilt.size > 1) {
            controller.addMediaItems(currentIndex + 1, rebuilt.drop(1))
        }
    }

    private fun updateQueueInternal(playlist: List<app.nogarbo.leflac.data.AudioTrack>, startIndex: Int) {
        val controller = mediaController ?: return
        val mediaItems = playlist.map { it.toPlaybackMediaItem() }
        val priorityItems = UpNextQueue.pendingItems(controller)
        
        val playingItem = controller.currentMediaItem
        if (playingItem != null && playingItem.mediaId == mediaItems[startIndex].mediaId) {
            val rebuilt = insertPriorityAfterCurrent(
                base = mediaItems,
                currentIndex = startIndex,
                priority = priorityItems
            )
            val currentIdx = controller.currentMediaItemIndex
            
            // Remove items AFTER current
            if (controller.mediaItemCount > currentIdx + 1) {
                controller.removeMediaItems(currentIdx + 1, controller.mediaItemCount)
            }
            
            // Remove items BEFORE current
            if (currentIdx > 0) {
                controller.removeMediaItems(0, currentIdx)
            }
            
            // Now the playing item is at index 0.
            // Insert new items BEFORE current
            if (startIndex > 0) {
                controller.addMediaItems(0, rebuilt.subList(0, startIndex))
            }
            
            // Insert new items AFTER current
            if (startIndex + 1 < rebuilt.size) {
                controller.addMediaItems(startIndex + 1, rebuilt.subList(startIndex + 1, rebuilt.size))
            }
        } else {
            if (_isShuffleEnabled.value && controller.currentMediaItemIndex != -1) {
                // In shuffle mode, preserve history. Append the new track and its generated future to the current position.
                val currentIdx = controller.currentMediaItemIndex
                if (controller.mediaItemCount > currentIdx + 1) {
                    controller.removeMediaItems(currentIdx + 1, controller.mediaItemCount)
                }
                
                val baseFuture = mediaItems.subList(startIndex, mediaItems.size)
                val targetMediaId = baseFuture.firstOrNull()?.mediaId
                val preservedPriority = priorityItems.filterNot { it.mediaId == targetMediaId }
                val itemsToAdd = insertPriorityAfterCurrent(
                    base = baseFuture,
                    currentIndex = 0,
                    priority = preservedPriority
                )
                controller.addMediaItems(currentIdx + 1, itemsToAdd)
                controller.seekToNextMediaItem()
                controller.seekTo(0L) // Ensure the new track starts at the beginning
                controller.prepare()
            } else {
                // Sequential mode or first track: establish full album queue
                val targetMediaId = mediaItems.getOrNull(startIndex)?.mediaId
                val preservedPriority = priorityItems.filterNot { it.mediaId == targetMediaId }
                val rebuilt = insertPriorityAfterCurrent(
                    base = mediaItems,
                    currentIndex = startIndex,
                    priority = preservedPriority
                )
                controller.setMediaItems(rebuilt, startIndex, 0L)
                controller.prepare()
            }
        }
    }

    fun playNextSequential(libraryTracks: List<app.nogarbo.leflac.data.AudioTrack>) {
        // Inside a mix, "next" means the next track in the set
        if (_duration.value >= MIX_DURATION_THRESHOLD_MS) {
            val pos = mediaController?.currentPosition ?: 0L
            val next = _cuePoints.value.firstOrNull { it > pos + 5_000L }
            if (next != null) {
                mediaController?.seekTo(next)
                return
            }
        }
        playNextSequentialFile(libraryTracks)
    }

    fun playNextSequentialFile(libraryTracks: List<app.nogarbo.leflac.data.AudioTrack>) {
        val controller = mediaController ?: return
        val immediateIndex = controller.currentMediaItemIndex + 1
        if (immediateIndex in 0 until controller.mediaItemCount &&
            UpNextQueue.isMarked(controller.getMediaItemAt(immediateIndex))
        ) {
            controller.seekToNextMediaItem()
            return
        }
        if (isRailFenced) {
            if (controller.hasNextMediaItem()) {
                controller.seekToNextMediaItem()
            } else {
                val current = libraryTracks.firstOrNull {
                    it.uri.toString() == _currentMediaId.value
                } ?: return
                updateQueueInternal(generateSmartQueue(libraryTracks, current), 0)
                if (controller.hasNextMediaItem()) controller.seekToNextMediaItem()
            }
            return
        }
        val currentTrackId = _currentMediaId.value
        val currentTrack = libraryTracks.firstOrNull { it.uri.toString() == currentTrackId }
            ?: libraryTracks.firstOrNull()
            ?: return
        val pool = playbackPool(libraryTracks, currentTrack)
        val currentIndex = pool.indexOfFirst { it.uri.toString() == currentTrackId }
        val nextIndex = if (currentIndex != -1) (currentIndex + 1) % pool.size else 0
        val nextTrack = pool[nextIndex]
        val searchOrder = ((controller.currentMediaItemIndex + 1) until controller.mediaItemCount) +
            (0..controller.currentMediaItemIndex)
        val timelineIndex = searchOrder.firstOrNull { index ->
            !UpNextQueue.isMarked(controller.getMediaItemAt(index)) &&
                controller.getMediaItemAt(index).mediaId == nextTrack.uri.toString()
        }
        if (timelineIndex != null) controller.seekTo(timelineIndex, 0L)
        else if (_isShuffleEnabled.value) updateQueueInternal(generateSmartQueue(libraryTracks, nextTrack), 0)
        else {
            updateQueueInternal(pool, pool.indexOf(nextTrack).coerceAtLeast(0))
        }
    }

    fun playPreviousSequential(libraryTracks: List<app.nogarbo.leflac.data.AudioTrack>) {
        // Inside a mix, "previous" means the previous track in the set
        if (_duration.value >= MIX_DURATION_THRESHOLD_MS) {
            val pos = mediaController?.currentPosition ?: 0L
            val prev = _cuePoints.value.lastOrNull { it < pos - 5_000L }
            if (prev != null || pos > 10_000L) {
                mediaController?.seekTo(prev ?: 0L)
                return
            }
        }
        playPreviousSequentialFile(libraryTracks)
    }

    fun playPreviousSequentialFile(libraryTracks: List<app.nogarbo.leflac.data.AudioTrack>) {
        val controller = mediaController ?: return
        if (isRailFenced) {
            if (controller.hasPreviousMediaItem()) {
                controller.seekToPreviousMediaItem()
            } else {
                // At the head of a rebuilt workout rail there is no qualified
                // physical history. Restart the current track; never fall
                // through to the ordinary all-song pool.
                controller.seekTo(0L)
            }
            return
        }
        val currentTrackId = _currentMediaId.value
        val currentTrack = libraryTracks.firstOrNull { it.uri.toString() == currentTrackId }
            ?: libraryTracks.firstOrNull()
            ?: return
        val pool = playbackPool(libraryTracks, currentTrack)
        val currentIndex = pool.indexOfFirst { it.uri.toString() == currentTrackId }
        val prevIndex = if (currentIndex != -1) {
            if (currentIndex - 1 >= 0) currentIndex - 1 else pool.size - 1
        } else 0
        val prevTrack = pool[prevIndex]
        
        if (_isShuffleEnabled.value) {
            updateQueueInternal(generateSmartQueue(libraryTracks, prevTrack), 0)
        } else {
            updateQueueInternal(pool, prevIndex)
        }
    }

    fun playNextRandom(libraryTracks: List<app.nogarbo.leflac.data.AudioTrack>) {
        val controller = mediaController ?: return
        val immediateNext = controller.currentMediaItemIndex + 1
        if (immediateNext in 0 until controller.mediaItemCount &&
            UpNextQueue.isMarked(controller.getMediaItemAt(immediateNext))
        ) {
            controller.seekToNextMediaItem()
        } else if (_isShuffleEnabled.value) {
            // RNG rail (fenced or not): the shuffled future is already laid
            // out and shown in the NEXT ledger, so NEXT follows it.
            if (controller.hasNextMediaItem()) {
                controller.seekToNextMediaItem()
            } else {
                val currentTrack = libraryTracks.firstOrNull {
                    it.uri.toString() == _currentMediaId.value
                } ?: libraryTracks.firstOrNull() ?: return
                updateQueueInternal(generateSmartQueue(libraryTracks, currentTrack), 0)
                if (controller.hasNextMediaItem()) controller.seekToNextMediaItem()
            }
        } else if (isRailFenced && _duration.value < MIX_DURATION_THRESHOLD_MS) {
            // ORDER rail, RNG one-shot: jump to a random row of the shelf.
            val currentId = _currentMediaId.value
            val candidate = fencedTracks(libraryTracks).orEmpty()
                .filterNot { it.uri.toString() == currentId }
                .randomOrNull() ?: return
            val timelineIndex = (controller.currentMediaItemIndex + 1 until controller.mediaItemCount)
                .firstOrNull { index ->
                    !UpNextQueue.isMarked(controller.getMediaItemAt(index)) &&
                        controller.getMediaItemAt(index).mediaId == candidate.uri.toString()
                }
            if (timelineIndex != null) {
                controller.seekTo(timelineIndex, 0L)
            } else {
                val fenced = fencedRailFor(libraryTracks, candidate) ?: return
                updateQueueInternal(fenced.items, fenced.startIndex)
            }
        } else {
            val currentTrackId = _currentMediaId.value
            val currentTrack = libraryTracks.find { it.uri.toString() == currentTrackId } ?: libraryTracks.firstOrNull() ?: return

            // From a mix this picks a random mix; from a song, a random song.
            val smartQueue = generateSmartQueue(libraryTracks, currentTrack)
            val nextRandomTrack = if (smartQueue.size > 1) smartQueue[1] else currentTrack
            
            val timelineIndex = (0 until controller.mediaItemCount).firstOrNull { index ->
                index != controller.currentMediaItemIndex &&
                    controller.getMediaItemAt(index).mediaId == nextRandomTrack.uri.toString()
            }
            if (timelineIndex != null) {
                controller.seekTo(timelineIndex, 0L)
            } else if (_workoutMode.value != null) {
                updateQueueInternal(generateSmartQueue(libraryTracks, nextRandomTrack), 0)
            } else {
                val pool = playbackPool(libraryTracks, nextRandomTrack)
                updateQueueInternal(pool, pool.indexOf(nextRandomTrack).coerceAtLeast(0))
            }
        }
    }

    fun refreshCarArtwork() {
        val controller = mediaController ?: return
        val item = controller.currentMediaItem ?: return
        generateAndSetArtwork(controller, item, force = true)
    }

    private fun generateAndSetArtwork(player: Player, mediaItem: MediaItem, force: Boolean = false) {
        if (!force && mediaItem.mediaMetadata.artworkData != null) return // Already set, prevent loops
        
        val trackTitle = mediaItem.mediaMetadata.title?.toString() ?: "Unknown"
        val trackArtist = mediaItem.mediaMetadata.artist?.toString() ?: "Unknown"

        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val context = getApplication<Application>()
            val scheme = app.nogarbo.leflac.data.AndroidAutoVisualScheme.read(context)
            val isPocket = scheme == app.nogarbo.leflac.data.AndroidAutoVisualScheme.POCKET
            val backgroundColor = android.graphics.Color.parseColor(if (isPocket) "#8B9B74" else "#F3F0E6")
            val gridColor = android.graphics.Color.parseColor(if (isPocket) "#7A8B60" else "#E0DED5")
            val inkColor = android.graphics.Color.parseColor(if (isPocket) "#1A2F1A" else "#333333")
            val titleColor = android.graphics.Color.parseColor(if (isPocket) "#1A2F1A" else "#FF4400")
            val secondaryColor = android.graphics.Color.parseColor(if (isPocket) "#1A2F1A" else "#008B8B")
            
            // 16:9 ratio, wide enough to allow good text scaling
            val width = 1024
            val height = 576 
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            
            // Aged GameBoy LCD flat background color
            canvas.drawColor(backgroundColor)

            // LCD Pixel Grid Pattern
            val gridPaint = Paint().apply {
                color = gridColor
                strokeWidth = 2f
            }
            val gridSize = 8f
            var xPos = 0f
            while (xPos < width) {
                canvas.drawLine(xPos, 0f, xPos, height.toFloat(), gridPaint)
                xPos += gridSize
            }
            var yPos = 0f
            while (yPos < height) {
                canvas.drawLine(0f, yPos, width.toFloat(), yPos, gridPaint)
                yPos += gridSize
            }

            // Subtle Screen Bleed / Vignette
            val vignettePaint = Paint().apply {
                shader = android.graphics.RadialGradient(
                    width / 2f, height / 2f, width * 0.8f,
                    intArrayOf(
                        android.graphics.Color.TRANSPARENT,
                        if (isPocket) android.graphics.Color.parseColor("#331A2F1A")
                        else android.graphics.Color.parseColor("#22000000")
                    ),
                    null,
                    android.graphics.Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), vignettePaint)

            // Load the downloaded pixel font
            val pixelTypeface = try {
                androidx.core.content.res.ResourcesCompat.getFont(context, R.font.lcd_font) ?: Typeface.MONOSPACE
            } catch (e: Exception) {
                Typeface.MONOSPACE
            }

            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = inkColor
                typeface = pixelTypeface
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
                // Subtle LCD ghosting / glass reflection
                setShadowLayer(
                    6f,
                    2f,
                    2f,
                    if (isPocket) android.graphics.Color.parseColor("#441A2F1A")
                    else android.graphics.Color.parseColor("#33000000")
                )
            }

            val centerX = width / 2f
            var centerY = height / 2f
            val padding = width * 0.1f // 10% padding
            val maxTextWidth = width - (padding * 2)

            // Draw rail indicator if RNG is latched.
            if (_isShuffleEnabled.value) {
                paint.color = secondaryColor
                paint.textSize = height * 0.08f
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText("[ RAIL RNG ]", centerX, padding, paint)
            }
            
            // Dynamic Font Sizing for Title
            paint.color = titleColor
            var titleSize = height * 0.20f
            paint.textSize = titleSize
            while (paint.measureText(trackTitle) > maxTextWidth && titleSize > 20f) {
                titleSize -= 2f
                paint.textSize = titleSize
            }
            
            // Draw Title
            canvas.drawText(trackTitle, centerX, centerY, paint)
            
            // Dynamic Font Sizing for Artist
            paint.color = secondaryColor
            paint.isFakeBoldText = false
            var artistSize = height * 0.12f
            paint.textSize = artistSize
            while (paint.measureText(trackArtist) > maxTextWidth && artistSize > 16f) {
                artistSize -= 2f
                paint.textSize = artistSize
            }
            
            // Draw Artist below Title
            centerY += height * 0.15f
            canvas.drawText(trackArtist, centerX, centerY, paint)

            val outputStream = ByteArrayOutputStream()
            // PNG compression is fine here as it's fully programmatic and has very few colors
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
            val artworkData = outputStream.toByteArray()
            bitmap.recycle()

            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                // Double check if the item is still the current one before replacing
                if (player.currentMediaItem?.mediaId == mediaItem.mediaId) {
                    val newMetadata = mediaItem.mediaMetadata.buildUpon()
                        .setArtworkData(artworkData, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                        .build()
                    val newItem = mediaItem.buildUpon().setMediaMetadata(newMetadata).build()
                    
                    val currentIdx = player.currentMediaItemIndex
                    if (currentIdx != -1) {
                        player.replaceMediaItem(currentIdx, newItem)
                    }
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        mediaController?.release()
    }

    companion object {
        // Tracks at or above 20 minutes are treated as mixes (must match LibraryViewModel's MIX_THRESHOLD).
        const val MIX_DURATION_THRESHOLD_MS = 1_200_000L
    }
}
