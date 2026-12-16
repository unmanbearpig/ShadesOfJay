package com.futo.platformplayer.downloads

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.util.Log
import com.futo.platformplayer.Settings
import com.futo.platformplayer.UIDialogs
import com.futo.platformplayer.api.http.ManagedHttpClient
import com.futo.platformplayer.api.media.IPlatformClient
import com.futo.platformplayer.api.media.PlatformID
import com.futo.platformplayer.api.media.models.modifier.IRequestModifier
import com.futo.platformplayer.api.media.models.streams.VideoUnMuxedSourceDescriptor
import com.futo.platformplayer.api.media.models.streams.sources.AudioUrlSource
import com.futo.platformplayer.api.media.models.streams.sources.IAudioSource
import com.futo.platformplayer.api.media.models.streams.sources.IAudioUrlSource
import com.futo.platformplayer.api.media.models.streams.sources.IDashManifestSource
import com.futo.platformplayer.api.media.models.streams.sources.IHLSManifestAudioSource
import com.futo.platformplayer.api.media.models.streams.sources.IHLSManifestSource
import com.futo.platformplayer.api.media.models.streams.sources.IVideoSource
import com.futo.platformplayer.api.media.models.streams.sources.IVideoUrlSource
import com.futo.platformplayer.api.media.models.streams.sources.LocalAudioSource
import com.futo.platformplayer.api.media.models.streams.sources.LocalSubtitleSource
import com.futo.platformplayer.api.media.models.streams.sources.LocalVideoSource
import com.futo.platformplayer.api.media.models.streams.sources.SubtitleRawSource
import com.futo.platformplayer.api.media.models.streams.sources.VideoUrlSource
import com.futo.platformplayer.api.media.models.streams.sources.other.IStreamMetaDataSource
import com.futo.platformplayer.api.media.models.streams.sources.other.StreamMetaData
import com.futo.platformplayer.api.media.models.video.IPlatformVideo
import com.futo.platformplayer.api.media.models.video.IPlatformVideoDetails
import com.futo.platformplayer.api.media.models.video.SerializedPlatformVideo
import com.futo.platformplayer.api.media.models.video.SerializedPlatformVideoDetails
import com.futo.platformplayer.api.media.platforms.js.JSClient
import com.futo.platformplayer.api.media.platforms.js.SourcePluginConfig
import com.futo.platformplayer.api.media.platforms.js.models.JSRequestExecutor
import com.futo.platformplayer.api.media.platforms.js.models.JSVideo
import com.futo.platformplayer.api.media.platforms.js.models.sources.IJSDashManifestRawSource
import com.futo.platformplayer.api.media.platforms.js.models.sources.JSDashManifestRawAudioSource
import com.futo.platformplayer.api.media.platforms.js.models.sources.JSDashManifestRawSource
import com.futo.platformplayer.api.media.platforms.js.models.sources.JSUMPSource
import com.futo.platformplayer.api.media.platforms.js.models.sources.JSUMPAudioSource
import com.futo.platformplayer.sabr.SabrFormat
import com.futo.platformplayer.sabr.SabrSession
import com.futo.platformplayer.sabr.SabrStreamSpec
import com.futo.platformplayer.sabr.proto.FormatInitializationMetadata
import com.futo.platformplayer.api.media.platforms.js.models.sources.JSSource
import com.futo.platformplayer.constructs.Event1
import com.futo.platformplayer.engine.exceptions.ScriptException
import com.futo.platformplayer.engine.exceptions.ScriptReloadRequiredException
import com.futo.platformplayer.exceptions.DownloadException
import com.futo.platformplayer.helpers.FileHelper.Companion.sanitizeFileName
import com.futo.platformplayer.helpers.VideoHelper
import com.futo.platformplayer.logging.Logger
import com.futo.platformplayer.others.Language
import com.futo.platformplayer.parsers.HLS
import com.futo.platformplayer.serializers.OffsetDateTimeNullableSerializer
import com.futo.platformplayer.states.StateDownloads
import com.futo.platformplayer.states.StatePlatform
import com.futo.platformplayer.states.StatePlugins
import com.futo.platformplayer.toHumanBitrate
import com.futo.platformplayer.toHumanBytesSpeed
import com.futo.platformplayer.hexStringToByteArray
import hasAnySource
import isDownloadable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Contextual
import kotlinx.serialization.Transient
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.lang.Thread.sleep
import java.nio.ByteBuffer
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.ForkJoinTask
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.time.times

@kotlinx.serialization.Serializable
class VideoDownload {
    var state: State = State.QUEUED;

    @Contextual
    @Transient
    var plugin: IPlatformClient? = null;
    /**
     * Details the caller already has, used by the first prepare in place of fetching them again.
     * Only for videos whose sources need nothing from their plugin to download.
     */
    @Contextual
    @Transient
    var fetchedDetails: IPlatformVideoDetails? = null;
    var video: SerializedPlatformVideo? = null;
    var videoDetails: SerializedPlatformVideoDetails? = null;

    val videoEither: IPlatformVideo get() = videoDetails ?: video ?: throw IllegalStateException("Missing video?");
    val id: PlatformID get() = videoEither.id
    val name: String get() = videoEither.name;
    val thumbnail: String? get() = videoDetails?.thumbnails?.getHQThumbnail();

    var targetPixelCount: Long? = null;
    var targetBitrate: Long? = null;
    var targetVideoName: String? = null;
    var targetAudioName: String? = null;

    var videoSource: VideoUrlSource?;
    var audioSource: AudioUrlSource?;
    var overrideResultAudioSource: IAudioSource? = null;
    @Contextual
    @Transient
    val videoSourceToUse: IVideoSource? get () = if(requiresLiveVideoSource) videoSourceLive as IVideoSource? else videoSource as IVideoSource?;
    @Contextual
    @Transient
    val audioSourceToUse: IAudioSource? get () = if(requiresLiveAudioSource) audioSourceLive as IAudioSource? else audioSource as IAudioSource?;

    var requireVideoSource: Boolean = false;
    var requireAudioSource: Boolean = false;
    var requiredCheck: Boolean = false;

    @Contextual
    @Transient
    val isVideoDownloadReady: Boolean get() = !requireVideoSource ||
            ((requiresLiveVideoSource && isLiveVideoSourceValid) || (!requiresLiveVideoSource && videoSource != null));
    @Contextual
    @Transient
    val isAudioDownloadReady: Boolean get() = !requireAudioSource ||
            ((requiresLiveAudioSource && isLiveAudioSourceValid) || (!requiresLiveAudioSource && audioSource != null));


    var subtitleSource: SubtitleRawSource?;
    @kotlinx.serialization.Serializable(with = OffsetDateTimeNullableSerializer::class)
    var prepareTime: OffsetDateTime? = null;

    var requiresLiveVideoSource: Boolean = false;
    @Contextual
    @kotlinx.serialization.Transient
    var videoSourceLive: JSSource? = null;
    val isLiveVideoSourceValid get() = videoSourceLive?.getUnderlyingPlugin()?.busy {
        videoSourceLive?.getUnderlyingObject()?.isClosed?.let { !it } ?: false;
    } ?: false;

    var requiresLiveAudioSource: Boolean = false;
    @Contextual
    @kotlinx.serialization.Transient
    var audioSourceLive: JSSource? = null;
    val isLiveAudioSourceValid get() = audioSourceLive?.getUnderlyingPlugin()?.busy {
        audioSourceLive?.getUnderlyingObject()?.isClosed?.let { !it } ?: false;
    } ?: false;

    var hasVideoRequestExecutor: Boolean = false;
    var hasAudioRequestExecutor: Boolean = false;
    var hasVideoRequestModifier: Boolean = false;
    var hasAudioRequestModifier: Boolean = false;

    // Transient: IRequestModifier is a runtime object from the JS plugin engine and cannot be
    // serialized. After deserialization these are null - DownloadService must re-prepare to
    // recapture them from the live plugin source (see needsReprepareForAuth).
    @kotlinx.serialization.Transient
    private var preparedVideoRequestModifier: IRequestModifier? = null;
    @kotlinx.serialization.Transient
    private var preparedAudioRequestModifier: IRequestModifier? = null;

    val needsReprepareForAuth: Boolean get() =
        (hasVideoRequestModifier && preparedVideoRequestModifier == null && videoSourceLive == null) ||
        (hasAudioRequestModifier && preparedAudioRequestModifier == null && audioSourceLive == null);

    var progress: Double = 0.0;
    var isCancelled = false;

    var downloadSpeedVideo: Long = 0;
    var downloadSpeedAudio: Long = 0;
    val downloadSpeed: Long get() = downloadSpeedVideo + downloadSpeedAudio;

    var error: String? = null;

    var videoFilePath: String? = null;
    var videoFileNameBase: String? = null;
    var videoFileNameExt: String? = null;
    val videoFileName: String? get() = if(videoFileNameBase.isNullOrEmpty()) null else videoFileNameBase + (if(!videoFileNameExt.isNullOrEmpty()) "." + videoFileNameExt else "");
    var videoOverrideContainer: String? = null;
    var videoStreamMetaData: StreamMetaData? = null;
    var videoFileSize: Long? = null;

    var audioFilePath: String? = null;
    var audioFileNameBase: String? = null;
    var audioFileNameExt: String? = null;
    val audioFileName: String? get() = if(audioFileNameBase.isNullOrEmpty()) null else audioFileNameBase + (if(!audioFileNameExt.isNullOrEmpty()) "." + audioFileNameExt else "");
    var audioOverrideContainer: String? = null;
    var audioStreamMetaData: StreamMetaData? = null;
    var audioFileSize: Long? = null;

    var subtitleFilePath: String? = null;
    var subtitleFileName: String? = null;

    var groupType: String? = null;
    var groupID: String? = null;

    /** Set on a download the app started by itself when its video was opened */
    var auto: AutoDownloadInfo? = null;

    @kotlinx.serialization.Transient
    val onStateChanged = Event1<State>();
    @kotlinx.serialization.Transient
    val onProgressChanged = Event1<Double>();


    // A video has one startup waiter. Keep a wakeup even if a track arrives before it starts waiting.
    @Transient
    private val playbackChanged = Channel<Unit>(Channel.CONFLATED);

    internal fun notifyPlaybackChanged() {
        playbackChanged.trySend(Unit);
    }

    internal suspend fun awaitPartialLocal(details: IPlatformVideoDetails): VideoLocal? {
        while(!isCancelled && state != State.ERROR && state != State.COMPLETED) {
            try {
                toPartialLocal(details)?.let { return it };
            } catch(ex: Exception) {
                Logger.e(TAG, "Failed to open the automatic download of ${details.name}", ex);
                return null;
            }
            playbackChanged.receive();
        }
        return null;
    }

    fun changeState(newState: State) {
        state = newState;
        if(newState == State.ERROR || newState == State.COMPLETED)
            notifyPlaybackChanged();
        onStateChanged.emit(newState);
    }

