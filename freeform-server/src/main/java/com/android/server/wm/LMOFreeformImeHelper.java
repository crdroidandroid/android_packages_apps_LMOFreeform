/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.server.wm;

import android.content.Context;
import android.os.ServiceManager;
import android.view.WindowInsets;

/**
 * Window manager internals needed by LMOFreeform.
 */
public final class LMOFreeformImeHelper {

    private LMOFreeformImeHelper() {}

    /**
     * Makes the windows of {@code displayId} drop their IME request. The IME of a display showing
     * it on another one is hidden there without telling the app when the display loses the top
     * focus, and the stale request would make the app ignore any later attempt to show it.
     */
    public static void clearImeRequests(int displayId) {
        final WindowManagerService wms =
                (WindowManagerService) ServiceManager.getService(Context.WINDOW_SERVICE);
        if (wms == null) return;
        synchronized (wms.mGlobalLock) {
            final DisplayContent dc = wms.mRoot.getDisplayContent(displayId);
            if (dc == null) return;
            dc.forAllWindows(w -> {
                if (w.isRequestedVisible(WindowInsets.Type.ime())) {
                    w.hideInsets(WindowInsets.Type.ime(), null /* statsToken */);
                }
            }, true /* traverseTopToBottom */);
        }
    }
}
