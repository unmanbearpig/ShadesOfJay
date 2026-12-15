package com.futo.platformplayer.states

import android.content.ContentResolver
import android.content.Intent
import android.content.Context
import android.net.Uri
import android.os.StatFs
import androidx.documentfile.provider.DocumentFile
import com.futo.platformplayer.R
import com.futo.platformplayer.Settings
import com.futo.platformplayer.UIDialogs
import com.futo.platformplayer.activities.IWithResultLauncher
import com.futo.platformplayer.api.http.ManagedHttpClient
import com.futo.platformplayer.api.media.PlatformID
import com.futo.platformplayer.api.media.models.modifier.IRequestModifier
import com.futo.platformplayer.api.media.models.streams.sources.IAudioSource
import com.futo.platformplayer.api.media.models.streams.sources.IAudioUrlSource
import com.futo.platformplayer.api.media.models.streams.sources.IVideoSource
import com.futo.platformplayer.api.media.models.streams.sources.IVideoUrlSource
import com.futo.platformplayer.api.media.models.streams.sources.LocalAudioSource
import com.futo.platformplayer.api.media.models.streams.sources.LocalSubtitleSource
import com.futo.platformplayer.api.media.models.streams.sources.LocalVideoSource
import com.futo.platformplayer.api.media.models.streams.sources.SubtitleRawSource
import com.futo.platformplayer.api.media.models.subtitles.ISubtitleSource
import com.futo.platformplayer.api.media.models.video.IPlatformVideo
import com.futo.platformplayer.api.media.models.video.IPlatformVideoDetails
import com.futo.platformplayer.constructs.Event0
import com.futo.platformplayer.downloads.ExportType
import com.futo.platformplayer.downloads.PlaylistDownloadDescriptor
import com.futo.platformplayer.downloads.PlaylistExportSync
import com.futo.platformplayer.downloads.PlaylistExportDescriptor
import com.futo.platformplayer.downloads.HlsSegmentStore
import com.futo.platformplayer.downloads.PartialFileStore
import com.futo.platformplayer.downloads.VideoDownload
import com.futo.platformplayer.downloads.VideoExport
import com.futo.platformplayer.downloads.VideoLocal
import com.futo.platformplayer.logging.Logger
import com.futo.platformplayer.models.DiskUsage
import com.futo.platformplayer.models.Playlist
import com.futo.platformplayer.models.PlaylistDownloaded
import com.futo.platformplayer.services.DownloadService
import com.futo.platformplayer.api.media.models.streams.VideoUnMuxedSourceDescriptor
import com.futo.platformplayer.api.media.models.streams.sources.IHLSManifestSource
import com.futo.platformplayer.helpers.VideoHelper
import com.futo.platformplayer.api.media.models.streams.sources.IHLSManifestAudioSource
import com.futo.platformplayer.downloads.AutoDownloadInfo
import com.futo.platformplayer.downloads.AutoDownloadPolicy
import kotlinx.coroutines.delay
import com.futo.platformplayer.share
import com.futo.platformplayer.stores.FragmentedStorage
import com.futo.platformplayer.stores.v2.ManagedStore
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/***
 * Used to maintain downloads
 */
class StateDownloads {
    private val _downloadsDirectory: File = FragmentedStorage.getOrCreateDirectory("downloads");
    private val _downloadsStat = StatFs(_downloadsDirectory.absolutePath);

    private val _downloaded = FragmentedStorage.storeJson<VideoLocal>("downloaded")
        .withOnModified({
            synchronized(_downloadedSet) {
                if(!_downloadedSet.contains(it.id))
                    _downloadedSet.add(it.id);
            }
        }, {
            synchronized(_downloadedSet) {
                if(_downloadedSet.contains(it.id))
                    _downloadedSet.remove(it.id);
            }
        })
        .load()
        .apply { afterLoadingDownloaded(this) };
    private val _downloading = FragmentedStorage.storeJson<VideoDownload>("downloading")
        .load().apply {
            for(video in this.getItems())
                video.changeState(VideoDownload.State.QUEUED);
        };
    private val _downloadPlaylists = FragmentedStorage.storeJson<PlaylistDownloadDescriptor>("playlistDownloads")
        .load();
    private val _exportPlaylists = FragmentedStorage.storeJson<PlaylistExportDescriptor>("playlistExports")
        .load();

    private val _exportMutex = Mutex()
    private val _exportJobs = mutableMapOf<String, MutableSet<Job>>()
    private val _exportStates = mutableMapOf<String, PlaylistExportState>()

    private lateinit var _downloadedSet: HashSet<PlatformID>;

    val onDownloadsChanged = Event0();
    val onDownloadedChanged = Event0();

    private fun afterLoadingDownloaded(v: ManagedStore<VideoLocal>) {
        _downloadedSet = HashSet(v.getItems().map { it.id });
    }

    fun getTotalUsage(reload: Boolean): DiskUsage {
        if(reload)
            _downloadsStat.restat(_downloadsDirectory.absolutePath);
        val usage = _downloadsDirectory.listFiles()?.sumOf { it.length() } ?: 0;
        val available = _downloadsStat.availableBytes;
        return DiskUsage(usage, available);
    }

    fun getCachedVideo(id: PlatformID): VideoLocal? {
        return _downloaded.findItem  { it.id.equals(id) };
    }
    /**
     * The unfinished download of [video] as a downloaded video holding what is stored so far, if
     * it is stored in a way that plays before the download is complete.
     */
    fun getPartialVideo(video: IPlatformVideoDetails): VideoLocal? {
        val download = getDownloading().find {
            try { it.id.equals(video.id) } catch(_: Throwable) { false }
        } ?: return null;
        return try {
            // What is missing has to be able to arrive while the video plays
            if(!download.isStoredCompletely() && !canDownloadNow(download))
                null;
            else
                download.toPartialLocal(video);
        }
        catch(ex: Throwable) {
            Logger.e(TAG, "Failed to open the partial download of ${video.name}", ex);
            null;
        }
    }

    /**
     * Which parts of the downloaded file at [path] are there, as pairs of start and end that are
     * fractions of the video. For a file in byte ranges that goes by bytes, which is close to time.
     */
    fun getStoredRanges(path: String): FloatArray? {
        val file = File(path);
        HlsSegmentStore.open(file)?.let { return it.presentFractions() };
        PartialFileStore.open(file)?.let { return it.presentFractions() };
        return if(file.isFile) floatArrayOf(0f, 1f) else null;
    }

