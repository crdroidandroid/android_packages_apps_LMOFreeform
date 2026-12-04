package com.libremobileos.freeform.server.ui

import android.app.ActivityManager
import android.app.ITaskStackListener
import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.view.Display
import com.libremobileos.freeform.server.Debug.dlog
import kotlin.math.max
import kotlin.math.min

class FreeformTaskStackListener(
    private val displayId: Int,
    private val window: FreeformWindow
) : ITaskStackListener.Stub() {

    var taskId = -1

    companion object {
        private const val TAG = "LMOFreeform/FreeformTaskStackListener"
    }

    override fun onTaskStackChanged() {

    }

    override fun onActivityPinned(packageName: String, userId: Int, taskId: Int, stackId: Int) {

    }

    override fun onActivityUnpinned() {

    }

    override fun onActivityRestartAttempt(
        task: ActivityManager.RunningTaskInfo?,
        homeTaskVisible: Boolean,
        clearedTask: Boolean,
        wasVisible: Boolean
    ) {

    }

    override fun onActivityForcedResizable(packageName: String, taskId: Int, reason: Int) {

    }

    override fun onActivityDismissingDockedTask() {

    }

    override fun onActivityLaunchOnSecondaryDisplayFailed(
        taskInfo: ActivityManager.RunningTaskInfo?,
        requestedDisplayId: Int
    ) {

    }

    override fun onActivityLaunchOnSecondaryDisplayRerouted(
        taskInfo: ActivityManager.RunningTaskInfo?,
        requestedDisplayId: Int
    ) {

    }

    override fun onTaskCreated(taskId: Int, componentName: ComponentName?) {

    }

    override fun onTaskRemoved(taskId: Int) {
        if (this.taskId == taskId) {
            dlog(TAG, "onTaskRemoved $taskId")
            window.onTaskRemoved()
        }
    }

    override fun onRecentTaskRemovedForAddTask(taskId: Int) {
    }

    override fun onTaskMovedToFront(taskInfo: ActivityManager.RunningTaskInfo?) {
        val displayId = taskInfo?.displayId ?: return
        if (this.displayId == displayId) {
            taskId = taskInfo.taskId
            dlog(TAG, "onTaskMovedToFront $taskId")
        }
    }

    override fun onTaskDescriptionChanged(taskInfo: ActivityManager.RunningTaskInfo?) {
        val displayId = taskInfo?.displayId ?: return
        if (this.displayId == displayId) {
            taskId = taskInfo.taskId
            dlog(TAG, "onTaskDescriptionChanged $taskInfo")
        }
    }

    override fun onActivityRequestedOrientationChanged(taskId: Int, requestedOrientation: Int) {
        if (taskId != this.taskId) return
        val landscape = when {
            ActivityInfo.isFixedOrientationLandscape(requestedOrientation) -> true
            ActivityInfo.isFixedOrientationPortrait(requestedOrientation) -> false
            else -> return
        }
        dlog(TAG, "onActivityRequestedOrientationChanged: $requestedOrientation landscape=$landscape")
        window.postOnHandler {
            if (this@FreeformTaskStackListener.taskId != taskId) return@postOnHandler
            freeformConfig.apply {
                val longer = max(width, height)
                val shorter = min(width, height)
                val pinnedLonger = max(hangUpWidth, hangUpHeight)
                val pinnedShorter = min(hangUpWidth, hangUpHeight)
                width = if (landscape) longer else shorter
                height = if (landscape) shorter else longer
                hangUpWidth = if (landscape) pinnedLonger else pinnedShorter
                hangUpHeight = if (landscape) pinnedShorter else pinnedLonger
            }
            changeOrientation()
        }
    }

    override fun onTaskRemovalStarted(taskInfo: ActivityManager.RunningTaskInfo?) {
        val displayId = taskInfo?.displayId ?: return
        if (this.displayId == displayId) {
            taskId = taskInfo.taskId
            dlog(TAG, "onTaskRemovalStarted $taskId")
        }
    }

    override fun onTaskProfileLocked(taskInfo: ActivityManager.RunningTaskInfo, userId: Int) {

    }

    override fun onBackPressedOnTaskRoot(taskInfo: ActivityManager.RunningTaskInfo?) {
        if (taskInfo?.displayId == displayId) {
            dlog(TAG, "onBackPressedOnTaskRoot ${taskInfo.taskId}")
            window.close()
        }
    }

    override fun onTaskDisplayChanged(taskId: Int, newDisplayId: Int) {
        if (taskId == this.taskId && newDisplayId == Display.DEFAULT_DISPLAY) {
            window.postOnHandler {
                destroy(
                    "onTaskDisplayChanged: $taskId to main display",
                    delayDisplayRelease = true,
                )
            }
        } else if (newDisplayId == displayId) {
            this.taskId = taskId
            dlog(TAG, "onTaskDisplayChanged: $taskId to freeform display")
        }
    }

    override fun onRecentTaskListUpdated() {

    }

    override fun onRecentTaskListFrozenChanged(frozen: Boolean) {

    }

    override fun onTaskFocusChanged(taskId: Int, focused: Boolean) {

    }

    override fun onActivityRotation(displayId: Int) {

    }

    override fun onTaskMovedToBack(taskInfo: ActivityManager.RunningTaskInfo?) {

    }

    override fun onLockTaskModeChanged(mode: Int) {

    }
}
