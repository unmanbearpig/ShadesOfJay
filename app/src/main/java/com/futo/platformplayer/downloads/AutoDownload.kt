package com.futo.platformplayer.downloads

/**
 * Marks a download the app started by itself because its video was opened, with what is needed to
 * decide when to delete it again. Downloads the user asked for do not have one.
 */
@kotlinx.serialization.Serializable
class AutoDownloadInfo(
    /** When the download was started, epoch milliseconds */
    var createdAt: Long = 0,
    /** Last time its video was opened or playing, epoch milliseconds */
    var lastTouched: Long = 0,
    /** Furthest position played, seconds */
    var watchedSeconds: Long = 0
)

/** When an automatic download is deleted. */
object AutoDownloadPolicy {
    /** Below this much free space, a download goes as soon as its video is done with */
    const val LOW_SPACE_BYTES = 2L * 1024 * 1024 * 1024;
    /** A video left before this position counts as abandoned */
    const val ABANDONED_SECONDS = 5L * 60;
    /** Time without opening or playing the video after which it counts as left behind */
    const val IDLE_MILLISECONDS = 24L * 60 * 60 * 1000;
    /** Free space an automatic download has to leave on the device */
    const val RESERVED_BYTES = 300L * 1024 * 1024;

    /** Watched to the last tenth or the last half minute, whichever comes first. */
    fun isWatched(watchedSeconds: Long, durationSeconds: Long): Boolean {
        if (durationSeconds <= 0)
            return false;
        return watchedSeconds >= durationSeconds * 9 / 10 || watchedSeconds >= durationSeconds - 30;
    }

    /**
     * Whether to delete the automatic download of a video that is not open in the player.
     *
     * With less than [LOW_SPACE_BYTES] free it goes once the user is done with the video: watched
     * it, left it within the first [ABANDONED_SECONDS], or did not touch it for
     * [IDLE_MILLISECONDS]. With more free space it stays until it is both watched and untouched
     * for [IDLE_MILLISECONDS].
     */
    fun shouldDelete(info: AutoDownloadInfo, durationSeconds: Long, freeBytes: Long, now: Long): Boolean {
        val watched = isWatched(info.watchedSeconds, durationSeconds);
        val idle = now - info.lastTouched >= IDLE_MILLISECONDS;
        if (freeBytes < LOW_SPACE_BYTES)
            return watched || info.watchedSeconds < ABANDONED_SECONDS || idle;
        return watched && idle;
    }
}
