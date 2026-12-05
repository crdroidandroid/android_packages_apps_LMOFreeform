package com.libremobileos.freeform.server.ui

import android.annotation.SuppressLint
import android.os.Build
import android.util.Slog
import android.view.Display
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.libremobileos.freeform.server.LMOFreeformServiceHolder
import com.libremobileos.freeform.server.SystemServiceHolder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

class MoveTouchListener(
    private val window: FreeformWindow
) : View.OnTouchListener{
    private var startX = 0.0f
    private var startY = 0.0f
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View, event: MotionEvent): Boolean {
        val layout = window.freeformLayout ?: return true
        
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.rawX
                startY = event.rawY
                window.cancelPositionSprings()
            }
            MotionEvent.ACTION_MOVE -> {
                window.windowManager.updateViewLayout(layout, window.windowParams.apply {
                    x = (x + event.rawX - startX).roundToInt()
                    y = (y + event.rawY - startY).roundToInt()
                })
                startX = event.rawX
                startY = event.rawY
            }
            MotionEvent.ACTION_UP -> {
                window.makeSureFreeformInScreen()
                window.postOnHandler { onUserInteraction() }
            }
        }
        return true
    }
}

class LeftViewClickListener(private val window: FreeformWindow) : View.OnClickListener {
    override fun onClick(v: View) {
        window.close()
    }

}

/**
 * maximize freeform screen
 */
class MaximizeClickListener(private val window: FreeformWindow): View.OnClickListener {
    companion object {
        private const val TAG = "LMOFreeform/TouchListener"
    }
    override fun onClick(v: View) {
        val taskId = window.freeformTaskStackListener?.taskId ?: return
        if (taskId == -1) {
            Slog.e(TAG, "taskId is -1, cannot move")
            return
        }
        window.postOnWorkerHandler {
            runCatching { SystemServiceHolder.activityTaskManager.moveRootTaskToDisplay(taskId, Display.DEFAULT_DISPLAY) }
                .onFailure { Slog.e(TAG, "moveRootTaskToDisplay failed: $it") }
        }
    }
}

/**
 * Minimize freeform
 */
class MinimizeClickListener(private val window: FreeformWindow): View.OnClickListener {
    override fun onClick(v: View) {
        window.postOnHandler { handleHangUp() }
    }
}

class RightViewClickListener(private val window: FreeformWindow) : View.OnClickListener {
    override fun onClick(v: View) {
        if (window.displayId == Display.INVALID_DISPLAY) return
        LMOFreeformServiceHolder.back(window.displayId)
    }
}

class ScaleTouchListener(private val window: FreeformWindow, private val isRight: Boolean = true): View.OnTouchListener {
    private var startX = 0.0f
    private var startY = 0.0f
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View, event: MotionEvent): Boolean {
        val rootView = window.freeformRootView ?: return true
        val veilView = window.veilView ?: return true
        
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.rawX
                startY = event.rawY
                rootView.visibility = View.INVISIBLE
                veilView.animate().cancel()
                veilView.alpha = 1f
                veilView.visibility = View.VISIBLE
            }
            MotionEvent.ACTION_MOVE -> {
                rootView.layoutParams = rootView.layoutParams.apply {
                    val xDelta = if (isRight) (event.rawX - startX) else (startX - event.rawX)
                    val yDelta = event.rawY - startY
                    width = max(25, (rootView.width + xDelta).roundToInt())
                    height = max(25, (rootView.height + yDelta).roundToInt())
                    if (width > height) {
                        if (xDelta < 0) width = height
                        else height = width
                    }
                }
                startX = event.rawX
                startY = event.rawY
            }
            MotionEvent.ACTION_UP -> {
                if (window.displayId != Display.INVALID_DISPLAY) {
                    window.freeformConfig.width = rootView.layoutParams.width
                    window.freeformConfig.height = rootView.layoutParams.height
                    window.postOnHandler {
                        makeSureFreeformInScreen()
                        onUserInteraction()
                    }
                    window.measureScale()
                    window.resizeFreeformDisplay()
                    // Delay the unveiling until after the scaling is complete
                    rootView.postDelayed({
                        rootView.visibility = View.VISIBLE
                        veilView.visibility = View.GONE
                    }, 250)
                }
            }
        }
        return true
    }
}

class MinimizedIconTouchListener(private val window: FreeformWindow) : View.OnTouchListener {
    private var startRawY = 0f
    private var startWindowY = 0
    private var hasMoved = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View, event: MotionEvent): Boolean {
        val layout = window.freeformLayout ?: return true
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                startRawY = event.rawY
                startWindowY = window.windowParams.y
                hasMoved = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.rawY - startRawY
                if (abs(dy) > ViewConfiguration.get(v.context).scaledTouchSlop) {
                    hasMoved = true
                }
                val iconSizePx = window.windowParams.height
                val maxY = window.defaultDisplayHeight / 2 - iconSizePx / 2
                val minY = -(window.defaultDisplayHeight / 2 - iconSizePx / 2)
                window.windowManager.updateViewLayout(layout, window.windowParams.apply {
                    y = (startWindowY + dy).roundToInt().coerceIn(minY, maxY)
                })
            }
            MotionEvent.ACTION_UP -> {
                if (!hasMoved) {
                    window.postOnHandler { handleHangUp() }
                }
                window.postOnHandler { onUserInteraction() }
            }
        }
        return true
    }
}
