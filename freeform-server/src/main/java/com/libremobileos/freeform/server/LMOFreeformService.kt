/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.libremobileos.freeform.server

import android.hardware.display.DisplayManagerInternal
import android.view.InputEvent
import android.view.Surface
import com.libremobileos.freeform.ILMOFreeformDisplayCallback
import com.libremobileos.freeform.server.Debug.dlog

class LMOFreeformService(private val displayManager: DisplayManagerInternal) {

    fun createFreeform(
        name: String, callback: ILMOFreeformDisplayCallback,
        width: Int, height: Int, densityDpi: Int, secure: Boolean,
        ownContentOnly: Boolean, shouldShowSystemDecorations: Boolean, surface: Surface?,
        refreshRate: Float, presentationDeadlineNanos: Long,
    ) {
        displayManager.createFreeformLocked(name, callback,
            width, height, densityDpi, secure,
            ownContentOnly, shouldShowSystemDecorations, surface,
            refreshRate, presentationDeadlineNanos)
        dlog(TAG, "createFreeform")
    }

    fun injectInputEvent(event: InputEvent, displayId: Int) {
        event.displayId = displayId
        SystemServiceHolder.inputManagerService.injectInputEvent(event, 0)
    }

    fun isRunning(): Boolean = SystemServiceHolder.isInitialized()

    private companion object {
        const val TAG = "LMOFreeform/LMOFreeformService"
    }
}
