package com.futo.platformplayer

import com.futo.platformplayer.parsers.HLS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneOffset

class HlsProgramDateTimeTests {
    @Test
    fun valueWithZone_keepsItsInstant() {
        val parsed = HLS.parseProgramDateTime("2026-04-22T19:10:51.019+02:00")!!;
        assertEquals("2026-04-22T17:10:51.019Z", parsed.toInstant().toString());
    }

    @Test
    fun valueWithoutZone_isReadAsUtc() {
        val parsed = HLS.parseProgramDateTime("2026-04-22T19:10:51.019")!!;
        assertEquals(ZoneOffset.UTC, parsed.offset);
        assertEquals("2026-04-22T19:10:51.019Z", parsed.toInstant().toString());
    }

    @Test
    fun valueThatIsNoDate_isNull() {
        assertNull(HLS.parseProgramDateTime("yesterday"));
    }

    @Test
    fun variantPlaylistWithZonelessDate_parses() {
        val playlist = HLS.parseVariantPlaylist("""
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:10
            #EXT-X-MEDIA-SEQUENCE:0
            #EXT-X-PROGRAM-DATE-TIME:2026-04-22T19:10:51.019
            #EXTINF:10.000,
            0.ts
            #EXT-X-ENDLIST
        """.trimIndent(), "https://example.com/playlist.m3u8");
        assertEquals("2026-04-22T19:10:51.019Z", playlist.programDateTime!!.toInstant().toString());
    }
}
