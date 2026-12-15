package com.futo.platformplayer.downloads

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * An HLS download kept the way the server delivered it: the (decrypted) segments in one data file,
 * in the order they finished downloading, and an index file next to it that records where each
 * segment sits. Nothing is remuxed, so the download can be played, resumed and filled in any order
 * while it is still running.
 *
 * One instance exists per data file ([open], [openOrCreate]), shared by the downloader that writes
 * segments and the players that read them. A reader asking for a segment that is not there yet
 * waits for it and moves it to the front of the download queue.
 */
class HlsSegmentStore private constructor(val dataFile: File) {
    /** What the playlist says about the stream. A download can only resume into a matching layout. */
    class Layout(val durations: DoubleArray, val discontinuities: BooleanArray, val hasMap: Boolean, val extension: String) {
        val segmentCount: Int get() = durations.size

        fun matches(other: Layout): Boolean {
            if (hasMap != other.hasMap || extension != other.extension || segmentCount != other.segmentCount)
                return false
            for (i in durations.indices)
                if (Math.abs(durations[i] - other.durations[i]) > 0.001 || discontinuities[i] != other.discontinuities[i])
                    return false
            return true
        }
    }

    class Range(val offset: Long, val length: Int)

    private val indexFile = indexFileFor(dataFile)
    private val lock = Object()

    private lateinit var _layout: Layout
    private lateinit var offsets: LongArray
    private lateinit var lengths: IntArray
    private lateinit var claimed: BooleanArray
    private var mapOffset = -1L
    private var mapLength = 0
    private var appendPosition = 0L
    private var presentCount = 0
    private var _presentDuration = 0.0
    private var priority = 0
    private var writers = 0
    private var deleted = false
    private var dataOut: RandomAccessFile? = null
    private var indexOut: FileOutputStream? = null

    val layout: Layout get() = _layout
    val segmentCount: Int get() = _layout.segmentCount
    val totalDuration: Double by lazy { _layout.durations.sum() }

    /** Bytes of segment data stored so far. */
    val storedBytes: Long get() = synchronized(lock) { appendPosition }
    /** Playback time of the segments stored so far, in seconds. */
    val presentDuration: Double get() = synchronized(lock) { _presentDuration }
    val isComplete: Boolean get() = synchronized(lock) { presentCount == segmentCount && (!_layout.hasMap || mapOffset >= 0) }
    val hasMapData: Boolean get() = synchronized(lock) { mapOffset >= 0 }
    val isBeingWritten: Boolean get() = synchronized(lock) { writers > 0 }

    fun hasSegment(index: Int): Boolean = synchronized(lock) { offsets[index] >= 0 }

    /** The stored parts of the stream as pairs of start and end, each a fraction of its duration. */
    fun presentFractions(): FloatArray = synchronized(lock) {
        val total = totalDuration
        if (total <= 0) return FloatArray(0)
        val result = ArrayList<Float>()
        var time = 0.0
        var runStart = -1.0
        for (i in 0 until segmentCount) {
            val present = offsets[i] >= 0
            if (present && runStart < 0) runStart = time
            if (!present && runStart >= 0) {
                result.add((runStart / total).toFloat())
                result.add((time / total).toFloat())
                runStart = -1.0
            }
            time += _layout.durations[i]
        }
        if (runStart >= 0) {
            result.add((runStart / total).toFloat())
            result.add(1f)
        }
        result.toFloatArray()
    }

    //Writing

    /** Call around a download run. Readers only wait for missing segments while a run is active. */
    fun beginWriting() = synchronized(lock) {
        if (deleted) throw IOException("The download was deleted")
        writers++
        lock.notifyAll()
    }

    fun endWriting() = synchronized(lock) {
        writers--
        if (writers <= 0) {
            writers = 0
            claimed.fill(false)
            closeOutputs()
        }
        lock.notifyAll()
    }

