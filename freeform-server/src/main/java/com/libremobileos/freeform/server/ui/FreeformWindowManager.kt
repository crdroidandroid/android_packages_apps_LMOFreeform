/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.libremobileos.freeform.server.ui

import android.app.PendingIntent
import android.content.Context
import android.os.Handler
import com.libremobileos.freeform.server.Debug.dlog

object FreeformWindowManager {
    private const val TAG = "FreeformWindowManager"

    private val freeformWindows = HashMap<String, FreeformWindow>(1)
    // Bottom to top, as they are stacked on screen.
    private val windowOrder = ArrayList<FreeformWindow>()
    private var hiddenForRecents = false

    @JvmStatic
    @Synchronized
    fun addWindow(
        handler: Handler, context: Context,
        packageName: String, activityName: String, userId: Int, taskId: Int,
        pendingIntent: PendingIntent?, width: Int, height: Int, densityDpi: Int,
    ) {
        val appConfig = AppConfig(packageName, activityName, pendingIntent, userId, taskId)
        val freeformConfig = FreeformConfig(width, height, densityDpi)
        val window = FreeformWindow(handler, context, appConfig, freeformConfig)
        dlog(TAG, "addWindow: $packageName/$activityName, freeformId=${window.getFreeformId()}" +
                ", existing freeformWindows=$freeformWindows")
        freeformWindows[window.getFreeformId()]?.let { oldWindow ->
            oldWindow.close()
            oldWindow.destroy("addWindow", false)
        }
        freeformWindows[window.getFreeformId()] = window
        windowOrder.add(window)
        updateActiveWindow()
    }

    /** Hides all windows while recents is shown, as they would cover it otherwise. */
    @JvmStatic
    @Synchronized
    fun setHiddenForRecents(hidden: Boolean) {
        if (hiddenForRecents == hidden) return
        hiddenForRecents = hidden
        windowOrder.forEach { it.setHiddenForRecents(hidden) }
    }

    @JvmStatic
    @Synchronized
    fun isHiddenForRecents(): Boolean = hiddenForRecents

    /**
     * Records [window] as the top one.
     *
     * @return whether it was below another window
     */
    @JvmStatic
    @Synchronized
    fun moveToTop(window: FreeformWindow): Boolean {
        val index = windowOrder.indexOf(window)
        if (index < 0 || index == windowOrder.lastIndex) return false
        windowOrder.removeAt(index)
        windowOrder.add(window)
        updateActiveWindow()
        return true
    }

    private fun updateActiveWindow() {
        windowOrder.forEachIndexed { i, window -> window.setActive(i == windowOrder.lastIndex) }
    }

    /**
     * @param freeformId packageName,activityName,userId
     */
    @JvmStatic
    @JvmOverloads
    @Synchronized
    fun removeWindow(freeformId: String, close: Boolean = false) {
        val removedWindow = freeformWindows.remove(freeformId) ?: return
        if (windowOrder.remove(removedWindow)) updateActiveWindow()
        if (close) removedWindow.close()
    }
}
