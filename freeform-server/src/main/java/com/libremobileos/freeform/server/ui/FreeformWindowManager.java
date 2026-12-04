package com.libremobileos.freeform.server.ui;

import static com.libremobileos.freeform.server.Debug.dlog;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.util.ArrayMap;
import android.util.Slog;

import java.util.ArrayList;
import java.util.HashMap;

public class FreeformWindowManager {
    private static final HashMap<String, FreeformWindow> freeformWindows = new HashMap<>(1);
    // Bottom to top, as they are stacked on screen.
    private static final ArrayList<FreeformWindow> windowOrder = new ArrayList<>();
    private static boolean hiddenForRecents;
    private static final String TAG = "FreeformWindowManager";

    public static synchronized void addWindow(
            Handler handler, Context context,
            String packageName, String activityName, int userId, int taskId,
            PendingIntent pendingIntent, int width, int height, int densityDpi) {
        AppConfig appConfig = new AppConfig(packageName, activityName, pendingIntent, userId, taskId);
        FreeformConfig freeformConfig = new FreeformConfig(width, height, densityDpi);
        FreeformWindow window = new FreeformWindow(handler, context, appConfig, freeformConfig);
        dlog(TAG, "addWindow: " + packageName + "/" + activityName + ", freeformId=" + window.getFreeformId()
                + ", existing freeformWindows=" + freeformWindows);
        FreeformWindow oldWindow = freeformWindows.get(window.getFreeformId());
        if (oldWindow != null) {
            oldWindow.close();
            oldWindow.destroy("addWindow", false);
        }
        freeformWindows.put(window.getFreeformId(), window);
        windowOrder.add(window);
        updateActiveWindow();
    }

    /** Hides all windows while recents is shown, as they would cover it otherwise. */
    public static synchronized void setHiddenForRecents(boolean hidden) {
        if (hiddenForRecents == hidden) return;
        hiddenForRecents = hidden;
        for (FreeformWindow window : windowOrder) {
            window.setHiddenForRecents(hidden);
        }
    }

    public static synchronized boolean isHiddenForRecents() {
        return hiddenForRecents;
    }

    /**
     * Records {@code window} as the top one.
     *
     * @return whether it was below another window
     */
    public static synchronized boolean moveToTop(FreeformWindow window) {
        final int index = windowOrder.indexOf(window);
        if (index < 0 || index == windowOrder.size() - 1) return false;
        windowOrder.remove(index);
        windowOrder.add(window);
        updateActiveWindow();
        return true;
    }

    private static void updateActiveWindow() {
        final int top = windowOrder.size() - 1;
        for (int i = 0; i <= top; i++) {
            windowOrder.get(i).setActive(i == top);
        }
    }

    /**
     * @param freeformId packageName,activityName,userId
     */
    public static synchronized void removeWindow(String freeformId, Boolean close) {
        FreeformWindow removedWindow = freeformWindows.remove(freeformId);
        if (windowOrder.remove(removedWindow)) updateActiveWindow();
        if (close && removedWindow != null)
            removedWindow.close();
    }

    public static void removeWindow(String freeformId) {
        removeWindow(freeformId, false /*close*/);
    }
}