    //Automatic downloads
    private val _autoLock = Object();
    @Volatile
    private var _watchedVideoId: PlatformID? = null;
    private var _lastAutoSave = 0L;

    private fun findDownload(id: PlatformID): VideoDownload? {
        return getDownloading().find {
            try { it.id.equals(id) } catch(_: Throwable) { false }
        };
    }
    fun getFreeBytes(): Long {
        synchronized(_downloadsStat) {
            _downloadsStat.restat(_downloadsDirectory.absolutePath);
            return _downloadsStat.availableBytes;
        }
    }
    /** Whether the current network lets [download] run. Automatic downloads only run on Wi-Fi and Ethernet. */
    fun canDownloadNow(download: VideoDownload): Boolean {
        if(!Settings.instance.downloads.shouldDownload())
            return false;
        return download.auto == null || StateApp.instance.isNetworkState(StateApp.NetworkState.WIFI, StateApp.NetworkState.ETHERNET);
    }
    /** Whether [download] belongs to the video that is open in the player. */
    fun isWatchedDownload(download: VideoDownload): Boolean {
        val watched = _watchedVideoId ?: return false;
        return try { download.id.equals(watched) } catch(_: Throwable) { false };
    }

    /**
     * Tells which video is open in the player, null when the player closed. The download of that
     * video runs ahead of the queue, and leaving a video is when automatic downloads get deleted.
     */
    fun setWatchedVideo(id: PlatformID?) {
        val previous = _watchedVideoId;
        _watchedVideoId = id;
        if(id != null) {
            touchAutoDownload(id, null);
            val download = findDownload(id);
            if(download != null && canDownloadNow(download)) {
                if(download.state == VideoDownload.State.ERROR)
                    download.changeState(VideoDownload.State.QUEUED);
                StateApp.withContext { DownloadService.getOrCreateService(it); };
                DownloadService.wake(download);
            }
        }
        if(previous != null && (id == null || !previous.equals(id))) {
            StateApp.instance.scopeOrNull?.launch(Dispatchers.IO) {
                try {
                    saveAutoDownload(previous);
                    cleanupAutoDownloads();
                }
                catch(ex: Throwable) {
                    Logger.e(TAG, "Failed to clean up automatic downloads", ex);
                }
            }
        }
    }

    // Why the last automatic download did not happen, for the video it was about
    @Volatile
    private var _autoDownloadNote: Pair<String, String>? = null;

    /** Records why the automatic download of the video [id] did not start or failed. */
    fun noteAutoDownloadProblem(id: PlatformID, reason: String) {
        Logger.i(TAG, "Automatic download of [${id.value}] not possible: $reason");
        _autoDownloadNote = Pair(id.value ?: "", reason);
    }
    /** The reason noted for the video [id] since the last call, null when there was none. */
    fun takeAutoDownloadProblem(id: PlatformID): String? {
        val note = _autoDownloadNote ?: return null;
        if(note.first != (id.value ?: ""))
            return null;
        _autoDownloadNote = null;
        return note.second;
    }

    /**
     * Starts downloading [video] by itself when the setting asks for it, the device is on Wi-Fi
     * or Ethernet, and the download plays while it runs. Returns whether a download was started,
     * when not for a reason worth telling it is left in [takeAutoDownloadProblem].
     */
    fun startAutoDownload(video: IPlatformVideoDetails): Boolean {
        try {
            if(!Settings.instance.downloads.autoDownloadOnPlay)
                return false;
            _autoDownloadNote = null;
            if(video is VideoLocal || video.isLive)
                return false;
            if(isDownloaded(video.id) || findDownload(video.id) != null)
                return false;
            if(!canPlayWhileDownloading(video)) {
                val descriptor = video.video;
                val kinds = (descriptor.videoSources.map { it.javaClass.simpleName }
                    + (if(descriptor is VideoUnMuxedSourceDescriptor) descriptor.audioSources.map { it.javaClass.simpleName } else listOf())).distinct();
                noteAutoDownloadProblem(video.id, "its streams don't play while they download (${kinds.joinToString(", ")})");
                return false;
            }
            if(!Settings.instance.downloads.shouldDownload()) {
                noteAutoDownloadProblem(video.id, "the network is metered and downloads are set to wait for an unmetered one");
                return false;
            }
            if(!StateApp.instance.isNetworkState(StateApp.NetworkState.WIFI, StateApp.NetworkState.ETHERNET)) {
                noteAutoDownloadProblem(video.id, "the device is not on Wi-Fi (network: ${StateApp.instance.getCurrentNetworkState()})");
                return false;
            }

            var pixels = Settings.instance.playback.getCurrentPreferredQualityPixelCount();
            if(pixels <= 0)
                pixels = Settings.instance.downloads.getDefaultVideoQualityPixels();
            if(pixels <= 0)
                pixels = 1920 * 1080;

            // Separate audio downloads along with the video, in the quality downloads use
            val descriptor = video.video;
            val bitrate = if(descriptor is VideoUnMuxedSourceDescriptor && descriptor.audioSources.isNotEmpty())
                (if(Settings.instance.downloads.isHighBitrateDefault()) 9999999L else 1L)
            else null;

            val now = System.currentTimeMillis();
            val download = VideoDownload(video, pixels.toLong(), bitrate);
            download.auto = AutoDownloadInfo(now, now, 0);
            // The player just fetched these details, the first attempt has no need to fetch them again
            download.fetchedDetails = video;
            _downloading.save(download);
            Logger.i(TAG, "Automatic download of [${video.name}] started");

            StateApp.withContext { DownloadService.getOrCreateService(it); };
            DownloadService.wake(download);
            onDownloadsChanged.emit();
            return true;
        }
        catch(ex: Throwable) {
            Logger.e(TAG, "Failed to start the automatic download of ${video.name}", ex);
            noteAutoDownloadProblem(video.id, ex.message ?: ex.javaClass.simpleName);
            return false;
        }
    }
    /**
     * Whether a download of [video] plays before it is complete: HLS is stored as segments, and
     * plain files download in ranges that go straight to their place in the file.
     */
    private fun canPlayWhileDownloading(video: IPlatformVideoDetails): Boolean {
        val descriptor = video.video;
        if(descriptor.videoSources.isEmpty())
            return false;
        val videoPlays = descriptor.videoSources.all { VideoHelper.isDownloadable(it) && (it is IHLSManifestSource || it is IVideoUrlSource) };
        val audioPlays = descriptor !is VideoUnMuxedSourceDescriptor
            || descriptor.audioSources.all { VideoHelper.isDownloadable(it) && (it is IHLSManifestAudioSource || it is IAudioUrlSource) };
        return videoPlays && audioPlays;
    }

