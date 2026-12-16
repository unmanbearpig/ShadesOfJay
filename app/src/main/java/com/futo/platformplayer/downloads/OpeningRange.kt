package com.futo.platformplayer.downloads

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream

/** A single GET can supply both the file size and the first playable bytes. */
internal class OpeningRange private constructor(val length: Int, val total: Long) {
    /** On a broken connection the regular range workers pick up at the first missing byte.
     * Keep disk failures outside the network error handler. */
    fun copyTo(input: InputStream, store: PartialFileStore, onReadable: () -> Unit) {
        val source = DataInputStream(input)
        var offset = 0
        val buffer = ByteArray(32 * 1024)
        while (offset < length) {
            val count = minOf(buffer.size, length - offset)
            try {
                source.readFully(buffer, 0, count)
            } catch (_: IOException) {
                return
            }
            store.write(offset.toLong(), if (count == buffer.size) buffer else buffer.copyOf(count))
            if (offset == 0) onReadable()
            offset += count
        }
    }

    companion object {
        const val SIZE = 512 * 1024
        private val contentRange = Regex("""bytes 0-([0-9]+)/([0-9]+)""", RegexOption.IGNORE_CASE)

        fun parse(code: Int, header: String?, bodyLength: Long, url: String = ""): OpeningRange? {
            // The YouTube plugin turns Range into a query parameter. Googlevideo can then
            // return 200 with the range length in Content-Length and the file length in clen.
            if (code == 200 && header == null) {
                val media = url.toHttpUrlOrNull() ?: return null
                if (!media.host.endsWith(".googlevideo.com") || media.encodedPath != "/videoplayback" ||
                    media.queryParameter("range") != "0-${SIZE - 1}") return null
                val total = media.queryParameter("clen")?.toLongOrNull() ?: return null
                if (total <= 0 || bodyLength != minOf(total, SIZE.toLong())) return null
                return OpeningRange(bodyLength.toInt(), total)
            }
            if (code != 206 || header == null) return null
            val match = contentRange.matchEntire(header.trim()) ?: return null
            val end = match.groupValues[1].toIntOrNull() ?: return null
            val total = match.groupValues[2].toLongOrNull() ?: return null
            if (end >= SIZE || end >= total || (bodyLength >= 0 && bodyLength != end + 1L)) return null
            return OpeningRange(end + 1, total)
        }
    }
}
