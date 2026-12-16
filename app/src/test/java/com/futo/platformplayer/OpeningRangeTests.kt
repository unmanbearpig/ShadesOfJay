package com.futo.platformplayer

import com.futo.platformplayer.api.media.PlatformID
import com.futo.platformplayer.api.media.models.PlatformAuthorLink
import com.futo.platformplayer.api.media.models.Thumbnails
import com.futo.platformplayer.api.media.models.ratings.RatingLikes
import com.futo.platformplayer.api.media.models.video.SerializedPlatformVideoDetails
import com.futo.platformplayer.api.media.models.video.SerializedVideoMuxedSourceDescriptor
import com.futo.platformplayer.downloads.OpeningRange
import com.futo.platformplayer.downloads.PartialFileStore
import com.futo.platformplayer.downloads.VideoDownload
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.io.File

class OpeningRangeTests {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun requiresAValidRangeFromTheStartWithAKnownFileSize() {
        assertEquals(5_000_000_000L, OpeningRange.parse(206, "bytes 0-524287/5000000000", 524288)!!.total)
        assertEquals(10, OpeningRange.parse(206, "bytes 0-9/10", -1)!!.length)
        assertNull(OpeningRange.parse(200, "bytes 0-9/10", 10))
        assertNull(OpeningRange.parse(206, null, 10))
        assertNull(OpeningRange.parse(206, "bytes 1-10/100", 10))
        assertNull(OpeningRange.parse(206, "bytes 0-9/*", 10))
        assertNull(OpeningRange.parse(206, "bytes 0-10/10", 11))
        assertNull(OpeningRange.parse(206, "bytes 0-524288/999999", -1))
        assertNull(OpeningRange.parse(206, "bytes 0-9/10", 9))
    }

    @Test
    fun directYouTubeRangeUsesTheFullLengthFromThePlaybackUrl() {
        val url = "https://rr1.example.googlevideo.com/videoplayback?clen=32109876&rn=0&range=0-524287"
        val range = OpeningRange.parse(200, null, 524288, url)!!
        assertEquals(32109876L, range.total)
        assertEquals(524288, range.length)
        assertEquals(123L, OpeningRange.parse(200, null, 123, url.replace("32109876", "123"))!!.total)
        assertNull(OpeningRange.parse(200, null, 32109876, url))
        assertNull(OpeningRange.parse(200, null, 524288, url.replace("clen", "unknown")))
        assertNull(OpeningRange.parse(200, null, 524288, url.replace("range=0", "range=1")))
        assertNull(OpeningRange.parse(200, null, 524288, url.replace("googlevideo.com", "example.org")))
    }

    @Test
    fun playerCanReadBeforeTheFirstRequestFinishes() {
        val bytes = ByteArray(OpeningRange.SIZE) { (it * 13).toByte() }
        val opening = OpeningRange.parse(206, "bytes 0-524287/1000000", bytes.size.toLong())!!
        val store = PartialFileStore.openOrCreate(File(folder.root, "video"), "test")
        store.beginWriting()
        try {
            store.setTotalLength(opening.total)
            val input = bytes.inputStream()
            var notifications = 0
            opening.copyTo(input, store) {
                notifications++
                assertEquals(32 * 1024L, store.awaitReadable(0))
                assertEquals(bytes.size - 32 * 1024, input.available())
            }
            assertEquals(1, notifications)
            assertEquals(524288L until 1000000L, store.nextMissing(0, opening.total, 524288))
            assertArrayEquals(bytes, store.dataFile.readBytes())
        } finally {
            store.endWriting()
        }
    }

    @Test
    fun truncatedOpeningKeepsOnlyTheBytesWritten() {
        val opening = OpeningRange.parse(206, "bytes 0-65535/99999", -1)!!
        val store = PartialFileStore.openOrCreate(File(folder.root, "video"), "test")
        store.beginWriting()
        try {
            store.setTotalLength(opening.total)
            val bytes = ByteArray(99999) { (it * 7).toByte() }
            opening.copyTo(bytes.inputStream(0, 33000), store) {}
            val remaining = store.nextMissing(0, opening.total, 99999)!!
            assertEquals(32768L until 99999L, remaining)
            store.write(remaining.first, bytes.copyOfRange(remaining.first.toInt(), bytes.size))
            store.finish()
            assertArrayEquals(bytes, store.dataFile.readBytes())
        } finally {
            store.endWriting()
        }
    }

    @Test
    fun aDeletedDownloadStopsTheOpeningTransfer() {
        val opening = OpeningRange.parse(206, "bytes 0-65535/99999", 65536)!!
        val store = PartialFileStore.openOrCreate(File(folder.root, "video"), "test")
        store.beginWriting()
        try {
            store.setTotalLength(opening.total)
            assertThrows(IOException::class.java) {
                opening.copyTo(ByteArray(65536).inputStream(), store) { PartialFileStore.delete(store.dataFile) }
            }
            assertFalse(store.dataFile.exists())
        } finally {
            store.endWriting()
        }
    }

    @Test
    fun finishedAudioAndPartiallyDownloadedVideoPlayTogether() = runTest {
        val details = SerializedPlatformVideoDetails(PlatformID.NONE, "test", Thumbnails(), PlatformAuthorLink.UNKNOWN,
            null, "", "", 60, 0, RatingLikes(0), "", SerializedVideoMuxedSourceDescriptor(emptyArray()), null)
        val video = File(folder.root, "video.mp4")
        val audio = File(folder.root, "audio.m4a")
        val download = VideoDownload(details).apply {
            videoFilePath = video.path
            audioFilePath = audio.path
            audioFileSize = 10
        }
        val store = PartialFileStore.openOrCreate(video, "video")
        store.beginWriting()
        try {
            store.setTotalLength(1000000)
            store.write(0, ByteArray(32768))
            audio.writeBytes(ByteArray(9))
            val waiting = async(start = CoroutineStart.UNDISPATCHED) { download.awaitPartialLocal(details) }
            assertFalse(waiting.isCompleted)
            val short = OpeningRange.parse(206, "bytes 0-9/10", 10)!!
            val track = PartialFileStore.openOrCreate(audio, "audio")
            track.beginWriting()
            track.setTotalLength(short.total)
            short.copyTo(ByteArray(10).inputStream(), track) {}
            track.finish()
            track.endWriting()
            download.notifyPlaybackChanged()
            val local = waiting.await()!!
            assertEquals(audio.path, local.audioSource.single().filePath)
            assertEquals(video.path, local.videoSource.single().filePath)
        } finally {
            store.endWriting()
        }
    }
}
