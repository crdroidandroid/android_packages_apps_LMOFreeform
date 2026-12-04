/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.libremobileos.freeform.server

import android.app.PendingIntent
import android.content.Context
import android.hardware.display.DisplayManagerInternal
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Process
import android.os.ServiceManager
import android.util.ArrayMap
import android.util.Slog
import android.view.Surface
import com.android.server.ServiceThread
import com.libremobileos.freeform.ILMOFreeformCloseAnimator
import com.libremobileos.freeform.ILMOFreeformDisplayCallback
import com.libremobileos.freeform.ILMOFreeformUIService
import com.libremobileos.freeform.server.ui.FreeformCloseAnimation
import com.libremobileos.freeform.server.ui.FreeformWindowManager

class LMOFreeformUIService(
    private val systemContext: Context,
    private val displayManager: DisplayManagerInternal,
    private val lmoFreeformService: LMOFreeformService,
) : ILMOFreeformUIService.Stub() {

    // Keep freeform UI work off the system_server main looper.
    private val handler: Handler =
        ServiceThread("LMOFreeformUIService", Process.THREAD_PRIORITY_DISPLAY, true /*allowIo*/)
            .apply { start() }
            .threadHandler

    init {
        SystemServiceHolder.init()
        try {
            ServiceManager.addService(SERVICE_NAME, this)
            ServiceManager.initServiceCache(ArrayMap<String, IBinder>().apply {
                put(SERVICE_NAME, this@LMOFreeformUIService)
            })
            Slog.i(TAG, "add SystemService: ${ServiceManager.getService(SERVICE_NAME)}")
        } catch (e: Exception) {
            Slog.e(TAG, "add $SERVICE_NAME service failed: $e")
        }
    }

    override fun startAppInFreeform(
        packageName: String, activityName: String, userId: Int, taskId: Int,
        pendingIntent: PendingIntent?, width: Int, height: Int, densityDpi: Int,
    ) {
        enforceSystemCaller()
        Slog.d(TAG, "startAppInLMOFreeform: $packageName/$activityName, taskId=$taskId")
        FreeformWindowManager.addWindow(
            handler, systemContext,
            packageName, activityName, userId, taskId, pendingIntent,
            width, height, densityDpi)
    }

    override fun removeFreeform(freeformId: String) {
        enforceSystemCaller()
        FreeformWindowManager.removeWindow(freeformId, true /*close*/)
    }

    override fun createFreeformInUser(
        name: String, width: Int, height: Int, densityDpi: Int, refreshRate: Float,
        presentationDeadlineNanos: Long, secure: Boolean, ownContentOnly: Boolean,
        shouldShowSystemDecorations: Boolean, surface: Surface?,
        callback: ILMOFreeformDisplayCallback,
    ) {
        enforceSystemCaller()
        displayManager.createFreeformLocked(
            name, callback,
            width, height, densityDpi,
            secure, ownContentOnly, shouldShowSystemDecorations,
            surface, refreshRate, presentationDeadlineNanos)
    }

    override fun resizeFreeform(appToken: IBinder, width: Int, height: Int, densityDpi: Int) {
        enforceSystemCaller()
        displayManager.resizeFreeform(appToken, width, height, densityDpi)
    }

    override fun releaseFreeform(appToken: IBinder) {
        enforceSystemCaller()
        displayManager.releaseFreeform(appToken)
    }

    override fun setCloseAnimator(animator: ILMOFreeformCloseAnimator?) {
        systemContext.enforceCallingPermission(PERMISSION_START_FREEFORM, "setCloseAnimator")
        FreeformCloseAnimation.setAnimator(animator)
    }

    override fun setRecentsVisible(visible: Boolean) {
        systemContext.enforceCallingPermission(PERMISSION_START_FREEFORM, "setRecentsVisible")
        FreeformWindowManager.setHiddenForRecents(visible)
    }

    override fun ping(): Boolean {
        enforceSystemCaller()
        return lmoFreeformService.isRunning()
    }

    private fun enforceSystemCaller() {
        if (Binder.getCallingUid() != Process.SYSTEM_UID) {
            throw SecurityException("Caller must be system")
        }
    }

    private companion object {
        const val TAG = "LMOFreeform/LMOFreeformUIService"
        const val SERVICE_NAME = "lmo_freeform"
        const val PERMISSION_START_FREEFORM = "com.libremobileos.permission.START_FREEFORM"
    }
}