    /**
     * Waits until the download of [video] has something to play. Null when it did not get that
     * far in [timeoutMs] or failed.
     */
    suspend fun awaitPartialVideo(video: IPlatformVideoDetails, timeoutMs: Long): VideoLocal? {
        val deadline = System.currentTimeMillis() + timeoutMs;
        while(System.currentTimeMillis() < deadline) {
            val download = findDownload(video.id) ?: return getCachedVideo(video.id);
            if(download.state == VideoDownload.State.ERROR)
                return null;
            val partial = try { download.toPartialLocal(video) } catch(_: Throwable) { null };
            if(partial != null)
                return partial;
            delay(150);
        }
        return null;
    }
    /** Removes the unfinished automatic download of the video [id], if there is one. */
    fun cancelAutoDownload(id: PlatformID) {
        val download = findDownload(id) ?: return;
        if(download.auto != null)
            removeDownload(download);
    }

    /** Notes that the video [id] is open or playing, at [positionSeconds] when given. */
    fun touchAutoDownload(id: PlatformID, positionSeconds: Long?) {
        val download = findDownload(id);
        val local = getCachedVideo(id);
        val info = download?.auto ?: local?.auto ?: return;
        val now = System.currentTimeMillis();
        info.lastTouched = now;
        if(positionSeconds != null && positionSeconds > info.watchedSeconds)
            info.watchedSeconds = positionSeconds;
        if(now - _lastAutoSave > 60_000) {
            _lastAutoSave = now;
            saveAutoDownload(id);
        }
    }
    private fun saveAutoDownload(id: PlatformID) {
        findDownload(id)?.let { if(it.auto != null) updateDownloading(it); };
        getCachedVideo(id)?.let { if(it.auto != null) _downloaded.save(it); };
    }
    /** Turns the automatic download of the video [id] into one that stays. */
    fun keepAutoDownload(id: PlatformID): Boolean {
        var kept = false;
        findDownload(id)?.let {
            if(it.auto != null) {
                it.auto = null;
                updateDownloading(it);
                kept = true;
            }
        };
        getCachedVideo(id)?.let {
            if(it.auto != null) {
                it.auto = null;
                _downloaded.save(it);
                kept = true;
            }
        };
        if(kept) {
            onDownloadsChanged.emit();
            onDownloadedChanged.emit();
        }
        return kept;
    }

    private class AutoDownloadEntry(val name: String, val info: AutoDownloadInfo, val durationSeconds: Long, val bytes: Long, val delete: () -> Unit);
    /** Automatic downloads that are not open in the player, the one touched longest ago first. */
    private fun getAutoDownloads(exclude: VideoDownload? = null): List<AutoDownloadEntry> {
        val watched = _watchedVideoId;
        val entries = ArrayList<AutoDownloadEntry>();
        for(local in _downloaded.getItems()) {
            val info = local.auto ?: continue;
            if(watched != null && local.id.equals(watched))
                continue;
            val bytes = local.videoSource.sumOf { File(it.filePath).length() } + local.audioSource.sumOf { File(it.filePath).length() };
            entries.add(AutoDownloadEntry(local.name, info, local.duration, bytes) { deleteCachedVideo(local.id); });
        }
        for(download in getDownloading()) {
            val info = download.auto ?: continue;
            if(download == exclude || isWatchedDownload(download))
                continue;
            entries.add(AutoDownloadEntry(download.name, info, download.videoEither.duration, download.storedBytes()) { removeDownload(download); });
        }
        return entries.sortedBy { it.info.lastTouched };
    }
    /** Deletes the automatic downloads whose time has come, see [AutoDownloadPolicy]. */
    fun cleanupAutoDownloads(): Int {
        synchronized(_autoLock) {
            val now = System.currentTimeMillis();
            var deleted = 0;
            for(entry in getAutoDownloads()) {
                if(!AutoDownloadPolicy.shouldDelete(entry.info, entry.durationSeconds, getFreeBytes(), now))
                    continue;
                Logger.i(TAG, "Deleting automatic download [${entry.name}], watched ${entry.info.watchedSeconds}s of ${entry.durationSeconds}s");
                entry.delete();
                deleted++;
            }
            return deleted;
        }
    }
    /**
     * Frees [bytes] for a new automatic download by deleting other automatic downloads, the one
     * touched longest ago first. Deletes nothing when all of them together would not be enough.
     */
    fun makeRoomForAutoDownload(bytes: Long, exclude: VideoDownload?): Boolean {
        synchronized(_autoLock) {
            val free = getFreeBytes();
            if(free >= bytes)
                return true;
            val entries = getAutoDownloads(exclude);
            if(free + entries.sumOf { it.bytes } < bytes)
                return false;
            for(entry in entries) {
                Logger.i(TAG, "Deleting automatic download [${entry.name}] to make room");
                entry.delete();
                if(getFreeBytes() >= bytes)
                    return true;
            }
            return getFreeBytes() >= bytes;
        }
    }
    /**
     * The downloaded videos that were played to the end, going by the watch history and by what
     * an automatic download noted. The video open in the player is left out, and so are videos of
     * downloaded playlists, which their playlist would only download again.
     */
    fun getPlayedDownloads(): List<VideoLocal> {
        val open = _watchedVideoId;
        return _downloaded.getItems().filter { local ->
            if(open != null && local.id.equals(open))
                return@filter false;
            if(local.groupType == VideoDownload.GROUP_PLAYLIST || local.groupType == VideoDownload.GROUP_WATCHLATER)
                return@filter false;
            val position = maxOf(StateHistory.instance.getHistoryPosition(local.url), local.auto?.watchedSeconds ?: 0);
            AutoDownloadPolicy.isWatched(position, local.duration);
        };
    }
    fun deletePlayedDownloads(): Int {
        val played = getPlayedDownloads();
        for(local in played) {
            Logger.i(TAG, "Deleting played download [${local.name}]");
            deleteCachedVideo(local.id);
        }
        return played.size;
    }
    fun updateCachedVideo(vid: VideoLocal) {
        Logger.i("StateDownloads", "Updating local video ${vid.name}");
        _downloaded.save(vid);
        onDownloadedChanged.emit();
        for (descriptor in _exportPlaylists.getItems()) {
            if (StatePlaylists.instance.getPlaylist(descriptor.playlistId)?.videos?.any { PlaylistExportSync.matchesDownload(it, vid) } == true)
                syncPlaylistExport(descriptor.playlistId)
        }
    }
    fun deleteCachedVideo(id: PlatformID) {
        Logger.i("StateDownloads", "Deleting local video ${id.value}");
        val downloaded = getCachedVideo(id);
        if(downloaded != null) {
            _downloaded.delete(downloaded);
        }
        onDownloadedChanged.emit();
    }

