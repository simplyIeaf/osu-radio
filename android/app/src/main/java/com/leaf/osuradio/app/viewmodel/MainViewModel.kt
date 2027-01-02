package com.leaf.osuradio.viewmodel

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.CancellationException
import coil.request.ImageRequest
import coil.imageLoader
import android.os.SystemClock
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.leaf.osuradio.BuildConfig
import com.leaf.osuradio.data.AppSettings
import com.leaf.osuradio.data.ModSettings
import com.leaf.osuradio.data.NerinyanBeatmapSet
import com.leaf.osuradio.data.Playlist
import com.leaf.osuradio.data.RepeatMode
import com.leaf.osuradio.data.Song
import com.leaf.osuradio.data.SongMod
import com.leaf.osuradio.network.NerinyanApi
import com.leaf.osuradio.service.MusicService
import com.leaf.osuradio.utils.ConfigManager
import com.leaf.osuradio.utils.DownloadManager
import com.leaf.osuradio.utils.DownloadTask
import com.leaf.osuradio.utils.Logger
import com.leaf.osuradio.utils.OszImporter
import com.leaf.osuradio.utils.SongScanner
import com.leaf.osuradio.utils.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random
import java.io.File
import java.util.UUID

data class UpdatePrompt(val latestVersion: String, val apkUrl: String)

data class ReleaseNotesPrompt(val version: String, val notes: String)

