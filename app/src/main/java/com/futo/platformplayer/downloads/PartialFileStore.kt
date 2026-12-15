package com.futo.platformplayer.downloads

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.lang.ref.WeakReference
import java.util.TreeMap

/**
 * A file that downloads in pieces, each written at the place it has in the finished file. A parts
 * file next to it records which byte ranges are there, so the download can be played while it
 * runs, filled in any order and continued after it stopped. Once every byte is there the parts
 * file goes away and what is left is the plain finished file.
 *
 * One instance exists per data file ([open], [openOrCreate]), shared by the downloader that writes
 * and the players that read. A reader asking for bytes that are not there yet waits for them and
 * leaves the position in [takeDemand] for the downloader to pick up.
 */
class PartialFileStore private constructor(val dataFile: File) {
    private val partsFile = partsFileFor(dataFile)
    private val lock = Object()

    // Present bytes as merged runs: start to end (exclusive)
    private val runs = TreeMap<Long, Long>()
    private val tags = ArrayList<String>()
    private var _key = ""
    private var _totalLength = -1L
    private var _presentBytes = 0L
    private var _complete = false
    private var writers = 0
    private var deleted = false
    private var demand = -1L
    private var dataOut: RandomAccessFile? = null
    private var partsOut: FileOutputStream? = null

    /** Tells what the file holds. A download only continues into a store with the same key. */
    val key: String get() = synchronized(lock) { _key }
    /** Length of the finished file, -1 while it is not known. */
    val totalLength: Long get() = synchronized(lock) { _totalLength }
    /** Bytes stored so far. */
    val presentBytes: Long get() = synchronized(lock) { _presentBytes }
    val isComplete: Boolean get() = synchronized(lock) { _complete }
    val isBeingWritten: Boolean get() = synchronized(lock) { writers > 0 }

    //Writing

    /** Call around a download run. Readers only wait for missing bytes while a run is active. */
    fun beginWriting() = synchronized(lock) {
        if (deleted) throw IOException("The download was deleted")
        writers++
        lock.notifyAll()
    }

    fun endWriting() = synchronized(lock) {
        writers--
        if (writers <= 0) {
            writers = 0
            closeOutputs()
        }
        lock.notifyAll()
    }

    fun setTotalLength(length: Long) {
        synchronized(lock) {
            if (length < 0 || _totalLength == length) return
            if (deleted) throw IOException("The download was deleted")
            if (_complete) return
            _totalLength = length
            appendLine("t $length\n")
            lock.notifyAll()
        }
    }

    /**
     * Stores [bytes] at [offset] of the file. [tag] is kept with the range for the downloader, it
     * comes back from [tags] when the download continues later. It can't hold a line break.
     */
    fun write(offset: Long, bytes: ByteArray, tag: String? = null) {
        if (bytes.isEmpty()) return
        synchronized(lock) {
            if (deleted) throw IOException("The download was deleted")
            if (_complete) return
            val data = dataOut ?: RandomAccessFile(dataFile, "rw").also { dataOut = it }
            data.seek(offset)
            data.write(bytes)
            // The line goes in after the data, so a line never points at bytes that are not there
            appendLine(if (tag != null) "r $offset ${bytes.size} $tag\n" else "r $offset ${bytes.size}\n")
            addRun(offset, offset + bytes.size)
            if (tag != null) tags.add(tag)
            lock.notifyAll()
        }
    }

    /**
     * Declares the file finished: every byte up to [totalLength] has to be there. The parts file
     * is removed, from here on the data file is an ordinary file.
     */
    fun finish() {
        synchronized(lock) {
            if (_complete) return
            if (deleted) throw IOException("The download was deleted")
            if (_totalLength < 0) throw IOException("The length of ${dataFile.name} is not known")
            if (!hasLocked(0, _totalLength)) throw IOException("${dataFile.name} still has parts missing")
            closeOutputs()
            if (dataFile.length() != _totalLength)
                throw IOException("${dataFile.name} has ${dataFile.length()} bytes, expected $_totalLength")
            _complete = true
            partsFile.delete()
            lock.notifyAll()
        }
    }

