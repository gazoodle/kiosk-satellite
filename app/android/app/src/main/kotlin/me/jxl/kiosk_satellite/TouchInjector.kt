package me.jxl.kiosk_satellite

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodChannel

/**
 * Plays a touch from the remote admin's Overview into this Activity's
 * window: a tap, a hold or a drag, at the place on the screenshot where
 * it was made. The screenshot is this same window (see [ScreenCapture]),
 * so a point given as a fraction of the picture is the same fraction of
 * the decor view, and the dashboard, menus and screensavers all receive
 * it the way they receive a finger. Other apps and Android's own windows
 * (a WebView's select popup, the keyboard, system dialogs) are out of
 * reach; that would take an accessibility service with gesture rights.
 *
 * The events go to the window directly rather than through
 * MainActivity.dispatchTouchEvent, so KioskLock and the hidden gestures
 * never see them: a few quick remote taps must not count as the exit
 * gesture. Flutter's own listeners do, so a remote tap wakes the
 * screensaver and resets the idle timer like any other.
 *
 * A gesture arrives whole, as points with their times, and is replayed at
 * that pace. One that arrives while another plays cancels it first, so the
 * window never holds a finger that will not lift. Activity-scoped:
 * registered and torn down by MainActivity with the other bridges.
 */
class TouchInjector(
    private val activity: Activity,
    messenger: BinaryMessenger,
) {
    private val channel = MethodChannel(messenger, "kiosk_satellite/touch")
    private val main = Handler(Looper.getMainLooper())

    /** The gesture playing now: its timed steps, whether its DOWN went out
     *  without an UP yet, and the caller waiting for it to finish. */
    private val steps = mutableListOf<Runnable>()
    private var downAt = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var down = false
    private var pending: MethodChannel.Result? = null

    init {
        channel.setMethodCallHandler { call, result ->
            when (call.method) {
                "gesture" -> gesture(call.argument<List<Any?>>("points"), result)
                else -> result.notImplemented()
            }
        }
    }

    fun dispose() {
        channel.setMethodCallHandler(null)
        cancel("detached")
    }

    private fun gesture(raw: List<Any?>?, result: MethodChannel.Result) {
        val points = parseTouchPoints(raw)
        if (points == null) {
            result.error("points", "points must be 2 to $MAX_POINTS [x, y, ms] steps", null)
            return
        }
        // Not in front: the window is there but hidden behind another app,
        // and a touch would land on what nobody can see.
        if (!ActivityState.resumed) {
            result.error("background", "Kiosk Satellite is not in front.", null)
            return
        }
        val view = activity.window?.decorView
        if (view == null || view.width == 0 || view.height == 0) {
            result.error("window", "no window to touch", null)
            return
        }
        cancel("replaced")
        pending = result
        val width = view.width.toFloat()
        val height = view.height.toFloat()
        val start = SystemClock.uptimeMillis()
        points.forEachIndexed { index, point ->
            val action = when (index) {
                0 -> MotionEvent.ACTION_DOWN
                points.lastIndex -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_MOVE
            }
            val at = start + point.ms
            val step = Runnable {
                steps.removeAt(0)
                if (action == MotionEvent.ACTION_DOWN) downAt = at
                send(action, at, point.x * (width - 1), point.y * (height - 1))
                if (action == MotionEvent.ACTION_UP) finish()
            }
            steps.add(step)
            main.postAtTime(step, at)
        }
    }

    /** Stop the gesture that is playing, lifting its finger with a CANCEL
     *  so nothing under it is left pressed, and tell its caller why. */
    private fun cancel(reason: String) {
        steps.forEach(main::removeCallbacks)
        steps.clear()
        if (down) send(MotionEvent.ACTION_CANCEL, SystemClock.uptimeMillis(), lastX, lastY)
        pending?.error("cancelled", "touch $reason", null)
        pending = null
    }

    private fun finish() {
        pending?.success(true)
        pending = null
    }

    private fun send(action: Int, at: Long, x: Float, y: Float) {
        val properties = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
        val coords = MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            pressure = 1f
            size = 1f
        }
        val event = MotionEvent.obtain(
            downAt, at, action, 1, arrayOf(properties), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        down = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE
        lastX = x
        lastY = y
        try {
            // What Activity.dispatchTouchEvent does, minus MainActivity's
            // override that feeds KioskLock.
            if (action == MotionEvent.ACTION_DOWN) activity.onUserInteraction()
            if (activity.window?.superDispatchTouchEvent(event) != true) activity.onTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    companion object {
        const val MAX_POINTS = 600
        const val MAX_MS = 10_000L
    }
}

internal class TouchPoint(val x: Float, val y: Float, val ms: Long)

/**
 * The steps of a remote touch, or null when they are not a gesture: at
 * least a press and a lift, at most [TouchInjector.MAX_POINTS], each
 * `[x, y, ms]` with x and y fractions of the window (clamped into it, as a
 * drag may leave the picture) and ms from the press, never going back in
 * time and ending within [TouchInjector.MAX_MS].
 */
internal fun parseTouchPoints(raw: List<Any?>?): List<TouchPoint>? {
    if (raw == null || raw.size < 2 || raw.size > TouchInjector.MAX_POINTS) return null
    var previous = 0L
    return raw.mapIndexed { index, item ->
        val step = item as? List<*> ?: return null
        if (step.size != 3) return null
        val x = (step[0] as? Number)?.toFloat() ?: return null
        val y = (step[1] as? Number)?.toFloat() ?: return null
        val ms = (step[2] as? Number)?.toLong() ?: return null
        if (x.isNaN() || y.isNaN()) return null
        if (index == 0 && ms != 0L) return null
        if (ms < previous || ms > TouchInjector.MAX_MS) return null
        previous = ms
        TouchPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f), ms)
    }
}