    fun isDownloaded(id: PlatformID): Boolean {
        synchronized(_downloadedSet) {
            return _downloadedSet.contains(id);
        }
    }

    fun getWatchLaterDescriptor(): PlaylistDownloadDescriptor? {
        return _downloadPlaylists.getItems().find { it.id == VideoDownload.GROUP_WATCHLATER };
    }
    fun getCachedPlaylists(): List<PlaylistDownloaded> {
        return _downloadPlaylists.getItems()
            .map { Pair(it, StatePlaylists.instance.getPlaylist(it.id)) }
            .filter { it.second != null }
            .map { PlaylistDownloaded(it.first, it.second!!) }
            .toList();
    }
    fun hasCachedPlaylist(playlistId: String): Boolean {
        return _downloadPlaylists.hasItem {  it.id == playlistId };
    }
    fun getCachedPlaylist(playlistId: String): PlaylistDownloaded? {
        val descriptor = getPlaylistDownload(playlistId) ?: return null;
        val playlist = StatePlaylists.instance.getPlaylist(playlistId) ?: return null;
        return PlaylistDownloaded(descriptor, playlist);
    }
    fun getPlaylistDownload(playlistId: String): PlaylistDownloadDescriptor? {
        return _downloadPlaylists.findItem { it.id == playlistId };
    }
    fun savePlaylistDownload(playlistDownload: PlaylistDownloadDescriptor) {
        synchronized(playlistDownload.preventDownload) {
            _downloadPlaylists.save(playlistDownload);
        }
    }
    fun deleteCachedPlaylist(id: String) {
        removeExportPlaylist(id)
        val pdl = getPlaylistDownload(id);
        if(pdl != null)
            _downloadPlaylists.delete(pdl);
        if(id == VideoDownload.GROUP_WATCHLATER) {
            getDownloading().filter { it.groupType == VideoDownload.GROUP_WATCHLATER && it.groupID == id }
                .forEach { removeDownload(it) };
            getDownloadedVideos().filter { it.groupType == VideoDownload.GROUP_WATCHLATER && it.groupID == id }
                .forEach { deleteCachedVideo(it.id) };
        }
        else {
            getDownloading().filter { it.groupType == VideoDownload.GROUP_PLAYLIST && it.groupID == id }
                .forEach { removeDownload(it) };
            getDownloadedVideos().filter { it.groupType == VideoDownload.GROUP_PLAYLIST && it.groupID == id }
                .forEach { deleteCachedVideo(it.id) };
        }
    }

    fun getDownloadedVideos(): List<VideoLocal> {
        return _downloaded.getItems();
    }
    fun getDownloadedVideosPlaylist(str: String): List<VideoLocal> {
        val videos = _downloaded.findItems { it.groupID == str };
        return videos;
    }

    fun getDownloadPlaylists(): List<PlaylistDownloadDescriptor> {
        return _downloadPlaylists.getItems();
    }

    fun getExportPlaylist(id: String): PlaylistExportDescriptor? {
        return _exportPlaylists.findItem { it.playlistId == id };
    }
    fun getPlaylistExportState(id: String): PlaylistExportState = synchronized(_exportJobs) {
        if (_exportJobs[id]?.isNotEmpty() == true) PlaylistExportState.EXPORTING
        else _exportStates[id] ?: PlaylistExportState.PENDING
    }

    fun removeExportPlaylist(id: String): PlaylistExportDescriptor? {
        val item = getExportPlaylist(id);
        if (item != null) {
            _exportPlaylists.delete(item)
            val jobs = synchronized(_exportJobs) {
                _exportStates.remove(id)
                _exportJobs.remove(id)?.toList().orEmpty()
            }
            jobs.forEach { it.cancel(CancellationException("Playlist export sync stopped")) }
            onDownloadsChanged.emit()
        }
        return item;
    }

    fun isPlaylistCached(id: String): Boolean {
        return getDownloadPlaylists().any{it.id == id};
    }

    fun getDownloading(): List<VideoDownload> {
        return _downloading.getItems();
    }
    fun updateDownloading(download: VideoDownload) {
        _downloading.save(download, false, true);
    }


    fun removeDownload(download: VideoDownload) {
        download.isCancelled = true;
        download.cleanup();
        // A finished download hands its files to the downloaded video, anything else leaves
        // partial files that nothing would continue from
        if(download.state != VideoDownload.State.COMPLETED) {
            try {
                download.deleteFiles();
            }
            catch(ex: Throwable) {
                Logger.e(TAG, "Failed to delete files of removed download", ex);
            }
        }
        _downloading.delete(download);
        onDownloadsChanged.emit();
    }
    fun preventPlaylistDownload(download: VideoDownload) {
        if(download.video != null && download.groupID != null && download.groupType == VideoDownload.GROUP_PLAYLIST) {
            getPlaylistDownload(download.groupID!!)?.let {
                synchronized(it.preventDownload) {
                    if(download.video?.url != null && !it.preventDownload.contains(download.video!!.url)) {
                        it.preventDownload.add(download.video!!.url);
                        savePlaylistDownload(it);
                        Logger.w(TAG, "Preventing further download attempts in playlist [${it.id}] for [${download.name}]:${download.video?.url}");
                    }
                }
            }
        }
    }

    fun checkForDownloadsTodos() {
        val hasPlaylistChanged = checkForOutdatedPlaylists();
        val hasDownloads = _downloading.hasItems();

        if((hasPlaylistChanged || hasDownloads) && Settings.instance.downloads.shouldDownload())
            StateApp.withContext {
                DownloadService.getOrCreateService(it);
            }
    }

