/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.libremobileos.freeform;

import android.graphics.Rect;
import android.view.SurfaceControl;
import com.libremobileos.freeform.ILMOFreeformCloseCallback;

/** {@hide} */
@PermissionManuallyEnforced
oneway interface ILMOFreeformCloseAnimator {
    // Animates a closing freeform window the way apps close to home. The leash holds the window
    // in screen coordinates and contentBounds is where its content is on screen.
    void animateClose(String packageName, int userId, in SurfaceControl leash,
            in Rect contentBounds, float cornerRadius, ILMOFreeformCloseCallback callback);
}
