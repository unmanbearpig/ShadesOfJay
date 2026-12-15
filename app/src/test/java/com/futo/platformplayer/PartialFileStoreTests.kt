package com.futo.platformplayer

import com.futo.platformplayer.downloads.PartialFileStore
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

class PartialFileStoreTests {
    private lateinit var dir: File
    private lateinit var dataFile: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("partstore").toFile()
        dataFile = File(dir, "video [1920x1080].mp4")
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private val content = ByteArray(1000) { (it * 7).toByte() }
    private fun part(from: Int, until: Int) = content.copyOfRange(from, until)

    /** Drops the shared instance so the next open reads the files, as after an app restart. */
    private fun forgetInstances() {
        val field = PartialFileStore::class.java.getDeclaredField("stores")
        field.isAccessible = true
        (field.get(null) as HashMap<*, *>).clear()
    }

    @Test
    fun rangesWrittenOutOfOrderMakeTheFile() {
        val store = PartialFileStore.openOrCreate(dataFile, "a")
        store.beginWriting()
        store.setTotalLength(1000)
        store.write(600, part(600, 1000))
        store.write(0, part(0, 300))
        assertFalse(store.has(0, 1000))
        assertTrue(store.has(0, 300))
        assertTrue(store.has(700, 300))
        assertEquals(700L, store.presentBytes)
        store.write(300, part(300, 600))
        store.finish()
        store.endWriting()

        assertTrue(store.isComplete)
        assertArrayEquals(content, dataFile.readBytes())
        assertFalse(PartialFileStore.isStore(dataFile))
        assertNull(PartialFileStore.open(dataFile))
    }

    @Test
    fun overlappingAndTouchingRangesCountOnce() {
        val store = PartialFileStore.openOrCreate(dataFile, "a")
        store.write(100, part(100, 200))
        store.write(150, part(150, 300))
        store.write(300, part(300, 400))
        store.write(50, part(50, 100))
        assertEquals(350L, store.presentBytes)
        assertEquals(400L, store.presentEnd(50))
        assertEquals(400L, store.presentEnd(399))
        assertEquals(400L, store.presentEnd(400))
        assertEquals(0L, store.presentEnd(0))
    }

    @Test
    fun nextMissingSkipsWhatIsStored() {
        val store = PartialFileStore.openOrCreate(dataFile, "a")
        store.write(100, part(100, 200))
        store.write(500, part(500, 600))

        assertEquals(0L until 100L, store.nextMissing(0, 1000, 400))
        assertEquals(0L until 40L, store.nextMissing(0, 1000, 40))
        assertEquals(200L until 500L, store.nextMissing(100, 1000, 400))
        assertEquals(250L until 350L, store.nextMissing(250, 1000, 100))
        assertEquals(600L until 1000L, store.nextMissing(550, 1000, 4000))
        assertNull(store.nextMissing(1000, 1000, 100))
        store.write(600, part(600, 1000))
        assertNull(store.nextMissing(500, 1000, 100))
    }

    @Test
    fun reopeningContinuesWhereTheDownloadStopped() {
        var store = PartialFileStore.openOrCreate(dataFile, "a")
        store.beginWriting()
        store.setTotalLength(1000)
        store.write(0, part(0, 300), "1 0 5")
        store.write(700, part(700, 1000), "3 10 5")
        store.endWriting()

        forgetInstances()
        store = PartialFileStore.openOrCreate(dataFile, "a")
        assertEquals(1000L, store.totalLength)
        assertEquals(600L, store.presentBytes)
        assertEquals(listOf("1 0 5", "3 10 5"), store.tags().sorted())
        assertEquals(300L until 700L, store.nextMissing(0, 1000, 5000))

        store.beginWriting()
        store.write(300, part(300, 700))
        store.finish()
        store.endWriting()
        assertArrayEquals(content, dataFile.readBytes())
    }

    @Test
    fun anotherKeyStartsOver() {
        val first = PartialFileStore.openOrCreate(dataFile, "a")
        first.write(0, part(0, 300))
        assertSame(first, PartialFileStore.openOrCreate(dataFile, "a"))

        val second = PartialFileStore.openOrCreate(dataFile, "b")
        assertNotSame(first, second)
        assertEquals(0L, second.presentBytes)
        assertEquals(0L, dataFile.length())
        assertThrows(IOException::class.java) { first.write(300, part(300, 400)) }
    }

    @Test
    fun aCutOffLineAndMissingDataAreIgnored() {
        val store = PartialFileStore.openOrCreate(dataFile, "a")
        store.beginWriting()
        store.write(0, part(0, 300))
        store.endWriting()
        // A line whose data never reached the disk, and one that was cut off
        PartialFileStore.partsFileFor(dataFile).appendText("r 5000 100\nr 300 2")

        forgetInstances()
        val reopened = PartialFileStore.open(dataFile)!!
        assertEquals(300L, reopened.presentBytes)
        reopened.beginWriting()
        reopened.write(300, part(300, 400))
        reopened.endWriting()

        forgetInstances()
        assertEquals(400L, PartialFileStore.open(dataFile)!!.presentBytes)
    }

    @Test
    fun aReaderWaitsForBytesAndAsksForThem() {
        val store = PartialFileStore.openOrCreate(dataFile, "a")
        store.beginWriting()
        store.setTotalLength(1000)
        store.write(0, part(0, 100))
        assertEquals(100L, store.awaitReadable(0))
        assertEquals(-1L, store.takeDemand())

        var readableEnd = 0L
        val reader = thread { readableEnd = store.awaitReadable(600) }
        var demand = -1L
        val deadline = System.currentTimeMillis() + 5000
        while (demand < 0 && System.currentTimeMillis() < deadline) {
            demand = store.takeDemand()
            Thread.sleep(10)
        }
        assertEquals(600L, demand)
        store.write(600, part(600, 800))
        reader.join(5000)
        assertEquals(800L, readableEnd)
        assertEquals(-1L, store.awaitReadable(1000))
        store.endWriting()
    }

    @Test
    fun aReaderOfAFinishedStoreReadsToTheEnd() {
        val store = PartialFileStore.openOrCreate(dataFile, "a")
        store.beginWriting()
        store.setTotalLength(1000)
        store.write(0, content)
        store.finish()
        store.endWriting()

        assertEquals(1000L, store.awaitReadable(0))
        assertEquals(1000L, store.awaitReadable(999))
        assertEquals(-1L, store.awaitReadable(1000))
    }

    @Test
    fun finishFailsWhileBytesAreMissing() {
        val store = PartialFileStore.openOrCreate(dataFile, "a")
        store.setTotalLength(1000)
        store.write(0, part(0, 999))
        assertThrows(IOException::class.java) { store.finish() }
        assertTrue(PartialFileStore.isStore(dataFile))
    }

    @Test
    fun aDeletedStoreFailsItsReaders() {
        val store = PartialFileStore.openOrCreate(dataFile, "a")
        store.beginWriting()
        var failure: Throwable? = null
        val reader = thread { try { store.awaitReadable(10) } catch (ex: Throwable) { failure = ex } }
        Thread.sleep(100)
        PartialFileStore.delete(dataFile)
        reader.join(5000)
        assertTrue(failure is IOException)
        assertFalse(dataFile.exists())
        assertFalse(PartialFileStore.partsFileFor(dataFile).exists())
    }
}
