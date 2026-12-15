package com.futo.platformplayer.views.video

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.util.TypedValue
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.DefaultTimeBar

/**
 * The player's time bar, which also shows which parts of the video are downloaded when it plays
 * from a download.
 */
@UnstableApi
class DownloadTimeBar @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : DefaultTimeBar(context, attrs) {
    private val paint = Paint().apply { color = DOWNLOADED_COLOR }
    private val missingPaint = Paint().apply { color = MISSING_PLAYED_COLOR }
    private var ranges: FloatArray? = null
    private var positionMs = 0L
    private var durationMs = C.TIME_UNSET

    // The same measures DefaultTimeBar lays its bar out with, it keeps them to itself
    private val barHeight: Int
    private val barAtBottom: Boolean
    private val scrubberPadding: Int
    private val scrubberSize: Int

    init {
        var height = dp(4f)
        var gravity = 0
        var disabledSize = 0
        var enabledSize = dp(12f)
        var draggedSize = dp(16f)
        var drawableWidth = -1
        if (attrs != null) {
            val a = context.theme.obtainStyledAttributes(attrs, androidx.media3.ui.R.styleable.DefaultTimeBar, 0, 0)
            try {
                height = a.getDimensionPixelSize(androidx.media3.ui.R.styleable.DefaultTimeBar_bar_height, height)
                gravity = a.getInt(androidx.media3.ui.R.styleable.DefaultTimeBar_bar_gravity, 0)
                disabledSize = a.getDimensionPixelSize(androidx.media3.ui.R.styleable.DefaultTimeBar_scrubber_disabled_size, disabledSize)
                enabledSize = a.getDimensionPixelSize(androidx.media3.ui.R.styleable.DefaultTimeBar_scrubber_enabled_size, enabledSize)
                draggedSize = a.getDimensionPixelSize(androidx.media3.ui.R.styleable.DefaultTimeBar_scrubber_dragged_size, draggedSize)
                a.getDrawable(androidx.media3.ui.R.styleable.DefaultTimeBar_scrubber_drawable)?.let { drawableWidth = it.minimumWidth }
            } finally {
                a.recycle()
            }
        }
        barHeight = height
        barAtBottom = gravity == 1
        scrubberPadding = if (drawableWidth >= 0) (drawableWidth + 1) / 2 else (maxOf(disabledSize, enabledSize, draggedSize) + 1) / 2
        scrubberSize = if (drawableWidth >= 0) drawableWidth else enabledSize
    }

    /**
     * The downloaded parts as pairs of start and end, each a fraction of the video's length. Null
     * when the video is not playing from a download.
     */
    fun setDownloadedRanges(downloaded: FloatArray?) {
        if (downloaded === ranges || (downloaded != null && ranges != null && downloaded.contentEquals(ranges))) return
        ranges = downloaded
        invalidate()
    }

    override fun setPosition(position: Long) {
        positionMs = position
        super.setPosition(position)
    }

    override fun setDuration(duration: Long) {
        durationMs = duration
        super.setDuration(duration)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val downloaded = ranges ?: return
        val left = paddingLeft + scrubberPadding
        val right = width - paddingRight - scrubberPadding
        if (right <= left) return
        val top = if (barAtBottom)
            height - paddingBottom - barHeight - maxOf(scrubberPadding - barHeight / 2, 0)
        else
            (height - barHeight) / 2
        val barWidth = (right - left).toFloat()

        // Bright is downloaded, dim is missing: white on the part still to play, and on the played
        // part the missing stretches are darkened. The scrubber is left alone
        val played = if (durationMs > 0) (positionMs.coerceIn(0, durationMs).toFloat() / durationMs) else 0f
        val playedX = left + barWidth * played
        val playedEnd = playedX - scrubberSize / 2f
        val unplayedStart = playedX + scrubberSize / 2f
        val barTop = top.toFloat()
        val barBottom = (top + barHeight).toFloat()

        var gapStart = left.toFloat()
        var i = 0
        while (i + 1 < downloaded.size) {
            val start = left + barWidth * downloaded[i].coerceIn(0f, 1f)
            val end = left + barWidth * downloaded[i + 1].coerceIn(0f, 1f)
            if (minOf(start, playedEnd) > gapStart)
                canvas.drawRect(gapStart, barTop, minOf(start, playedEnd), barBottom, missingPaint)
            if (end > maxOf(start, unplayedStart))
                canvas.drawRect(maxOf(start, unplayedStart), barTop, end, barBottom, paint)
            gapStart = maxOf(gapStart, end)
            i += 2
        }
        if (playedEnd > gapStart)
            canvas.drawRect(gapStart, barTop, playedEnd, barBottom, missingPaint)
    }

    private fun dp(value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics).toInt()

    companion object {
        private const val DOWNLOADED_COLOR = 0xFFFFFFFF.toInt()
        private const val MISSING_PLAYED_COLOR = 0xB0000000.toInt()
    }
}
