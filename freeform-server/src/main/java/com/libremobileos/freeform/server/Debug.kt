/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.libremobileos.freeform.server

import android.util.Log

object Debug {
    private const val MAIN_TAG = "LMOFreeform"

    @JvmStatic
    fun dlog(tag: String, msg: String) {
        if (Log.isLoggable(MAIN_TAG, Log.DEBUG)) {
            Log.d(tag, msg)
        }
    }
}