    constructor(video: IPlatformVideo, targetPixelCount: Long? = null, targetBitrate: Long? = null, optionalSources: Boolean = false) {
        this.video = SerializedPlatformVideo.fromVideo(video);
        this.videoSource = null;
        this.audioSource = null;
        this.subtitleSource = null;
        this.targetPixelCount = targetPixelCount;
        this.targetBitrate = targetBitrate;
        this.hasVideoRequestExecutor = video is JSSource && video.hasRequestExecutor;
        this.requiresLiveVideoSource = false;
        this.requiresLiveAudioSource = false;
        this.targetVideoName = videoSource?.name;
        this.requireVideoSource = targetPixelCount != null;
        this.requireAudioSource = targetBitrate != null; //TODO: May not be a valid check.. can only be determined after live fetch?
        this.requiredCheck = optionalSources;
    }
    constructor(video: IPlatformVideoDetails, videoSource: IVideoSource?, audioSource: IAudioSource?, subtitleSource: SubtitleRawSource?, videoModifier: IRequestModifier? = null, audioModifier: IRequestModifier? = null) {
        this.video = SerializedPlatformVideo.fromVideo(video);
        this.videoDetails = SerializedPlatformVideoDetails.fromVideo(video, if (subtitleSource != null) listOf(subtitleSource) else listOf());
        this.videoSource = if(videoSource is IVideoUrlSource) VideoUrlSource.fromUrlSource(videoSource) else null;
        this.audioSource = if(audioSource is IAudioUrlSource) AudioUrlSource.fromUrlSource(audioSource) else null;
        this.videoSourceLive = if(videoSource is JSSource) videoSource else null;
        this.audioSourceLive = if(audioSource is JSSource) audioSource else null;
        this.subtitleSource = subtitleSource;
        this.prepareTime = OffsetDateTime.now();
        this.preparedVideoRequestModifier = videoModifier ?: (if (videoSource is JSSource && videoSource.hasRequestModifier) videoSource.getRequestModifier() else null);
        this.preparedAudioRequestModifier = audioModifier ?: (if (audioSource is JSSource && audioSource.hasRequestModifier) audioSource.getRequestModifier() else null);
        this.hasVideoRequestExecutor = videoSource is JSSource && videoSource.hasRequestExecutor;
        this.hasAudioRequestExecutor = audioSource is JSSource && audioSource.hasRequestExecutor;
        // Set modifier flags from either the source or an explicitly provided modifier
        // (e.g. from the HLS picker, where the source is an HLSVariant, not JSSource).
        // These flags are serialized and used by needsReprepareForAuth after restore.
        this.hasVideoRequestModifier = preparedVideoRequestModifier != null;
        this.hasAudioRequestModifier = preparedAudioRequestModifier != null;
        // requiresLiveVideoSource means a live JSSource is needed at download time (for executors
        // or DASH generation). Modifiers alone don't require a live source - they're already
        // captured in preparedVideoRequestModifier and recaptured via needsReprepareForAuth.
        val sourceHasVideoModifier = videoSource is JSSource && videoSource.hasRequestModifier;
        val sourceHasAudioModifier = audioSource is JSSource && audioSource.hasRequestModifier;
        this.requiresLiveVideoSource = sourceHasVideoModifier || this.hasVideoRequestExecutor || (videoSource is JSDashManifestRawSource && videoSource.hasGenerate) || videoSource is JSUMPSource;
        this.requiresLiveAudioSource = sourceHasAudioModifier || this.hasAudioRequestExecutor || (audioSource is JSDashManifestRawAudioSource && audioSource.hasGenerate) || audioSource is JSUMPAudioSource;
        this.targetVideoName = videoSource?.name;
        this.targetAudioName = audioSource?.name;
        this.targetPixelCount = if(videoSource != null) (videoSource.width * videoSource.height).toLong() else null;
        this.targetBitrate = if(audioSource != null) audioSource.bitrate.toLong() else null;
        this.requireVideoSource = videoSource != null;
        this.requireAudioSource = audioSource != null;
    }

    fun withGroup(groupType: String, groupID: String): VideoDownload {
        this.groupType = groupType;
        this.groupID = groupID;
        return this;
    }

    fun getDownloadInfo() : String {
        val videoInfo = if(videoSource != null)
            "${videoSource!!.width}x${videoSource!!.height} (${videoSource!!.container})"
        else if(targetPixelCount != null && targetPixelCount!! > 0) {
            val guessWidth = ((4 * Math.sqrt(targetPixelCount!!.toDouble())) / 3).toInt();
            val guessHeight = ((3 * Math.sqrt(targetPixelCount!!.toDouble())) / 4).toInt();
            "${guessWidth}x${guessHeight}"
        }
        else null;
        val audioInfo = if(audioSource != null)
            audioSource!!.bitrate.toHumanBitrate();
        else if(targetBitrate != null && targetBitrate!! > 0)
            targetBitrate!!.toHumanBitrate();
        else null;

        val items = arrayOf(if(auto != null) "Auto" else null, videoInfo, audioInfo).filter { it != null };

        return items.joinToString(" • ");
    }

    suspend fun prepare(client: ManagedHttpClient) {
        Logger.i(TAG, "VideoDownload Prepare [${name}]");

        //If live sources are required, ensure a live object is present
        if(requiresLiveVideoSource && !isLiveVideoSourceValid) {
            videoDetails = null;
            videoSource = null;
            videoSourceLive = null;
            videoOverrideContainer = null;
            videoStreamMetaData = null;
        }
        if(requiresLiveAudioSource && !isLiveAudioSourceValid) {
            videoDetails = null;
            audioSource = null;
            videoSourceLive = null;
            audioOverrideContainer = null;
            audioStreamMetaData = null;
        }
        if(video == null && videoDetails == null)
            throw IllegalStateException("Missing information for download to complete");
        if(targetPixelCount == null && targetBitrate == null && videoSource == null && audioSource == null && targetVideoName == null && targetAudioName == null)
            throw IllegalStateException("No sources or query values set");

        //Fetch full video object and determine source
        if(video != null && videoDetails == null) {
            val fetched = fetchedDetails;
            fetchedDetails = null;
            val original = fetched ?: (if (plugin != null) plugin!!.getContentDetails(video!!.url) else StatePlatform.instance.getContentDetails(video!!.url)?.await());
            if(original !is IPlatformVideoDetails)
                throw IllegalStateException("Original content is not media?");

            if(requiredCheck) {
                if(original.video is VideoUnMuxedSourceDescriptor) {
                    if(requireVideoSource) {
                        if((original.video as VideoUnMuxedSourceDescriptor).audioSources.any() && !original.video.videoSources.any()) {
                            requireVideoSource = false;
                            targetPixelCount = null;
                        }
                    }
                    if(requireAudioSource) {
                        if(!(original.video as VideoUnMuxedSourceDescriptor).audioSources.any() && original.video.videoSources.any()) {
                            requireAudioSource = false;
                            targetBitrate = null;
                        }
                    }
                }
                else {
                    if(requireAudioSource) {
                        requireAudioSource = false;
                        targetBitrate = null;
                    }
                }
                requiredCheck = false;
            }

            if(original.video.hasAnySource() && !original.isDownloadable()) {
                Logger.i(TAG, "Attempted to download unsupported video [${original.name}]:${original.url}");
                throw DownloadException("Unsupported video for downloading", false);
            }

            videoDetails = SerializedPlatformVideoDetails.fromVideo(original, if (subtitleSource != null) listOf(subtitleSource!!) else listOf());
            if(videoSource == null && targetPixelCount != null) {
                val videoSources = arrayListOf<IVideoSource>()
                for (source in original.video.videoSources) {
                    if (source is IHLSManifestSource) {
                        val sourceModifier = if (source is JSSource && source.hasRequestModifier) source.getRequestModifier() else null
                        if (sourceModifier != null) preparedVideoRequestModifier = sourceModifier
                        try {
                            val playlistResponse = client.get(source.url, HashMap(), sourceModifier)
                            if (playlistResponse.isOk) {
                                val resolvedPlaylistUrl = playlistResponse.url
                                val playlistContent = playlistResponse.body?.string()
                                if (playlistContent != null) {
                                    videoSources.addAll(HLS.parseAndGetVideoSources(source, playlistContent, resolvedPlaylistUrl))
                                }
                            }
                            playlistResponse.close()
                        } catch (e: Throwable) {
                            Log.i(TAG, "Failed to get HLS video sources", e)
                        }
                    } else if (source is JSUMPSource && !source.isLive) {
                        videoSources.addAll(source.downloadQualitySources())
                    } else {
                        videoSources.add(source)
                    }
                }
                var vsource: IVideoSource? = null;

                if(targetVideoName != null)
                    vsource = videoSources.find { x -> x.isDownloadable() && x.name == targetVideoName };
                if(vsource == null && targetPixelCount == null)
                    throw IllegalStateException("Could not find comparable downloadable video stream (No target pixel count)");
                if(vsource == null)
                    vsource = VideoHelper.selectBestVideoSource(videoSources, targetPixelCount!!.toInt(), arrayOf())
                //    ?: throw IllegalStateException("Could not find a valid video source for video");
                if(vsource is JSSource) {
                    this.hasVideoRequestExecutor = this.hasVideoRequestExecutor || vsource.hasRequestExecutor;
                    this.requiresLiveVideoSource = this.hasVideoRequestExecutor || (vsource is JSDashManifestRawSource && vsource.hasGenerate) || vsource is JSUMPSource;
                    if (vsource.hasRequestModifier && preparedVideoRequestModifier == null)
                        preparedVideoRequestModifier = vsource.getRequestModifier()
                }

                if(vsource == null) {
                    videoSource = null;
                    if(original.video.videoSources.size == 0)
                        requireVideoSource = false;
                }
                else if(vsource is IVideoUrlSource)
                    videoSource = VideoUrlSource.fromUrlSource(vsource)
                else if(vsource is JSSource && requiresLiveVideoSource)
                    videoSourceLive = vsource;
                else
                    throw DownloadException("Video source is not supported for downloading (yet) [" + vsource?.javaClass?.name + "]", false);
            }

            if(audioSource == null && targetBitrate != null) {
                var audioSources = mutableListOf<IAudioSource>()
                val video = original.video
                if (video is VideoUnMuxedSourceDescriptor) {
                    for (source in video.audioSources) {
                        if (source is IHLSManifestAudioSource) {
                            val sourceModifier = if (source is JSSource && source.hasRequestModifier) source.getRequestModifier() else null
                            if (sourceModifier != null) preparedAudioRequestModifier = sourceModifier
                            try {
                                val playlistResponse = client.get(source.url, HashMap(), sourceModifier)
                                if (playlistResponse.isOk) {
                                    val resolvedPlaylistUrl = playlistResponse.url
                                    val playlistContent = playlistResponse.body?.string()
                                    if (playlistContent != null) {
                                        audioSources.addAll(HLS.parseAndGetAudioSources(source, playlistContent, resolvedPlaylistUrl))
                                    }
                                }
                                playlistResponse.close()
                            } catch (e: Throwable) {
                                Log.i(TAG, "Failed to get HLS audio sources", e)
                            }
                        } else {
                            audioSources.add(source)
                        }
                    }
                }
                for (source in original.video.videoSources) {
                    if (source is JSUMPSource && !source.isLive)
                        audioSources.addAll(source.downloadAudioQualitySources())
                }

                var asource: IAudioSource? = null;
                if(targetAudioName != null) {
                    val filteredAudioSources = audioSources.filter { x -> x.isDownloadable() && x.name == targetAudioName }.toTypedArray();
                    if(filteredAudioSources.size == 1)
                        asource = filteredAudioSources.first();
                    else if(filteredAudioSources.size > 1)
                        audioSources = filteredAudioSources.toMutableList();
                }
                if(asource == null && targetBitrate == null)
                    throw IllegalStateException("Could not find comparable downloadable video stream (No target bitrate)");
                if(asource == null)
                    asource = VideoHelper.selectBestAudioSource(audioSources, arrayOf(), null, targetBitrate)
                        ?: if(videoSource != null ) null
                        else throw DownloadException("Could not find a valid video or audio source for download")

                if(asource is JSSource) {
                    this.hasAudioRequestExecutor = this.hasAudioRequestExecutor || asource.hasRequestExecutor;
                    this.requiresLiveAudioSource = this.hasAudioRequestExecutor || (asource is JSDashManifestRawSource && asource.hasGenerate) || asource is JSUMPAudioSource;
                    if (asource.hasRequestModifier && preparedAudioRequestModifier == null)
                        preparedAudioRequestModifier = asource.getRequestModifier()
                }

                if(asource == null) {
                    audioSource = null;
                    if(!original.video.isUnMuxed || original.video.videoSources.size == 0)
                        requireVideoSource = false;
                }
                else if(asource is IAudioUrlSource)
                    audioSource = AudioUrlSource.fromUrlSource(asource)
                else if(asource is JSSource && requiresLiveAudioSource)
                    audioSourceLive = asource;
                else
                    throw DownloadException("Audio source is not supported for downloading (yet) [" + asource?.javaClass?.name + "]", false);
            }

            if(!isVideoDownloadReady)
                throw DownloadException("No valid sources found for video");
            if(!isAudioDownloadReady)
                throw DownloadException("No valid sources found for audio");
        }
    }