    /**
     * Picks the next segment to download and reserves it for the caller: the first missing one at
     * or after the position a player last asked for, otherwise the first missing one overall.
     * Returns null when nothing is left to pick.
     */
    fun claimNext(): Int? {
        synchronized(lock) {
            val index = firstUnclaimedMissing(priority, segmentCount) ?: firstUnclaimedMissing(0, priority) ?: return null
            claimed[index] = true
            return index
        }
    }

    /** Gives back a segment from [claimNext] that could not be downloaded. */
    fun release(index: Int) = synchronized(lock) { claimed[index] = false }

    fun writeMap(bytes: ByteArray) {
        synchronized(lock) {
            if (mapOffset >= 0) return
            val offset = append(bytes, "m $appendPosition ${bytes.size}\n")
            mapOffset = offset
            mapLength = bytes.size
            lock.notifyAll()
        }
    }

    fun writeSegment(index: Int, bytes: ByteArray) {
        synchronized(lock) {
            if (offsets[index] >= 0) return
            val offset = append(bytes, "s $index $appendPosition ${bytes.size}\n")
            setSegment(index, offset, bytes.size)
            lock.notifyAll()
        }
    }

    private fun append(bytes: ByteArray, indexLine: String): Long {
        if (deleted) throw IOException("The download was deleted")
        val data = dataOut ?: RandomAccessFile(dataFile, "rw").also { dataOut = it }
        val index = indexOut ?: FileOutputStream(indexFile, true).also { indexOut = it }
        val offset = appendPosition
        data.seek(offset)
        data.write(bytes)
        // The index line goes in after the data, so a line never points at bytes that are not there
        index.write(indexLine.toByteArray(Charsets.UTF_8))
        appendPosition = offset + bytes.size
        return offset
    }

    private fun setSegment(index: Int, offset: Long, length: Int) {
        offsets[index] = offset
        lengths[index] = length
        presentCount++
        _presentDuration += _layout.durations[index]
    }

    private fun firstUnclaimedMissing(from: Int, until: Int): Int? {
        for (i in from until until)
            if (offsets[i] < 0 && !claimed[i]) return i
        return null
    }

    private fun closeOutputs() {
        try { dataOut?.close() } catch (_: IOException) {}
        try { indexOut?.close() } catch (_: IOException) {}
        dataOut = null
        indexOut = null
    }

    //Reading

    /**
     * Where segment [index] sits in [dataFile]. If it is not downloaded yet, this moves the download
     * there and waits for it, for as long as a download run is active.
     */
    fun awaitSegment(index: Int): Range {
        synchronized(lock) {
            if (index < 0 || index >= segmentCount) throw IOException("No segment $index in this download")
            // Download what is about to be played before anything else
            priority = firstMissing(index) ?: priority
            await { offsets[index] >= 0 }
            return Range(offsets[index], lengths[index])
        }
    }

    fun awaitMap(): Range {
        synchronized(lock) {
            if (!_layout.hasMap) throw IOException("This download has no initialization segment")
            await { mapOffset >= 0 }
            return Range(mapOffset, mapLength)
        }
    }

    /** Reads the bytes [awaitSegment] or [awaitMap] pointed at. */
    fun read(range: Range): ByteArray {
        val bytes = ByteArray(range.length)
        RandomAccessFile(dataFile, "r").use {
            it.seek(range.offset)
            it.readFully(bytes)
        }
        return bytes
    }

    /** Reads a stored segment. Throws when it is not downloaded. */
    fun readSegment(index: Int): ByteArray {
        val range = synchronized(lock) {
            if (offsets[index] < 0) throw IOException("Segment $index is not downloaded")
            Range(offsets[index], lengths[index])
        }
        return read(range)
    }

    fun readMap(): ByteArray? {
        val range = synchronized(lock) { if (mapOffset < 0) null else Range(mapOffset, mapLength) } ?: return null
        return read(range)
    }

    private fun firstMissing(from: Int): Int? {
        for (i in from until segmentCount)
            if (offsets[i] < 0) return i
        return null
    }

