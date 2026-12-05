/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.server.wm;

import static com.android.server.wm.SurfaceAnimator.ANIMATION_TYPE_WINDOW_ANIMATION;

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.content.Context;
import android.graphics.Point;
import android.os.IBinder;
import android.os.ServiceManager;
import android.os.SystemClock;
import android.util.proto.ProtoOutputStream;
import android.view.SurfaceControl;

import com.android.server.wm.SurfaceAnimator.AnimationType;
import com.android.server.wm.SurfaceAnimator.OnAnimationFinishedCallback;

import java.io.PrintWriter;

/**
 * Puts a window of LMOFreeform under an animation leash, so the launcher can animate it like a
 * closing app without the window manager moving it in the meantime.
 */
public final class LMOFreeformWindowAnimator implements AnimationAdapter {

    /** Called on a window manager thread with its lock held. */
    public interface Callback {
        void onCancelled();
    }

    private final WindowManagerService mWms;
    private final WindowState mWin;
    private final Callback mCallback;
    private SurfaceControl mLeash;
    private OnAnimationFinishedCallback mFinishCallback;
    private int mType;
    private boolean mDone;

    private LMOFreeformWindowAnimator(WindowManagerService wms, WindowState win,
            Callback callback) {
        mWms = wms;
        mWin = win;
        mCallback = callback;
    }

    /**
     * Starts animating the window of {@code windowToken} (see {@code View#getWindowToken()}).
     * The leash sits at the display origin, so the window keeps its screen position within it.
     *
     * @return the animator holding the leash, or null if the window cannot be animated
     */
    @Nullable
    public static LMOFreeformWindowAnimator start(@NonNull IBinder windowToken,
            @NonNull Callback callback) {
        final WindowManagerService wms =
                (WindowManagerService) ServiceManager.getService(Context.WINDOW_SERVICE);
        if (wms == null) return null;
        synchronized (wms.mGlobalLock) {
            final WindowState win = wms.mWindowMap.get(windowToken);
            if (win == null || !win.isVisible() || win.getSurfaceControl() == null) return null;
            final LMOFreeformWindowAnimator animator = new LMOFreeformWindowAnimator(wms, win,
                    callback);
            final Point position = new Point(win.mLastSurfacePosition);
            final SurfaceControl.Transaction t = wms.mTransactionFactory.get();
            win.startAnimation(t, animator, false /* hidden */, ANIMATION_TYPE_WINDOW_ANIMATION);
            // Starting the animation moves the window to the leash origin, both here and in the
            // sync transaction, so put it back where it is on screen.
            final SurfaceControl sc = win.getSurfaceControl();
            t.setPosition(sc, position.x, position.y);
            final SurfaceControl.Transaction syncTransaction = win.getSyncTransaction();
            if (syncTransaction != t) syncTransaction.setPosition(sc, position.x, position.y);
            // The leash is cropped to the window size at the display origin, which would cut off
            // the window at its screen position.
            final DisplayContent dc = win.getDisplayContent();
            if (animator.mLeash != null && dc != null) {
                t.setWindowCrop(animator.mLeash, dc.getBounds());
            }
            t.apply();
            return animator.mLeash != null ? animator : null;
        }
    }

    /** The leash to animate, valid until {@link #finish(boolean)} or cancellation. */
    @NonNull
    public SurfaceControl getLeash() {
        return mLeash;
    }

    /**
     * Hands the window back to the window manager.
     *
     * @param hideWindow keep a window that is being removed from showing up again
     */
    public void finish(boolean hideWindow) {
        final OnAnimationFinishedCallback finishCallback;
        synchronized (mWms.mGlobalLock) {
            if (mDone || mFinishCallback == null) return;
            mDone = true;
            finishCallback = mFinishCallback;
            final SurfaceControl sc = mWin.getSurfaceControl();
            if (hideWindow && sc != null && sc.isValid()) {
                mWin.getPendingTransaction().hide(sc);
            }
        }
        finishCallback.onAnimationFinished(mType, this);
    }

    @Override
    public void startAnimation(@NonNull SurfaceControl animationLeash,
            @NonNull SurfaceControl.Transaction t, @AnimationType int type,
            @NonNull OnAnimationFinishedCallback finishCallback) {
        mLeash = animationLeash;
        mType = type;
        mFinishCallback = finishCallback;
    }

    @Override
    public void onAnimationCancelled(@Nullable SurfaceControl animationLeash) {
        if (mDone) return;
        mDone = true;
        mCallback.onCancelled();
    }

    @Override
    public boolean getShowWallpaper() {
        return false;
    }

    @Override
    public long getDurationHint() {
        return 0;
    }

    @Override
    public long getStatusBarTransitionsStartTime() {
        return SystemClock.uptimeMillis();
    }

    @Override
    public void dump(@NonNull PrintWriter pw, @NonNull String prefix) {
        pw.print(prefix);
        pw.println("LMOFreeformWindowAnimator");
    }

    @Override
    public void dumpDebug(@NonNull ProtoOutputStream proto) {
    }
}