    private fun appendLine(line: String) {
        val parts = partsOut ?: FileOutputStream(partsFile, true).also { partsOut = it }
        parts.write(line.toByteArray(Charsets.UTF_8))
    }

    private fun addRun(start: Long, end: Long) {
        var newStart = start
        var newEnd = end
        // Take in every run that touches or overlaps the new one
        val before = runs.floorEntry(start)
        if (before != null && before.value >= start) {
            newStart = before.key
            newEnd = maxOf(newEnd, before.value)
            _presentBytes -= before.value - before.key
            runs.remove(before.key)
        }
        while (true) {
            val next = runs.ceilingEntry(newStart) ?: break
            if (next.key > newEnd) break
            newEnd = maxOf(newEnd, next.value)
            _presentBytes -= next.value - next.key
            runs.remove(next.key)
        }
        runs[newStart] = newEnd
        _presentBytes += newEnd - newStart
    }

    private fun closeOutputs() {
        try { dataOut?.close() } catch (_: IOException) {}
        try { partsOut?.close() } catch (_: IOException) {}
        dataOut = null
        partsOut = null
    }

    //What is there

    /** Whether all of [length] bytes from [offset] are stored. */
    fun has(offset: Long, length: Long): Boolean = synchronized(lock) { _complete || hasLocked(offset, offset + length) }

    private fun hasLocked(start: Long, end: Long): Boolean {
        if (end <= start) return true
        val run = runs.floorEntry(start) ?: return false
        return run.value >= end
    }

    /** Where the stored bytes that start at [position] end, [position] itself when it is missing. */
    fun presentEnd(position: Long): Long = synchronized(lock) {
        if (_complete) return maxOf(position, dataFile.length())
        val run = runs.floorEntry(position)
        if (run != null && run.value > position) run.value else position
    }

    /**
     * The first stretch of missing bytes at or after [from], at most [maxLength] long and not
     * reaching past [until]. Null when nothing is missing there.
     */
    fun nextMissing(from: Long, until: Long, maxLength: Long): LongRange? {
        synchronized(lock) {
            if (_complete) return null
            var start = from
            val run = runs.floorEntry(start)
            if (run != null && run.value > start) start = run.value
            if (start >= until) return null
            var end = minOf(until, start + maxLength)
            val next = runs.ceilingEntry(start)
            if (next != null && next.key < end) end = next.key
            return start until end
        }
    }

    /**
     * The stored parts of the file as pairs of start and end, each a fraction of its length. Null
     * while the length is not known.
     */
    fun presentFractions(): FloatArray? = synchronized(lock) {
        if (_complete) return floatArrayOf(0f, 1f)
        if (_totalLength <= 0) return null
        val result = FloatArray(runs.size * 2)
        var i = 0
        for ((start, end) in runs) {
            result[i++] = start.toFloat() / _totalLength
            result[i++] = end.toFloat() / _totalLength
        }
        result
    }

    /** The tags of the ranges written so far, in no particular order. */
    fun tags(): List<String> = synchronized(lock) { ArrayList(tags) }

    //Reading