    fun checkForOutdatedPlaylistVideos(playlistId: String) {
        val playlistVideos = if(playlistId == VideoDownload.GROUP_WATCHLATER)
            (if(getWatchLaterDescriptor() != null) StatePlaylists.instance.getWatchLater() else listOf())
        else
            getCachedPlaylist(playlistId)?.playlist?.videos ?: return;
        val playlistVideosDownloaded = getDownloadedVideosPlaylist(playlistId);
        val urls = playlistVideos.map { it.url }.toHashSet();
        for(item in playlistVideosDownloaded) {
            if(!urls.contains(item.url)) {
                Logger.i(TAG, "Playlist [${playlistId}] deleting removed video [${item.name}]");
                deleteCachedVideo(item.id);
            }
        }
    }
    fun checkForOutdatedPlaylists(): Boolean {
        var hasChanged = false;
        val playlistsDownloaded = getCachedPlaylists();
        for(playlist in playlistsDownloaded) {
            val playlistDownload = getPlaylistDownload(playlist.playlist.id) ?: continue;
            val toIgnore = playlistDownload.getPreventDownloadList();
            val missingVideoCount = playlist.playlist.videos.count { !toIgnore.contains(it.url) && getCachedVideo(it.id) == null };
            if(missingVideoCount > 0) {
                Logger.i(TAG, "Found new videos (${missingVideoCount}) on playlist [${playlist.playlist.name}] to download");
                continueDownload(playlistDownload, playlist.playlist);
                hasChanged = true;
            }
            else {
                Logger.v(TAG, "Offline playlist [${playlist.playlist.name}] is up to date");
            }
        }
        val downloadWatchLater = getWatchLaterDescriptor();
        if(downloadWatchLater != null) {
            continueDownloadWatchLater(downloadWatchLater);
        }
        return hasChanged;
    }

    fun continueDownloadWatchLater(playlistDownload: PlaylistDownloadDescriptor) {
        var hasNew = false;
        val watchLater = StatePlaylists.instance.getWatchLater();
        for(item in watchLater) {
            val existing = getCachedVideo(item.id);

            if(!playlistDownload.shouldDownload(item)) {
                Logger.i(TAG, "Not downloading for watchlater [${playlistDownload.id}] Video [${item.name}]:${item.url}")
                continue;
            }
            if(existing == null) {
                val ongoingDownload = getDownloading().find { it.id.value == item.id.value && it.id.value != null };
                if(ongoingDownload != null) {
                    Logger.i(TAG, "New watchlater video (already downloading) ${item.name}");
                    ongoingDownload.groupID = VideoDownload.GROUP_WATCHLATER;
                    ongoingDownload.groupType = VideoDownload.GROUP_WATCHLATER;
                }
                else {
                    Logger.i(TAG, "New watchlater video ${item.name}");
                    download(VideoDownload(item, playlistDownload.targetPxCount, playlistDownload.targetBitrate, true)
                        .withGroup(VideoDownload.GROUP_WATCHLATER, VideoDownload.GROUP_WATCHLATER), false);
                    hasNew = true;
                }
            }
            else {
                Logger.i(TAG, "New watchlater video (already downloaded) ${item.name}");
                if(existing.groupID == null) {
                    existing.groupID = VideoDownload.GROUP_WATCHLATER;
                    existing.groupType = VideoDownload.GROUP_WATCHLATER;
                    _downloaded.save(existing);
                }
            }
        }
        if(watchLater.isNotEmpty() && Settings.instance.downloads.shouldDownload()) {
            if(hasNew) {
                UIDialogs.toast("Downloading [Watch Later]")
                StateApp.withContext {
                    DownloadService.getOrCreateService(it);
                }
            }
            onDownloadsChanged.emit();
        }
    }
    fun continueDownload(playlistDownload: PlaylistDownloadDescriptor, playlist: Playlist) {
        var hasNew = false;
        for(item in playlist.videos) {
            val existing = getCachedVideo(item.id);

            if(!playlistDownload.shouldDownload(item)) {
                Logger.i(TAG, "Not downloading for playlist [${playlistDownload.id}] Video [${item.name}]:${item.url}")
                continue;
            }
            if(existing == null) {
                val ongoingDownload = getDownloading().find { it.id.value == item.id.value && it.id.value != null };
                if(ongoingDownload != null) {
                    Logger.i(TAG, "New playlist video (already downloading) ${item.name}");
                    ongoingDownload.groupID = playlist.id;
                    ongoingDownload.groupType = VideoDownload.GROUP_PLAYLIST;
                }
                else {
                    Logger.i(TAG, "New playlist video ${item.name}");
                    download(VideoDownload(item, playlistDownload.targetPxCount, playlistDownload.targetBitrate, true)
                        .withGroup(VideoDownload.GROUP_PLAYLIST, playlist.id), false);
                    hasNew = true;
                }
            }
            else {
                Logger.i(TAG, "New playlist video (already downloaded) ${item.name}");
                if(existing.groupID == null) {
                    existing.groupID = playlist.id;
                    existing.groupType = VideoDownload.GROUP_PLAYLIST;
                    _downloaded.save(existing);
                }
            }
        }
        if(playlist.videos.isNotEmpty() && Settings.instance.downloads.shouldDownload()) {
            if(hasNew) {
                UIDialogs.toast("Downloading [${playlist.name}]")
                StateApp.withContext {
                    DownloadService.getOrCreateService(it);
                }
            }
            onDownloadsChanged.emit();
        }
    }
    fun downloadWatchLater(targetPixelCount: Long?, targetBitrate: Long?) {
        val playlistDownload = PlaylistDownloadDescriptor(VideoDownload.GROUP_WATCHLATER, targetPixelCount, targetBitrate);
        _downloadPlaylists.save(playlistDownload);
        continueDownloadWatchLater(playlistDownload);
    }
    fun download(playlist: Playlist, targetPixelcount: Long?, targetBitrate: Long?) {
        val playlistDownload = PlaylistDownloadDescriptor(playlist.id, targetPixelcount, targetBitrate);
        _downloadPlaylists.save(playlistDownload);
        continueDownload(playlistDownload, playlist);
    }
    fun download(video: IPlatformVideo, targetPixelcount: Long?, targetBitrate: Long?) {
        download(VideoDownload(video, targetPixelcount, targetBitrate));
    }
    fun download(video: IPlatformVideoDetails, videoSource: IVideoSource?, audioSource: IAudioSource?, subtitleSource: SubtitleRawSource?, videoModifier: IRequestModifier? = null, audioModifier: IRequestModifier? = null) {
        download(VideoDownload(video, videoSource, audioSource, subtitleSource, videoModifier, audioModifier));
    }

