package com.jc.camrec.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.jc.camrec.data.MAX_HOLD_SPEED
import com.jc.camrec.data.Store
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Wraps the library [PlayerView] and adds touch gestures (settings in Settings → Gestures):
 *
 * - Press and hold: play at the custom hold speed (0.00x–6.00x) until you let go.
 * - While holding, slide right/left: raise/lower that speed by the swipe step (0.25x by default).
 * - Swipe left/right: seek back/forward by 1 second or 1 frame per step.
 *
 * Taps still go to the PlayerView (show/hide controls), and dragging the time bar still scrubs:
 * the time bar asks its parents not to intercept, and this layout respects that.
 */
@SuppressLint("ViewConstructor")
class PlaybackGestureLayout(context: Context, val playerView: PlayerView) : FrameLayout(context) {
    var player: ExoPlayer? = null

    private enum class Mode { NONE, IGNORE, HOLD, SEEK }

    private var mode = Mode.NONE
    /** True once a gesture has taken the touch stream from the PlayerView. */
    private var stolen = false
    /** A child (the time bar) asked not to be interrupted for this touch. */
    private var childBlocked = false

    private var downTime = 0L
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var anchorX = 0f

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val speedStepPx = 36 * density
    private val seekStepPx = 24 * density

    // Hold state.
    private var savedSpeed = 1f
    private var heldSpeed = 1f

    // Seek state.
    private var seekStart = 0L
    private var seekSteps = 0
    private var seekByFrame = false

