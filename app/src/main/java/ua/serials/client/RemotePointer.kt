package ua.serials.client

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout

/** A remote can tap even controls inside cross-origin player frames. */
class RemotePointer(private val root: FrameLayout, private val browser: WebView) {
    private val density = root.resources.displayMetrics.density
    private val size = (18 * density).toInt()
    private var x = 0f
    private var y = 0f
    private val dot = View(root.context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xBBFFDA53.toInt())
            setStroke((2 * density).toInt(), Color.WHITE)
        }
        elevation = 12 * density
        visibility = View.INVISIBLE
    }
    private val hide = Runnable { dot.visibility = View.INVISIBLE }

    init {
        root.addView(dot, FrameLayout.LayoutParams(size, size))
        root.post { reset() }
    }

    fun reset() {
        x = root.width / 2f
        y = root.height / 2f
        dot.bringToFront()
        show()
    }

    private fun show() {
        dot.x = x - size / 2
        dot.y = y - size / 2
        dot.visibility = View.VISIBLE
        dot.removeCallbacks(hide)
        dot.postDelayed(hide, 2800)
    }

    fun handle(event: KeyEvent, target: View): Boolean {
        if (target.width <= 0 || target.height <= 0) return false
        val step = density * when {
            event.repeatCount > 8 -> 24f
            event.repeatCount > 2 -> 14f
            else -> 7f
        }
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down) x -= step
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) x += step
            KeyEvent.KEYCODE_DPAD_UP -> if (down) y -= step
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) y += step
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (down && event.repeatCount == 0) {
                    val time = SystemClock.uptimeMillis()
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val tap = MotionEvent.obtain(time, time, action, x - target.left, y - target.top, 0)
                        tap.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                        target.dispatchTouchEvent(tap)
                        tap.recycle()
                    }
                    show()
                }
                return true
            }
            else -> return false
        }
        if (down) {
            val edge = 3 * density
            val newY = y.coerceIn(edge, root.height - edge)
            if (newY != y && target == browser) browser.scrollBy(0, ((y - newY) * 2).toInt())
            y = newY
            x = x.coerceIn(edge, root.width - edge)
            // Moving the cursor also reveals the player's auto-hidden toolbar.
            val time = SystemClock.uptimeMillis()
            val hover = MotionEvent.obtain(time, time, MotionEvent.ACTION_HOVER_MOVE, x - target.left, y - target.top, 0)
            hover.source = android.view.InputDevice.SOURCE_MOUSE
            target.dispatchGenericMotionEvent(hover)
            hover.recycle()
            show()
        }
        return true
    }
}