    // Must hold the lock
    private inline fun await(isThere: () -> Boolean) {
        var idleSince = -1L
        while (!isThere()) {
            if (deleted) throw IOException("The download was deleted")
            if (writers > 0) {
                idleSince = -1L
            } else {
                // A retry may be about to start, so give a stopped download a moment before failing
                val now = System.currentTimeMillis()
                if (idleSince < 0) idleSince = now
                if (now - idleSince >= IDLE_GRACE_MS)
                    throw IOException("This part is not downloaded yet and the download is not running")
            }
            try {
                lock.wait(WAIT_POLL_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException("Interrupted while waiting for the download")
            }
        }
    }

    /**
     * The playlist a player gets: the whole stream as VOD from the start, also while segments are
     * still missing. [mapUri] and [segmentUri] name the resources, whoever serves them gets the
     * bytes from [awaitMap] and [awaitSegment].
     */
    fun buildPlaylist(mapUri: String, segmentUri: (Int) -> String): String {
        val layout = _layout
        val builder = StringBuilder()
        builder.append("#EXTM3U\n")
        builder.append("#EXT-X-VERSION:6\n")
        builder.append("#EXT-X-TARGETDURATION:").append(Math.ceil(layout.durations.maxOrNull() ?: 1.0).toInt().coerceAtLeast(1)).append('\n')
        builder.append("#EXT-X-MEDIA-SEQUENCE:0\n")
        builder.append("#EXT-X-PLAYLIST-TYPE:VOD\n")
        if (layout.hasMap)
            builder.append("#EXT-X-MAP:URI=\"").append(mapUri).append("\"\n")
        for (i in 0 until layout.segmentCount) {
            if (layout.discontinuities[i])
                builder.append("#EXT-X-DISCONTINUITY\n")
            builder.append("#EXTINF:").append(String.format(Locale.US, "%.3f", layout.durations[i])).append(",\n")
            builder.append(segmentUri(i)).append('\n')
        }
        builder.append("#EXT-X-ENDLIST\n")
        return builder.toString()
    }

    //Persistence

    private fun reset(layout: Layout) {
        closeOutputs()
        _layout = layout
        offsets = LongArray(layout.segmentCount) { -1L }
        lengths = IntArray(layout.segmentCount)
        claimed = BooleanArray(layout.segmentCount)
        mapOffset = -1
        mapLength = 0
        appendPosition = 0
        presentCount = 0
        _presentDuration = 0.0
        priority = 0

        dataFile.parentFile?.mkdirs()
        RandomAccessFile(dataFile, "rw").use { it.setLength(0) }
        val header = StringBuilder()
        header.append(MAGIC).append('\n')
        header.append("ext ").append(layout.extension).append('\n')
        header.append("map ").append(if (layout.hasMap) 1 else 0).append('\n')
        header.append("segments ").append(layout.segmentCount).append('\n')
        for (i in 0 until layout.segmentCount)
            header.append(layout.durations[i]).append(if (layout.discontinuities[i]) " d" else "").append('\n')
        header.append(HEADER_END).append('\n')
        // Written aside and renamed, so a half-written header is never read back as an index
        val temp = File(indexFile.path + ".tmp")
        temp.writeText(header.toString(), Charsets.UTF_8)
        if (indexFile.exists()) indexFile.delete()
        if (!temp.renameTo(indexFile))
            throw IOException("Could not create ${indexFile.name}")
    }

    private fun load(): Boolean {
        if (!indexFile.isFile || !dataFile.isFile) return false
        val dataLength = dataFile.length()
        indexFile.bufferedReader(Charsets.UTF_8).use { reader ->
            if (reader.readLine() != MAGIC) return false
            val extension = reader.readLine()?.removePrefix("ext ") ?: return false
            val hasMap = (reader.readLine() ?: return false) == "map 1"
            val count = reader.readLine()?.removePrefix("segments ")?.toIntOrNull() ?: return false
            val durations = DoubleArray(count)
            val discontinuities = BooleanArray(count)
            for (i in 0 until count) {
                val line = reader.readLine() ?: return false
                durations[i] = line.substringBefore(' ').toDoubleOrNull() ?: return false
                discontinuities[i] = line.endsWith(" d")
            }
            if (reader.readLine() != HEADER_END) return false

            _layout = Layout(durations, discontinuities, hasMap, extension)
            offsets = LongArray(count) { -1L }
            lengths = IntArray(count)
            claimed = BooleanArray(count)
            while (true) {
                val parts = (reader.readLine() ?: break).split(' ')
                // A crash can leave a cut-off last line, or a line whose data did not reach the disk
                if (parts[0] == "m" && parts.size == 3) {
                    val offset = parts[1].toLongOrNull() ?: continue
                    val length = parts[2].toIntOrNull() ?: continue
                    if (offset < 0 || length < 0 || offset + length > dataLength) continue
                    mapOffset = offset
                    mapLength = length
                    appendPosition = maxOf(appendPosition, offset + length)
                } else if (parts[0] == "s" && parts.size == 4) {
                    val index = parts[1].toIntOrNull() ?: continue
                    val offset = parts[2].toLongOrNull() ?: continue
                    val length = parts[3].toIntOrNull() ?: continue
                    if (index < 0 || index >= count || offsets[index] >= 0) continue
                    if (offset < 0 || length < 0 || offset + length > dataLength) continue
                    setSegment(index, offset, length)
                    appendPosition = maxOf(appendPosition, offset + length)
                }
            }
        }
        // Start appending on a fresh line in case the last one was cut off
        if (indexFile.length() > 0) {
            val endsWithNewline = RandomAccessFile(indexFile, "r").use { it.seek(it.length() - 1); it.read() == '\n'.code }
            if (!endsWithNewline) FileOutputStream(indexFile, true).use { it.write('\n'.code) }
        }
        return true
    }

    private fun markDeleted() = synchronized(lock) {
        deleted = true
        closeOutputs()
        lock.notifyAll()
    }

    companion object {
        private const val MAGIC = "GJHLS 1"
        private const val HEADER_END = "--"
        private const val IDLE_GRACE_MS = 15_000L
        private const val WAIT_POLL_MS = 500L

        private val stores = HashMap<String, WeakReference<HlsSegmentStore>>()

        fun indexFileFor(dataFile: File): File = File(dataFile.path + ".index")

        /** Whether [dataFile] is the data file of a store (finished or not). */
        fun isStore(dataFile: File): Boolean = dataFile.isFile && indexFileFor(dataFile).isFile

        /** The store at [dataFile], or null if there is none or its index can't be read. */
        fun open(dataFile: File): HlsSegmentStore? {
            synchronized(stores) {
                val key = dataFile.absolutePath
                stores[key]?.get()?.let { existing -> if (!existing.deleted) return existing }
                val store = HlsSegmentStore(dataFile)
                val loaded = try { store.load() } catch (_: IOException) { false }
                if (!loaded) return null
                stores[key] = WeakReference(store)
                return store
            }
        }

        /** The store at [dataFile] if it holds the same stream as [layout], otherwise a new empty one. */
        fun openOrCreate(dataFile: File, layout: Layout): HlsSegmentStore {
            synchronized(stores) {
                val existing = open(dataFile)
                if (existing != null && existing.layout.matches(layout)) return existing
                existing?.markDeleted()
                val store = HlsSegmentStore(dataFile)
                store.reset(layout)
                stores[dataFile.absolutePath] = WeakReference(store)
                return store
            }
        }

        /** Deletes the store's files. Readers and writers of it fail from then on. */
        fun delete(dataFile: File) {
            synchronized(stores) {
                stores.remove(dataFile.absolutePath)?.get()?.markDeleted()
                dataFile.delete()
                indexFileFor(dataFile).delete()
                File(indexFileFor(dataFile).path + ".tmp").delete()
            }
        }
    }
}