    suspend fun download(context: Context, client: ManagedHttpClient, onProgress: ((Double) -> Unit)? = null) = coroutineScope {
        Logger.i(TAG, "VideoDownload Download [${name}]");
        if(videoDetails == null || (videoSourceToUse == null && audioSourceToUse == null))
            throw IllegalStateException("Missing information for download to complete");
        val downloadDir = StateDownloads.instance.getDownloadsDirectory();

        if(videoDetails!!.id.value == null)
            throw IllegalStateException("Video has no id");

        if(isCancelled) throw CancellationException("Download got cancelled");

        val actualVideoSource = if(requiresLiveVideoSource && videoSourceLive is IVideoSource)
            videoSourceLive as IVideoSource?;
        else videoSource;
        val actualAudioSource = if(requiresLiveAudioSource && audioSourceLive is IAudioSource)
            audioSourceLive as IAudioSource?;
        else audioSource;

        if(actualVideoSource != null) {
            videoFileNameBase = "${videoDetails!!.id.value!!} [${actualVideoSource!!.width}x${actualVideoSource!!.height}]".sanitizeFileName();
            videoFileNameExt = if(actualVideoSource.container == HLS_CONTAINER) HLS_STORE_EXTENSION else videoContainerToExtension(actualVideoSource!!.container);
            videoFilePath = File(downloadDir, videoFileName!!).absolutePath;
            if(actualVideoSource is JSDashManifestRawSource && actualAudioSource == null) {
                audioFileNameBase = "${videoDetails!!.id.value!!}-[unknown]".sanitizeFileName();
                audioFileNameExt = videoAudioContainerToExtension(actualVideoSource!!.container);
                audioFilePath = File(downloadDir, audioFileName!!).absolutePath;
            }
            if(actualVideoSource is JSUMPSource) {
                val bestVideo = selectBestUMPVideoFormat(actualVideoSource);
                videoFileNameExt = umpContainerToExtension(bestVideo?.containerMimeType);
                videoFilePath = File(downloadDir, videoFileName!!).absolutePath;
                val bestAudio = if(actualAudioSource == null) selectBestUMPAudioFormat(actualVideoSource) else null;
                if(bestAudio != null) {
                    audioFileNameBase = "${videoDetails!!.id.value!!} [${bestAudio.language ?: "unknown"}-${bestAudio.bitrate}]".sanitizeFileName();
                    audioFileNameExt = umpContainerToExtension(bestAudio.containerMimeType);
                    audioFilePath = File(downloadDir, audioFileName!!).absolutePath;
                }
            }
        }
        if(actualAudioSource != null) {
            audioFileNameBase = "${videoDetails!!.id.value!!} [${actualAudioSource!!.language}-${actualAudioSource!!.bitrate}]".sanitizeFileName();
            audioFileNameExt = if(actualAudioSource.container == HLS_CONTAINER) HLS_STORE_EXTENSION else audioContainerToExtension(actualAudioSource!!.container);
            audioFilePath = File(downloadDir, audioFileName!!).absolutePath;
        }
        if(subtitleSource != null) {
            subtitleFileName = "${videoDetails!!.id.value!!} [${subtitleSource!!.name}].${subtitleContainerToExtension(subtitleSource!!.format)}".sanitizeFileName();
            subtitleFilePath = File(downloadDir, subtitleFileName!!).absolutePath;
        }
        val progressLock = Object();
        val sourcesToDownload = mutableListOf<Deferred<Unit>>();

        var lastVideoLength: Long = 0;
        var lastVideoRead: Long = 0;
        var lastAudioLength: Long = 0;
        var lastAudioRead: Long = 0;

        if(actualVideoSource != null) {
            sourcesToDownload.add(async {
                Logger.i(TAG, "Started downloading video");

                var lastEmit = 0L;
                val progressCallback = { length: Long, totalRead: Long, speed: Long ->
                    synchronized(progressLock) {
                        lastVideoLength = length;
                        lastVideoRead = totalRead;
                        downloadSpeedVideo = speed;
                        // Keeps updating: estimated lengths (HLS) improve as the download goes, and a
                        // size saved by an earlier attempt would otherwise stick
                        if(lastVideoLength > 0)
                            videoFileSize = lastVideoLength;

                        val totalLength = lastVideoLength + lastAudioLength;
                        val total = lastVideoRead + lastAudioRead;
                        if(totalLength > 0) {
                            val percentage = (total / totalLength.toDouble());
                            progress = percentage;

                            val now = System.currentTimeMillis();
                            if(now - lastEmit > 200) {
                                lastEmit = System.currentTimeMillis();
                                onProgress?.invoke(percentage);
                                onProgressChanged.emit(percentage);
                            }
                        }
                    }
                }

                val videoModifier = preparedVideoRequestModifier
                if(actualVideoSource is IVideoUrlSource)
                    videoFileSize = when (videoSource!!.container) {
                        "application/vnd.apple.mpegurl" -> {
                            // Stored as an HlsSegmentStore, which keeps the HLS container
                            videoOverrideContainer = null;
                            downloadHlsSource("Video", client, videoModifier, videoSource!!.getVideoUrl(), File(downloadDir, videoFileName!!), estimateHlsSize(videoSource!!.bitrate), progressCallback)
                        }
                        else -> downloadFileSource("Video", client, videoModifier, videoSource!!.getVideoUrl(), File(downloadDir, videoFileName!!), progressCallback)
                    }
                else if(actualVideoSource is JSDashManifestRawSource) {
                    if(actualAudioSource == null)
                        videoFileSize = downloadDashFileSource("Video", client, actualVideoSource, File(downloadDir, videoFileName!!), progressCallback, 3,
                            File(downloadDir, audioFileName!!));
                    else
                        videoFileSize = downloadDashFileSource("Video", client, actualVideoSource, File(downloadDir, videoFileName!!), progressCallback, 1);
                }
                else if(actualVideoSource is JSUMPSource) {
                    val umpAudioFile = if((actualAudioSource == null || actualAudioSource is JSUMPAudioSource) && audioFileName != null) File(downloadDir, audioFileName!!) else null;
                    val sizes = downloadUMPSource(client, actualVideoSource, File(downloadDir, videoFileName!!),
                        umpAudioFile, progressCallback, (actualAudioSource as? JSUMPAudioSource)?.format);
                    videoFileSize = sizes.first;
                    if(sizes.second > 0) audioFileSize = sizes.second;
                }
                else throw NotImplementedError("NotImplemented video download: " + actualVideoSource.javaClass.name);
                notifyPlaybackChanged();
            });
        }
        if(actualAudioSource != null && !(actualVideoSource is JSUMPSource && actualAudioSource is JSUMPAudioSource)) {
            sourcesToDownload.add(async {
                Logger.i(TAG, "Started downloading audio");

                var lastEmit = 0L;
                val progressCallback = { length: Long, totalRead: Long, speed: Long ->
                    synchronized(progressLock) {
                        lastAudioLength = length;
                        lastAudioRead = totalRead;
                        downloadSpeedAudio = speed;
                        if(lastAudioLength > 0)
                            audioFileSize = lastAudioLength;

                        val totalLength = lastVideoLength + lastAudioLength;
                        val total = lastVideoRead + lastAudioRead;
                        if(totalLength > 0) {
                            val percentage = (total / totalLength.toDouble());
                            progress = percentage;

                            val now = System.currentTimeMillis();
                            if(now - lastEmit > 200) {
                                lastEmit = System.currentTimeMillis();
                                onProgress?.invoke(percentage);
                                onProgressChanged.emit(percentage);
                            }
                        }
                    }
                }

                val audioModifier = preparedAudioRequestModifier
                if(actualAudioSource is IAudioUrlSource)
                    audioFileSize = when (audioSource!!.container) {
                        "application/vnd.apple.mpegurl" -> {
                            audioOverrideContainer = null;
                            downloadHlsSource("Audio", client, audioModifier, audioSource!!.getAudioUrl(), File(downloadDir, audioFileName!!), estimateHlsSize(audioSource!!.bitrate), progressCallback)
                        }
                        else -> downloadFileSource("Audio", client, audioModifier, audioSource!!.getAudioUrl(), File(downloadDir, audioFileName!!), progressCallback)
                    }
                else if(actualAudioSource is JSDashManifestRawAudioSource) {
                    audioFileSize = downloadDashFileSource("Audio", client, actualAudioSource, File(downloadDir, audioFileName!!), progressCallback, 2);
                }
                else if(actualAudioSource is JSUMPAudioSource) {
                    audioFileSize = downloadUMPAudioOnly(client, actualAudioSource, File(downloadDir, audioFileName!!), progressCallback);
                }
                else throw NotImplementedError("NotImplemented audio download: " + actualAudioSource.javaClass.name);
                notifyPlaybackChanged();
            });
        }
        if (subtitleSource != null) {
            sourcesToDownload.add(async {
                File(downloadDir, subtitleFileName!!).writeText(subtitleSource!!._subtitles)
            });
        }

        var wasSuccesful = false;
        try {
            awaitAll(*sourcesToDownload.toTypedArray());
            wasSuccesful = true;
        }
        catch(runtimeEx: RuntimeException) {
            if(runtimeEx.cause != null)
                throw runtimeEx.cause!!;
            else
                throw runtimeEx;
        }
        catch(ex: Throwable) {
            throw ex;
        }
        finally {
            if(!wasSuccesful) {
                try {
                    // What can be continued stays for the next attempt, unless the download was removed
                    deleteFiles(keepResumable = !isCancelled);
                }
                catch(iex: Throwable) {
                    Logger.e(TAG, "Failed to delete files after failure:\n${iex.message}", iex);
                }
            }
        }
    }

    /** Whether the files hold the whole video already, true only for downloads stored as HLS segments. */
    fun isStoredCompletely(): Boolean {
        val files = listOfNotNull(videoFilePath, audioFilePath).map { File(it) };
        return files.isNotEmpty() && files.all { HlsSegmentStore.open(it)?.isComplete == true };
    }
    /** Bytes this download has on disk so far. */
    fun storedBytes(): Long {
        return listOfNotNull(videoFilePath, audioFilePath).sumOf {
            val file = File(it);
            // A partial file is as long as its last byte reaches, with holes before it
            PartialFileStore.open(file)?.presentBytes ?: file.length();
        };
    }
    /** Size by bitrate and duration, 0 when the sources do not tell a bitrate. */
    fun estimatedSize(): Long {
        val bitrate = (videoSourceToUse?.bitrate ?: 0).toLong() + (audioSourceToUse?.bitrate ?: overrideResultAudioSource?.bitrate ?: 0).toLong();
        return bitrate * videoEither.duration / 8;
    }

    /**
     * This download as a downloaded video that plays what is stored so far, or null while it has
     * nothing that plays before the download is complete. HLS segment stores and files that
     * download in ranges do. [details] stands in for the video's details while the download has none.
     */
    fun toPartialLocal(details: IPlatformVideoDetails): VideoLocal? {
        val videoFile = videoFilePath?.let { File(it) };
        val audioFile = audioFilePath?.let { File(it) };
        if(videoFile == null && audioFile == null)
            return null;
        // Every track has to be playable, a video without its audio is of no use
        for(file in listOfNotNull(videoFile, audioFile)) {
            if(HlsSegmentStore.isStore(file))
                continue;
            // A file in ranges plays once its start is there, that is where its headers are
            val store = PartialFileStore.open(file);
            if(store == null) {
                // A short track may have finished and lost its .parts file before the other started.
                val size = if(file == videoFile) videoFileSize else audioFileSize;
                if(size == null || size <= 0 || file.length() != size || PartialFileStore.isStore(file))
                    return null;
            }
            else if(store.presentEnd(0) <= 0)
                return null;
        }

        val local = VideoLocal(videoDetails ?: SerializedPlatformVideoDetails.fromVideo(details, listOf()), null);
        if(videoFile != null) {
            val source = videoSourceToUse;
            val isHls = HlsSegmentStore.isStore(videoFile);
            local.videoSource.add(if(source != null)
                LocalVideoSource.fromSource(source, videoFile.absolutePath, videoFile.length(), videoOverrideContainer)
            else
                LocalVideoSource(targetVideoName ?: "Download", videoFile.absolutePath, videoFile.length(), 0, 0, details.duration,
                    if(isHls) HLS_CONTAINER else "video/" + videoFile.extension));
        }
        if(audioFile != null) {
            val source = overrideResultAudioSource ?: audioSourceToUse;
            val isHls = HlsSegmentStore.isStore(audioFile);
            local.audioSource.add(if(source != null)
                LocalAudioSource.fromSource(source, audioFile.absolutePath, audioFile.length(), audioOverrideContainer)
            else
                LocalAudioSource(targetAudioName ?: "Download", audioFile.absolutePath, audioFile.length(), targetBitrate?.toInt() ?: 0,
                    if(isHls) HLS_CONTAINER else "audio/" + audioFile.extension));
        }
        local.groupID = groupID;
        local.groupType = groupType;
        local.auto = auto;
        return local;
    }

