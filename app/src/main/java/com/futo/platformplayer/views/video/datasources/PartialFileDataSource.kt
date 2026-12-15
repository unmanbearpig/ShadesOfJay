package com.futo.platformplayer.views.video.datasources

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.futo.platformplayer.downloads.PartialFileStore
import java.io.EOFException
import java.io.RandomAccessFile

/**
 * Reads the file of a [PartialFileStore] like an ordinary file. Reading bytes that are not
 * downloaded yet blocks until the download delivers them, which the player shows as buffering.
 * Once the download is finished this reads straight from the file.
 */
@UnstableApi
class PartialFileDataSource(private val store: PartialFileStore) : BaseDataSource(false) {

    class Factory(private val store: PartialFileStore) : DataSource.Factory {
        override fun createDataSource(): DataSource = PartialFileDataSource(store)
    }

    private var uri: Uri? = null
    private var file: RandomAccessFile? = null
    private var position = 0L
    // Bytes up to here are known to be stored
    private var readableEnd = 0L
    private var bytesRemaining = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)

        position = dataSpec.position
        readableEnd = 0
        val total = if (store.isComplete) store.dataFile.length() else store.totalLength
        if (total >= 0 && position > total)
            throw EOFException("Position $position is past the end of ${store.dataFile.name}")
        bytesRemaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            total >= 0 -> total - position
            else -> C.LENGTH_UNSET.toLong()
        }

        file = RandomAccessFile(store.dataFile, "r")
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        if (position >= readableEnd) {
            readableEnd = store.awaitReadable(position)
            if (readableEnd < 0) return C.RESULT_END_OF_INPUT
        }
        var toRead = minOf(length.toLong(), readableEnd - position)
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) toRead = minOf(toRead, bytesRemaining)

        val input = file!!
        input.seek(position)
        val read = input.read(target, offset, toRead.toInt())
        if (read < 0) throw EOFException("${store.dataFile.name} ended early")
        position += read
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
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
}