    private val label = TextView(context).apply {
        setTextColor(0xFFFFFFFF.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        val h = (14 * density).toInt()
        val v = (6 * density).toInt()
        setPadding(h, v, h, v)
        background = GradientDrawable().apply {
            cornerRadius = 20 * density
            setColor(0xB3000000.toInt())
        }
        visibility = View.GONE
    }

    private val hideLabel = Runnable { label.visibility = View.GONE }
    private val longPress = Runnable { startHold() }

    init {
        addView(playerView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(label, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = (32 * density).toInt()
        })
    }

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (disallowIntercept && !stolen) {
            childBlocked = true
            removeCallbacks(longPress)
        }
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            childBlocked = false
            stolen = false
            mode = Mode.NONE
            downTime = ev.downTime
        }
        if (stolen) {
            track(ev)
            return true
        }
        super.dispatchTouchEvent(ev)
        if (!childBlocked) track(ev)
        return true
    }

    private fun track(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y; lastX = ev.x
                val s = Store.settings.value
                if (s.holdSpeedEnabled && player?.playWhenReady == true) postDelayed(longPress, HOLD_DELAY_MS)
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (mode == Mode.NONE) {
                mode = Mode.IGNORE
                removeCallbacks(longPress)
            }
            MotionEvent.ACTION_MOVE -> {
                lastX = ev.x
                when (mode) {
                    Mode.NONE -> {
                        val dx = ev.x - downX
                        val dy = ev.y - downY
                        if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                            removeCallbacks(longPress)
                            mode = if (abs(dx) > abs(dy) && Store.settings.value.swipeSeekEnabled && player != null) {
                                startSeek(ev.x); Mode.SEEK
                            } else Mode.IGNORE
                        }
                    }
                    Mode.HOLD -> holdSwipe(ev.x)
                    Mode.SEEK -> seekSwipe(ev.x)
                    Mode.IGNORE -> Unit
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                when (mode) {
                    Mode.HOLD -> endHold()
                    Mode.SEEK -> endSeek()
                    else -> Unit
                }
                mode = Mode.NONE
                stolen = false
            }
        }
    }

    /** Take the rest of this touch from the PlayerView, so it doesn't also toggle its controls. */
    private fun steal() {
        if (stolen) return
        stolen = true
        val cancel = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, lastX, downY, 0)
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
        parent?.requestDisallowInterceptTouchEvent(true)
        playerView.hideController()
    }

    // ---- Hold for multi-speed ----

    private fun startHold() {
        val p = player ?: return
        val s = Store.settings.value
        if (mode != Mode.NONE || !s.holdSpeedEnabled || !p.playWhenReady) return
        mode = Mode.HOLD
        steal()
        savedSpeed = p.playbackParameters.speed
        anchorX = lastX
        heldSpeed = round2(s.holdSpeed.coerceIn(0f, MAX_HOLD_SPEED))
        applySpeed(p, heldSpeed)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        showLabel(speedText(heldSpeed), sticky = true)
    }

    private fun holdSwipe(x: Float) {
        val p = player ?: return
        val s = Store.settings.value
        if (!s.holdSwipeEnabled) return
        val steps = ((x - anchorX) / speedStepPx).toInt()
        if (steps == 0) return
        anchorX += steps * speedStepPx
        val next = round2(heldSpeed + steps * s.holdSwipeStep).coerceIn(0f, MAX_HOLD_SPEED)
        if (next == heldSpeed) return
        heldSpeed = next
        applySpeed(p, heldSpeed)
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        showLabel(speedText(heldSpeed), sticky = true)
    }

    private fun endHold() {
        val p = player ?: return
        p.setPlaybackSpeed(savedSpeed)
        p.playWhenReady = true
        showLabel(speedText(savedSpeed), sticky = false)
    }

    /** ExoPlayer can't run at 0x, so 0.00x holds the current frame (paused) instead. */
    private fun applySpeed(p: ExoPlayer, speed: Float) {
        if (speed < 0.01f) {
            p.playWhenReady = false
        } else {
            p.setPlaybackSpeed(speed)
            p.playWhenReady = true
        }
    }

    private fun speedText(speed: Float) = String.format(Locale.US, "%.2fx", speed)

    // ---- Swipe to seek ----

    private fun startSeek(x: Float) {
        val p = player ?: return
        steal()
        seekByFrame = Store.settings.value.seekByFrame
        anchorX = x
        seekStart = p.currentPosition
        seekSteps = 0
        if (seekByFrame) p.playWhenReady = false
        showLabel(seekText(p, seekStart), sticky = true)
    }

    private fun seekSwipe(x: Float) {
        val p = player ?: return
        val steps = ((x - anchorX) / seekStepPx).toInt()
        if (steps == 0) return
        anchorX += steps * seekStepPx
        seekSteps += steps
        val offset = if (seekByFrame) (seekSteps * frameMs(p)).roundToLong() else seekSteps * 1_000L
        val duration = p.duration
        var target = (seekStart + offset).coerceAtLeast(0)
        if (duration > 0) target = target.coerceAtMost(duration)
        p.seekTo(target)
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        showLabel(seekText(p, target), sticky = true)
    }

    private fun endSeek() {
        val p = player ?: return
        showLabel(seekText(p, p.currentPosition), sticky = false)
    }

    private fun frameMs(p: ExoPlayer): Double {
        val fps = p.videoFormat?.frameRate ?: -1f
        return 1000.0 / (if (fps > 1f) fps.toDouble() else 30.0)
    }

    private fun seekText(p: ExoPlayer, positionMs: Long): String {
        val n = abs(seekSteps)
        val sign = if (seekSteps < 0) "−" else "+"
        val unit = if (seekByFrame) (if (n == 1) "frame" else "frames") else "s"
        val amount = if (seekByFrame) "$sign$n $unit" else "$sign$n$unit"
        val total = p.duration
        return if (total > 0) "$amount   ${clock(positionMs)} / ${clock(total)}" else "$amount   ${clock(positionMs)}"
    }

    private fun clock(ms: Long): String {
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val sec = totalSec % 60
        val base = if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(Locale.US, "%d:%02d", m, sec)
        return if (seekByFrame) base + String.format(Locale.US, ".%03d", ms % 1000) else base
    }

    // ---- Label ----

    private fun showLabel(text: String, sticky: Boolean) {
        removeCallbacks(hideLabel)
        label.text = text
        label.visibility = View.VISIBLE
        if (!sticky) postDelayed(hideLabel, 700)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(longPress)
        removeCallbacks(hideLabel)
        if (mode == Mode.HOLD) player?.let { it.setPlaybackSpeed(savedSpeed) }
        mode = Mode.NONE
        stolen = false
        super.onDetachedFromWindow()
    }

    private fun round2(v: Float) = Math.round(v * 100f) / 100f

    companion object {
        private const val HOLD_DELAY_MS = 350L
    }
}
