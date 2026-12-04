/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.libremobileos.freeform.server

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.ActivityThread
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.RemoteException
import android.os.SystemClock
import android.os.UserHandle
import android.util.Slog
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import com.libremobileos.freeform.ILMOFreeformDisplayCallback
import com.libremobileos.freeform.server.Debug.dlog
import com.libremobileos.freeform.server.ui.AppConfig
import com.libremobileos.freeform.server.ui.FreeformConfig

object LMOFreeformServiceHolder {
    private const val TAG = "LMOFreeform/LMOFreeformServiceManager"

    @SuppressLint("StaticFieldLeak")
    private var lmoFreeformUIService: LMOFreeformUIService? = null
    private var lmoFreeformService: LMOFreeformService? = null

    @JvmStatic
    fun init(uiService: LMOFreeformUIService, freeformService: LMOFreeformService) {
        lmoFreeformUIService = uiService
        lmoFreeformService = freeformService
    }

    fun ping(): Boolean = runCatching { lmoFreeformUIService?.ping() == true }
        .onFailure { Slog.e(TAG, it.toString()) }
        .getOrDefault(false)

    fun createDisplay(
        freeformConfig: FreeformConfig, appConfig: AppConfig, surface: Surface?,
        callback: ILMOFreeformDisplayCallback,
    ) {
        val displayName = "${appConfig.packageName},${appConfig.activityName},${appConfig.userId}"
        lmoFreeformService?.createFreeform(
            displayName,
            callback,
            freeformConfig.freeformWidth,
            freeformConfig.freeformHeight,
            freeformConfig.densityDpi,
            freeformConfig.secure,
            freeformConfig.ownContentOnly,
            freeformConfig.shouldShowSystemDecorations,
            surface,
            freeformConfig.refreshRate,
            freeformConfig.presentationDeadlineNanos,
        )
    }

    fun startApp(context: Context, appConfig: AppConfig, displayId: Int): Boolean {
        dlog(TAG, "startApp $appConfig displayId=$displayId")
        return runCatching {
            val intent = Intent(Intent.ACTION_MAIN).apply {
                component = ComponentName(appConfig.packageName, appConfig.activityName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            context.startActivityAsUser(intent, displayOptions(displayId).toBundle(),
                UserHandle(appConfig.userId))
        }.onFailure { Slog.e(TAG, "startApp failed", it) }.isSuccess
    }

    fun startPendingIntent(pendingIntent: PendingIntent?, displayId: Int): Boolean {
        if (pendingIntent == null) return false
        val app = ActivityThread.currentActivityThread().applicationThread
        return try {
            val result = SystemServiceHolder.activityManager.sendIntentSender(
                app,
                pendingIntent.target,
                pendingIntent.whitelistToken,
                0,
                null,
                null,
                null,
                null,
                displayOptions(displayId).toBundle(),
            )
            ActivityManager.isStartResultSuccessful(result)
        } catch (e: RemoteException) {
            Slog.e(TAG, "startPendingIntent failed!", e)
            false
        }
    }

    private fun displayOptions(displayId: Int) = ActivityOptions.makeBasic().apply {
        setLaunchDisplayId(displayId)
        setCallerDisplayId(displayId)
    }

    fun touch(event: MotionEvent, displayId: Int) {
        lmoFreeformService?.injectInputEvent(event, displayId)
    }

    fun back(displayId: Int) {
        val now = SystemClock.uptimeMillis()
        runCatching {
            for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                val event = KeyEvent(now, now, action, KeyEvent.KEYCODE_BACK, 0)
                event.source = InputDevice.SOURCE_KEYBOARD
                lmoFreeformService?.injectInputEvent(event, displayId)
            }
        }
    }

    fun resizeFreeform(token: IBinder, width: Int, height: Int, density: Int) {
        lmoFreeformUIService?.resizeFreeform(token, width, height, density)
    }

    fun releaseFreeform(token: IBinder) {
        lmoFreeformUIService?.releaseFreeform(token)
    }
}
