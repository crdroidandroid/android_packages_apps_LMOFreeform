/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.libremobileos.freeform.server.ui

import android.os.IBinder
import android.util.Slog
import com.libremobileos.freeform.ILMOFreeformCloseAnimator

/**
 * Holds the launcher side animator that closes freeform windows into their app icon.
 */
object FreeformCloseAnimation {
    private const val TAG = "LMOFreeform/FreeformCloseAnimation"

    @Volatile
    var animator: ILMOFreeformCloseAnimator? = null
        private set

    private var deathRecipient: IBinder.DeathRecipient? = null

    @Synchronized
    fun setAnimator(newAnimator: ILMOFreeformCloseAnimator?) {
        val old = animator
        deathRecipient?.let { recipient ->
            runCatching { old?.asBinder()?.unlinkToDeath(recipient, 0) }
        }
        deathRecipient = null
        animator = null
        if (newAnimator == null) return
        val recipient = IBinder.DeathRecipient { clearIfCurrent(newAnimator) }
        runCatching { newAnimator.asBinder().linkToDeath(recipient, 0) }
            .onFailure {
                Slog.w(TAG, "close animator already died")
                return
            }
        deathRecipient = recipient
        animator = newAnimator
    }

    @Synchronized
    private fun clearIfCurrent(deadAnimator: ILMOFreeformCloseAnimator) {
        if (animator?.asBinder() == deadAnimator.asBinder()) {
            animator = null
            deathRecipient = null
            // The launcher cannot tell anymore when recents goes away.
            FreeformWindowManager.setHiddenForRecents(false)
        }
    }
}
