package com.futo.platformplayer.downloads

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.LogCallback
import com.arthenica.ffmpegkit.ReturnCode
import com.arthenica.ffmpegkit.StatisticsCallback
import com.futo.platformplayer.api.media.models.streams.sources.LocalAudioSource
import com.futo.platformplayer.api.media.models.streams.sources.LocalSubtitleSource
import com.futo.platformplayer.api.media.models.streams.sources.LocalVideoSource
import com.futo.platformplayer.helpers.FileHelper.Companion.sanitizeFileName
import com.futo.platformplayer.logging.Logger
import com.futo.platformplayer.states.StateApp
import com.futo.platformplayer.toHumanBitrate
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.coroutines.resumeWithException

@kotlinx.serialization.Serializable
class VideoExport {
    var videoLocal: VideoLocal;
    var videoSource: LocalVideoSource?;
    var audioSource: LocalAudioSource?;
    var subtitleSource: LocalSubtitleSource?;

    constructor(videoLocal: VideoLocal, videoSource: LocalVideoSource?, audioSource: LocalAudioSource?, subtitleSource: LocalSubtitleSource?) {
        this.videoLocal = videoLocal;
        this.videoSource = videoSource;
        this.audioSource = audioSource;
        this.subtitleSource = subtitleSource;
    }

    suspend fun export(context: Context, onProgress: ((Double) -> Unit)? = null, documentRoot: DocumentFile? = null): DocumentFile = coroutineScope {
        val v = videoSource;
        val a = audioSource;
        val s = subtitleSource;

        var sourceCount = 0;
        if (v != null) sourceCount++;
        if (a != null) sourceCount++;
        if (s != null) sourceCount++;

        // HLS downloads are stored as segments, the export turns them into an MP4 file first
        val temporaryFiles = ArrayList<File>();
        suspend fun exportablePath(path: String): String {
            val remuxed = remuxHlsStore(context, path, onProgress) ?: return path;
            temporaryFiles.add(remuxed);
            return remuxed.absolutePath;
        }

        try {
        val videoPath = v?.let { exportablePath(it.filePath) };
        val audioPath = a?.let { exportablePath(it.filePath) };

        val outputFile: DocumentFile?;
        val downloadRoot = documentRoot ?: StateApp.instance.getExternalDownloadDirectory(context) ?: throw Exception("External download directory is not set");
        val safeBaseName = videoLocal.name.sanitizeFileName(true).ifBlank {
            "video_${UUID.randomUUID()}"
        }

        if (sourceCount > 1) {
            val outputFileName = "$safeBaseName.mp4"
            val f = downloadRoot.createFile("video/mp4", outputFileName)
                ?: throw Exception("Failed to create file in external directory.");

            Logger.i(TAG, "Combining video and audio through FFMPEG.");
            val tempFile = File(context.cacheDir, "${UUID.randomUUID()}.mp4");
            try {
                combine(audioPath, videoPath, s?.filePath, tempFile.absolutePath, videoLocal.duration.toDouble()) { progress -> onProgress?.invoke(progress) };
                val outputStream = context.contentResolver.openOutputStream(f.uri)
                    ?: throw IOException("Failed to open output stream for ${f.uri}")
                outputStream.use { outputStream ->
                    copy(tempFile.absolutePath, outputStream) { progress -> onProgress?.invoke(progress) };
                }
            } finally {
                tempFile.delete();
            }
            outputFile = f;
        } else if (v != null) {
            val outputFileName = "$safeBaseName.${VideoDownload.videoContainerToExtension(v.container)}"
            val f = downloadRoot.createFile(if (v.container == "application/vnd.apple.mpegurl") "video/mp4" else v.container, outputFileName)
                ?: throw Exception("Failed to create file in external directory.");

            Logger.i(TAG, "Copying video.");

            val outputStream = context.contentResolver.openOutputStream(f.uri)
                ?: throw IOException("Failed to open output stream for ${f.uri}")
            outputStream.use { outputStream ->
                copy(videoPath!!, outputStream) { progress -> onProgress?.invoke(progress) };
            }

            outputFile = f;
        } else if (a != null) {
            val outputFileName = "$safeBaseName.${VideoDownload.audioContainerToExtension(a.container)}"
            val f = downloadRoot.createFile(if (a.container == "application/vnd.apple.mpegurl") "video/mp4" else a.container, outputFileName)
                    ?: throw Exception("Failed to create file in external directory.");

            Logger.i(TAG, "Copying audio.");

            val outputStream = context.contentResolver.openOutputStream(f.uri)
                ?: throw IOException("Failed to open output stream for ${f.uri}")
            outputStream.use { outputStream ->
                copy(audioPath!!, outputStream) { progress -> onProgress?.invoke(progress) };
            }

            outputFile = f;
        } else {
            throw Exception("Cannot export when no audio or video source is set.");
        }

        return@coroutineScope outputFile;
        } finally {
            temporaryFiles.forEach { it.delete() };
        }
    }