    /**
     * Waits until the byte at [position] is stored and returns where the stored bytes from there
     * end, or -1 when [position] is at or past the end of the file. Waits for as long as a
     * download run is active.
     */
    fun awaitReadable(position: Long): Long {
        synchronized(lock) {
            var idleSince = -1L
            var asked = false
            while (true) {
                if (deleted) throw IOException("The download was deleted")
                if (_complete) {
                    val length = dataFile.length()
                    return if (position >= length) -1 else length
                }
                if (_totalLength in 0..position) return -1
                val run = runs.floorEntry(position)
                if (run != null && run.value > position) return run.value

                if (!asked) {
                    // Download what is about to be played before anything else
                    demand = position
                    asked = true
                }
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
    }

    /** The position a reader last had to wait for, -1 when there was none since the last call. */
    fun takeDemand(): Long = synchronized(lock) {
        val position = demand
        demand = -1
        position
    }

    //Persistence

    private fun reset(key: String) {
        closeOutputs()
        runs.clear()
        tags.clear()
        _key = key
        _totalLength = -1
        _presentBytes = 0
        _complete = false
        demand = -1

        dataFile.parentFile?.mkdirs()
        RandomAccessFile(dataFile, "rw").use { it.setLength(0) }
        // Written aside and renamed, so a half-written header is never read back
        val temp = File(partsFile.path + ".tmp")
        temp.writeText("$MAGIC\nkey $key\n$HEADER_END\n", Charsets.UTF_8)
        if (partsFile.exists()) partsFile.delete()
        if (!temp.renameTo(partsFile))
            throw IOException("Could not create ${partsFile.name}")
    }

    private fun load(): Boolean {
        if (!partsFile.isFile || !dataFile.isFile) return false
        val dataLength = dataFile.length()
        partsFile.bufferedReader(Charsets.UTF_8).use { reader ->
            if (reader.readLine() != MAGIC) return false
            val keyLine = reader.readLine() ?: return false
            if (!keyLine.startsWith("key ")) return false
            _key = keyLine.substring(4)
            if (reader.readLine() != HEADER_END) return false

            while (true) {
                val line = reader.readLine() ?: break
                val parts = line.split(' ', limit = 4)
                // A crash can leave a cut-off last line, or a line whose data did not reach the disk
                if (parts[0] == "t" && parts.size == 2) {
                    _totalLength = parts[1].toLongOrNull()?.takeIf { it >= 0 } ?: continue
                } else if (parts[0] == "r" && parts.size >= 3) {
                    val offset = parts[1].toLongOrNull() ?: continue
                    val length = parts[2].toLongOrNull() ?: continue
                    if (offset < 0 || length <= 0 || offset + length > dataLength) continue
                    addRun(offset, offset + length)
                    if (parts.size == 4) tags.add(parts[3])
                }
            }
        }
        // Start appending on a fresh line in case the last one was cut off
        if (partsFile.length() > 0) {
            val endsWithNewline = RandomAccessFile(partsFile, "r").use { it.seek(it.length() - 1); it.read() == '\n'.code }
            if (!endsWithNewline) FileOutputStream(partsFile, true).use { it.write('\n'.code) }
        }
        return true
    }

    private fun markDeleted() = synchronized(lock) {
        deleted = true
        closeOutputs()
        lock.notifyAll()
    }

    companion object {
        private const val MAGIC = "GJPART 1"
        private const val HEADER_END = "--"
        private const val IDLE_GRACE_MS = 15_000L
        private const val WAIT_POLL_MS = 500L

        private val stores = HashMap<String, WeakReference<PartialFileStore>>()

        fun partsFileFor(dataFile: File): File = File(dataFile.path + ".parts")

        /** Whether [dataFile] is a download that still has parts missing. */
        fun isStore(dataFile: File): Boolean = dataFile.isFile && partsFileFor(dataFile).isFile

        /**
         * The store at [dataFile], or null if the file is not a partial download (any more). A
         * store that finished while someone still holds it stays available to them.
         */
        fun open(dataFile: File): PartialFileStore? {
            synchronized(stores) {
                val key = dataFile.absolutePath
                // A finished store has no parts file left, so it falls through to null below
                stores[key]?.get()?.let { existing -> if (!existing.deleted && !existing.isComplete) return existing }
                val store = PartialFileStore(dataFile)
                val loaded = try { store.load() } catch (_: IOException) { false }
                if (!loaded) return null
                stores[key] = WeakReference(store)
                return store
            }
        }

        /** The store at [dataFile] if it holds the content named by [key], otherwise a new empty one. */
        fun openOrCreate(dataFile: File, key: String): PartialFileStore {
            synchronized(stores) {
                val existing = open(dataFile)
                if (existing != null && existing.key == key) return existing
                existing?.markDeleted()
                val store = PartialFileStore(dataFile)
                store.reset(key)
                stores[dataFile.absolutePath] = WeakReference(store)
                return store
            }
        }

        /** Deletes the store's files. Readers and writers of it fail from then on. */
        fun delete(dataFile: File) {
            synchronized(stores) {
                stores.remove(dataFile.absolutePath)?.get()?.markDeleted()
                dataFile.delete()
                partsFileFor(dataFile).delete()
                File(partsFileFor(dataFile).path + ".tmp").delete()
            }
        }
    }
}