    private fun download(videoState: VideoDownload, notify: Boolean = true) {
        val shortName = if(videoState.name.length > 23)
            videoState.name.substring(0, 20) + "...";
        else
            videoState.name;

        try {
            if(videoState.auto == null && keepAutoDownload(videoState.id)) {
                UIDialogs.toast("Keeping the automatic download of [${shortName}]");
                return;
            }
            validateDownload(videoState);
            _downloading.save(videoState);


            if(notify) {
                if(Settings.instance.downloads.shouldDownload()) {
                    UIDialogs.toast("Downloading [${shortName}]")
                    StateApp.withContext {
                        DownloadService.getOrCreateService(it);
                    }
                    onDownloadsChanged.emit();
                }
                else {
                    UIDialogs.toast("Registered [${shortName}]\n(Can't download now)");
                }
            }
        }
        catch(ex: Throwable) {
            Logger.e(TAG, "Failed to start download", ex);
            StateApp.withContext {
                UIDialogs.showDialog(
                    it,
                    R.drawable.ic_error,
                    "Failed to start download due to:\n${ex.message}", null, null,
                    0,
                    UIDialogs.Action("Ok", {}, UIDialogs.ActionStyle.PRIMARY)
                );
            }
        }
    }
    private fun validateDownload(videoState: VideoDownload) {
        if(_downloading.hasItem { it.videoEither.url == videoState.videoEither.url })
            throw IllegalStateException("Video [${videoState.name}] is already queued for download");

        val existing = getCachedVideo(videoState.id);
        if(existing != null) {
            //Verify for better video
            val targetPx = if(videoState.targetPixelCount != null)
                videoState.targetPixelCount!!.toInt();
            else if(videoState.videoSource != null)
                videoState.videoSource!!.width * videoState.videoSource!!.height;
            else
                null;
            if(targetPx != null) {
                val bestExistingVideo = existing.videoSource.maxBy { it.width * it.height };
                val bestPx = bestExistingVideo.height * bestExistingVideo.width;
                if (bestPx.toFloat() / targetPx >= 0.85f)
                    throw IllegalStateException("A higher resolution video source is already downloaded");
            }

            //Verify for better bitrate
            val targetBitrate = if(videoState.targetBitrate != null)
                videoState.targetBitrate!!.toInt();
            else if(videoState.audioSource != null)
                videoState.audioSource!!.bitrate;
            else
                null;
            if(targetBitrate != null) {
                val bestExistingAudio = existing.audioSource.maxBy { it.bitrate };
                if(bestExistingAudio.bitrate / targetBitrate >= 0.85f)
                    throw IllegalStateException("A higher bitrate audio source is already downloaded");
            }
        }
    }

    suspend fun downloadSubtitles(subtitle: ISubtitleSource, contentResolver: ContentResolver): SubtitleRawSource? {
        val subtitleUri = subtitle.getSubtitlesURI();
        if(subtitleUri == null)
            return null;
        var subtitles: String? = null;
        if ("file" == subtitleUri.scheme) {
            val inputStream = contentResolver.openInputStream(subtitleUri);
            inputStream?.use { stream ->
                val reader = stream.bufferedReader();
                subtitles = reader.use { it.readText() };
            }
        } else if ("http" == subtitleUri.scheme || "https" == subtitleUri.scheme) {
            val client = ManagedHttpClient();
            val subtitleResponse = client.get(subtitleUri.toString());
            if (!subtitleResponse.isOk) {
                throw Exception("Cannot fetch subtitles from source '${subtitleUri}': ${subtitleResponse.code}");
            }

            subtitles = subtitleResponse.body?.toString()
                ?: throw Exception("Subtitles are invalid '${subtitleUri}': ${subtitleResponse.code}");
        } else {
            throw NotImplementedError("Unsuported scheme");
        }
        return if (subtitles != null) SubtitleRawSource(subtitle.name, subtitle.language, subtitle.format, subtitles!!) else null;
    }

    fun cleanupDownloads(): Pair<Int, Long> {
        val expected = getDownloadedVideos();
        val validFiles = HashSet(expected.flatMap { e ->
            e.videoSource.map { it.filePath } +
            e.audioSource.map { it.filePath } +
            e.subtitlesSources.map { it.filePath }});
        // This runs every time the main activity is created, which can happen while the download
        // service is still writing. Deleting a file that is being written leaves the writer going
        // into an unlinked file, and the download then fails with "Video file missing after download".
        val downloadingFiles = getDownloading().flatMap { listOfNotNull(it.videoFilePath, it.audioFilePath, it.subtitleFilePath) };
        // Files that belong to another file: a download's temporary files (.umpparts) and the
        // index of an HLS segment store
        val companionOwners = downloadingFiles + validFiles;

        var totalDeleted: Long = 0;
        var totalDeletedCount = 0;
        _downloadsDirectory.listFiles()?.let {
            for(file in it) {
                val absUrl = file.absolutePath;
                val isInUse = validFiles.contains(absUrl) || downloadingFiles.contains(absUrl)
                    || companionOwners.any { absUrl.startsWith("$it.") };
                if(!isInUse) {
                    Logger.i("StateDownloads", "Deleting unresolved ${file.name}");
                    totalDeletedCount++;
                    totalDeleted += file.length();
                    file.delete();
                }
            }
        }

        return Pair(totalDeletedCount, totalDeleted);
    }

