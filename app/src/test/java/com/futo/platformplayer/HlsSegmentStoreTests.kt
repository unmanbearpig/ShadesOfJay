package com.futo.platformplayer

import com.futo.platformplayer.downloads.HlsSegmentStore
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.concurrent.thread

class HlsSegmentStoreTests {
    private lateinit var dir: File
    private lateinit var dataFile: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("hlsstore").toFile()
        dataFile = File(dir, "video [1920x1080].hls")
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun layout(count: Int, hasMap: Boolean = false, duration: Double = 2.0) =
        HlsSegmentStore.Layout(DoubleArray(count) { duration }, BooleanArray(count) { it == 2 }, hasMap, if (hasMap) "m4s" else "ts")

    private fun segment(index: Int) = ByteArray(10 + index) { index.toByte() }

    /** Drops the shared instance so the next open reads the files, as after an app restart. */
    private fun forgetInstances() {
        val field = HlsSegmentStore::class.java.getDeclaredField("stores")
        field.isAccessible = true
        (field.get(null) as HashMap<*, *>).clear()
    }

    @Test
    fun segmentsWrittenOutOfOrderReadBack() {
        val store = HlsSegmentStore.openOrCreate(dataFile, layout(4))
        store.beginWriting()
        for (i in listOf(2, 0, 3, 1)) store.writeSegment(i, segment(i))
        store.endWriting()

        assertTrue(store.isComplete)
        for (i in 0 until 4) assertArrayEquals(segment(i), store.readSegment(i))
        assertEquals(8.0, store.presentDuration, 0.0001)
    }

    @Test
    fun reopeningContinuesWhereTheDownloadStopped() {
        val first = HlsSegmentStore.openOrCreate(dataFile, layout(5, hasMap = true))
        first.beginWriting()
        first.writeMap(byteArrayOf(1, 2, 3))
        first.writeSegment(0, segment(0))
        first.writeSegment(3, segment(3))
        first.endWriting()
        forgetInstances()

        val second = HlsSegmentStore.openOrCreate(dataFile, layout(5, hasMap = true))
        assertNotSame(first, second)
        assertTrue(second.hasMapData)
        assertTrue(second.hasSegment(0))
        assertTrue(second.hasSegment(3))
        assertFalse(second.hasSegment(1))
        assertFalse(second.isComplete)

        second.beginWriting()
        val picked = generateSequence { second.claimNext() }.toList()
        assertEquals(listOf(1, 2, 4), picked)
        for (i in picked) second.writeSegment(i, segment(i))
        second.endWriting()
        assertTrue(second.isComplete)
        assertArrayEquals(byteArrayOf(1, 2, 3), second.readMap())
        for (i in 0 until 5) assertArrayEquals(segment(i), second.readSegment(i))
    }

    @Test
    fun aDifferentStreamStartsOver() {
        val first = HlsSegmentStore.openOrCreate(dataFile, layout(3))
        first.beginWriting()
        first.writeSegment(0, segment(0))
        first.endWriting()

        val second = HlsSegmentStore.openOrCreate(dataFile, layout(4))
        assertFalse(second.hasSegment(0))
        assertEquals(0L, second.storedBytes)
        assertEquals(0L, dataFile.length())
    }

    @Test
    fun indexEntriesWithoutTheirDataAreIgnored() {
        val store = HlsSegmentStore.openOrCreate(dataFile, layout(3))
        store.beginWriting()
        store.writeSegment(0, segment(0))
        store.writeSegment(1, segment(1))
        store.endWriting()
        forgetInstances()

        // A crash can leave an index line whose data never reached the disk, and a cut-off line
        val index = HlsSegmentStore.indexFileFor(dataFile)
        index.appendText("s 2 ${dataFile.length()} 50\ns 2 9")
        val reopened = HlsSegmentStore.open(dataFile)!!
        assertTrue(reopened.hasSegment(1))
        assertFalse(reopened.hasSegment(2))

        reopened.beginWriting()
        reopened.writeSegment(2, segment(2))
        reopened.endWriting()
        forgetInstances()
        val again = HlsSegmentStore.open(dataFile)!!
        assertTrue(again.isComplete)
        assertArrayEquals(segment(2), again.readSegment(2))
    }

    @Test
    fun aWaitingReaderMovesTheDownloadToItsPosition() {
        val store = HlsSegmentStore.openOrCreate(dataFile, layout(10))
        store.beginWriting()
        assertEquals(0, store.claimNext())

        var range: HlsSegmentStore.Range? = null
        val reader = thread { range = store.awaitSegment(6) }
        // The reader asks for segment 6, so that is what gets picked next
        val deadline = System.currentTimeMillis() + 5000
        var next: Int? = null
        while (System.currentTimeMillis() < deadline) {
            val candidate = store.claimNext()!!
            if (candidate == 6) { next = candidate; break }
            store.release(candidate)
            Thread.sleep(10)
        }
        assertEquals(6, next)
        store.writeSegment(6, segment(6))
        reader.join(5000)
        assertFalse(reader.isAlive)
        assertArrayEquals(segment(6), store.read(range!!))

        // After the position a player asked for, the download wraps around to what is missing before it
        assertEquals(7, store.claimNext())
        assertEquals(8, store.claimNext())
        assertEquals(9, store.claimNext())
        assertEquals(1, store.claimNext())
        store.endWriting()
    }

    @Test
    fun readersFailOnceTheDownloadIsDeleted() {
        val store = HlsSegmentStore.openOrCreate(dataFile, layout(2))
        store.beginWriting()
        var failure: Throwable? = null
        val reader = thread { try { store.awaitSegment(1) } catch (ex: IOException) { failure = ex } }
        Thread.sleep(100)
        HlsSegmentStore.delete(dataFile)
        reader.join(5000)

        assertTrue(failure is IOException)
        assertFalse(dataFile.exists())
        assertFalse(HlsSegmentStore.indexFileFor(dataFile).exists())
        assertNull(HlsSegmentStore.open(dataFile))
        assertThrows(IOException::class.java) { store.writeSegment(0, segment(0)) }
    }

    @Test
    fun openReturnsTheSharedInstance() {
        val store = HlsSegmentStore.openOrCreate(dataFile, layout(2))
        assertSame(store, HlsSegmentStore.open(dataFile))
        assertTrue(HlsSegmentStore.isStore(dataFile))
        assertNull(HlsSegmentStore.open(File(dir, "other.hls")))
    }

    @Test
    fun playlistListsTheWholeStream() {
        val store = HlsSegmentStore.openOrCreate(dataFile, layout(3, hasMap = true, duration = 2.5))
        val playlist = store.buildPlaylist("init.m4s") { "seg/$it.m4s" }
        assertEquals("""
            #EXTM3U
            #EXT-X-VERSION:6
            #EXT-X-TARGETDURATION:3
            #EXT-X-MEDIA-SEQUENCE:0
            #EXT-X-PLAYLIST-TYPE:VOD
            #EXT-X-MAP:URI="init.m4s"
            #EXTINF:2.500,
            seg/0.m4s
            #EXTINF:2.500,
            seg/1.m4s
            #EXT-X-DISCONTINUITY
            #EXTINF:2.500,
            seg/2.m4s
            #EXT-X-ENDLIST

        """.trimIndent(), playlist)
    }
}
