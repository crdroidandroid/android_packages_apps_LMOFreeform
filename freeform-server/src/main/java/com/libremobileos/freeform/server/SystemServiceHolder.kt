/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.libremobileos.freeform.server

import android.app.IActivityManager
import android.app.IActivityTaskManager
import android.content.Context
import android.hardware.input.IInputManager
import android.os.ServiceManager
import android.view.IWindowManager

object SystemServiceHolder {
    lateinit var inputManagerService: IInputManager
    lateinit var activityManager: IActivityManager
    lateinit var activityTaskManager: IActivityTaskManager
    lateinit var windowManager: IWindowManager

    @JvmStatic
    fun init() {
        activityTaskManager = IActivityTaskManager.Stub.asInterface(
            ServiceManager.getService(Context.ACTIVITY_TASK_SERVICE))
        activityManager = IActivityManager.Stub.asInterface(
            ServiceManager.getService(Context.ACTIVITY_SERVICE))
        inputManagerService = IInputManager.Stub.asInterface(
            ServiceManager.getService(Context.INPUT_SERVICE))
        windowManager = IWindowManager.Stub.asInterface(
            ServiceManager.getService(Context.WINDOW_SERVICE))
    }

    @JvmStatic
    fun isInitialized(): Boolean = ::inputManagerService.isInitialized
}