private const val MIN_LOADING_MS = 5_000L
private const val PLAYER_TIMEOUT_MS = 10_000L
private const val MAX_PRELOADED_COVERS = 300
private const val COVER_SIZE_PX = 200

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val TAG = "MainViewModel"

    private val _songs            = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs.asStateFlow()

    private val _currentSong      = MutableStateFlow<Song?>(null)
    val currentSong: StateFlow<Song?> = _currentSong.asStateFlow()

    private val _isPlaying        = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _currentPositionMs = MutableStateFlow(0L)
    val currentPositionMs: StateFlow<Long> = _currentPositionMs.asStateFlow()

    private val _settings         = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private val _playlists        = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val _modSettings      = MutableStateFlow(loadModSettings())
    val modSettings: StateFlow<ModSettings> = _modSettings.asStateFlow()

    private val _isLoading        = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _loadingMessage   = MutableStateFlow("Starting osu!radio...")
    val loadingMessage: StateFlow<String> = _loadingMessage.asStateFlow()

    private val _loadingProgress  = MutableStateFlow(0f)
    val loadingProgress: StateFlow<Float> = _loadingProgress.asStateFlow()
    private var loadingJob: Job? = null

    private val _searchQuery      = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _queue            = MutableStateFlow<List<Song>>(emptyList())
    val queue: StateFlow<List<Song>> = _queue.asStateFlow()

    private val _updatePrompt     = MutableStateFlow<UpdatePrompt?>(null)
    val updatePrompt: StateFlow<UpdatePrompt?> = _updatePrompt.asStateFlow()

    private val _updateDownloading = MutableStateFlow(false)
    val updateDownloading: StateFlow<Boolean> = _updateDownloading.asStateFlow()

    private val _updateDownloadProgress = MutableStateFlow(0)
    val updateDownloadProgress: StateFlow<Int> = _updateDownloadProgress.asStateFlow()

    private val _releaseNotes = MutableStateFlow<ReleaseNotesPrompt?>(null)
    val releaseNotes: StateFlow<ReleaseNotesPrompt?> = _releaseNotes.asStateFlow()

    private val _updateFailed     = MutableStateFlow(false)
    val updateFailed: StateFlow<Boolean> = _updateFailed.asStateFlow()

    private val _sleepTimerEndAtMs = MutableStateFlow<Long?>(null)
    val sleepTimerEndAtMs: StateFlow<Long?> = _sleepTimerEndAtMs.asStateFlow()
    private var sleepTimerJob: Job? = null

    private val _isSyncing        = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val downloadManager: DownloadManager by lazy {
        DownloadManager(getApplication()) { song ->
            // DownloadManager runs its workers on Dispatchers.IO, but merging a song pushes
            // the queue to ExoPlayer, which must only be touched on the main thread.
            viewModelScope.launch(Dispatchers.Main) { mergeSong(song) }
        }
    }

    private val _downloadSearchQuery  = MutableStateFlow("")
    val downloadSearchQuery: StateFlow<String> = _downloadSearchQuery.asStateFlow()

    private val _downloadSortOption   = MutableStateFlow(NerinyanApi.SortOption.DEFAULT)
    val downloadSortOption: StateFlow<NerinyanApi.SortOption> = _downloadSortOption.asStateFlow()

    private val _downloadStatusOption = MutableStateFlow(NerinyanApi.StatusOption.ALL)
    val downloadStatusOption: StateFlow<NerinyanApi.StatusOption> = _downloadStatusOption.asStateFlow()

    private val _downloadResults  = MutableStateFlow<List<NerinyanBeatmapSet>>(emptyList())
    val downloadResults: StateFlow<List<NerinyanBeatmapSet>> = _downloadResults.asStateFlow()

    private val _downloadLoading  = MutableStateFlow(false)
    val downloadLoading: StateFlow<Boolean> = _downloadLoading.asStateFlow()

    val downloadTasks: StateFlow<List<DownloadTask>> = downloadManager.downloads
    val queuedDownloadIds: StateFlow<Set<Long>> = downloadManager.queuedIds

    private var downloadPage       = 0
    private var downloadHasMore    = true
    private var downloadSearchJob: Job? = null

    private var musicService: MusicService? = null
    private var serviceBound = false
    private var positionUpdaterJob: Job? = null

    private var playbackRestored = false

    private val playbackPrefs: android.content.SharedPreferences
        get() = getApplication<Application>().getSharedPreferences(
            "osu_radio_playback", Context.MODE_PRIVATE
        )

    // ── Player listener attached directly to ExoPlayer ────────────────────────
    private val playbackListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _isPlaying.value = isPlaying
        }
        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) {
                _isPlaying.value = false
                handleQueueEnded()
            }
        }
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (mediaItem != null) {
                val song = _queue.value.find { it.id == mediaItem.mediaId }
                if (song != null) {
                    _currentSong.value = song
                }
            }
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            musicService = (binder as? MusicService.LocalBinder)?.getService()
            serviceBound = true
            val service = musicService ?: return

            // Wire all settings into the freshly-connected service
            service.setTransition(_settings.value.audioTransition)
            service.setShuffleMode(false)
            service.setRepeatMode(_settings.value.repeat)
            service.applyEqualizerSettings(_settings.value.equalizerSettings)
            service.applyLoudnessSettings(
                _settings.value.loudnessNormalization,
                _settings.value.loudnessGainDb
            )
            service.setDiscordRichPresenceEnabled(_settings.value.discordRichPresence)

            if (service.appliedMod != _modSettings.value) {
                service.applyMod(_modSettings.value, service.getPlayer().currentPosition)
            }

            service.onModesChanged = {
                _settings.value = ConfigManager.getSettings()
                _queue.value = service.allSongs
            }
            service.refreshModeButtons()

            // Attach listener and push current queue
            service.getPlayer().addListener(playbackListener)
            if (_queue.value.isNotEmpty()) pushQueueToPlayer()
            startPositionUpdater()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            musicService?.getPlayer()?.removeListener(playbackListener)
            musicService = null
            serviceBound = false
        }
    }

    override fun onCleared() {
        unbindMusicService()
        sleepTimerJob?.cancel()
        downloadManager.release()
        super.onCleared()
    }

    // ── Service binding ───────────────────────────────────────────────────────

    fun bindMusicService() {
        val context = getApplication<Application>()
        val intent = Intent(context, MusicService::class.java)
        context.startService(intent)
        if (!serviceBound) {
            serviceBound = context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }
    }

    private fun unbindMusicService() {
        if (serviceBound) {
            musicService?.getPlayer()?.removeListener(playbackListener)
            musicService?.onModesChanged = null
            getApplication<Application>().unbindService(serviceConnection)
            serviceBound = false
        }
        positionUpdaterJob?.cancel()
        musicService = null
    }

    // ── Queue helpers ─────────────────────────────────────────────────────────

    /** Sends the current _queue to the ExoPlayer inside the service. */
    private fun pushQueueToPlayer() {
        val service = musicService ?: return
        if (playbackRestored) {
            service.setQueue(_queue.value)
        } else if (_queue.value.isNotEmpty()) {
            playbackRestored = true
            restorePlayback(service)
        }
    }

    private fun setQueueAndPush(songs: List<Song>) {
        _queue.value = songs
        pushQueueToPlayer()
    }

    private fun restorePlayback(service: MusicService) {
        val player = service.getPlayer()
        val songs = _queue.value
        if (player.mediaItemCount > 0) {
            val byId = songs.associateBy { it.id }
            val active = (0 until player.mediaItemCount).mapNotNull { byId[player.getMediaItemAt(it).mediaId] }
            val activeIds = active.map { it.id }.toSet()
            val ordered = active + songs.filter { it.id !in activeIds }
            val index = ordered.indexOfFirst { it.id == player.currentMediaItem?.mediaId }
            _queue.value = ordered
            if (index >= 0) {
                _currentSong.value = ordered[index]
                _currentPositionMs.value = player.currentPosition
                _isPlaying.value = player.isPlaying
                if (ordered.size != player.mediaItemCount) {
                    service.setQueuePreservingPosition(ordered, index, player.currentPosition)
                } else {
                    service.allSongs = ordered
                }
                return
            }
        }
        val lastId = playbackPrefs.getString("last_song_id", null)
        val index = _queue.value.indexOfFirst { it.id == lastId }
        if (index < 0) {
            service.setQueue(_queue.value)
            return
        }
        val song = _queue.value[index]
        val saved = playbackPrefs.getLong("last_position_ms", 0L)
        val position = if (song.duration <= 0L || saved < song.duration - 1_000L) saved else 0L
        _currentSong.value = song
        _currentPositionMs.value = position
        service.setQueuePreservingPosition(_queue.value, index, position)
    }

    /**
     * Playback reached the end of the queue while repeat is off.
     * Never stop: reshuffle and continue (shuffle) or wrap around to the first
     * track (normal), so the music keeps playing until the user pauses.
     */
    private fun handleQueueEnded() {
        if (_settings.value.repeat != RepeatMode.NONE) return
        val songs = _queue.value
        val service = musicService ?: return
        if (songs.isEmpty()) return
        if (_settings.value.shuffle) {
            setQueueAndPush(songs.shuffled())
        }
        _isPlaying.value = true
        service.playAtIndex(0)
    }

    // ── Initialisation ────────────────────────────────────────────────────────

    fun initialize(context: Context) {
        if (!_isLoading.value || loadingJob?.isActive == true) return
        loadingJob = viewModelScope.launch(Dispatchers.IO) {
            val startedAt = SystemClock.elapsedRealtime()
            var ceiling = 0f
            var target = 0f
            fun report(value: Float) {
                target = value
            }
            val ticker = launch {
                while (isActive) {
                    val paced = (SystemClock.elapsedRealtime() - startedAt) / MIN_LOADING_MS.toFloat()
                    ceiling = minOf(target, paced * 0.98f).coerceAtLeast(ceiling)
                    _loadingProgress.value = ceiling
                    delay(100L)
                }
            }
            var loaded = false
            try {
                val osuRadioDir = SongScanner.getOsuRadioDir()
                Logger.init(osuRadioDir)
                ConfigManager.init(osuRadioDir)

                _loadingMessage.value = "Loading your settings..."
                report(0.1f)
                withContext(Dispatchers.Main) {
                    _settings.value = ConfigManager.getSettings()
                    _playlists.value = ConfigManager.getPlaylists()
                    musicService?.refreshModeButtons()
                }

                _loadingMessage.value = "Loading your library..."
                report(0.25f)
                val existingSongs = SongScanner.loadAlreadyScannedSongs(context)
                report(0.5f)
                val newSongs: List<Song>
                if (_settings.value.syncWithOsuDroid) {
                    _loadingMessage.value = "Syncing with osu!droid..."
                    var syncProgress = 0.5f
                    newSongs = SongScanner.scanAndCopySongs(context) { progress ->
                        _loadingMessage.value = progress
                        syncProgress += (0.65f - syncProgress) * 0.02f
                        report(syncProgress)
                    }
                } else {
                    newSongs = emptyList()
                }

                val allSongsMap = mutableMapOf<String, Song>()
                existingSongs.forEach { allSongsMap[it.id] = it }
                newSongs.forEach { allSongsMap[it.id] = it }
                val allSongs = allSongsMap.values.toList().sortedBy { it.artist }

                _loadingMessage.value = "Loading cover art..."
                report(0.65f)
                preloadCovers(context, allSongs) { fraction -> report(0.65f + 0.25f * fraction) }

                _loadingMessage.value = "Preparing your player..."
                withContext(Dispatchers.Main) {
                    _songs.value = allSongs
                    setQueueAndPush(allSongs)
                }
                report(0.92f)
                withTimeoutOrNull(PLAYER_TIMEOUT_MS) {
                    while (musicService == null) delay(50L)
                }
                loaded = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.error(TAG, "Initialization failed", e)
            }
            report(1f)
            delay((MIN_LOADING_MS - (SystemClock.elapsedRealtime() - startedAt)).coerceAtLeast(0L))
            ticker.cancelAndJoin()
            _loadingProgress.value = 1f
            delay(350L)
            withContext(Dispatchers.Main) {
                _isLoading.value = false
                if (loaded) checkAppUpdated(context)
            }
            if (loaded && _settings.value.autoCheckUpdates) checkForUpdate(context)
        }
    }

    private suspend fun preloadCovers(context: Context, songs: List<Song>, onProgress: (Float) -> Unit) {
        val covers = songs.mapNotNull { it.imagePath }.distinct().take(MAX_PRELOADED_COVERS)
        var done = 0
        covers.chunked(8).forEach { chunk ->
            coroutineScope {
                chunk.map { path ->
                    async {
                        context.imageLoader.execute(
                            ImageRequest.Builder(context).data(path).size(COVER_SIZE_PX).build()
                        )
                    }
                }.awaitAll()
            }
            done += chunk.size
            onProgress(done.toFloat() / covers.size)
        }
    }

    fun syncSongs(context: Context) {
        if (_isSyncing.value) return
        viewModelScope.launch(Dispatchers.IO) {
            withContext(Dispatchers.Main) { _isSyncing.value = true }
            try {
                val existingSongs = SongScanner.loadAlreadyScannedSongs(context)
                val newSongs      = SongScanner.scanAndCopySongs(context)
                val allSongsMap   = mutableMapOf<String, Song>()
                existingSongs.forEach { allSongsMap[it.id] = it }
                newSongs.forEach { allSongsMap[it.id] = it }
                val allSongs = allSongsMap.values.toList().sortedBy { it.artist }
                withContext(Dispatchers.Main) {
                    val oldLibrary = _songs.value
                    _songs.value = allSongs
                    updateQueueAfterLibraryChange(oldLibrary, allSongs)
                }
            } catch (e: Exception) {
                Logger.error(TAG, "Sync failed", e)
            } finally {
                withContext(Dispatchers.Main) { _isSyncing.value = false }
            }
        }
    }

    fun deleteSong(song: Song) {
        viewModelScope.launch(Dispatchers.IO) {
            try { File(song.folderPath).takeIf { it.exists() }?.deleteRecursively() }
            catch (e: Exception) { Logger.error(TAG, "Failed to delete: ${song.folderPath}", e) }
            withContext(Dispatchers.Main) {
                _songs.value = _songs.value.filter { it.id != song.id }
                setQueueAndPush(_queue.value.filter { it.id != song.id })
                _playlists.value = _playlists.value.map { playlist ->
                    if (playlist.songIds.contains(song.id)) {
                        playlist.copy(songIds = playlist.songIds.filter { it != song.id })
                            .also { ConfigManager.updatePlaylist(it) }
                    } else playlist
                }
            }
        }
    }

    // ── Update checks ─────────────────────────────────────────────────────────

    /**
     * Detects whether the app was updated since it last ran and, if so, shows the
     * release notes for the current version. Compares the previously stored run
     * version against [BuildConfig.APP_VERSION]; a first-ever install (no stored
     * version) does not trigger the dialog. Also consumes a "pending success"
     * marker written right before an in-app install.
     */
    private fun checkAppUpdated(context: Context) {
        val prefs = context.getSharedPreferences("osu_radio_update", Context.MODE_PRIVATE)
        val lastRun = prefs.getString("last_run_version", null)
        val current = BuildConfig.APP_VERSION
        val hadPendingInstall = prefs.contains("pending_success_version")
        prefs.edit()
            .putString("last_run_version", current)
            .remove("pending_success_version")
            .apply()

        val wasUpdated = (lastRun != null && lastRun != current) || hadPendingInstall
        if (!wasUpdated) return
        viewModelScope.launch {
            val notes = UpdateChecker.fetchReleaseNotes(current)
            _releaseNotes.value = ReleaseNotesPrompt(
                version = current,
                notes = notes ?: "No release notes are available for this version."
            )
        }
    }

    fun dismissReleaseNotes() { _releaseNotes.value = null }

    fun checkForUpdate(context: Context) {
        viewModelScope.launch {
            try {
                val release = UpdateChecker.fetchLatestRelease() ?: return@launch
                val current     = BuildConfig.APP_VERSION
                val lastDismiss = _settings.value.lastDismissedVersion
                if (UpdateChecker.isNewerVersion(release.tagName, current) && release.tagName != lastDismiss) {
                    _updatePrompt.value = UpdatePrompt(release.tagName, release.apkDownloadUrl)
                }
            } catch (e: Exception) { Logger.error(TAG, "Update check failed", e) }
        }
    }

    fun dismissUpdate() {
        val prompt = _updatePrompt.value ?: return
        updateSettings(_settings.value.copy(lastDismissedVersion = prompt.latestVersion))
        _updatePrompt.value = null
    }

    fun startDownloadAndInstall(context: Context) {
        val prompt = _updatePrompt.value ?: return
        _updateDownloading.value = true
        _updatePrompt.value = null
        viewModelScope.launch {
            val file = UpdateChecker.downloadApk(context, prompt.apkUrl) { _updateDownloadProgress.value = it }
            _updateDownloading.value = false
            _updateDownloadProgress.value = 0
            if (file != null) {
                context.getSharedPreferences("osu_radio_update", Context.MODE_PRIVATE)
                    .edit().putString("pending_success_version", prompt.latestVersion).apply()
                UpdateChecker.installApk(context, file)
            } else _updateFailed.value = true
        }
    }

    fun dismissUpdateFailed() { _updateFailed.value = false }

    // ── Sleep timer ───────────────────────────────────────────────────────────

    fun startSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        _sleepTimerEndAtMs.value = System.currentTimeMillis() + minutes * 60_000L
        sleepTimerJob = viewModelScope.launch {
            delay(minutes * 60_000L)
            pausePlayback()
            _sleepTimerEndAtMs.value = null
        }
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        _sleepTimerEndAtMs.value = null
    }

    fun pausePlayback() { musicService?.pause(); _isPlaying.value = false }

    // ── Download ──────────────────────────────────────────────────────────────

    fun setDownloadSearchQuery(query: String) {
        _downloadSearchQuery.value = query
        downloadSearchJob?.cancel()
        downloadSearchJob = viewModelScope.launch { delay(400); refreshDownloadSearch() }
    }

    fun setDownloadSortOption(option: NerinyanApi.SortOption) {
        _downloadSortOption.value = option; refreshDownloadSearch()
    }

    fun setDownloadStatusOption(option: NerinyanApi.StatusOption) {
        _downloadStatusOption.value = option; refreshDownloadSearch()
    }

    fun refreshDownloadSearch() {
        downloadPage = 0; downloadHasMore = true
        val query = _downloadSearchQuery.value
        val sort  = _downloadSortOption.value
        val status = _downloadStatusOption.value
        viewModelScope.launch {
            _downloadLoading.value = true
            _downloadResults.value = emptyList()
            val results = NerinyanApi.search(query = query, page = downloadPage, sort = sort, status = status)
            _downloadResults.value = results
            downloadHasMore = results.isNotEmpty()
            _downloadLoading.value = false
        }
    }

    fun loadMoreDownloadResults() {
        if (!downloadHasMore || _downloadLoading.value) return
        viewModelScope.launch {
            _downloadLoading.value = true
            downloadPage += 1
            val results = NerinyanApi.search(
                query = _downloadSearchQuery.value, page = downloadPage,
                sort = _downloadSortOption.value, status = _downloadStatusOption.value
            )
            if (results.isEmpty()) downloadHasMore = false
            else _downloadResults.value = _downloadResults.value + results
            _downloadLoading.value = false
        }
    }

    fun downloadBeatmapset(set: NerinyanBeatmapSet) = downloadManager.enqueue(set)

    fun pauseDownload(beatmapsetId: Long) = downloadManager.pause(beatmapsetId)

    fun resumeDownload(beatmapsetId: Long) = downloadManager.resume(beatmapsetId)

    fun cancelDownload(beatmapsetId: Long) = downloadManager.cancel(beatmapsetId)

    // ── Position updater ──────────────────────────────────────────────────────

    private fun startPositionUpdater() {
        positionUpdaterJob?.cancel()
        positionUpdaterJob = viewModelScope.launch {
            while (true) {
                val player = musicService?.getPlayer()
                if (player != null && player.mediaItemCount > 0) _currentPositionMs.value = player.currentPosition
                delay(500)
            }
        }
    }

    // ── Playback ──────────────────────────────────────────────────────────────

    fun playSong(song: Song, source: List<Song>? = null) {
        val service = musicService ?: run { _currentSong.value = song; return }
        val songs = source ?: _queue.value
        val idx = songs.indexOfFirst { it.id == song.id }
        if (idx < 0) return
        if (songs !== _queue.value) setQueueAndPush(songs)
        _currentSong.value = song
        _isPlaying.value   = true
        service.setTransition(_settings.value.audioTransition)
        service.playAtIndex(idx)
    }

    fun pauseResume() { musicService?.pauseResume() }

    fun seekTo(positionMs: Long) {
        musicService?.seekTo(positionMs)
        _currentPositionMs.value = positionMs
    }

    fun skipToNext() {
        val player = musicService?.getPlayer() ?: return
        val atLast = player.currentMediaItemIndex >= player.mediaItemCount - 1
        if (atLast && _settings.value.repeat == RepeatMode.NONE && _queue.value.isNotEmpty()) {
            // Never stop: reshuffle and continue (shuffle) or wrap to the first track.
            if (_settings.value.shuffle) setQueueAndPush(_queue.value.shuffled())
            _isPlaying.value = true
            musicService?.playAtIndex(0)
            return
        }
        player.seekToNextMediaItem()
    }

    fun skipToPrev() {
        val player = musicService?.getPlayer() ?: return
        if (player.currentPosition > 3_000L) player.seekTo(0L)
        else player.seekToPreviousMediaItem()
    }

    /** Play the song at [index] of the current queue. */
    fun playQueueIndex(index: Int) {
        val songs = _queue.value
        if (index in songs.indices) playSong(songs[index], songs)
    }

    private fun loadModSettings(): ModSettings {
        val saved = playbackPrefs.getString("mod", null)
        return ModSettings(
            activeMod = SongMod.entries.firstOrNull { it.name == saved } ?: SongMod.NONE,
            customSpeed = playbackPrefs.getFloat("mod_speed", 1.0f)
        )
    }

    fun applyMod(mod: SongMod, customSpeed: Float = 1.0f) {
        val newModSettings = ModSettings(activeMod = mod, customSpeed = customSpeed)
        _modSettings.value = newModSettings
        playbackPrefs.edit()
            .putString("mod", mod.name)
            .putFloat("mod_speed", customSpeed)
            .apply()
        musicService?.applyMod(newModSettings, _currentPositionMs.value)
    }

    // ── Settings ──────────────────────────────────────────────────────────────

    fun updateSettings(settings: AppSettings) {
        _settings.value = settings
        ConfigManager.saveSettings(settings)
        val service = musicService ?: return
        service.setTransition(settings.audioTransition)
        service.setShuffleMode(false)
        service.setRepeatMode(settings.repeat)
        service.applyEqualizerSettings(settings.equalizerSettings)
        service.applyLoudnessSettings(settings.loudnessNormalization, settings.loudnessGainDb)
        service.setDiscordRichPresenceEnabled(settings.discordRichPresence)
        service.refreshModeButtons()
    }

    fun updateUiScale(uiScale: Float) {
        val updated = _settings.value.copy(uiScale = uiScale.coerceIn(0.8f, 1.6f))
        _settings.value = updated
        ConfigManager.saveSettings(updated)
    }

    fun toggleShuffle() {
        val newShuffle = !_settings.value.shuffle
        if (newShuffle) {
            // Shuffle the queue but keep the currently playing song first, so the
            // transition is seamless instead of jumping to a random track.
            val songs = _queue.value
            if (songs.isNotEmpty()) {
                val current = _currentSong.value
                val rest = if (current == null) songs else songs.filter { it.id != current.id }
                val reshuffled = (if (current == null) emptyList() else listOf(current)) + rest.shuffled()
                val newIndex = reshuffled.indexOfFirst { it.id == current?.id }.coerceAtLeast(0)
                _queue.value = reshuffled
                musicService?.setQueuePreservingPosition(reshuffled, newIndex, _currentPositionMs.value)
            }
        }
        updateSettings(_settings.value.copy(shuffle = newShuffle))
    }

    fun toggleRepeat() {
        val next = when (_settings.value.repeat) {
            RepeatMode.NONE -> RepeatMode.ALL
            RepeatMode.ALL  -> RepeatMode.ONE
            RepeatMode.ONE  -> RepeatMode.NONE
        }
        updateSettings(_settings.value.copy(repeat = next))
    }

    // ── Search / filter ───────────────────────────────────────────────────────

    fun setSearchQuery(query: String) { _searchQuery.value = query }


    fun getFilteredSongs(): List<Song> {
        val q = _searchQuery.value.lowercase()
        return if (q.isBlank()) _songs.value
        else _songs.value.filter { it.title.lowercase().contains(q) || it.artist.lowercase().contains(q) }
    }

    // ── Playlists ─────────────────────────────────────────────────────────────

    fun createPlaylist(name: String) {
        ConfigManager.addPlaylist(Playlist(id = UUID.randomUUID().toString(), name = name))
        _playlists.value = ConfigManager.getPlaylists()
    }

    fun deletePlaylist(playlistId: String) {
        ConfigManager.removePlaylist(playlistId)
        _playlists.value = ConfigManager.getPlaylists()
    }

    fun renamePlaylist(playlistId: String, newName: String) {
        _playlists.value = _playlists.value.map { pl ->
            if (pl.id == playlistId) pl.copy(name = newName).also { ConfigManager.updatePlaylist(it) }
            else pl
        }
    }

    fun addSongToPlaylist(playlistId: String, songId: String) {
        _playlists.value = _playlists.value.map { pl ->
            if (pl.id == playlistId && !pl.songIds.contains(songId))
                pl.copy(songIds = pl.songIds + songId).also { ConfigManager.updatePlaylist(it) }
            else pl
        }
    }

    fun removeSongFromPlaylist(playlistId: String, songId: String) {
        _playlists.value = _playlists.value.map { pl ->
            if (pl.id == playlistId)
                pl.copy(songIds = pl.songIds.filter { it != songId }).also { ConfigManager.updatePlaylist(it) }
            else pl
        }
    }

    fun toggleSongInPlaylist(playlistId: String, songId: String) {
        val pl = _playlists.value.find { it.id == playlistId } ?: return
        if (pl.songIds.contains(songId)) removeSongFromPlaylist(playlistId, songId)
        else addSongToPlaylist(playlistId, songId)
    }

    fun playPlaylist(playlist: Playlist, shuffle: Boolean = false) {
        var songs = _songs.value.filter { playlist.songIds.contains(it.id) }
        if (songs.isEmpty()) return
        if (shuffle) songs = songs.shuffled()
        setQueueAndPush(songs)
        playSong(songs.first())
    }

    fun playPlaylistFrom(playlist: Playlist, song: Song) {
        val songs = _songs.value.filter { playlist.songIds.contains(it.id) }
        if (songs.isEmpty()) return
        setQueueAndPush(songs)
        playSong(song)
    }

    fun getSongsForPlaylist(playlist: Playlist): List<Song> =
        _songs.value.filter { playlist.songIds.contains(it.id) }

    // ── Import ────────────────────────────────────────────────────────────────

    fun importOszFile(context: Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            OszImporter.importOsz(context, uri)?.let { withContext(Dispatchers.Main) { mergeSong(it) } }
        }
    }

    fun importZipFile(context: Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val imported = OszImporter.importFullZip(context, uri)
            if (imported.isNotEmpty()) withContext(Dispatchers.Main) { imported.forEach { mergeSong(it) } }
        }
    }

    private fun mergeSong(song: Song) {
        if (_songs.value.none { it.id == song.id }) {
            val oldLibrary = _songs.value
            _songs.value = (oldLibrary + song).sortedBy { it.artist }
            updateQueueAfterLibraryChange(oldLibrary, _songs.value)
        }
    }

    /**
     * Keeps the queue in sync with the library after songs are added or removed.
     * Only touches the queue when it currently mirrors the full library (a playlist
     * queue is left alone). In shuffle mode the existing order is preserved and new
     * songs are inserted at a random position instead of breaking the shuffle.
     */
    private fun updateQueueAfterLibraryChange(oldLibrary: List<Song>, newLibrary: List<Song>) {
        val oldQueue = _queue.value
        if (oldQueue.isEmpty()) {
            setQueueAndPush(newLibrary)
            return
        }
        if (oldQueue.toSet() != oldLibrary.toSet()) return
        val added = newLibrary.filter { song -> oldLibrary.none { it.id == song.id } }
        if (added.isEmpty()) return
        val newQueue = if (_settings.value.shuffle) {
            val shuffled = oldQueue.toMutableList()
            added.forEach { shuffled.add(Random.nextInt(shuffled.size + 1), it) }
            shuffled
        } else {
            newLibrary
        }
        setQueueAndPush(newQueue)
    }
}