    /**
     * Remuxes the HLS segment store at [path] into a temporary MP4 file. Returns null when [path]
     * is an ordinary file.
     */
    private suspend fun remuxHlsStore(context: Context, path: String, onProgress: ((Double) -> Unit)?): File? = withContext(Dispatchers.IO) {
        val store = HlsSegmentStore.open(File(path)) ?: return@withContext null;
        if (!store.isComplete)
            throw IOException("The download is not complete yet");

        Logger.i(TAG, "Remuxing HLS segments to MP4.");
        val target = File(context.cacheDir, "${UUID.randomUUID()}.mp4");
        val remuxer = FFmpegPipeRemuxer(target);
        try {
            remuxer.start();
            store.readMap()?.let { remuxer.write(it) };
            for (i in 0 until store.segmentCount) {
                ensureActive();
                remuxer.write(store.readSegment(i));
                if (onProgress != null && i % 16 == 0) {
                    val progress = i / store.segmentCount.toDouble();
                    withContext(Dispatchers.Main) { onProgress(progress) };
                }
            }
            remuxer.finish();
            return@withContext target;
        } catch (ex: Throwable) {
            target.delete();
            throw ex;
        } finally {
            remuxer.abort();
        }
    }

    private fun ffmpegArg(value: String): String {
        return "\"" + value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"") + "\""
    }


    private fun resumeSuccessSafely(continuation: CancellableContinuation<Unit>) {
        if (!continuation.isActive) return
        try {
            continuation.resumeWith(Result.success(Unit))
        } catch (_: IllegalStateException) {
        }
    }

    private fun resumeFailureSafely(continuation: CancellableContinuation<Unit>, throwable: Throwable) {
        if (!continuation.isActive) return
        try {
            continuation.resumeWithException(throwable)
        } catch (_: IllegalStateException) {
        }
    }

    private suspend fun combine(inputPathAudio: String?, inputPathVideo: String?, inputPathSubtitles: String?, outputPath: String, duration: Double, onProgress: ((Double) -> Unit)? = null) = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            val cmdBuilder = StringBuilder("-y")
            var counter = 0

            if (inputPathVideo != null) {
                cmdBuilder.append(" -i ${ffmpegArg(inputPathVideo)}")
            }
            if (inputPathAudio != null) {
                cmdBuilder.append(" -i ${ffmpegArg(inputPathAudio)}")
            }
            if (inputPathSubtitles != null) {
                val subtitleExtension = File(inputPathSubtitles).extension.lowercase()
                when (subtitleExtension) {
                    "srt", "vtt" -> {}
                    else -> throw Exception("Unsupported subtitle format: $subtitleExtension")
                }

                cmdBuilder.append(" -i ${ffmpegArg(inputPathSubtitles)}")
            }

            if (inputPathVideo != null) {
                cmdBuilder.append(" -map ${counter++}:v")
            }
            if (inputPathAudio != null) {
                cmdBuilder.append(" -map ${counter++}:a")
            }

            if (inputPathSubtitles != null) {
                cmdBuilder.append(" -map ${counter++}")
                cmdBuilder.append(" -c:s mov_text")
            }

            if (inputPathVideo != null) {
                cmdBuilder.append(" -c:v copy")
            }
            if (inputPathAudio != null) {
                cmdBuilder.append(" -c:a copy")
            }

            cmdBuilder.append(" ${ffmpegArg(outputPath)}")

            val cmd = cmdBuilder.toString()
            Logger.i(TAG, "Used command: $cmd");

            val statisticsCallback = StatisticsCallback { statistics ->
                val time = statistics.time.toDouble() / 1000.0
                val progressPercentage = if (duration > 0.0) {
                    (time / duration).coerceIn(0.0, 1.0)
                } else {
                    0.0
                }

                onProgress?.let { callback ->
                    StateApp.instance.scopeOrNull?.launch(Dispatchers.Main) {
                        callback(progressPercentage)
                    }
                }
            }

            val executorService = Executors.newSingleThreadExecutor()
            val session = FFmpegKit.executeAsync(cmd,
                { session ->
                    try {
                        if (ReturnCode.isSuccess(session.returnCode)) {
                            resumeSuccessSafely(continuation)
                        } else {
                            val errorMessage = if (ReturnCode.isCancel(session.returnCode)) {
                                "Command cancelled"
                            } else {
                                "Command failed with state '${session.state}' and return code ${session.returnCode}, stack trace ${session.failStackTrace}"
                            }
                            resumeFailureSafely(continuation, RuntimeException(errorMessage))

                        }
                    } finally {
                        executorService.shutdown()
                    }
                },
                LogCallback { Logger.v(TAG, it.message) },
                statisticsCallback,
                executorService
            )

            continuation.invokeOnCancellation {
                session.cancel()
                executorService.shutdown()
            }
        }
    }

    private suspend fun copy(fromPath: String, outputStream: OutputStream, bufferSize: Int = 8192, onProgress: ((Double) -> Unit)? = null) {
        withContext(Dispatchers.IO) {
            var inputStream: FileInputStream? = null

            try {
                val srcFile = File(fromPath)
                if (!srcFile.exists()) {
                    throw IOException("Source file not found.")
                }

                inputStream = FileInputStream(srcFile)

                val buffer = ByteArray(bufferSize)
                val totalBytes = srcFile.length()
                var bytesCopied: Long = 0

                if (totalBytes == 0L) {
                    onProgress?.let {
                        withContext(Dispatchers.Main) {
                            it(1.0)
                        }
                    }
                    return@withContext
                }

                var bytesRead: Int
                while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                    outputStream.write(buffer, 0, bytesRead)
                    bytesCopied += bytesRead.toLong()

                    onProgress?.let {
                        val progress = (bytesCopied / totalBytes.toDouble()).coerceIn(0.0, 1.0)
                        withContext(Dispatchers.Main) {
                            it(progress)
                        }
                    }
                }
            } catch (e: Exception) {
                throw IOException("Error occurred while copying file: ${e.message}", e)
            } finally {
                inputStream?.close()
            }
        }
    }

    fun getExportInfo() : String {
        val tokens = ArrayList<String>();
        val v = videoSource;
        if (v != null) {
            tokens.add("${v.width}x${v.height} (${v.container})");
        }

        val a = audioSource;
        if (a != null) {
            tokens.add(a.bitrate.toHumanBitrate());
        }

        return tokens.joinToString(" • ");
    }

    enum class State {
        QUEUED,
        EXPORTING,
        COMPLETED,
        ERROR;

        override fun toString(): String {
            val lowercase = super.toString().lowercase();
            if(lowercase.length == 0)
                return lowercase;
            return lowercase[0].uppercase() + lowercase.substring(1);
        }
    }

    companion object {
        private const val TAG = "VideoExport"
    }
}