    fun registerPlaylistSync(context: Context, playlistId: String, targetPath: String?, exportType: ExportType) {
        if (targetPath == null) {
            if (context is IWithResultLauncher) {
                StateApp.instance.requestDirectoryAccess(context, context.getString(R.string.playlist_export_select_folder),
                    null, null, { uri ->
                        if (uri != null) registerPlaylistSync(context, playlistId, uri.toString(), exportType)
                    }, true)
            }
            return
        }
        try {
            check(isPlaylistCached(playlistId)) { "Download the playlist before enabling export sync" }
            if (getExportPlaylist(playlistId) != null) return
            val uri = Uri.parse(targetPath)
            context.contentResolver.takePersistableUriPermission(uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            check(DocumentFile.fromTreeUri(context, uri)?.canWrite() == true) { "Export folder is not writable" }
            _exportPlaylists.save(PlaylistExportDescriptor(playlistId, targetPath, exportType))
            syncPlaylistExport(playlistId, notify = true)
        } catch (error: Exception) {
            Logger.e(TAG, "Could not enable playlist export sync", error)
            UIDialogs.toast(context.getString(R.string.playlist_export_failed, error.message))
        }
    }

    fun resumePlaylistExports() {
        _exportPlaylists.getItems().forEach { syncPlaylistExport(it.playlistId) }
    }

    fun syncPlaylistExport(playlistId: String, notify: Boolean = false) {
        val descriptor = getExportPlaylist(playlistId) ?: return
        val context = StateApp.instance.contextOrNull?.applicationContext ?: return
        val scope = StateApp.instance.scopeOrNull ?: return
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            _exportMutex.withLock {
                if (getExportPlaylist(playlistId) !== descriptor) return@withLock
                val playlist = StatePlaylists.instance.getPlaylist(playlistId) ?: return@withLock
                var announcement: SessionAnnouncement? = null
                try {
                    var lastProgressTime = 0L
                    val videos = playlist.videos.toList()
                    val downloaded = getDownloadedVideos()
                    val failures = PlaylistExportSync(context).export(descriptor, playlist.name,
                        videos, downloaded,
                        isRegistered = { getExportPlaylist(playlistId) === descriptor },
                        save = {
                            // Removing sync must not let an in-flight export recreate its registration.
                            _exportPlaylists.save(descriptor, onlyExisting = true)
                        },
                        onProgress = { progress ->
                            val now = System.currentTimeMillis()
                            if (announcement != null && (now - lastProgressTime >= 100 || progress == 1.0)) {
                                lastProgressTime = now
                                scope.launch(Dispatchers.Main) {
                                    if (getExportPlaylist(playlistId) === descriptor)
                                        announcement?.let { it.setProgress(maxOf(it.progress ?: 0.0, progress)) }
                                }
                            }
                        },
                        onExportStarted = {
                            announcement = SessionAnnouncement(UUID.randomUUID().toString(),
                                context.getString(R.string.playlist_export_in_progress), playlist.name,
                                AnnouncementType.ONGOING, category = "download").apply { setProgress(0.0) }
                            withContext(Dispatchers.Main) {
                                StateAnnouncement.instance.registerAnnouncementSession(announcement!!)
                            }
                        })
                    if (failures > 0) throw IllegalStateException("$failures file(s) could not be exported")
                    val complete = videos.all { video -> downloaded.any { PlaylistExportSync.matchesDownload(video, it) } }
                    synchronized(_exportJobs) {
                        if (getExportPlaylist(playlistId) === descriptor)
                            _exportStates[playlistId] = if (complete) PlaylistExportState.SYNCED else PlaylistExportState.PENDING
                    }
                    withContext(Dispatchers.Main) {
                        StateAnnouncement.instance.deleteAnnouncement("playlist-export-$playlistId")
                        if (notify && complete) UIDialogs.toast(context.getString(R.string.playlist_export_finished))
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Logger.e(TAG, "Playlist export sync failed", error)
                    synchronized(_exportJobs) {
                        if (getExportPlaylist(playlistId) === descriptor)
                            _exportStates[playlistId] = PlaylistExportState.FAILED
                    }
                    withContext(Dispatchers.Main) {
                        if (getExportPlaylist(playlistId) === descriptor) {
                            StateAnnouncement.instance.registerAnnouncement("playlist-export-$playlistId",
                                context.getString(R.string.playlist_export_sync),
                                context.getString(R.string.playlist_export_failed, error.message),
                                AnnouncementType.SESSION)
                            if (notify) UIDialogs.toast(context.getString(R.string.playlist_export_failed, error.message))
                        }
                    }
                } finally {
                    withContext(NonCancellable + Dispatchers.Main) {
                        announcement?.let { StateAnnouncement.instance.deleteAnnouncement(it.id) }
                    }
                }
            }
        }
        synchronized(_exportJobs) {
            if (getExportPlaylist(playlistId) !== descriptor) {
                job.cancel()
                return
            }
            _exportStates[playlistId] = PlaylistExportState.PENDING
            _exportJobs.getOrPut(playlistId) { mutableSetOf() }.add(job)
        }
        job.invokeOnCompletion {
            synchronized(_exportJobs) {
                _exportJobs[playlistId]?.let { jobs ->
                    jobs.remove(job)
                    if (jobs.isEmpty()) _exportJobs.remove(playlistId)
                }
            }
            onDownloadsChanged.emit()
        }
        onDownloadsChanged.emit()
        job.start()
    }

    enum class PlaylistExportState {
        PENDING, EXPORTING, SYNCED, FAILED
    }

    fun getDownloadsDirectory(): File{
        return _downloadsDirectory;
    }

    fun exportPlaylist(context: Context, playlistId: String) {
        if(context is IWithResultLauncher)
            StateApp.instance.requestDirectoryAccess(context, "Export Playlist", "To export playlist to directory", null) {
                if (it == null)
                    return@requestDirectoryAccess;

                val root = DocumentFile.fromTreeUri(context, it!!);

                val playlist = StatePlaylists.instance.getPlaylist(playlistId);
                var localVideos = StateDownloads.instance.getDownloadedVideosPlaylist(playlistId);
                if(playlist != null) {
                    val missing = playlist.videos
                        .filter { vid -> !localVideos.any { it.id.value == null || it.id.value == vid.id.value  } }
                        .map { getCachedVideo(it.id) }
                        .filterNotNull();
                    if(missing.size > 0)
                        localVideos = localVideos + missing;
                };

                var lastNotifyTime = -1L;

                UIDialogs.showDialogProgress(context) {
                    StateApp.instance.scopeOrNull?.launch(Dispatchers.IO) {
                        it.setText("Exporting videos..");
                        var i = 0;
                        var success = 0;
                        for (video in localVideos) {
                            withContext(Dispatchers.Main) {
                                it.setText("Exporting videos...(${i}/${localVideos.size})");
                            }

                            try {
                                val export = VideoExport(video, video.videoSource.firstOrNull(), video.audioSource.firstOrNull(), video.subtitlesSources.firstOrNull());
                                Logger.i(TAG, "Exporting [${export.videoLocal.name}] started");

                                val file = export.export(context, { progress ->
                                    val now = System.currentTimeMillis();
                                    if (lastNotifyTime == -1L || now - lastNotifyTime > 100) {
                                        it.setProgress(progress);
                                        lastNotifyTime = now;
                                    }
                                }, root);
                                success++;
                            } catch(ex: Throwable) {
                                Logger.e(TAG, "Failed export [${video.name}]: ${ex.message}", ex);
                            }
                            i++;
                        }
                        withContext(Dispatchers.Main) {
                            it.setProgress(1f);
                            it.dismiss();
                            UIDialogs.appToast("Finished exporting playlist (${success} videos${if(i < success) ", ${i} errors" else ""})");
                        }
                    };
                }
            }
    }

    /**
     * Imports muxed video files named `<youtubeVideoId>.mp4|mkv|webm` from a user-picked folder as regular downloads.
     * Metadata is fetched from the source, each file is moved into app storage (the original is deleted after a
     * successful copy) so the import needs little extra space.
     */
    fun importDownloadsFromDirectory(context: Context) {
        if(context !is IWithResultLauncher)
            return;
        StateApp.instance.requestDirectoryAccess(context, "Import Downloads", "Folder with <videoId>.mp4 files to import as downloads", null) { uri ->
            if (uri == null)
                return@requestDirectoryAccess;
            val root = DocumentFile.fromTreeUri(context, uri) ?: return@requestDirectoryAccess;

            UIDialogs.showDialogProgress(context) { dialog ->
                StateApp.instance.scopeOrNull?.launch(Dispatchers.IO) {
                    val idPattern = Regex("^([A-Za-z0-9_-]{11})\\.(mp4|mkv|webm)$");
                    val files = root.listFiles().filter { it.isFile && it.name?.let { n -> idPattern.matches(n) } == true }
                        .sortedBy { it.name };
                    var imported = 0;
                    var skipped = 0;
                    val failed = arrayListOf<String>();
                    for ((index, file) in files.withIndex()) {
                        val name = file.name ?: continue;
                        val match = idPattern.find(name) ?: continue;
                        val videoId = match.groupValues[1];
                        val ext = match.groupValues[2];
                        withContext(Dispatchers.Main) {
                            dialog.setText("Importing downloads (${index + 1}/${files.size})\n${name}");
                            dialog.setProgress(index.toFloat() / files.size.coerceAtLeast(1));
                        }
                        try {
                            val details = StatePlatform.instance.getContentDetails("https://www.youtube.com/watch?v=${videoId}").await();
                            if (details !is IPlatformVideoDetails)
                                throw IllegalStateException("Not a video");
                            if (isDownloaded(details.id)) {
                                skipped++;
                                continue;
                            }

                            val target = File(_downloadsDirectory, "imported_${videoId}_${System.currentTimeMillis()}.${ext}");
                            context.contentResolver.openInputStream(file.uri).use { input ->
                                if (input == null) throw IllegalStateException("Cannot open ${name}");
                                target.outputStream().use { output -> input.copyTo(output, 1024 * 1024) };
                            }
                            if (target.length() != file.length())
                                throw IllegalStateException("Size mismatch after copy");

                            var width = 0; var height = 0; var bitrate = 0;
                            try {
                                val retriever = android.media.MediaMetadataRetriever();
                                retriever.setDataSource(target.absolutePath);
                                width = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0;
                                height = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0;
                                bitrate = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 0;
                                retriever.release();
                            } catch (ex: Throwable) {
                                Logger.w(TAG, "Failed to read metadata of imported ${name}", ex);
                            }
                            val container = when (ext) { "mkv" -> "video/x-matroska"; "webm" -> "video/webm"; else -> "video/mp4" };
                            val local = VideoLocal(details, listOf());
                            local.videoSource.add(LocalVideoSource("${height}p (imported)", target.absolutePath, target.length(), width, height, details.duration, container, "", bitrate));
                            updateCachedVideo(local);
                            file.delete();
                            imported++;
                        } catch (ex: Throwable) {
                            Logger.e(TAG, "Failed to import ${name}", ex);
                            failed.add(name);
                        }
                    }
                    withContext(Dispatchers.Main) {
                        dialog.setProgress(1f);
                        dialog.dismiss();
                        UIDialogs.appToast("Imported ${imported} downloads" +
                            (if (skipped > 0) ", ${skipped} already downloaded" else "") +
                            (if (failed.isNotEmpty()) ", ${failed.size} failed" else ""));
                    }
                };
            }
        }
    }

    fun export(context: Context, videoLocal: VideoLocal, videoSource: LocalVideoSource?, audioSource: LocalAudioSource?, subtitleSource: LocalSubtitleSource?) {
        var lastNotifyTime = -1L;

        UIDialogs.showDialogProgress(context) {
            it.setText("Exporting content..");
            it.setProgress(0f);
            StateApp.instance.scopeOrNull?.launch(Dispatchers.IO) {
                val export = VideoExport(videoLocal, videoSource, audioSource, subtitleSource);
                try {
                    Logger.i(TAG, "Exporting [${export.videoLocal.name}] started");

                    val file = export.export(context, { progress ->
                        val now = System.currentTimeMillis();
                        if (lastNotifyTime == -1L || now - lastNotifyTime > 100) {
                            StateApp.instance.scopeOrNull?.launch(Dispatchers.Main) {
                                it.setProgress(progress);
                            }
                            lastNotifyTime = now;
                        }
                    }, null);

                    withContext(Dispatchers.Main) {
                        it.setProgress(100.0f)
                        it.dismiss()

                        StateAnnouncement.instance.registerAnnouncement(UUID.randomUUID().toString(), "File exported", "Exported [${file.uri}]", AnnouncementType.SESSION, time = null, category = "download", actionButton = "Open") {
                            file.share(context);
                        };
                    }
                } catch(ex: Throwable) {
                    Logger.e(TAG, "Failed export [${export.videoLocal.name}]: ${ex.message}", ex);

                }
            }
        }
    }

    companion object {
        const val TAG = "StateDownloads";

        private var _instance : StateDownloads? = null;
        val instance : StateDownloads
            get(){
            if(_instance == null)
                _instance = StateDownloads();
            return _instance!!;
        };

        fun finish() {
            _instance?.let {
                _instance = null;
            }
        }
    }
}