package com.futo.platformplayer

import android.os.SystemClock
import android.util.Xml
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import com.futo.platformplayer.states.StateApp
import com.futo.platformplayer.views.behavior.GestureControlView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** Sends touch events to the player's gesture layer and records the seeks it asks for, as +1 and -1. */
class GestureSkipDeviceTests {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val seeks = CopyOnWriteArrayList<Int>()
    private lateinit var view: GestureControlView
    private var downTime = 0L

    @Before fun setup() {
        StateApp.instance.setGlobalContext(instrumentation.targetContext)
        StateApp.instance.initializeFiles()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_FutoVideo)
            view = GestureControlView(context, Xml.asAttributeSet(context.resources.getXml(R.layout.view_gesture_controls)))
            view.measure(
                View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, WIDTH, HEIGHT)
            view.onSeek.subscribe { seeks.add(if (it > 0) 1 else -1) }
        }
    }

    @After fun teardown() = instrumentation.runOnMainSync { view.cleanup() }

    private fun send(action: Int, vararg pointers: Pair<Int, Float>) = instrumentation.runOnMainSync {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTime = now
        val event = MotionEvent.obtain(downTime, now, action, pointers.size,
            Array(pointers.size) { i -> MotionEvent.PointerProperties().apply { id = pointers[i].first; toolType = MotionEvent.TOOL_TYPE_FINGER } },
            Array(pointers.size) { i -> MotionEvent.PointerCoords().apply { x = pointers[i].second; y = HEIGHT / 2f; pressure = 1f; size = 1f } },
            0, 0, 1f, 1f, 0, 0, 0, 0)
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    private fun pointer(action: Int, index: Int) = action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)

    private fun tap(x: Float) {
        send(MotionEvent.ACTION_DOWN, 0 to x)
        Thread.sleep(40)
        send(MotionEvent.ACTION_UP, 0 to x)
        Thread.sleep(100)
    }

    private fun visibility(id: Int) = view.findViewById<View>(id).visibility

    @Test fun repeatedTapsOnOneSideKeepSkippingThatWay() {
        repeat(4) { tap(RIGHT) }
        assertEquals(listOf(1, 1, 1), seeks)
    }

    @Test fun tapsOnTheLeftAfterTapsOnTheRightSkipBack() {
        repeat(3) { tap(RIGHT) }
        repeat(3) { tap(LEFT) }
        assertEquals(listOf(1, 1, -1, -1, -1), seeks)
        assertEquals(View.VISIBLE, visibility(R.id.layout_controls_rewind))
        assertEquals(View.GONE, visibility(R.id.layout_controls_fast_forward))
        Thread.sleep(1200)
        assertEquals(View.GONE, visibility(R.id.layout_controls_rewind))
        assertEquals(5, seeks.size)
    }

    @Test fun tapsOnTheRightAfterTapsOnTheLeftSkipForward() {
        repeat(3) { tap(LEFT) }
        repeat(2) { tap(RIGHT) }
        assertEquals(listOf(-1, -1, 1, 1), seeks)
    }

    @Test fun holdingAfterSwitchingSidesRepeatsInTheNewDirection() {
        repeat(2) { tap(RIGHT) }
        send(MotionEvent.ACTION_DOWN, 0 to LEFT)
        Thread.sleep(750)
        send(MotionEvent.ACTION_UP, 0 to LEFT)
        assertEquals(1, seeks.first())
        assertTrue("$seeks", seeks.size >= 3 && seeks.drop(1).all { it == -1 })
    }

    @Test fun secondThumbLandingBeforeTheFirstLiftsSkipsItsOwnWay() {
        instrumentation.runOnMainSync { view.setFullscreen(true); view.setZoomPanEnabled(View(view.context)) }
        tap(RIGHT)
        send(MotionEvent.ACTION_DOWN, 0 to RIGHT)
        Thread.sleep(40)
        send(pointer(MotionEvent.ACTION_POINTER_DOWN, 1), 0 to RIGHT, 1 to LEFT)
        Thread.sleep(20)
        send(MotionEvent.ACTION_MOVE, 0 to RIGHT + 3, 1 to LEFT + 3)
        Thread.sleep(20)
        send(pointer(MotionEvent.ACTION_POINTER_UP, 0), 0 to RIGHT + 3, 1 to LEFT + 3)
        Thread.sleep(20)
        send(MotionEvent.ACTION_UP, 1 to LEFT + 3)
        Thread.sleep(100)
        tap(LEFT)
        assertEquals(listOf(1, -1, -1), seeks)
    }

    private companion object {
        const val WIDTH = 1920
        const val HEIGHT = 1080
        const val LEFT = 200f
        const val RIGHT = 1720f
    }
}
