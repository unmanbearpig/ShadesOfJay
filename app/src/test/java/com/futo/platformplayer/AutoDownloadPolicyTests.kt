package com.futo.platformplayer

import com.futo.platformplayer.downloads.AutoDownloadInfo
import com.futo.platformplayer.downloads.AutoDownloadPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoDownloadPolicyTests {
    private val now = 1_000_000_000_000L;
    private val hour = 60L * 60 * 1000;
    private val lowSpace = AutoDownloadPolicy.LOW_SPACE_BYTES - 1;
    private val enoughSpace = AutoDownloadPolicy.LOW_SPACE_BYTES;
    private val duration = 3600L;

    private fun info(watchedSeconds: Long, idleHours: Long) =
        AutoDownloadInfo(now - 100 * hour, now - idleHours * hour, watchedSeconds);

    @Test
    fun watched_isTheLastTenthOrTheLastHalfMinute() {
        assertTrue(AutoDownloadPolicy.isWatched(3240, 3600));
        assertFalse(AutoDownloadPolicy.isWatched(3239, 3600));
        assertTrue(AutoDownloadPolicy.isWatched(35, 60));
        assertFalse(AutoDownloadPolicy.isWatched(29, 60));
        assertFalse(AutoDownloadPolicy.isWatched(500, 0));
    }

    @Test
    fun lowSpace_deletesWatchedVideo() {
        assertTrue(AutoDownloadPolicy.shouldDelete(info(3500, 0), duration, lowSpace, now));
    }

    @Test
    fun lowSpace_deletesVideoLeftInTheFirstFiveMinutes() {
        assertTrue(AutoDownloadPolicy.shouldDelete(info(0, 0), duration, lowSpace, now));
        assertTrue(AutoDownloadPolicy.shouldDelete(info(299, 0), duration, lowSpace, now));
    }

    @Test
    fun lowSpace_keepsHalfWatchedVideoForADay() {
        assertFalse(AutoDownloadPolicy.shouldDelete(info(1800, 0), duration, lowSpace, now));
        assertFalse(AutoDownloadPolicy.shouldDelete(info(300, 23), duration, lowSpace, now));
        assertTrue(AutoDownloadPolicy.shouldDelete(info(1800, 24), duration, lowSpace, now));
    }

    @Test
    fun enoughSpace_deletesOnlyWatchedVideoAfterADay() {
        assertFalse(AutoDownloadPolicy.shouldDelete(info(3500, 23), duration, enoughSpace, now));
        assertTrue(AutoDownloadPolicy.shouldDelete(info(3500, 24), duration, enoughSpace, now));
        assertFalse(AutoDownloadPolicy.shouldDelete(info(1800, 1000), duration, enoughSpace, now));
        assertFalse(AutoDownloadPolicy.shouldDelete(info(0, 1000), duration, enoughSpace, now));
    }
}