    /**
     * Deletes the video and audio files this download has written so far. With [keepResumable],
     * files that a later attempt can continue from (HLS segment stores and files in ranges) are
     * left in place.
     */
    fun deleteFiles(keepResumable: Boolean = false) {
        for(path in listOfNotNull(videoFilePath, audioFilePath)) {
            val file = File(path);
            if(HlsSegmentStore.isStore(file)) {
                if(!keepResumable) {
                    Logger.i(TAG, "Deleting partial download ${file.name}");
                    HlsSegmentStore.delete(file);
                }
            }
            else if(PartialFileStore.isStore(file)) {
                if(!keepResumable) {
                    Logger.i(TAG, "Deleting partial download ${file.name}");
                    PartialFileStore.delete(file);
                }
            }
            else if(file.exists()) {
                Logger.i(TAG, "Deleting remaining file ${file.name}");
                file.delete();
            }
        }
    }

    private fun decryptSegment(encryptedSegment: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        val secretKey = SecretKeySpec(key, "AES")
        val ivSpec = IvParameterSpec(iv)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, ivSpec)
        return cipher.doFinal(encryptedSegment)
    }

    private fun estimateHlsSize(bitrate: Int?): Long {
        val durationSeconds = videoDetails?.duration ?: 0
        return (bitrate ?: 0).toLong() * durationSeconds / 8
    }

    /**
     * Downloads an HLS variant playlist into an [HlsSegmentStore] at [targetFile]: the segments as
     * the server delivers them (decrypted), nothing remuxed. A store that already holds part of the
     * same stream is continued. [estimatedSize] (from the advertised bitrate, 0 if unknown) is
     * reported as the length until enough of the stream is downloaded to extrapolate from. Returns
     * the size of [targetFile].
     */
    private suspend fun downloadHlsSource(name: String, client: ManagedHttpClient, modifier: IRequestModifier?, hlsUrl: String, targetFile: File, estimatedSize: Long, onProgress: (Long, Long, Long) -> Unit): Long {
        class Resource(val url: String, val rangeStart: Long?, val rangeLength: Long?, val iv: ByteArray?)

        fun downloadBytes(url: String, rangeStart: Long? = null, rangeLength: Long? = null): ByteArray {
            val headers = mutableMapOf<String, String>()

            if (rangeStart != null) {
                if (rangeLength != null && rangeLength > 0) {
                    val end = rangeStart + rangeLength - 1
                    headers["Range"] = "bytes=$rangeStart-$end"
                } else {
                    headers["Range"] = "bytes=$rangeStart-"
                }
            }

            val resp = client.get(url, headers, modifier)
            if (!resp.isOk) {
                resp.body?.close()
                throw IllegalStateException("Failed to download HLS resource ($url): HTTP ${resp.code}")
            }

            val body = resp.body ?: throw IllegalStateException("Failed to download HLS resource ($url): Empty body")
            val bytes = body.bytes()
            body.close()
            return bytes
        }

        fun buildSequenceIv(sequenceNumber: Long): ByteArray {
            return ByteBuffer.allocate(16)
                .putLong(0L)
                .putLong(sequenceNumber)
                .array()
        }

        // Twitch now and then answers with a playlist that is cut off, the next try gets the whole one
        var playlistAttempt = 0
        val variantPlaylist = run {
            while (true) {
                val playlistResp = client.get(hlsUrl, mutableMapOf(), modifier)

                if (!playlistResp.isOk) {
                    playlistResp.close();
                    throw IllegalStateException("Failed to get variant playlist: ${playlistResp.code}");
                }

                val vpContent = playlistResp.body?.string()
                    ?: throw IllegalStateException("Variant playlist content is empty")

                val playlist = HLS.parseVariantPlaylist(vpContent, hlsUrl)
                // A playlist that is still growing, or that came in short, must not pass for the whole video
                val playlistEnded = playlist.segments.any { it is HLS.EndListSegment }
                val playlistSeconds = playlist.segments.filterIsInstance<HLS.MediaSegment>().sumOf { it.duration }
                val videoSeconds = videoDetails?.duration ?: 0
                Logger.i(TAG, "HLS playlist for '$name': ${playlistSeconds.toLong()}s of ${videoSeconds}s, type ${playlist.playlistType}, ended $playlistEnded")
                val problem = if (!playlistEnded)
                    "The HLS playlist has no end yet, the video is still live or the playlist came in cut off"
                else if (videoSeconds > 60 && playlistSeconds < videoSeconds * 0.5)
                    "The HLS playlist only covers ${playlistSeconds.toLong()}s of the ${videoSeconds}s video"
                else null
                if (problem == null)
                    return@run playlist
                if (++playlistAttempt >= HLS_PLAYLIST_TRIES)
                    throw IllegalStateException(problem)
                Logger.w(TAG, "Download '$name' fetches the playlist again (try ${playlistAttempt + 1}): $problem")
                delay(1500L * playlistAttempt)
            }
            @Suppress("UNREACHABLE_CODE")
            throw IllegalStateException("unreachable")
        }
        val hlsDec = variantPlaylist.decryptionInfo
        val useDecryption = hlsDec != null && !hlsDec.method.equals("NONE", ignoreCase = true)
        var keyBytes: ByteArray? = null
        var staticIvBytes: ByteArray? = null

        if (useDecryption) {
            if (!hlsDec.method.equals("AES-128", ignoreCase = true)) {
                throw UnsupportedOperationException("HLS decryption method '${hlsDec.method}' is not supported.")
            }

            val keyUrl = hlsDec.keyUrl ?: throw IllegalStateException("Encrypted HLS playlist without key URI is not supported.")

            keyBytes = downloadBytes(keyUrl)
            if (!hlsDec.iv.isNullOrEmpty()) {
                staticIvBytes = hlsDec.iv.hexStringToByteArray()
            }
        }

        // Work out every resource up front. A byte range without a start continues where the
        // previous range of the same URL ended, so the ranges depend on playlist order.
        val mediaSequence = variantPlaylist.mediaSequence ?: 0L
        val rangeOffsets = mutableMapOf<String, Long>()
        fun nextRange(url: String, start: Long, length: Long): Pair<Long?, Long?> {
            if (length <= 0) return Pair(null, null)
            val rangeStart = if (start >= 0) start else rangeOffsets[url] ?: 0L
            rangeOffsets[url] = rangeStart + length
            return Pair(rangeStart, length)
        }

        val mapUrl = variantPlaylist.mapUrl?.ifEmpty { null }
        val map = mapUrl?.let {
            val (start, length) = nextRange(it, variantPlaylist.mapBytesStart, variantPlaylist.mapBytesLength)
            if (useDecryption && staticIvBytes == null)
                throw UnsupportedOperationException("Encrypted EXT-X-MAP without explicit IV is not supported.")
            Resource(it, start, length, staticIvBytes)
        }

        val segments = mutableListOf<Resource>()
        val durations = mutableListOf<Double>()
        val discontinuities = mutableListOf<Boolean>()
        var discontinuityPending = false
        for (segment in variantPlaylist.segments) {
            if (segment is HLS.DiscontinuitySegment) {
                discontinuityPending = true
                continue
            }
            if (segment !is HLS.MediaSegment) continue
            val (start, length) = nextRange(segment.uri, segment.bytesStart, segment.bytesLength)
            val iv = if (!useDecryption) null else staticIvBytes ?: buildSequenceIv(mediaSequence + segments.size)
            segments.add(Resource(segment.uri, start, length, iv))
            durations.add(segment.duration)
            // A discontinuity before the first segment says nothing a player needs
            discontinuities.add(discontinuityPending && segments.size > 1)
            discontinuityPending = false
        }
        if (segments.isEmpty())
            throw IllegalStateException("HLS playlist has no segments")

        val uriExtension = try {
            java.net.URI(segments[0].url).path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        } catch (_: Throwable) { "" }
        val extension = if (Regex("[a-z0-9]{1,5}").matches(uriExtension)) uriExtension else if (map != null) "m4s" else "ts"
        val layout = HlsSegmentStore.Layout(durations.toDoubleArray(), discontinuities.toBooleanArray(), map != null, extension)

        suspend fun fetch(resource: Resource): ByteArray {
            var attempt = 0
            while (true) {
                if (isCancelled) throw CancellationException("Cancelled")
                try {
                    val bytes = downloadBytes(resource.url, resource.rangeStart, resource.rangeLength)
                    return if (resource.iv != null) decryptSegment(bytes, keyBytes ?: throw IllegalStateException("Decryption key bytes are missing."), resource.iv) else bytes
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Throwable) {
                    // The rest of the download is kept either way, a few quick tries here just save
                    // a trip through the service's retry on a dropped connection
                    if (++attempt > HLS_SEGMENT_RETRIES) throw ex
                    Logger.w(TAG, "Download '$name' retrying ${resource.url} (attempt $attempt): ${ex.message}")
                    delay(1000L shl (attempt - 1))
                }
            }
        }

        val store = try {
            HlsSegmentStore.openOrCreate(targetFile, layout)
        } catch (ioex: IOException) {
            throw if (ioex.message?.contains("ENOSPC") == true) Exception("Not enough space on device", ioex) else ioex
        }
        store.beginWriting()
        notifyPlaybackChanged()
        try {
            if (store.storedBytes > 0)
                Logger.i(TAG, "Download '$name' continues with ${(store.presentDuration / store.totalDuration * 100).toInt()}% already stored")

            if (map != null && !store.hasMapData) {
                Logger.i(TAG, "Downloading HLS initialization map")
                store.writeMap(fetch(map))
            }

            val relatedPlugin = (video?.url ?: videoDetails?.url)?.let { StatePlatform.instance.getContentClient(it) }?.let { if(it is JSClient) it else null };
            val maxParallel = if(relatedPlugin != null && relatedPlugin.config.maxDownloadParallelism > 0)
                relatedPlugin.config.maxDownloadParallelism else 99;
            val concurrency = Math.min(maxParallel, Settings.instance.downloads.getByteRangeThreadCount()).coerceIn(1, HLS_MAX_PARALLEL);
            Logger.i(TAG, "Download '$name' HLS, ${segments.size} segments, $concurrency at a time")

            val speedLock = Object()
            var bytesSinceLastSpeedUpdate = 0L
            var lastSpeedUpdateTime = System.currentTimeMillis()
            var lastSpeed = 0L

            fun reportProgress(newBytes: Long) {
                val stored = store.storedBytes
                // Extrapolate by playback time, since segment sizes vary a lot (e.g. a static
                // "starting soon" screen at the start of a stream). Early on, prefer the bitrate estimate.
                val timeFraction = if (store.totalDuration > 0) store.presentDuration / store.totalDuration else 0.0
                val expectedTotal = when {
                    store.isComplete -> stored
                    estimatedSize > 0 && timeFraction < 0.05 -> maxOf(estimatedSize, stored)
                    timeFraction > 0 -> (stored / timeFraction).toLong()
                    else -> stored
                }
                val speed = synchronized(speedLock) {
                    bytesSinceLastSpeedUpdate += newBytes
                    val now = System.currentTimeMillis()
                    val elapsed = now - lastSpeedUpdateTime
                    if (elapsed >= 500 && bytesSinceLastSpeedUpdate > 0) {
                        lastSpeed = (bytesSinceLastSpeedUpdate * 1000L / elapsed)
                        bytesSinceLastSpeedUpdate = 0
                        lastSpeedUpdateTime = now
                    }
                    lastSpeed
                }
                onProgress(expectedTotal, stored, speed)
            }
            reportProgress(0)

            coroutineScope {
                repeat(concurrency) {
                    launch(Dispatchers.IO) {
                        while (true) {
                            if (isCancelled) throw CancellationException("Cancelled")
                            ensureActive()
                            // The store picks what a player is waiting for first
                            val index = store.claimNext() ?: break
                            val bytes = try {
                                fetch(segments[index])
                            } catch (ex: Throwable) {
                                store.release(index)
                                throw ex
                            }
                            store.writeSegment(index, bytes)
                            reportProgress(bytes.size.toLong())
                        }
                    }
                }
            }

            if (!store.isComplete)
                throw IllegalStateException("HLS download ended with segments missing")
            Logger.i(TAG, "Finished HLS Source for $name")
            return targetFile.length()
        } catch (ioex: IOException) {
            // The store stays on disk, the next attempt continues from it
            if (ioex.message?.contains("ENOSPC") == true)
                throw Exception("Not enough space on device", ioex)
            else
                throw ioex
        } finally {
            store.endWriting()
        }
    }

    private fun downloadDashFileSource(name: String, client: ManagedHttpClient, source: IJSDashManifestRawSource, targetFile: File, onProgress: (Long, Long, Long) -> Unit, downloadType: Int = 0, targetFileAudio: File? = null): Long {
        if(targetFile.exists())
            targetFile.delete();
        if(targetFileAudio?.exists() ?: false)
            targetFileAudio.delete();

        targetFile.createNewFile();
        targetFileAudio?.createNewFile();

        val sourceLength: Long?;
        val sourceLengthAudio: Long?;
        val fileStream = FileOutputStream(targetFile);
        val fileStream2 = if(targetFileAudio != null) FileOutputStream(targetFileAudio) else null;

        var executor: JSRequestExecutor? = null;
        try{
            var manifest = source.manifest;
            if(source.hasGenerate)
                manifest = source.generate();
            if(manifest == null)
                throw IllegalStateException("No manifest after generation");

            //TODO: Temporary naive assume single-sourced dash
            val foundTemplates = REGEX_DASH_TEMPLATE_WITH_MIME.findAll(manifest);
            val foundTemplate = when(downloadType) {
                1 -> foundTemplates.find({ it.groupValues[1].contains("video/") });
                2 -> foundTemplates.find({ it.groupValues[1].contains("audio/") });
                else -> foundTemplates.find({ it.groupValues[1].contains("video/") });
            }
            if(foundTemplate == null || foundTemplate.groupValues.size != 4)
                throw IllegalStateException("No SegmentTemplate found in manifest (unsupported dash?)");
            val foundTemplateUrl = foundTemplate.groupValues[2];
            val foundCues = REGEX_DASH_CUE.findAll(foundTemplate.groupValues[3]).toList();
            if(foundCues.count() <= 0)
                throw IllegalStateException("No Cues found in manifest (unsupported dash?)");

            val foundTemplate2 = if(downloadType == 3) foundTemplates.find({ it.groupValues[1].contains("audio/") }); else null;
            val foundTemplateUrl2 = if(foundTemplate2 != null) foundTemplate2.groupValues[2] else null;
            val foundCues2 = if(foundTemplate2 != null) REGEX_DASH_CUE.findAll(foundTemplate2.groupValues[3]).toList() else null;
            val foundCues2Downloaded = hashSetOf<MatchResult>();

            if(foundTemplate2 != null)
                overrideResultAudioSource = LocalAudioSource((videoSource?.name)?.let { it + " [audio]" } ?: "audio", "", 0, 0, foundTemplate2.groupValues[1], REGEX_CODECS.find(foundTemplate2.groupValues[0])?.groupValues?.get(1) ?: "", Language.UNKNOWN);

            executor = if(source is JSSource && source.hasRequestExecutor)
                source.getRequestExecutor();
            else
                null;

            val modifier = if (source is JSSource && source.hasRequestModifier)
                source.getRequestModifier();
            else
                null;
            val speedTracker = SpeedTracker(1000);

            Logger.i(TAG, "Download $name Dash, CueCount: " + foundCues.count().toString());

            var written: Long = 0;
            var written2: Long = 0;
            var indexCounter = 0;
            var indexCounter2 = 0;
            onProgress(foundCues.count().toLong(), 0, 0);
            val totalCues = foundCues.count().toLong() + (foundCues2?.count()?.toLong() ?: 0)
            val lastCue = foundCues.lastOrNull();
            for(cue in foundCues) {
                val t = cue.groupValues[1];
                val d = cue.groupValues[2];

                Logger.i(TAG, "Downloading cue ${indexCounter}")
                val url = foundTemplateUrl.replace("\$Number\$", (indexCounter).toString());
                val data = executeOrGet(client, executor, modifier, url)
                fileStream.write(data, 0, data.size);
                speedTracker.addWork(data.size.toLong());
                written += data.size;

                onProgress(totalCues, indexCounter.toLong() + indexCounter2.toLong(), speedTracker.lastSpeed);


                indexCounter++;

                if(foundCues2 != null && foundTemplateUrl2 != null && fileStream2 != null) {
                    val toDownload = if(lastCue != null && cue == lastCue)
                        foundCues2.filter { !foundCues2Downloaded.contains(it) }.toList() else
                        foundCues2.filter { !foundCues2Downloaded.contains(it) && (it.groupValues[1].toLong()) < t.toLong() }.toList();
                    Logger.i(TAG, "Downloading audio cues (${toDownload.size})")
                    for(cue2 in toDownload) {
                        val index2 = foundCues2.indexOf(cue2);
                        val t2 = cue2.groupValues[1];
                        val d2 = cue2.groupValues[2];
                        val url2 = foundTemplateUrl2!!.replace("\$Number\$", (index2).toString());
                        val data = executeOrGet(client, executor, modifier, url2)
                        fileStream2.write(data, 0, data.size);
                        speedTracker.addWork(data.size.toLong());
                        written2 += data.size;
                        indexCounter2++;

                        foundCues2Downloaded.add(cue2);
                        onProgress(totalCues, indexCounter.toLong() + indexCounter2.toLong(), speedTracker.lastSpeed);
                    }
                }
            }

            try {
                val tailUrl = foundTemplateUrl.replace("\$Number\$", indexCounter.toString());
                Logger.i(TAG, "Downloading tail segment (segIndex=$indexCounter)");
                val tailData = executeOrGet(client, executor, modifier, tailUrl);
                fileStream.write(tailData, 0, tailData.size);
                speedTracker.addWork(tailData.size.toLong());
                written += tailData.size;
            } catch (ex: Throwable) {
                Logger.w(TAG, "$name tail segment fetch (segIndex=$indexCounter) failed; continuing without it", ex);
            }

            if (foundCues2 != null && foundTemplateUrl2 != null && fileStream2 != null) {
                try {
                    val tailUrl2 = foundTemplateUrl2!!.replace("\$Number\$", foundCues2.size.toString());
                    Logger.i(TAG, "Downloading audio tail segment (segIndex=${foundCues2.size})");
                    val tailData2 = executeOrGet(client, executor, modifier, tailUrl2);
                    fileStream2.write(tailData2, 0, tailData2.size);
                    speedTracker.addWork(tailData2.size.toLong());
                    written2 += tailData2.size;
                } catch (ex: Throwable) {
                    Logger.w(TAG, "$name(audio) tail segment fetch (segIndex=${foundCues2.size}) failed; continuing without it", ex);
                }
            }

            sourceLength = written;
            sourceLengthAudio = written2;

            Logger.i(TAG, "$name downloadSource Finished");
        }
        catch(scriptEx: ScriptReloadRequiredException) {
            if(targetFile.exists() ?: false)
                targetFile.delete();
            if(targetFileAudio?.exists() ?: false)
                targetFileAudio.delete();

            createNewPluginClient();
            throw scriptEx;
        }
        catch(ioex: IOException) {
            if(targetFile.exists() ?: false)
                targetFile.delete();
            if(targetFileAudio?.exists() ?: false)
                targetFileAudio.delete();
            if(ioex.message?.contains("ENOSPC") ?: false)
                throw Exception("Not enough space on device", ioex);
            else
                throw ioex;
        }
        catch(ex: Throwable) {
            if(targetFile.exists() ?: false)
                targetFile.delete();
            if(targetFileAudio?.exists() ?: false)
                targetFileAudio.delete();
            throw ex;
        }
        finally {
            fileStream.close();
            fileStream2?.close();
            executor?.closeAsync()
        }
        if(sourceLengthAudio != null && sourceLengthAudio > 0)
            audioFileSize = sourceLengthAudio
        return sourceLength!!;
    }

    private fun selectBestUMPVideoFormat(source: JSUMPSource): SabrFormat? {
        source.format?.let { return it };
        if(source.videoFormats.isEmpty()) return null;
        val target = targetPixelCount;
        return if(target != null && target > 0)
            source.videoFormats.minByOrNull { kotlin.math.abs(it.width.toLong() * it.height - target) }
        else
            source.videoFormats.maxByOrNull { it.height.toLong() * 100000 + it.bitrate };
    }
    private fun selectBestUMPAudioFormat(source: JSUMPSource): SabrFormat? {
        if(source.audioFormats.isEmpty()) return null;
        val original = source.audioFormats.filter { it.isOriginalAudio };
        val pool = if(original.isNotEmpty()) original else source.audioFormats;
        return pool.maxByOrNull { it.bitrate };
    }
    private fun umpContainerToExtension(mime: String?): String = when {
        mime == null -> "mp4";
        mime.contains("webm") -> "webm";
        mime.contains("mp4") -> "mp4";
        else -> "mp4";
    }

    private fun downloadUMPSource(client: ManagedHttpClient, source: JSUMPSource, videoFile: File, audioFile: File?, onProgress: (Long, Long, Long) -> Unit, audioFormat: SabrFormat? = null): Pair<Long, Long> {
        if(source.isLive)
            throw DownloadException("Live streams cannot be downloaded", false);
        val video = selectBestUMPVideoFormat(source);
        val audio = audioFormat ?: selectBestUMPAudioFormat(source);
        if(video == null && audio == null)
            throw DownloadException("UMP source has no downloadable formats", false);

        val durationSec = source.duration.coerceAtLeast(0);
        val videoEstimate = if(video != null) video.bitrate.toLong() / 8 * durationSec else 0L;
        val audioEstimate = if(audio != null) audio.bitrate.toLong() / 8 * durationSec else 0L;

        if(video != null)
            videoOverrideContainer = video.containerMimeType;

        if(audio != null && audioFile != null) {
            overrideResultAudioSource = LocalAudioSource(
                (source.name) + " [audio]", "", 0, audio.bitrate,
                audio.containerMimeType, audio.codecs, audio.language ?: Language.UNKNOWN);
            audioOverrideContainer = audio.containerMimeType;
        }

        val spec = source.toStreamSpec({ client });
        val concurrency = umpDownloadConcurrency();
        val progress = UMPProgress(onProgress);
        if(video != null) progress.seed(SabrSession.ROLE_VIDEO, videoEstimate);
        if(audio != null && audioFile != null) progress.seed(SabrSession.ROLE_AUDIO, audioEstimate);

        val tracks = ArrayList<UMPDownloadTrack>();
        if(video != null) tracks.add(UMPDownloadTrack(SabrSession.ROLE_VIDEO, video, videoFile, videoEstimate) { read, estimate ->
            progress.report(SabrSession.ROLE_VIDEO, read, estimate);
        });
        if(audio != null && audioFile != null) tracks.add(UMPDownloadTrack(SabrSession.ROLE_AUDIO, audio, audioFile, audioEstimate) { read, estimate ->
            progress.report(SabrSession.ROLE_AUDIO, read, estimate);
        });
        val lengths = downloadUMPTracksParallel(spec, tracks, durationSec, concurrency);
        return Pair(lengths[SabrSession.ROLE_VIDEO] ?: 0L, lengths[SabrSession.ROLE_AUDIO] ?: 0L);
    }

    private fun downloadUMPAudioOnly(client: ManagedHttpClient, source: JSUMPAudioSource, audioFile: File, onProgress: (Long, Long, Long) -> Unit): Long {
        val parent = source.parent;
        if(parent.isLive)
            throw DownloadException("Live streams cannot be downloaded", false);
        val format = source.format;

        audioOverrideContainer = format.containerMimeType;
        val durationSec = parent.duration.coerceAtLeast(0);
        val estimate = format.bitrate.toLong() / 8 * durationSec;

        val spec = parent.toStreamSpec({ client });
        val progress = UMPProgress(onProgress);
        progress.seed(SabrSession.ROLE_AUDIO, estimate);
        val length = downloadUMPTrackParallel(spec, SabrSession.ROLE_AUDIO, format, durationSec, audioFile, umpDownloadConcurrency(), estimate) { read, est ->
            progress.report(SabrSession.ROLE_AUDIO, read, est);
        };
        progress.complete(SabrSession.ROLE_AUDIO, length);
        return length;
    }

    private class UMPProgress(private val onProgress: (Long, Long, Long) -> Unit) {
        private val lock = Object();
        private val read = HashMap<Int, Long>();
        private val totals = HashMap<Int, Long>();
        private var windowStartMs = 0L;
        private var windowStartBytes = 0L;
        private var speed = 0L;
        private var lastEmitMs = 0L;

        fun seed(role: Int, estimate: Long) {
            synchronized(lock) {
                read[role] = 0;
                totals[role] = estimate;
            }
        }

        fun report(role: Int, trackRead: Long, trackTotal: Long) = emit(role, trackRead, trackTotal, false);
        fun complete(role: Int, trackLength: Long) = emit(role, trackLength, trackLength, true);

        private fun emit(role: Int, trackRead: Long, trackTotal: Long, force: Boolean) {
            synchronized(lock) {
                read[role] = trackRead;
                totals[role] = maxOf(trackTotal, trackRead);

                val totalRead = read.values.sum();
                val totalLength = totals.values.sum();
                val now = System.currentTimeMillis();

                if(windowStartMs == 0L) {
                    windowStartMs = now;
                    windowStartBytes = totalRead;
                }
                else if(now - windowStartMs >= SPEED_WINDOW_MS) {
                    speed = (totalRead - windowStartBytes) * 1000L / (now - windowStartMs);
                    windowStartMs = now;
                    windowStartBytes = totalRead;
                }

                if(force || now - lastEmitMs >= 200) {
                    lastEmitMs = now;
                    onProgress(maxOf(totalLength, totalRead), totalRead, speed);
                }
            }
        }

        companion object {
            private const val SPEED_WINDOW_MS = 1000L;
        }
    }

    private fun awaitUMPSegment(session: SabrSession, buffer: com.futo.platformplayer.sabr.SabrTrackBuffer, isInit: Boolean, sequence: Int): com.futo.platformplayer.sabr.SabrSegment? {
        val deadline = System.currentTimeMillis() + UMP_DOWNLOAD_POLL_MS;
        while(System.currentTimeMillis() < deadline) {
            if(isCancelled) throw CancellationException("Download got cancelled");
            session.fatalError?.let { throw it };

            val segment = if(isInit) buffer.initSegment else buffer.get(sequence);
            if(segment != null) {
                while(!segment.isComplete) {
                    if(isCancelled) throw CancellationException("Download got cancelled");
                    session.fatalError?.let { throw it };
                    if(System.currentTimeMillis() >= deadline) return null;
                    session.wakePump();
                    buffer.awaitBytes(segment, segment.size, 2000);
                }
                return segment;
            }

            session.wakePump();
            buffer.awaitSequence(sequence, 2000);
        }
        return null;
    }

    private fun umpDownloadConcurrency(): Int {
        val plugin = (video?.url ?: videoDetails?.url)?.let { StatePlatform.instance.getContentClient(it) }?.let { if(it is JSClient) it else null };
        val maxParallel = if(plugin != null && plugin.config.maxDownloadParallelism > 0) plugin.config.maxDownloadParallelism else 99;
        return Math.min(maxParallel, Settings.instance.downloads.getByteRangeThreadCount()).coerceIn(1, 6);
    }

    private fun awaitUMPSegmentAt(session: SabrSession, buffer: com.futo.platformplayer.sabr.SabrTrackBuffer, positionUs: Long): com.futo.platformplayer.sabr.SabrSegment? {
        val deadline = System.currentTimeMillis() + UMP_DOWNLOAD_POLL_MS;
        while(System.currentTimeMillis() < deadline) {
            if(isCancelled) throw CancellationException("Download got cancelled");
            session.fatalError?.let { throw it };

            val segment = buffer.firstCovering(positionUs);
            if(segment != null) {
                while(!segment.isComplete) {
                    if(isCancelled) throw CancellationException("Download got cancelled");
                    session.fatalError?.let { throw it };
                    if(System.currentTimeMillis() >= deadline) return null;
                    session.wakePump();
                    buffer.awaitBytes(segment, segment.size, 2000);
                }
                return segment;
            }

            session.wakePump();
            buffer.awaitCovering(positionUs, 2000);
        }
        return null;
    }

    private class UMPDownloadTrack(val role: Int, val format: SabrFormat, val targetFile: File,
        val fallbackEstimate: Long, val onRead: (Long, Long) -> Unit) {
        val tmpDir = File(targetFile.parentFile, targetFile.name + ".umpparts");
        val claimed = ConcurrentHashMap.newKeySet<Int>();
        val initSize = AtomicLong(0);
        val segmentBytes = AtomicLong(0);
        val endSegment = AtomicInteger(0);
        val initBytes = java.util.concurrent.atomic.AtomicReference<ByteArray?>(null);
        val formatInit = java.util.concurrent.atomic.AtomicReference<FormatInitializationMetadata?>(null);
        private val progressLock = Any();

        fun report() = synchronized(progressLock) {
            val init = initSize.get();
            val segments = segmentBytes.get();
            val count = claimed.size;
            val end = endSegment.get();
            val written = init + segments;
            val estimate = if(end > 0 && count > 0) init + segments * end / count else fallbackEstimate;
            onRead(written, maxOf(estimate, written));
        }
    }

    private fun downloadUMPTrackParallel(spec: SabrStreamSpec, role: Int, format: SabrFormat, durationSec: Long,
        targetFile: File, concurrency: Int, fallbackEstimate: Long, onRead: (Long, Long) -> Unit): Long {
        return downloadUMPTracksParallel(spec, listOf(UMPDownloadTrack(role, format, targetFile, fallbackEstimate, onRead)),
            durationSec, concurrency).getValue(role);
    }

    private fun downloadUMPTracksParallel(spec: SabrStreamSpec, tracks: List<UMPDownloadTrack>, durationSec: Long,
        concurrency: Int): Map<Int, Long> {
        if(tracks.isEmpty()) throw DownloadException("No UMP tracks selected", false);
        val totalUs = durationSec * 1_000_000L;
        val maxBySlice = if(durationSec > 0) (durationSec / UMP_PARALLEL_MIN_SLICE_SEC).toInt() else 1;
        val n = if(totalUs > 0) concurrency.coerceIn(1, 6).coerceAtMost(maxBySlice.coerceAtLeast(1)) else 1;
        val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>(null);
        val sessions = java.util.concurrent.CopyOnWriteArrayList<SabrSession>();
        val pool = Executors.newFixedThreadPool(n * tracks.size);
        try {
            for(track in tracks) {
                if(track.targetFile.exists()) track.targetFile.delete();
                if(track.tmpDir.exists()) track.tmpDir.deleteRecursively();
                if(!track.tmpDir.mkdirs()) throw IOException("Could not create UMP download directory");
            }
            val futures = (0 until n).flatMap { i ->
                val startUs = if(totalUs > 0) i * totalUs / n else 0;
                val endUs = if(i == n - 1) Long.MAX_VALUE else (i + 1) * totalUs / n;
                val session = spec.createSession().apply { keepBehindUs = UMP_DOWNLOAD_KEEP_BEHIND_US };
                sessions.add(session);
                val positions = tracks.associate { it.role to startUs }.toMutableMap();
                val positionLock = Any();
                val remaining = AtomicInteger(tracks.size);
                session.setPlaybackPosition(startUs);
                for(track in tracks) session.setDemand(track.role, track.format, startUs);
                if(startUs > 0) session.restart(startUs, true);
                session.start();
                tracks.map { track ->
                    pool.submit {
                        val buffer = session.bufferFor(track.format);
                        fun checkState() {
                            failure.get()?.let { throw it };
                            if(isCancelled) throw CancellationException("Download got cancelled");
                            session.fatalError?.let { throw it };
                        }
                        try {
                            if(i == 0) {
                                var init: com.futo.platformplayer.sabr.SabrSegment? = null;
                                val deadline = System.currentTimeMillis() + UMP_DOWNLOAD_MAX_STALL_MS;
                                while(init == null) {
                                    checkState();
                                    init = awaitUMPSegment(session, buffer, isInit = true, sequence = -1);
                                    if(init == null && System.currentTimeMillis() > deadline)
                                        throw DownloadException("UMP init segment for itag ${track.format.itag} never arrived", false);
                                }
                                val bytes = init.toByteArray();
                                track.initBytes.set(bytes);
                                track.initSize.set(bytes.size.toLong());
                                track.report();
                            }
                            FileOutputStream(File(track.tmpDir, "part_$i")).use { out ->
                                var nextSeq = -1;
                                var lastProgressMs = System.currentTimeMillis();
                                while(true) {
                                    checkState();
                                    val segment = if(nextSeq < 0) awaitUMPSegmentAt(session, buffer, startUs)
                                        else awaitUMPSegment(session, buffer, isInit = false, sequence = nextSeq);
                                    session.formatInitializationFor(track.format)?.let { metadata ->
                                        track.formatInit.compareAndSet(null, metadata);
                                        if(metadata.endSegmentNumber > 0) track.endSegment.set(metadata.endSegmentNumber);
                                    }
                                    if(segment == null) {
                                        if(session.isComplete(track.format)) break;
                                        if(System.currentTimeMillis() - lastProgressMs > UMP_DOWNLOAD_MAX_STALL_MS)
                                            throw DownloadException("UMP download stalled for itag ${track.format.itag} before reaching the end", false);
                                        continue;
                                    }
                                    if(segment.startUs >= endUs) break;
                                    nextSeq = segment.sequenceNumber + 1;
                                    if(track.claimed.add(segment.sequenceNumber)) {
                                        val bytes = segment.toByteArray();
                                        out.write(bytes);
                                        track.segmentBytes.addAndGet(bytes.size.toLong());
                                        track.report();
                                    }
                                    synchronized(positionLock) {
                                        positions[track.role] = segment.endUs;
                                        session.setDemand(track.role, track.format, segment.endUs);
                                        session.setPlaybackPosition(positions.values.minOrNull()!!);
                                    }
                                    lastProgressMs = System.currentTimeMillis();
                                    buffer.evictBeforeSequence(segment.sequenceNumber);
                                    val lastSeg = track.endSegment.get();
                                    if(lastSeg > 0 && nextSeq > lastSeg) break;
                                }
                            }
                        } catch(ex: Throwable) {
                            failure.compareAndSet(null, ex);
                            sessions.forEach { it.release() };
                            throw ex;
                        } finally {
                            synchronized(positionLock) {
                                positions.remove(track.role);
                                session.clearDemand(track.role);
                                positions.values.minOrNull()?.let { session.setPlaybackPosition(it) };
                            }
                            if(remaining.decrementAndGet() == 0) session.release();
                        }
                    }
                }
            }
            for(future in futures) {
                try { future.get(); }
                catch(ex: Throwable) {
                    failure.compareAndSet(null, if(ex is ExecutionException) ex.cause ?: ex else ex);
                    sessions.forEach { it.release() };
                }
            }
            failure.get()?.let { throw it };
            val lengths = HashMap<Int, Long>();
            for(track in tracks) {
                val expected = track.endSegment.get();
                if(expected > 0) {
                    val missing = (1..expected).firstOrNull { !track.claimed.contains(it) };
                    if(missing != null) throw DownloadException("UMP download for itag ${track.format.itag} is missing segment $missing", false);
                }
                var total = 0L;
                FileOutputStream(track.targetFile).use { out ->
                    track.initBytes.get()?.let { out.write(it); total += it.size; };
                    for(i in 0 until n) FileInputStream(File(track.tmpDir, "part_$i")).use { total += it.copyTo(out); };
                }
                recordUMPStreamMetaData(track.role, track.formatInit.get());
                track.onRead(total, total);
                lengths[track.role] = total;
            }
            return lengths;
        } finally {
            sessions.forEach { it.release() };
            pool.shutdownNow();
            var interrupted = false;
            while(!pool.isTerminated) {
                try { pool.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS); }
                catch(_: InterruptedException) { interrupted = true; }
            }
            tracks.forEach { it.tmpDir.deleteRecursively() };
            if(interrupted) Thread.currentThread().interrupt();
        }
    }

    private fun recordUMPStreamMetaData(role: Int, meta: FormatInitializationMetadata?) {
        if(meta == null || meta.indexRange.end <= 0 || meta.initRange.end <= 0) {
            Logger.w(TAG, "No init/index ranges for UMP role=$role; the download cannot be cast");
            return;
        }
        val data = StreamMetaData(meta.initRange.start.toInt(), meta.initRange.end.toInt(), meta.indexRange.start.toInt(), meta.indexRange.end.toInt());
        if(role == SabrSession.ROLE_VIDEO) videoStreamMetaData = data else audioStreamMetaData = data;
    }

    fun createNewPluginClient() {
        UIDialogs.appToast("Download creating new client at request of plugin");
        cleanupPluginClient();
        plugin = (video?.url ?: videoDetails?.url)?.let { StatePlatform.instance.getContentClient(it) }?.let { if(it is JSClient) it else null }?.getCopy(false, true);
        plugin?.initialize();
    }
    fun cleanupPluginClient() {
        val oldPlugin = plugin;
        plugin = null;
        try {
            oldPlugin?.disable();
        }
        catch(ex: Throwable) {
            Logger.e(TAG, "Failed to dispose download client: ${ex.message}" , ex);
        }
    }

    private fun downloadFileSource(name: String, client: ManagedHttpClient, modifier: IRequestModifier?, videoUrl: String, targetFile: File, onProgress: (Long, Long, Long) -> Unit): Long {
        val useRanges = Settings.instance.downloads.byteRangeDownload;
        // On a new automatic download give the opening range the connection to itself. Start
        // parallel requests once it is in the store. Resumes still validate the file with HEAD.
        val first = if(useRanges && auto != null && !targetFile.exists()) {
            try {
                client.get(videoUrl, mutableMapOf("Range" to "bytes=0-${OpeningRange.SIZE - 1}"), modifier);
            } catch(_: IOException) { null }
        } else null;
        first.use { response ->
            val opening = response?.let {
                OpeningRange.parse(it.code, it.getHeaderFlat("content-range"), it.body?.contentLength() ?: -1, it.url)
            };
            // Some plugins rewrite ranges and some servers ignore them. Keep the old probe for those.
            if(opening == null)
                response?.close();
            val head = if(opening != null) response.getHeadersFlat() else if(useRanges) client.tryHead(videoUrl, modifier) else null;
            val sourceLength = opening?.total ?: head?.get("content-length")?.toLongOrNull()?.takeIf { head.containsKey("accept-ranges") };
            if(sourceLength != null && head != null) {
                val relatedPlugin = (video?.url ?: videoDetails?.url)?.let { StatePlatform.instance.getContentClient(it) }?.let { if(it is JSClient) it else null };
                val maxParallel = if(relatedPlugin != null && relatedPlugin.config.maxDownloadParallelism > 0)
                    relatedPlugin.config.maxDownloadParallelism else 99;
                val concurrency = Math.min(maxParallel, Settings.instance.downloads.getByteRangeThreadCount());
                Logger.i(TAG, "Download $name ByteRange Parallel (${concurrency}): " + videoUrl);
                // Tells a later attempt whether what is stored is still the same file. The url is of
                // no use for that, sources hand out a new one every time
                val storeKey = "file $sourceLength ${head["last-modified"] ?: ""} ${head["etag"] ?: ""}".replace('\n', ' ').replace('\r', ' ');
                // A track that an earlier attempt finished is a plain file of the full length
                if(sourceLength > 0 && targetFile.isFile && !PartialFileStore.isStore(targetFile) && targetFile.length() == sourceLength) {
                    Logger.i(TAG, "Download $name is already complete");
                    onProgress(sourceLength, sourceLength, 0);
                    return sourceLength;
                }
                try {
                    downloadSource_RangesToStore(name, client, modifier, videoUrl, targetFile, sourceLength, storeKey, concurrency, onProgress) { store ->
                        if(opening != null)
                            response.body?.use { opening.copyTo(it.byteStream(), store, ::notifyPlaybackChanged) };
                    };
                }
                catch(ioex: IOException) {
                    // The store stays on disk, the next attempt continues from it
                    if(ioex.message?.contains("ENOSPC") ?: false)
                        throw Exception("Not enough space on device", ioex);
                    else
                        throw ioex;
                }
                Logger.i(TAG, "$name downloadSource Finished");
                return sourceLength;
            }
        }

        // Without ranges the file comes in one piece from the start, a partial one is of no use
        PartialFileStore.delete(targetFile);
        targetFile.createNewFile();

        val sourceLength: Long?;
        val fileStream = FileOutputStream(targetFile);

        try {
            Logger.i(TAG, "Download $name Sequential");
            try {
                sourceLength = downloadSource_Sequential(client, modifier, fileStream, videoUrl, null, 0, onProgress);
            } catch (e: Throwable) {
                Logger.w(TAG, "Failed to download sequentially (url = $videoUrl)")
                throw e
            }

            Logger.i(TAG, "$name downloadSource Finished");
        }
        catch(ioex: IOException) {
            if(targetFile.exists() ?: false)
                targetFile.delete();
            if(ioex.message?.contains("ENOSPC") ?: false)
                throw Exception("Not enough space on device", ioex);
            else
                throw ioex;
        }
        catch(ex: Throwable) {
            if(targetFile.exists() ?: false)
                targetFile.delete();
            throw ex;
        }
        finally {
            fileStream.close();
        }
        return sourceLength!!;
    }

    /**
     * Downloads [url] in ranges into a [PartialFileStore] at [targetFile], every range at its place
     * in the file. What an earlier attempt stored is kept, and when a player waits for a part of
     * the file the download goes on from there.
     */
    private fun downloadSource_RangesToStore(name: String, client: ManagedHttpClient, modifier: IRequestModifier?, url: String, targetFile: File, sourceLength: Long, storeKey: String, concurrency: Int, onProgress: (Long, Long, Long) -> Unit, writeOpening: (PartialFileStore) -> Unit) {
        val store = PartialFileStore.openOrCreate(targetFile, storeKey);
        val pool = ForkJoinPool(concurrency);
        store.beginWriting();
        try {
            store.setTotalLength(sourceLength);
            if(store.presentBytes > 0) {
                Logger.i(TAG, "Download $name continues with ${store.presentBytes * 100 / sourceLength.coerceAtLeast(1)}% already stored");
                notifyPlaybackChanged();
            }
            if(isCancelled) throw CancellationException("Cancelled");
            writeOpening(store);
            onProgress(sourceLength, store.presentBytes, 0);

            val rangeVariance = 1024 * 64;
            var readSinceLastSpeedTest: Long = 0;
            var timeSinceLastSpeedTest: Long = System.currentTimeMillis();
            var lastSpeed: Long = 0;
            var reqCount = -1;
            var cursor = 0L;

            while(store.presentBytes < sourceLength) {
                if(isCancelled)
                    throw CancellationException("Cancelled", null);
                reqCount++;

                val demand = store.takeDemand();
                if(demand >= 0 && demand != cursor) {
                    Logger.i(TAG, "Download $name moves to ${demand * 100 / sourceLength}%, a player waits there");
                    cursor = demand;
                }

                val ranges = ArrayList<LongRange>();
                var position = cursor;
                while(ranges.size < concurrency) {
                    val toRead = OpeningRange.SIZE + ThreadLocalRandom.current().nextInt(rangeVariance * -1, rangeVariance);
                    val range = store.nextMissing(position, sourceLength, toRead.toLong()) ?: break;
                    ranges.add(range);
                    position = range.last + 1;
                }
                if(ranges.isEmpty()) {
                    // Nothing is missing after this point, what is left lies before it
                    if(cursor == 0L)
                        throw IllegalStateException("Download $name has bytes missing that it can't find");
                    cursor = 0;
                    continue;
                }
                if(reqCount % 20 == 0)
                    Logger.i(TAG, "Download ${name} Batch #${reqCount} [${concurrency}] (${lastSpeed.toHumanBytesSpeed()})");

                val tasks = ranges.map { range ->
                    pool.submit<Triple<ByteArray, Long, Long>> { requestByteRange(client, modifier, url, range.first, range.last) }
                };
                var failure: Throwable? = null;
                for(task in tasks) {
                    try {
                        val result = task.get();
                        val length = ((result.third - result.second) + 1).toInt();
                        if(result.first.size < length)
                            throw IOException("Range ${result.second}-${result.third} came back with ${result.first.size} bytes");
                        // What arrived is kept, also when another range of the batch failed
                        store.write(result.second, if(result.first.size == length) result.first else result.first.copyOf(length));
                        if(result.second == 0L)
                            notifyPlaybackChanged();
                        readSinceLastSpeedTest += length;
                    }
                    catch(ex: Throwable) {
                        if(failure == null)
                            failure = if(ex is ExecutionException) ex.cause ?: ex else ex;
                    }
                }
                failure?.let { throw it };
                cursor = position;

                val now = System.currentTimeMillis();
                val timeSince = now - timeSinceLastSpeedTest;
                if(timeSince >= 500) {
                    lastSpeed = (readSinceLastSpeedTest / (timeSince / 1000.0)).toLong();
                    readSinceLastSpeedTest = 0;
                    timeSinceLastSpeedTest = now;
                }
                onProgress(sourceLength, store.presentBytes, lastSpeed);
            }
            store.finish();
            onProgress(sourceLength, sourceLength, 0);
        }
        finally {
            pool.shutdownNow();
            store.endWriting();
        }
    }

    data class DecryptionInfo(
        val key: ByteArray,
        val iv: ByteArray?
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false

            other as DecryptionInfo

            if (!key.contentEquals(other.key)) return false
            if (!iv.contentEquals(other.iv)) return false

            return true
        }

        override fun hashCode(): Int {
            var result = key.contentHashCode()
            result = 31 * result + iv.contentHashCode()
            return result
        }
    }

    private fun downloadSource_Sequential(client: ManagedHttpClient, modifier: IRequestModifier? = null, fileStream: FileOutputStream, url: String, decryptionInfo: DecryptionInfo?, index: Int, onProgress: (Long, Long, Long) -> Unit): Long {
        val progressRate: Int = 4096 * 5;
        var lastProgressCount: Int = 0;
        val speedRate: Int = 4096 * 5;
        var readSinceLastSpeedTest: Long = 0;
        var timeSinceLastSpeedTest: Long = System.currentTimeMillis();

        var lastSpeed: Long = 0;

        val result = client.get(url, HashMap(), modifier)
        if (!result.isOk) {
            result.body?.close()
            throw IllegalStateException("Failed to download source. Web[${result.code}] Error");
        }
        if (result.body == null)
            throw IllegalStateException("Failed to download source. Web[${result.code}] No response");

        val sourceLength = result.body.contentLength();
        val sourceStream = result.body.byteStream();

        val segmentBuffer = ByteArrayOutputStream()

        var totalRead: Long = 0;
        try {
            var read: Int;
            val buffer = ByteArray(4096);

            do {
                read = sourceStream.read(buffer);
                if (read < 0)
                    break;

                segmentBuffer.write(buffer, 0, read);

                totalRead += read;

                readSinceLastSpeedTest += read;
                if (totalRead.toDouble() / progressRate > lastProgressCount) {
                    onProgress(sourceLength, totalRead, lastSpeed);
                    lastProgressCount++;
                }
                if (readSinceLastSpeedTest > speedRate) {
                    val lastSpeedTime = timeSinceLastSpeedTest;
                    timeSinceLastSpeedTest = System.currentTimeMillis();
                    val timeSince = timeSinceLastSpeedTest - lastSpeedTime;
                    if (timeSince > 0)
                        lastSpeed = (readSinceLastSpeedTest / (timeSince / 1000.0)).toLong();
                    readSinceLastSpeedTest = 0;
                }

                if (isCancelled)
                    throw CancellationException("Cancelled");
            } while (read > 0);
        } finally {
            sourceStream.close()
            result.body.close()
        }

        if (decryptionInfo != null) {
            var iv = decryptionInfo.iv
            if (iv == null) {
                iv = ByteBuffer.allocate(16)
                    .putLong(0L)
                    .putLong(index.toLong())
                    .array()
            }

            val decryptedData = decryptSegment(segmentBuffer.toByteArray(), decryptionInfo.key, iv!!)
            fileStream.write(decryptedData)
        } else {
            fileStream.write(segmentBuffer.toByteArray())
        }

        onProgress(sourceLength, totalRead, 0);
        return sourceLength;
    }
    /*private fun downloadSource_Sequential(client: ManagedHttpClient, fileStream: FileOutputStream, url: String, onProgress: (Long, Long, Long) -> Unit): Long {
        val progressRate: Int = 4096 * 25
        var lastProgressCount: Int = 0
        val speedRate: Int = 4096 * 25
        var readSinceLastSpeedTest: Long = 0
        var timeSinceLastSpeedTest: Long = System.currentTimeMillis()

        var lastSpeed: Long = 0

        var totalRead: Long = 0
        var sourceLength: Long
        val buffer = ByteArray(4096)

        var isPartialDownload = false
        var result: ManagedHttpClient.Response? = null
        do {
            result = client.get(url, if (isPartialDownload) hashMapOf("Range" to "bytes=$totalRead-") else hashMapOf())
            if (isPartialDownload) {
                if (result.code != 206)
                    throw IllegalStateException("Failed to download source, byte range fallback failed. Web[${result.code}] Error")
            } else {
                if (!result.isOk)
                    throw IllegalStateException("Failed to download source. Web[${result.code}] Error")
            }
            if (result.body == null)
                throw IllegalStateException("Failed to download source. Web[${result.code}] No response")

            isPartialDownload = true
            sourceLength = result.body!!.contentLength()
            val sourceStream = result.body!!.byteStream()

            try {
                while (true) {
                    val read = sourceStream.read(buffer)
                    if (read <= 0) {
                        break
                    }

                    fileStream.write(buffer, 0, read)

                    totalRead += read
                    readSinceLastSpeedTest += read

                    if (totalRead / progressRate > lastProgressCount) {
                        onProgress(sourceLength, totalRead, lastSpeed)
                        lastProgressCount++
                    }
                    if (readSinceLastSpeedTest > speedRate) {
                        val lastSpeedTime = timeSinceLastSpeedTest
                        timeSinceLastSpeedTest = System.currentTimeMillis()
                        val timeSince = timeSinceLastSpeedTest - lastSpeedTime
                        if (timeSince > 0)
                            lastSpeed = (readSinceLastSpeedTest / (timeSince / 1000.0)).toLong()
                        readSinceLastSpeedTest = 0
                    }

                    if (isCancelled)
                        throw CancellationException("Cancelled")
                }
            } catch (e: Throwable) {
                Logger.w(TAG, "Sequential download was interrupted, trying to fallback to byte ranges", e)
            } finally {
                sourceStream.close()
                result.body?.close()
            }
        } while (totalRead < sourceLength)

        onProgress(sourceLength, totalRead, 0)
        return sourceLength
    }*/
    private fun requestByteRange(client: ManagedHttpClient, modifier: IRequestModifier?, url: String, rangeStart: Long, rangeEnd: Long): Triple<ByteArray, Long, Long> {
        var retryCount = 0
        var lastException: Throwable? = null;

        val headers = mutableMapOf(Pair("Range", "bytes=${rangeStart}-${rangeEnd}"));

        while (retryCount <= 3) {
            try {
                val toRead = rangeEnd - rangeStart;

                val req = client.get(url, headers.toMutableMap(), modifier);
                if (!req.isOk) {
                    val bodyString = req.body?.string()
                    req.body?.close()
                    throw IllegalStateException("Range request failed Code [${req.code}] due to: ${req.message}");
                }
                if (req.body == null)
                    throw IllegalStateException("Range request failed, No body");
                val read = req.body.contentLength();

                if (read < toRead)
                    throw IllegalStateException("Byte-Range request attempted to provide less (${read} < ${toRead})");

                return Triple(req.body.bytes(), rangeStart, rangeEnd);
            } catch (e: Throwable) {
                Logger.w(TAG, "Failed to download range (url=${url} bytes=${rangeStart}-${rangeEnd})", e)

                retryCount++
                lastException = e

                sleep(when (retryCount) {
                    1 -> 1000 + ((Math.random() * 300.0).toLong() - 150)
                    2 -> 2000 + ((Math.random() * 300.0).toLong() - 150)
                    3 -> 4000 + ((Math.random() * 300.0).toLong() - 150)
                    else -> 1000 + ((Math.random() * 300.0).toLong() - 150)
                })
            }
        }

        throw lastException!!
    }

    fun validate() {
        Logger.i(TAG, "VideoDownload Validate [${name}]");
        if(videoSourceToUse != null) {
            if(videoFilePath == null)
                throw IllegalStateException("Missing video file name after download");
            val expectedFile = File(videoFilePath!!);
            if(!expectedFile.exists())
                throw IllegalStateException("Video file missing after download");
            if(HlsSegmentStore.isStore(expectedFile) && HlsSegmentStore.open(expectedFile)?.isComplete != true)
                throw IllegalStateException("Video download is incomplete");
            if(PartialFileStore.isStore(expectedFile))
                throw IllegalStateException("Video download is incomplete");
            if (videoSource?.container != "application/vnd.apple.mpegurl") {
                if (expectedFile.length() != videoFileSize)
                    throw IllegalStateException("Expected size [${videoFileSize}], but found ${expectedFile.length()}");
            }
        }
        if(audioSourceToUse != null || (videoSourceToUse is IJSDashManifestRawSource)) {
            if(audioFilePath == null)
                throw IllegalStateException("Missing audio file name after download");
            val expectedFile = File(audioFilePath!!);
            if(!expectedFile.exists())
                throw IllegalStateException("Audio file missing after download");
            if(HlsSegmentStore.isStore(expectedFile) && HlsSegmentStore.open(expectedFile)?.isComplete != true)
                throw IllegalStateException("Audio download is incomplete");
            if(PartialFileStore.isStore(expectedFile))
                throw IllegalStateException("Audio download is incomplete");
            if (audioSource?.container != "application/vnd.apple.mpegurl") {
                if (expectedFile.length() != audioFileSize)
                    throw IllegalStateException("Expected size [${audioFileSize}], but found ${expectedFile.length()}");
            }
        }
        if(subtitleSource != null) {
            if(subtitleFilePath == null)
                throw IllegalStateException("Missing subtitle file name after download");
            val expectedFile = File(subtitleFilePath!!);
            if(!expectedFile.exists())
                throw IllegalStateException("Subtitle file missing after download");
        }
    }
    fun complete() {
        Logger.i(TAG, "VideoDownload Complete [${name}]");
        val existing = StateDownloads.instance.getCachedVideo(id);
        val localVideoSource = videoFilePath?.let { LocalVideoSource.fromSource(videoSourceToUse!!, it, videoFileSize ?: 0, videoOverrideContainer) };
        val localAudioSource = audioFilePath?.let { LocalAudioSource.fromSource(overrideResultAudioSource ?: audioSourceToUse!!, it, audioFileSize ?: 0, audioOverrideContainer) };
        val localSubtitleSource = subtitleFilePath?.let { LocalSubtitleSource.fromSource(subtitleSource!!, it) };

        if(localVideoSource != null && videoSourceToUse != null && videoSourceToUse is IStreamMetaDataSource)
            localVideoSource.streamMetaData = (videoSourceToUse as IStreamMetaDataSource).streamMetaData;

        if(localAudioSource != null && audioSourceToUse != null && audioSourceToUse is IStreamMetaDataSource)
            localAudioSource.streamMetaData = (audioSourceToUse as IStreamMetaDataSource).streamMetaData;

        if(localAudioSource != null && localAudioSource.streamMetaData == null && videoSourceToUse is JSDashManifestRawSource)
            localAudioSource.streamMetaData = (videoSourceToUse as JSDashManifestRawSource).audioStreamMetaData;

        if(localVideoSource != null && localVideoSource.streamMetaData == null && videoStreamMetaData != null)
            localVideoSource.streamMetaData = videoStreamMetaData;
        if(localAudioSource != null && localAudioSource.streamMetaData == null && audioStreamMetaData != null)
            localAudioSource.streamMetaData = audioStreamMetaData;

        if(existing != null) {
            existing.videoSerialized = videoDetails!!;
            if(localVideoSource != null) {
                val newVideos = ArrayList(existing.videoSource);
                newVideos.add(localVideoSource);
                existing.videoSource = newVideos;
            }
            if(localAudioSource != null) {
                val newAudios = ArrayList(existing.audioSource);
                newAudios.add(localAudioSource);
                existing.audioSource = newAudios;
            }
            if (localSubtitleSource != null) {
                val newSubtitles = ArrayList(existing.subtitlesSources);
                newSubtitles.add(localSubtitleSource);
                existing.subtitlesSources = newSubtitles;
            }
            StateDownloads.instance.updateCachedVideo(existing);
        }
        else {
            val newVideo = VideoLocal(videoDetails!!, OffsetDateTime.now());
            if(localVideoSource != null)
                newVideo.videoSource.add(localVideoSource);
            if(localAudioSource != null)
                newVideo.audioSource.add(localAudioSource);
            if (localSubtitleSource != null)
                newVideo.subtitlesSources.add(localSubtitleSource);
            newVideo.groupID = groupID;
            newVideo.groupType = groupType;
            newVideo.auto = auto;
            StateDownloads.instance.updateCachedVideo(newVideo);
        }
    }

    fun cleanup(){
        cleanupPluginClient()
    }

    enum class State {
        QUEUED,
        PREPARING,
        DOWNLOADING,
        VALIDATING,
        FINALIZING,
        COMPLETED,
        ERROR;

        override fun toString(): String {
            val lowercase = super.toString().lowercase();
            if(lowercase.length == 0)
                return lowercase;
            return lowercase[0].uppercase() + lowercase.substring(1);
        }
    }

    private fun executeOrGet(client: ManagedHttpClient, executor: JSRequestExecutor?, modifier: IRequestModifier?, url: String, headers: Map<String, String> = mapOf()): ByteArray {
        if (executor != null) {
            val modified = modifier?.modifyRequest(url, headers)
            return executor.executeRequest("GET", modified?.url ?: url, null, modified?.headers ?: headers)
        } else {
            val resp = client.get(url, headers.toMutableMap(), modifier)
            if (!resp.isOk) {
                resp.body?.close()
                throw IllegalStateException("Request failed for ($url) with code: ${resp.code}")
            }
            return resp.body!!.bytes()
        }
    }

    companion object {
        const val TAG = "VideoDownload";
        const val GROUP_PLAYLIST = "Playlist";
        const val GROUP_WATCHLATER= "WatchLater";

        const val HLS_CONTAINER = "application/vnd.apple.mpegurl";
        private const val HLS_STORE_EXTENSION = "hls";
        private const val HLS_SEGMENT_RETRIES = 3;
        private const val HLS_PLAYLIST_TRIES = 4;
        private const val HLS_MAX_PARALLEL = 6;

        private const val UMP_PARALLEL_MIN_SLICE_SEC = 20L;
        private const val UMP_DOWNLOAD_POLL_MS = 15_000L;
        private const val UMP_DOWNLOAD_KEEP_BEHIND_US = 2_000_000L;
        private const val UMP_DOWNLOAD_MAX_STALL_MS = 120_000L;

        val REGEX_DASH_TEMPLATE = Regex("<SegmentTemplate .*?media=\"(.*?)\".*?>(.*?)<\\/SegmentTemplate>", RegexOption.DOT_MATCHES_ALL);
        val REGEX_DASH_TEMPLATE_WITH_MIME = Regex("<Representation.*?mimeType=\\\"(.*?)\\\".*?>.*?<SegmentTemplate .*?media=\\\"(.*?)\\\".*?>(.*?)<\\/SegmentTemplate>", RegexOption.DOT_MATCHES_ALL);
        val REGEX_CODECS = Regex("codecs=\\\"(.*?)\\\"")
        val REGEX_DASH_CUE = Regex("<S .*?t=\"([0-9]*?)\".*?d=\"([0-9]*?)\".*?\\/>", RegexOption.DOT_MATCHES_ALL);

        fun videoContainerToExtension(container: String): String? {
            if (container.contains("video/mp4") || container == "application/vnd.apple.mpegurl")
                return "mp4";
            else if (container.contains("application/x-mpegURL"))
                return "m3u8";
            else if (container.contains("video/3gpp"))
                return "3gp";
            else if (container.contains("video/quicktime"))
                return "mov";
            else if (container.contains("video/webm"))
                return "webm";
            else if (container.contains("video/x-matroska"))
                return "mkv";
            else
                return "video";//throw IllegalStateException("Unknown container: " + container)
        }

        //TODO: Change usages of this to an accurate container instead of infering it.
        fun videoAudioContainerToExtension(container: String): String? {
            if (container.contains("video/mp4") || container == "application/vnd.apple.mpegurl")
                return "mp4a";
            else if (container.contains("video/webm"))
                return "webm";
            else
                return "mp4a";//throw IllegalStateException("Unknown container: " + container)
        }

        fun audioContainerToExtension(container: String): String {
            if (container.contains("audio/mp4"))
                return "mp4a";
            else if (container.contains("video/mp4"))
                return "mp4";
            else if (container.contains("audio/mpeg"))
                return "mpga";
            else if (container.contains("audio/mp3"))
                return "mp3";
            else if (container.contains("audio/webm"))
                return "webm";
            else if (container == "application/vnd.apple.mpegurl")
                return "m4a";
            else
                return "audio";// throw IllegalStateException("Unknown container: " + container)
        }

        fun subtitleContainerToExtension(container: String?): String {
            if (container == null)
                return "subtitle";

            if (container.contains("text/vtt"))
                return "vtt";
            else if (container.contains("text/plain"))
                return "srt";
            else if (container.contains("application/x-subrip"))
                return "srt";
            else
                return "subtitle";
        }
    }

    class SpeedTracker {
        private val segmentStart: Long;
        private val intervalMs: Long;
        private var workDone: Long;
        var lastSpeed: Long;
        constructor(intervalMs: Long) {
            segmentStart = System.currentTimeMillis();
            this.intervalMs = intervalMs;
            this.workDone = 0;
            this.lastSpeed = 0;
        }
        fun addWork(work: Long) {
            val now = System.currentTimeMillis();
            if((now - segmentStart) > intervalMs)
            {
                lastSpeed = workDone;
                workDone = 0;
            }
            workDone += work;
        }

    }
}
