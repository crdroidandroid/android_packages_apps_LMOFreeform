/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.libremobileos.freeform;

/** {@hide} */
@PermissionManuallyEnforced
oneway interface ILMOFreeformCloseCallback {
    // whether the launcher is animating the window, sent before onAnimationFinished()
    void onAnimationStarted(boolean started);
    void onAnimationFinished();
}
