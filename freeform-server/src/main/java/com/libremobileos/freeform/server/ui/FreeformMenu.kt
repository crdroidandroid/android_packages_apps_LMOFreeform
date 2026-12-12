/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.libremobileos.freeform.server.ui

import android.annotation.SuppressLint
import android.graphics.PixelFormat
import android.util.Slog
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import com.android.internal.dynamicanimation.animation.DynamicAnimation
import com.android.internal.dynamicanimation.animation.SpringAnimation
import com.android.internal.dynamicanimation.animation.SpringForce
import com.libremobileos.freeform.server.util.dpToPx
import kotlin.math.max

/**
 * The menu of the app chip in the window header. It is shown in a full screen window, so a tap
 * outside the menu only dismisses it.
 * Called in system handler
 */
class FreeformMenu(
    private val window: FreeformWindow,
    private val resourceHolder: RemoteResourceHolder,
) {
    private val windowManager = window.windowManager
    private val params = WindowManager.LayoutParams().apply {
        type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        width = WindowManager.LayoutParams.MATCH_PARENT
        height = WindowManager.LayoutParams.MATCH_PARENT
        gravity = Gravity.TOP or Gravity.START
        flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        privateFlags = privateFlags or
                WindowManager.LayoutParams.PRIVATE_FLAG_TRUSTED_OVERLAY or
                WindowManager.LayoutParams.PRIVATE_FLAG_SYSTEM_APPLICATION_OVERLAY
        layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        fitInsetsTypes = 0
        format = PixelFormat.TRANSLUCENT
        title = "LMOFreeform menu"
    }
    private var scrim: FrameLayout? = null

    companion object {
        private const val TAG = "LMOFreeform/FreeformMenu"
        private const val MENU_LAYOUT = "view_freeform_menu"
        private const val MENU_GAP_DP = 4
        private const val ENTER_SCALE = 0.8f
        private const val ENTER_ALPHA_DURATION_MS = 100L
        private const val EXIT_DURATION_MS = 100L
        // Material 3 Expressive fast spatial spring.
        private const val SPRING_STIFFNESS = 1400f
        private const val SPRING_DAMPING = 0.9f
    }

    @SuppressLint("ClickableViewAccessibility")
    fun show(anchor: View) {
        if (scrim != null) return
        val menu = resourceHolder.getLayout(MENU_LAYOUT) ?: return
        val pin = resourceHolder.getLayoutChildViewByTag<View>(menu, "menuPin")
        val maximize = resourceHolder.getLayoutChildViewByTag<View>(menu, "menuMaximize")
        val screenshot = resourceHolder.getLayoutChildViewByTag<View>(menu, "menuScreenshot")
        val appInfo = resourceHolder.getLayoutChildViewByTag<View>(menu, "menuAppInfo")
        val restart = resourceHolder.getLayoutChildViewByTag<View>(menu, "menuRestart")
        val forceClose = resourceHolder.getLayoutChildViewByTag<View>(menu, "menuForceClose")
        if (pin == null || maximize == null || screenshot == null || appInfo == null ||
                restart == null || forceClose == null) return
        pin.setOnClickListener { onItemClick { handleHangUp() } }
        maximize.setOnClickListener { onItemClick { maximize() } }
        if (window.canTakeScreenshot()) {
            screenshot.setOnClickListener { onItemClick { takeScreenshot() } }
        } else {
            screenshot.visibility = View.GONE
        }
        appInfo.setOnClickListener { onItemClick { openAppInfo() } }
        if (window.canRestartApp()) restart.setOnClickListener { onItemClick { restartApp() } }
        else restart.visibility = View.GONE
        forceClose.setOnClickListener { onItemClick { forceCloseApp() } }
        // Taps on the shadow around the menu must not dismiss it.
        menu.isClickable = true
        menu.alpha = 0f

        val root = FrameLayout(window.context).apply {
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) dismiss()
                true
            }
            addView(menu, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        runCatching { windowManager.addView(root, params) }.onFailure {
            Slog.e(TAG, "addView failed: $it")
            return
        }
        scrim = root
        root.post { place(root, menu, anchor) }
    }

    fun dismiss(animate: Boolean = true) {
        val root = scrim ?: return
        scrim = null
        if (!animate) {
            remove(root)
            return
        }
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { windowManager.updateViewLayout(root, params) }
        root.animate()
            .alpha(0f)
            .setDuration(EXIT_DURATION_MS)
            .withEndAction { remove(root) }
            .start()
    }

    private fun onItemClick(action: FreeformWindow.() -> Unit) {
        if (scrim == null) return
        dismiss()
        window.postOnHandler(action)
    }

    private fun remove(root: View) {
        runCatching { windowManager.removeViewImmediate(root) }
            .onFailure { Slog.w(TAG, "removeView failed: $it") }
    }

    /** Puts the menu below the anchor, or above it when there is no room below. */
    private fun place(root: View, menu: View, anchor: View) {
        if (scrim !== root) return
        if (!anchor.isAttachedToWindow) {
            dismiss(false)
            return
        }
        val rootLocation = IntArray(2).also { root.getLocationOnScreen(it) }
        val anchorLocation = IntArray(2).also { anchor.getLocationOnScreen(it) }
        val anchorX = (anchorLocation[0] - rootLocation[0]).toFloat()
        val anchorY = (anchorLocation[1] - rootLocation[1]).toFloat()
        val gap = MENU_GAP_DP.dpToPx(window.context)
        val below = anchorY + anchor.height + gap - menu.paddingTop
        val above = anchorY - gap - menu.height + menu.paddingBottom
        val showBelow = below + menu.height <= root.height || above < 0
        menu.x = (anchorX - menu.paddingLeft)
            .coerceIn(0f, max(0f, (root.width - menu.width).toFloat()))
        menu.y = if (showBelow) below else above
        menu.pivotX = (anchorX + anchor.width / 2f - menu.x).coerceIn(0f, menu.width.toFloat())
        menu.pivotY = if (showBelow) menu.paddingTop.toFloat()
            else (menu.height - menu.paddingBottom).toFloat()

        menu.scaleX = ENTER_SCALE
        menu.scaleY = ENTER_SCALE
        menu.animate().alpha(1f).setDuration(ENTER_ALPHA_DURATION_MS).start()
        listOf(DynamicAnimation.SCALE_X, DynamicAnimation.SCALE_Y).forEach {
            SpringAnimation(menu, it, 1f).apply {
                spring.setStiffness(SPRING_STIFFNESS).setDampingRatio(SPRING_DAMPING)
            }.start()
        }
    }
}
