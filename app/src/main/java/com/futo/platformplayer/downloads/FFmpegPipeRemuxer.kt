package com.futo.platformplayer.downloads

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.ReturnCode
import com.futo.platformplayer.logging.Logger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Remuxes a byte stream into [targetFile] with FFmpeg while the stream is being written.
 * The bytes go through a named pipe, so only the remuxed output is stored on disk.
 *
 * Usage: [start], any number of [write]s, then [finish] on success or [abort] on failure.
 */
class FFmpegPipeRemuxer(private val targetFile: File) {
    private val pipeFile = File(targetFile.parentFile, "${targetFile.name}.pipe")
    private val result = CompletableDeferred<Throwable?>()
    private val recentLogs = ArrayDeque<String>()
    private var executor: ExecutorService? = null
    private var session: FFmpegSession? = null
    private var fd: FileDescriptor? = null

    /** Starts FFmpeg and blocks until it has opened the pipe for reading. */
    fun start() {
        if (pipeFile.exists())
            pipeFile.delete()
        try {
            Os.mkfifo(pipeFile.absolutePath, "600".toInt(8))
        } catch (e: ErrnoException) {
            throw IOException("Failed to create pipe ${pipeFile.name}", e)
        }

        val executorService = Executors.newSingleThreadExecutor()
        executor = executorService
        val cmd = "-y -i \"${pipeFile.absolutePath}\" -c copy \"${targetFile.absolutePath}\""
        session = FFmpegKit.executeAsync(cmd,
            { completedSession ->
                executorService.shutdown()
                result.complete(toError(completedSession))
            },
            { log ->
                Logger.v(TAG, log.message)
                val message = log.message.trim()
                if (message.isNotEmpty()) synchronized(recentLogs) {
                    recentLogs.addLast(message)
                    while (recentLogs.size > 3) recentLogs.removeFirst()
                }
            },
            { },
            executorService)

        // A blocking open would hang forever if FFmpeg exits without opening the pipe, so poll a
        // non-blocking open until FFmpeg is reading, then switch the descriptor back to blocking writes.
        val deadline = System.currentTimeMillis() + OPEN_TIMEOUT_MS
        while (true) {
            try {
                val opened = Os.open(pipeFile.absolutePath, OsConstants.O_WRONLY or OsConstants.O_NONBLOCK, 0)
                Os.fcntlInt(opened, OsConstants.F_SETFL, OsConstants.O_WRONLY)
                fd = opened
                break
            } catch (e: ErrnoException) {
                if (e.errno != OsConstants.ENXIO)
                    throw IOException("Failed to open pipe ${pipeFile.name}", e)
            }
            if (result.isCompleted)
                throw result.getCompleted() ?: IllegalStateException("FFmpeg exited before reading the input")
            if (System.currentTimeMillis() > deadline)
                throw IllegalStateException("FFmpeg did not open its input within ${OPEN_TIMEOUT_MS / 1000}s")
            Thread.sleep(20)
        }
        pipeFile.delete()
    }

    /** Writes bytes to FFmpeg. Blocks while FFmpeg is behind. */
    suspend fun write(bytes: ByteArray) {
        val out = fd ?: throw IllegalStateException("Remuxer is not running")
        var offset = 0
        try {
            while (offset < bytes.size)
                offset += Os.write(out, bytes, offset, bytes.size - offset)
        } catch (e: ErrnoException) {
            // EPIPE: FFmpeg stopped reading, report its error (e.g. ENOSPC) instead of the broken pipe
            val ffmpegError = withTimeoutOrNull(5000) { result.await() }
            throw ffmpegError ?: IOException("Failed to write to FFmpeg", e)
        }
    }

    /** Signals end of input and waits for FFmpeg to finish writing [targetFile]. */
    suspend fun finish() {
        closeInput()
        result.await()?.let { throw it }
    }

    /** Stops FFmpeg and releases the pipe. Safe to call at any point, also after [finish]. */
    fun abort() {
        closeInput()
        if (!result.isCompleted)
            session?.let { FFmpegKit.cancel(it.sessionId) }
        if (pipeFile.exists())
            pipeFile.delete()
    }

    private fun closeInput() {
        val out = fd ?: return
        fd = null
        try {
            Os.close(out)
        } catch (e: ErrnoException) {
            Logger.w(TAG, "Failed to close FFmpeg pipe", e)
        }
    }

    private fun toError(completedSession: FFmpegSession): Throwable? {
        val returnCode = completedSession.returnCode
        return when {
            ReturnCode.isSuccess(returnCode) -> null
            ReturnCode.isCancel(returnCode) -> RuntimeException("Command cancelled")
            // FFmpeg returns AVERROR(ENOSPC) when the output can't be written
            returnCode?.value == -28 -> Exception("Not enough space on device")
            else -> RuntimeException(
                "Command failed with state '${completedSession.state}' and return code $returnCode: " +
                        synchronized(recentLogs) { recentLogs.joinToString(" | ") })
        }
    }

    companion object {
        private const val TAG = "FFmpegPipeRemuxer"
        private const val OPEN_TIMEOUT_MS = 30_000L
    }
}
