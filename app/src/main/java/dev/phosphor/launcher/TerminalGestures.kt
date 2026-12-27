package dev.phosphor.launcher

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.roundToInt

/** Owns drag/fling state; the current frame supplies bounds in terminal coordinates. */
internal class TerminalGestures(
    private val view: View,
    private val changePage: (direction: Int) -> Boolean,
    private val verticalSwipe: (up: Boolean) -> Unit,
    private val editPage: () -> Unit,
) {
    class ScrollArea {
        var offset = 0f
        var max = 0f
            private set
        var visible = false
        private var left = 0f
        private var top = 0f
        private var right = 0f
        private var bottom = 0f

        fun place(left: Float, top: Float, right: Float, bottom: Float, max: Float) {
            this.left = left
            this.top = top
            this.right = right
            this.bottom = bottom
            this.max = max
            visible = bottom > top
            offset = offset.coerceIn(0f, max)
        }

        fun contains(x: Float, y: Float) = visible && x >= left && x < right && y >= top && y < bottom
    }

    val apps = ScrollArea()
    private val quick = HashMap<String, ScrollArea>()
    private val scroller = OverScroller(view.context)
    private val config = ViewConfiguration.get(view.context)
    private var tracker: VelocityTracker? = null
    private var pointerId = -1
    private var area: ScrollArea? = null
    private var flingArea: ScrollArea? = null
    private var scale = 1f
    private var appPage = false
    private var drawer = false
    private var active = false
    private var moving = false
    private var held = false
    private var suppressClick = false
    private var axis = Axis.NONE
    private var scrolled = false
    private var lastY = 0f
    var targets: List<TouchTarget> = emptyList()
    var downX = 0f
        private set
    var downY = 0f
        private set
    var downTime = 0L
        private set

    private val holdAction = Runnable {
        if (!moving) {
            val target = targetAt(downX, downY)
            val hold = target?.hold
            if (hold != null || target == null && !drawer) {
                held = true
                if (hold != null) hold() else editPage()
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            }
        }
    }

    fun beginFrame(scale: Float, appPage: Boolean) {
        if (this.appPage && !appPage) cancel()
        this.scale = scale
        this.appPage = appPage
        apps.visible = false
        for (zone in quick.values) zone.visible = false
    }

    fun quickArea(id: String): ScrollArea = quick.getOrPut(id) { ScrollArea() }

    fun resetAppScroll(offset: Float) {
        cancel()
        apps.offset = offset.coerceAtLeast(0f)
    }

    fun cancel() {
        scroller.forceFinished(true)
        flingArea = null
        view.removeCallbacks(holdAction)
        releaseTracker()
        area = null
        active = false
    }

    private fun releaseTracker() {
        tracker?.recycle()
        tracker = null
        pointerId = -1
    }

    fun computeScroll() {
        val zone = flingArea ?: return
        if (zone.visible && scroller.computeScrollOffset()) {
            zone.offset = (scroller.currY / scale).coerceIn(0f, zone.max)
            view.postInvalidateOnAnimation()
        } else {
            scroller.forceFinished(true)
            flingArea = null
        }
    }

    fun touch(event: MotionEvent, drawer: Boolean): Boolean {
        val x = event.x / scale
        val y = event.y / scale
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                suppressClick = !scroller.isFinished
                cancel()
                this.drawer = drawer
                downX = x
                downY = y
                lastY = y
                downTime = SystemClock.uptimeMillis()
                held = false
                moving = false
                axis = Axis.NONE
                scrolled = false
                active = true
                area = quick.values.firstOrNull { it.max > 0f && it.contains(x, y) }
                    ?: apps.takeIf { it.contains(x, y) }
                if (area != null) {
                    tracker = VelocityTracker.obtain().also { it.addMovement(event) }
                    pointerId = event.getPointerId(0)
                }
                if (!suppressClick) view.postDelayed(holdAction, ViewConfiguration.getLongPressTimeout().toLong())
                view.invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> cancel()
            MotionEvent.ACTION_MOVE -> if (active) {
                tracker?.addMovement(event)
                val dx = x - downX
                val dy = y - downY
                val slop = config.scaledTouchSlop / scale
                if (abs(dx) > slop || abs(dy) > slop) {
                    moving = true
                    view.removeCallbacks(holdAction)
                    if (axis == Axis.NONE) axis = if (abs(dy) > abs(dx)) Axis.VERTICAL else Axis.HORIZONTAL
                }
                val zone = area
                if (zone != null && axis == Axis.VERTICAL) {
                    scrolled = true
                    zone.offset = (zone.offset + lastY - y).coerceIn(0f, zone.max)
                    view.invalidate()
                }
                lastY = y
            }
            MotionEvent.ACTION_UP -> if (active) {
                active = false
                view.removeCallbacks(holdAction)
                val zone = area
                area = null
                if (!held && scrolled && zone != null && zone.max > 0f) startFling(zone, event)
                releaseTracker()
                if (!held) {
                    val dx = x - downX
                    val dy = y - downY
                    if (!drawer && !scrolled && abs(dx) > 70f && abs(dx) > abs(dy) * 1.3f) {
                        val swipe = targetAt(downX, downY)?.swipeSideways
                        if (swipe != null) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            swipe()
                        } else if (changePage(if (dx < 0f) 1 else -1)) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                    } else if (!scrolled && abs(dy) > 70f && abs(dy) > abs(dx)) {
                        val swipe = if (dy < 0f) targetAt(downX, downY)?.swipeUp else null
                        if (swipe != null) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            swipe.run()
                        } else if (!drawer && !appPage) verticalSwipe(dy < 0f)
                    } else if (!suppressClick && !scrolled && abs(dx) < 70f && abs(dy) < 70f) {
                        // Finger jitter below the page-swipe threshold need not eat a tap.
                        targetAt(x, y)?.click?.invoke()
                        view.performClick()
                    }
                }
            }
        }
        return true
    }

    private fun targetAt(x: Float, y: Float) = targets.lastOrNull { it.rect.contains(x, y) }

    private fun startFling(zone: ScrollArea, event: MotionEvent) {
        val velocity = tracker ?: return
        velocity.addMovement(event)
        velocity.computeCurrentVelocity(1000, config.scaledMaximumFlingVelocity.toFloat())
        val speed = -velocity.getYVelocity(pointerId)
        if (abs(speed) < config.scaledMinimumFlingVelocity) return
        flingArea = zone
        scroller.fling(0, (zone.offset * scale).roundToInt(), 0, speed.roundToInt(), 0, 0, 0, (zone.max * scale).roundToInt())
        view.postInvalidateOnAnimation()
    }

    private enum class Axis { NONE, VERTICAL, HORIZONTAL }
}
