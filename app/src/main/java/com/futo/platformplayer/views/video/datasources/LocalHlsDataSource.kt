package com.futo.platformplayer.views.video.datasources

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.futo.platformplayer.downloads.HlsSegmentStore
import java.io.EOFException
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Serves an [HlsSegmentStore] to the HLS player: the playlist at [PLAYLIST_URI] and the segments it
 * lists. Opening a segment that is not downloaded yet blocks until the download delivers it, which
 * the player shows as buffering.
 */
@UnstableApi
class LocalHlsDataSource(private val store: HlsSegmentStore) : BaseDataSource(false) {

    class Factory(private val store: HlsSegmentStore) : DataSource.Factory {
        override fun createDataSource(): DataSource = LocalHlsDataSource(store)
    }

    private var uri: Uri? = null
    private var file: RandomAccessFile? = null
    private var buffer: ByteArray? = null
    private var bufferPosition = 0
    private var bytesRemaining = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)

        val name = dataSpec.uri.toString().removePrefix(URI_PREFIX)
        val available: Long
        if (name == PLAYLIST_NAME) {
            val extension = store.layout.extension
            val bytes = store.buildPlaylist("$URI_PREFIX$MAP_NAME.$extension") { "$URI_PREFIX$SEGMENT_PREFIX$it.$extension" }
                .toByteArray(Charsets.UTF_8)
            buffer = bytes
            bufferPosition = dataSpec.position.toInt().coerceIn(0, bytes.size)
            available = (bytes.size - bufferPosition).toLong()
        } else {
            val range = if (name.startsWith("$MAP_NAME."))
                store.awaitMap()
            else {
                val index = name.removePrefix(SEGMENT_PREFIX).substringBefore('.').toIntOrNull()
                    ?: throw IOException("Unknown resource in a downloaded stream: ${dataSpec.uri}")
                store.awaitSegment(index)
            }
            if (dataSpec.position > range.length)
                throw EOFException("Position ${dataSpec.position} is past the end of $name")
            val opening = RandomAccessFile(store.dataFile, "r")
            file = opening
            opening.seek(range.offset + dataSpec.position)
            available = range.length - dataSpec.position
        }

        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) minOf(dataSpec.length, available) else available
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        val toRead = minOf(bytesRemaining, length.toLong()).toInt()
        val read: Int
        val bytes = buffer
        if (bytes != null) {
            System.arraycopy(bytes, bufferPosition, target, offset, toRead)
            bufferPosition += toRead
            read = toRead
        } else {
            read = file!!.read(target, offset, toRead)
            if (read < 0) throw EOFException("Downloaded stream ended early")
        }
        bytesRemaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        buffer = null
        try {
            file?.close()
        } finally {
            file = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    companion object {
        private const val URI_PREFIX = "gjhls://download/"
        private const val PLAYLIST_NAME = "playlist.m3u8"
        private const val MAP_NAME = "init"
        private const val SEGMENT_PREFIX = "seg/"
        val PLAYLIST_URI: Uri = Uri.parse(URI_PREFIX + PLAYLIST_NAME)
    }
}
