package com.libremobileos.freeform.server.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Insets
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.net.Uri
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.BLASTBufferQueue
import android.os.Build
import android.os.Handler
import android.os.Process
import android.os.UserHandle
import android.provider.Settings
import android.util.FloatProperty
import android.util.Slog
import android.view.Display
import android.view.DisplayInfo
import android.graphics.Matrix
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceControl
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.window.ScreenCaptureInternal
import com.android.internal.dynamicanimation.animation.SpringAnimation
import com.android.internal.dynamicanimation.animation.SpringForce
import com.android.internal.util.ScreenshotHelper
import com.android.internal.util.ScreenshotRequest
import com.android.server.LocalServices
import com.android.server.ServiceThread
import com.android.server.wm.LMOFreeformImeHelper
import com.android.server.wm.LMOFreeformWindowAnimator
import com.android.server.wm.WindowManagerInternal
import com.libremobileos.freeform.ILMOFreeformCloseCallback
import com.libremobileos.freeform.ILMOFreeformDisplayCallback
import com.libremobileos.freeform.server.Debug.dlog
import com.libremobileos.freeform.server.LMOFreeformServiceHolder
import com.libremobileos.freeform.server.SystemServiceHolder
import com.libremobileos.freeform.server.util.dpToPx
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class FreeformWindow(
    private val handler: Handler,
    val context: Context,
    private val appConfig: AppConfig,
    val freeformConfig: FreeformConfig
): SurfaceHolder.Callback, ILMOFreeformDisplayCallback.Stub(), View.OnTouchListener,
    WindowManagerInternal.DisplaySecureContentListener {

    var freeformTaskStackListener: FreeformTaskStackListener? = null
    val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    val windowManagerInt = LocalServices.getService(WindowManagerInternal::class.java)
    val windowParams = WindowManager.LayoutParams()
    private var resourceHolder = RemoteResourceHolder(context, FREEFORM_PACKAGE)
    var freeformLayout: ViewGroup? = null
    var freeformRootView: ViewGroup? = null
    var freeformView: SurfaceView? = null
    private var topBarView: View? = null
    private var bottomBarView: View? = null
    private var minimizedIconContainer: View? = null
    private var minimizedIconImage: ImageView? = null
    private var appMenu: FreeformMenu? = null
    private val screenshotHelper by lazy { ScreenshotHelper(context) }
    var veilView: ViewGroup? = null
    var displayId = Display.INVALID_DISPLAY
        private set
    var defaultDisplayWidth = context.resources.displayMetrics.widthPixels
    var defaultDisplayHeight = context.resources.displayMetrics.heightPixels
    var defaultDisplayRotation = context.display.rotation
    private val defaultDisplayInfo = DisplayInfo()
    private val lastConfig = Configuration(context.resources.configuration)
    // The freeform display draws here for the whole life of the window, and the layer is
    // attached under freeformView while that has a surface, so re-adding or hiding the window
    // never touches the display.
    private var contentSurfaceControl: SurfaceControl? = null
    private var contentBufferQueue: BLASTBufferQueue? = null
    private var contentSurface: Surface? = null
    private var contentAttached = false
    private var contentBufferWidth = 0
    private var contentBufferHeight = 0
    private var isDisplayRequested = false
    // The veil covers the content until the app draws its first frame.
    private var isAwaitingFirstFrame = false
    private val revealContentRunnable = Runnable { revealContent() }
    // Set from force stopping the app to restart it until it is launched again.
    private var isRestarting = false
    // Set from launching the app again until its first frame, which must not be the empty one
    // the display draws once the app is gone.
    private var isRelaunching = false
    private var hasTopFocus = false
    @Volatile private var isClosing = false
    private var isHiddenForRecents = false
    private var isActive = true
    private var isViewRemoved = false
    // Set when the task went away on its own, so closing only has to animate the window out.
    private var isTaskRemoved = false
    private val finishCloseRunnable = Runnable {
        removeViewNow()
        if (isTaskRemoved) destroy("onTaskRemoved", shouldRemoveTask = true)
        else if (isSidebarAllApps()) removeTask()
        else moveTaskHome()
    }
    // Re-adding the window to raise it must not replay the enter and exit animations.
    private val clearWindowAnimationsRunnable = Runnable {
        val layout = freeformLayout ?: return@Runnable
        if (isClosing || isViewRemoved || windowParams.windowAnimations == 0) return@Runnable
        windowParams.windowAnimations = 0
        runCatching { windowManager.updateViewLayout(layout, windowParams) }
            .onFailure { Slog.w(TAG, "updateViewLayout failed: $it") }
    }
    private val focusChangeListener = WindowManagerInternal.WindowFocusChangeListener {
        val id = displayId
        if (id == Display.INVALID_DISPLAY) return@WindowFocusChangeListener
        val focused = windowManagerInt.topFocusedDisplayId == id
        // The IME can only be up while this display has the top focus, so any IME request left
        // when gaining or losing it is stale.
        if (hasTopFocus != focused) {
            dlog(TAG, "top focus ${if (focused) "entered" else "left"} display $id")
            LMOFreeformImeHelper.clearImeRequests(id)
        }
        hasTopFocus = focused
    }
    private val configReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val newConfig = context.resources.configuration
            val diff = lastConfig.diff(newConfig)
            lastConfig.setTo(newConfig)
            if (diff and CHROME_CONFIG_CHANGES != 0) {
                dlog(TAG, "config changed: ${Configuration.configurationDiffToString(diff)}")
                recreateChrome()
            }
        }
    }
    // Set once the task went back to the default display, which then must not remove it.
    private var isTaskMovedHome = false
    private val destroyRunnable = Runnable { destroy("destroyRunnable", !isTaskMovedHome) }
    // Blocking ATM/DM calls go here so the window thread keeps draining input.
    private val workerThread =
        ServiceThread("FreeformWindow", Process.THREAD_PRIORITY_DISPLAY, false /*allowIo*/)
            .apply { start() }
    private val workerHandler = workerThread.threadHandler
    private val releaseDisplayRunnable = Runnable {
        runCatching {
            LMOFreeformServiceHolder.releaseFreeform(this@FreeformWindow)
        }.onFailure { exception ->
            Slog.e(TAG, "releaseFreeform failed", exception)
        }
        handler.post {
            removeView(false)
            releaseContentSurface()
        }
        workerThread.quitSafely()
    }
    
    private val xSpring = positionSpring(true)
    private val ySpring = positionSpring(false)

    private var appPackageName: String = ""
    private var appIcon: Drawable? = null
    private var isInitialized = false

    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val displayListener = object : DisplayManager.DisplayListener {
        private val info = DisplayInfo()

        override fun onDisplayAdded(displayId: Int) {}

        override fun onDisplayRemoved(displayId: Int) {}

        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            if (!displayManager.getDisplay(displayId).getDisplayInfo(info)) return
            if (info.rotation == defaultDisplayRotation && info.appWidth == defaultDisplayWidth &&
                    info.appHeight == defaultDisplayHeight) return
            dlog(TAG, "default display changed: rotation=${info.rotation} ${info.appWidth}x${info.appHeight}")
            defaultDisplayWidth = info.appWidth
            defaultDisplayHeight = info.appHeight
            defaultDisplayRotation = info.rotation
            dismissAppMenu(false)
            measureSize()
            changeOrientation()
            if (freeformConfig.isHangUp) toMinimizedIcon()
            else makeSureFreeformInScreen()
            measureScale()
            resizeFreeformDisplay()
        }
    }

    companion object {
        private const val TAG = "LMOFreeform/FreeformWindow"
        private const val FREEFORM_PACKAGE = "com.libremobileos.freeform"
        private const val FREEFORM_LAYOUT = "view_freeform"
        private const val WINDOW_DESTROY_WAIT_MS = 10000L
        private const val CLOSE_ANIM_DURATION_MS = 200L
        private const val CLOSE_ANIM_SCALE = 0.85f
        private val CLOSE_ANIM_INTERPOLATOR = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)
        // How long the launcher gets to take over the close animation, and how long closing may take.
        private const val HOME_CLOSE_START_TIMEOUT_MS = 300L
        private const val HOME_CLOSE_FINISH_TIMEOUT_MS = 2000L
        private const val WINDOW_CORNER_RADIUS_DP = 20
        // Long enough for the enter animation of the window to finish.
        private const val ENTER_ANIM_DURATION_MS = 500L
        private const val RECENTS_FADE_DURATION_MS = 150L
        private const val FIRST_FRAME_TIMEOUT_MS = 2000L
        private const val VEIL_FADE_DURATION_MS = 200L
        private val RECENTS_FADE_INTERPOLATOR = PathInterpolator(0.2f, 0f, 0f, 1f)
        private const val MINIMIZED_CORNER_RADIUS_DP = 12
        // Material 3 Expressive default spatial spring.
        private const val POSITION_SPRING_STIFFNESS = 380f
        private const val POSITION_SPRING_DAMPING = 0.8f
        private const val SIDEBAR_PACKAGE = "com.libremobileos.sidebar"
        private const val ALL_APP_ACTIVITY = "com.libremobileos.sidebar.ui.all_app.AllAppActivity"
        private const val MINIMIZED_CONTAINER_WIDTH_DP = 88
        private const val MINIMIZED_CONTAINER_HEIGHT_DP = 72
        private const val MINIMIZED_PEEK_OFFSET_DP = 24
        // Long enough for the transition that moves the task off this display to finish.
        private const val DISPLAY_RELEASE_DELAY_MS = 500L
        private const val CHROME_CONFIG_CHANGES = ActivityInfo.CONFIG_UI_MODE or
                ActivityInfo.CONFIG_DENSITY or ActivityInfo.CONFIG_FONT_SCALE or
                ActivityInfo.CONFIG_ASSETS_PATHS
    }

    init {
        if (LMOFreeformServiceHolder.ping()) {
            Slog.i(TAG, "FreeformWindow init")
            extractPackageInfo()
            populateFreeformConfig()
            handler.post {
                if (addFreeformView()) {
                    isInitialized = true
                } else {
                    destroy("init:addFreeform failed")
                }
            }
        } else {
            Slog.e(TAG, "FreeformWindow init failed: service not running")
            destroy("init:service not running")
        }
    }

    override fun onDisplayPaused() {
        //NOT USED
    }

    override fun onDisplayResumed() {
        //NOT USED
    }

    override fun onDisplayStopped() {
        //NOT USED
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        dlog(TAG, "surfaceCreated")
        attachContent()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        val t = SurfaceControl.Transaction()
        setContentScale(t, width, height)
        t.apply()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        dlog(TAG, "surfaceDestroyed")
        detachContent()
    }

    /**
     * Called in system handler
     */
    private fun createContentSurface(): Boolean {
        val sc = SurfaceControl.Builder()
            .setName("LMOFreeform content ${getFreeformId()}")
            .setBLASTLayer()
            .setHidden(false)
            .setCallsite("FreeformWindow.createContentSurface")
            .build()
        val bufferQueue = BLASTBufferQueue("LMOFreeform ${getFreeformId()}",
            false /* updateDestinationFrame */)
        contentSurfaceControl = sc
        contentBufferQueue = bufferQueue
        updateContentBufferSize(freeformConfig.freeformWidth, freeformConfig.freeformHeight)
        isAwaitingFirstFrame = awaitFirstFrame()
        contentSurface = bufferQueue.createSurface()
        return contentSurface?.isValid == true
    }

    /**
     * Called in system handler
     */
    private fun attachContent() {
        val view = freeformView ?: return
        val sc = contentSurfaceControl ?: return
        val parent = view.surfaceControl ?: return
        if (!parent.isValid) return
        val t = SurfaceControl.Transaction()
            .reparent(sc, parent)
            .setLayer(sc, 1)
            .setAlpha(sc, freeformLayout?.alpha ?: 1f)
        setContentScale(t, view.width, view.height)
        t.apply()
        contentAttached = true
    }

    /**
     * Called in system handler
     */
    private fun updateContentBufferSize(width: Int, height: Int) {
        val sc = contentSurfaceControl ?: return
        val bufferQueue = contentBufferQueue ?: return
        contentBufferWidth = width
        contentBufferHeight = height
        bufferQueue.update(sc, width, height, PixelFormat.RGBA_8888)
        val view = freeformView ?: return
        if (!contentAttached) return
        val t = SurfaceControl.Transaction()
        setContentScale(t, view.width, view.height)
        t.apply()
    }

    /**
     * The display hands over its buffers in freeze scaling mode, which makes SurfaceFlinger
     * ignore the destination frame, so scale the display size down to the view here.
     */
    private fun setContentScale(t: SurfaceControl.Transaction, viewWidth: Int, viewHeight: Int) {
        val sc = contentSurfaceControl ?: return
        if (viewWidth <= 0 || viewHeight <= 0) return
        if (contentBufferWidth <= 0 || contentBufferHeight <= 0) return
        t.setMatrix(sc, viewWidth.toFloat() / contentBufferWidth, 0f, 0f,
            viewHeight.toFloat() / contentBufferHeight)
    }

    /**
     * Called in system handler
     */
    private fun detachContent() {
        val sc = contentSurfaceControl ?: return
        if (!contentAttached) return
        contentAttached = false
        SurfaceControl.Transaction().reparent(sc, null).apply()
    }

    /**
     * SurfaceView does not apply the alpha of its parents to its surface.
     * Called in system handler
     */
    private fun setContentAlpha(alpha: Float) {
        val sc = contentSurfaceControl ?: return
        if (!sc.isValid) return
        SurfaceControl.Transaction().setAlpha(sc, alpha).apply()
    }

    /**
     * Called in system handler
     */
    private fun releaseContentSurface() {
        contentAttached = false
        isAwaitingFirstFrame = false
        handler.removeCallbacks(revealContentRunnable)
        contentSurface?.release()
        contentSurface = null
        contentBufferQueue?.clearSyncTransaction()
        contentBufferQueue?.destroy()
        contentBufferQueue = null
        contentSurfaceControl?.let { SurfaceControl.Transaction().remove(it).apply() }
        contentSurfaceControl = null
    }

    /**
     * Holds back the next frame of the display until [onFirstFrame].
     */
    private fun awaitFirstFrame(): Boolean {
        val bufferQueue = contentBufferQueue ?: return false
        return bufferQueue.syncNextTransaction { t ->
            t.apply()
            handler.post { onFirstFrame() }
        }
    }

    /**
     * Called in system handler
     */
    private fun onFirstFrame() {
        if (!isAwaitingFirstFrame) return
        if (isRelaunching && freeformTaskStackListener?.taskId == -1) {
            awaitFirstFrame()
            return
        }
        revealContent()
    }

    /**
     * Fades the veil out once the app drew, or after a while if it does not.
     * Called in system handler
     */
    private fun revealContent() {
        handler.removeCallbacks(revealContentRunnable)
        if (!isAwaitingFirstFrame) return
        isAwaitingFirstFrame = false
        isRelaunching = false
        contentBufferQueue?.clearSyncTransaction()
        val veil = veilView ?: return
        if (veil.visibility != View.VISIBLE) return
        veil.animate().cancel()
        veil.animate()
            .alpha(0f)
            .setDuration(VEIL_FADE_DURATION_MS)
            .withEndAction {
                veil.visibility = View.GONE
                veil.alpha = 1f
            }
            .start()
    }

    override fun onDisplayAdd(displayId: Int) {
        Slog.i(TAG, "onDisplayAdd displayId=$displayId, $appConfig")
        handler.post {
            if (isClosing || this.displayId != Display.INVALID_DISPLAY) return@post
            if (displayId == Display.INVALID_DISPLAY) {
                destroy("onDisplayAdd:display unavailable")
                return@post
            }
            if (freeformLayout == null) {
                Slog.e(TAG, "freeformLayout is null")
                destroy("onDisplayAdd:freeformLayout is null")
                return@post
            }
            this.displayId = displayId
            val listener = FreeformTaskStackListener(displayId, this)
            freeformTaskStackListener = listener
            workerHandler.post {
                if (isClosing) return@post
                val launched = runCatching { launchOnDisplay(displayId, listener) }
                    .onFailure { Slog.e(TAG, "Could not launch the freeform task", it) }
                    .getOrDefault(false)
                if (!launched) handler.post { destroy("onDisplayAdd:launch failed") }
            }
        }
    }

    /**
     * Called in worker handler
     */
    private fun launchOnDisplay(displayId: Int, listener: FreeformTaskStackListener): Boolean {
        val taskManager = SystemServiceHolder.activityTaskManager
        taskManager.registerTaskStackListener(listener)
        if (appConfig.taskId != -1) {
            dlog(TAG, "moving taskId=${appConfig.taskId} to freeform display")
            listener.taskId = appConfig.taskId
            val moved = runCatching { taskManager.moveRootTaskToDisplay(appConfig.taskId, displayId) }
                .onFailure { Slog.w(TAG, "Could not move task ${appConfig.taskId} to display $displayId", it) }
                .isSuccess
            if (moved) return true
            listener.taskId = -1
        }
        if (isClosing) return false
        if (appConfig.userId == -100) {
            return LMOFreeformServiceHolder.startPendingIntent(appConfig.pendingIntent, displayId)
        }
        return LMOFreeformServiceHolder.startApp(context, appConfig, displayId)
    }

    private fun startApp() {
        val id = displayId
        if (id == Display.INVALID_DISPLAY) {
            Slog.e(TAG, "cannot startApp: displayId not yet set!")
            return
        }
        workerHandler.post {
            if (isClosing) return@post
            if (!LMOFreeformServiceHolder.startApp(context, appConfig, id)) {
                handler.post { destroy("startApp failed") }
            }
        }
    }

    override fun onDisplayHasSecureWindowOnScreenChanged(displayId: Int, hasSecureWindowOnScreen: Boolean) {
        if (displayId != this.displayId) return;
        dlog(TAG, "onDisplayHasSecureWindowOnScreenChanged: $hasSecureWindowOnScreen")
        handler.post {
            windowParams.flags = if (hasSecureWindowOnScreen) {
                windowParams.flags or WindowManager.LayoutParams.FLAG_SECURE
            } else {
                windowParams.flags and WindowManager.LayoutParams.FLAG_SECURE.inv()
            }
            runCatching { windowManager.updateViewLayout(freeformLayout, windowParams) }
                .onFailure { Slog.e(TAG, "updateViewLayout failed: $it") }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(view: View, event: MotionEvent): Boolean {
        if (displayId == Display.INVALID_DISPLAY) return true
        val newEvent = MotionEvent.obtain(event)
        try {
            // The content is scaled to the view on each axis on its own.
            val scaleX = freeformConfig.freeformWidth.toFloat() / view.width.coerceAtLeast(1)
            val scaleY = freeformConfig.freeformHeight.toFloat() / view.height.coerceAtLeast(1)
            newEvent.transform(Matrix().apply { setScale(scaleX, scaleY) })
            newEvent.setSource(InputDevice.SOURCE_TOUCHSCREEN)
            LMOFreeformServiceHolder.touch(newEvent, displayId)
        } catch (e: RuntimeException) {
            Slog.w(TAG, "Could not forward touch to display $displayId", e)
        } finally {
            newEvent.recycle()
        }
        if (event.actionMasked == MotionEvent.ACTION_UP) onUserInteraction()
        return true
    }

    /**
     * get freeform screen dimen / freeform view dimen
     */
    private fun populateFreeformConfig() {
        measureSize()
        measureScale()
        context.display.getDisplayInfo(defaultDisplayInfo)
        val maxRefreshRate = context.display.supportedModes
            .maxOfOrNull { it.refreshRate } ?: defaultDisplayInfo.refreshRate
        freeformConfig.apply {
            refreshRate = maxRefreshRate
            presentationDeadlineNanos = if (maxRefreshRate > 0f) {
                (1_000_000_000L / maxRefreshRate).toLong()
            } else {
                defaultDisplayInfo.presentationDeadlineNanos
            }
            dlog(TAG, "populateFreeformConfig: $this")
        }
    }

    fun measureSize() {
        val isPortrait = defaultDisplayRotation == Surface.ROTATION_0 ||
                defaultDisplayRotation == Surface.ROTATION_180
        freeformConfig.apply {
            height = (defaultDisplayHeight * (if (isPortrait) 0.4 else 0.7)).roundToInt()
            width = if (isPortrait) {
                (defaultDisplayWidth * 0.7).roundToInt()
            } else {
                // Landscape: increase width by 1.6x while preserving aspect ratio base
                val baseWidth = defaultDisplayHeight * defaultDisplayHeight / defaultDisplayWidth
                (baseWidth * 1.6).roundToInt()
            }
            dlog(TAG, "measureSize: isPortrait=$isPortrait width=$width height=$height")
        }
    }

    fun measureScale() {
        freeformConfig.apply {
            val widthScale = min(defaultDisplayWidth, defaultDisplayHeight) * 1.0f / min(width, height)
            val heightScale = max(defaultDisplayWidth, defaultDisplayHeight) * 1.0f / max(width, height)
            scale = min(widthScale, heightScale)
            freeformWidth = (width * scale).roundToInt()
            freeformHeight = (height * scale).roundToInt()
            dlog(TAG, "measureScale: $scale freeformWidth=$freeformWidth freeformHeight=$freeformHeight")
        }
    }

    /**
     * Called in system handler
     */
    @SuppressLint("WrongConstant")
    private fun addFreeformView(): Boolean {
        dlog(TAG, "addFreeformView")
        freeformView = SurfaceView(context).apply {
            setOnTouchListener(this@FreeformWindow)
            holder.addCallback(this@FreeformWindow)
            // Opaque would show a black layer under the content while it fades.
            holder.setFormat(PixelFormat.TRANSLUCENT)
        }
        if (!createContentSurface()) {
            Slog.e(TAG, "createContentSurface failed")
            return false
        }
        if (!inflateChrome()) return false
        windowParams.apply {
            type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            width = WindowManager.LayoutParams.WRAP_CONTENT
            height = WindowManager.LayoutParams.WRAP_CONTENT
            flags = WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                    WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            privateFlags = privateFlags or
                    WindowManager.LayoutParams.PRIVATE_FLAG_TRUSTED_OVERLAY or
                    WindowManager.LayoutParams.PRIVATE_FLAG_SYSTEM_APPLICATION_OVERLAY
            format = PixelFormat.RGBA_8888
            windowAnimations = android.R.style.Animation_Dialog
        }
        // Set initial positioning based on sidebar position
        setSidebarAwarePosition()
        
        runCatching {
            windowManager.addView(freeformLayout, windowParams)
            isDisplayRequested = true
            LMOFreeformServiceHolder.createDisplay(freeformConfig, appConfig, contentSurface, this)
            FreeformWindowManager.moveToTop(this)
            if (FreeformWindowManager.isHiddenForRecents()) updateHiddenForRecents(true, false)
            handler.postDelayed(clearWindowAnimationsRunnable, ENTER_ANIM_DURATION_MS)
            if (isAwaitingFirstFrame) handler.postDelayed(revealContentRunnable, FIRST_FRAME_TIMEOUT_MS)
            displayManager.registerDisplayListener(displayListener, handler)
            windowManagerInt.registerDisplaySecureContentListener(this)
            windowManagerInt.registerWindowFocusChangeListener(focusChangeListener)
            context.registerReceiver(configReceiver,
                IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED), null, handler)
        }.onFailure {
            Slog.e(TAG, "addView failed: $it")
            return false
        }
        return true
    }

    /**
     * Inflates the window chrome and hosts [freeformView] in it.
     * Called in system handler
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun inflateChrome(): Boolean {
        val tmpFreeformLayout = resourceHolder.getLayout(FREEFORM_LAYOUT) ?: return false
        tmpFreeformLayout.isActivated = isActive
        freeformLayout = tmpFreeformLayout
        freeformRootView = resourceHolder.getLayoutChildViewByTag<FrameLayout>(tmpFreeformLayout, "freeform_root") ?: return false
        veilView = resourceHolder.getLayoutChildViewByTag<FrameLayout>(tmpFreeformLayout, "veilView") ?: return false
        topBarView = resourceHolder.getLayoutChildViewByTag(tmpFreeformLayout, "topBarView") ?: return false
        bottomBarView = resourceHolder.getLayoutChildViewByTag(tmpFreeformLayout, "bottomBarView") ?: return false
        minimizedIconContainer = resourceHolder.getLayoutChildViewByTag(tmpFreeformLayout, "minimizedIconContainer") ?: return false
        minimizedIconImage = resourceHolder.getLayoutChildViewByTag(tmpFreeformLayout, "minimizedIconImage") ?: return false
        val moveTouchListener = MoveTouchListener(this)
        topBarView?.setOnTouchListener(moveTouchListener)
        bottomBarView?.setOnTouchListener(moveTouchListener)
        val appIconView = resourceHolder.getLayoutChildViewByTag<ImageView>(tmpFreeformLayout, "appIcon")
        val packageNameView = resourceHolder.getLayoutChildViewByTag<TextView>(tmpFreeformLayout, "packageName")
        val appChip = resourceHolder.getLayoutChildViewByTag<View>(tmpFreeformLayout, "appChip")
        val appChipArrow = resourceHolder.getLayoutChildViewByTag<View>(tmpFreeformLayout, "appChipArrow")
        val closeView = resourceHolder.getLayoutChildViewByTag<View>(tmpFreeformLayout, "closeView")
        val arrowBack = resourceHolder.getLayoutChildViewByTag<View>(tmpFreeformLayout, "arrowBack")
        val leftScaleView = resourceHolder.getLayoutChildViewByTag<View>(tmpFreeformLayout, "leftScaleView")
        val rightScaleView = resourceHolder.getLayoutChildViewByTag<View>(tmpFreeformLayout, "rightScaleView")
        val veilAppIconView = resourceHolder.getLayoutChildViewByTag<ImageView>(tmpFreeformLayout, "veilAppIcon")
        if (null == closeView || null == leftScaleView || null == rightScaleView
                || null == appChip || null == appChipArrow || null == appIconView || null == packageNameView
                || null == veilAppIconView || null == arrowBack) {
            Slog.e(TAG, "left&leftScale&rightScale view is null")
            destroy("inflateChrome:left&leftScale&rightScale view is null")
            return false
        }
        veilAppIconView.setImageDrawable(appIcon)
        appIconView.setImageDrawable(appIcon)
        packageNameView.text = appPackageName
        closeView.setOnClickListener(LeftViewClickListener(this))
        appChip.setOnTouchListener(moveTouchListener)
        if (isSidebarAllApps()) {
            appChipArrow.visibility = View.GONE
        } else {
            appChip.setOnClickListener { postOnHandler { showAppMenu(appChip) } }
        }
        arrowBack.setOnClickListener(RightViewClickListener(this))
        leftScaleView.setOnTouchListener(ScaleTouchListener(this, false))
        rightScaleView.setOnTouchListener(ScaleTouchListener(this))

        val rootView = freeformRootView ?: return false
        val view = freeformView ?: return false
        rootView.layoutParams = rootView.layoutParams.apply {
            width = freeformConfig.width
            height = freeformConfig.height
        }
        rootView.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        if (freeformConfig.isHangUp) showMinimizedViews(true)
        else if (isAwaitingFirstFrame) veilView?.visibility = View.VISIBLE
        return true
    }

    /**
     * Re-inflates the chrome so it picks up theme, density and font changes.
     * Called in system handler
     */
    private fun recreateChrome() {
        if (isClosing) return
        val layout = freeformLayout ?: return
        val view = freeformView ?: return
        dlog(TAG, "recreateChrome")
        dismissAppMenu(false)
        runCatching { windowManager.removeViewImmediate(layout) }
            .onFailure { Slog.e(TAG, "removeViewImmediate failed: $it") }
        (view.parent as? ViewGroup)?.removeView(view)
        resourceHolder = RemoteResourceHolder(context, FREEFORM_PACKAGE)
        if (!inflateChrome()) {
            destroy("recreateChrome failed", shouldRemoveTask = true)
            return
        }
        runCatching {
            windowManager.addView(freeformLayout, windowParams)
        }.onFailure {
            Slog.e(TAG, "addView failed: $it")
            destroy("recreateChrome:addView failed", shouldRemoveTask = true)
            return
        }
        if (freeformConfig.isHangUp) toMinimizedIcon()
        if (isHiddenForRecents) {
            freeformLayout?.apply {
                alpha = 0f
                visibility = View.INVISIBLE
            }
        }
    }

    /** Highlights the frame of the front window. */
    fun setActive(active: Boolean) {
        handler.post {
            if (isActive == active) return@post
            isActive = active
            freeformLayout?.isActivated = active
        }
    }

    fun setHiddenForRecents(hidden: Boolean) {
        handler.post { updateHiddenForRecents(hidden, true) }
    }

    /**
     * Fades the window out while recents is shown and lets touches through to it.
     * Called in system handler
     */
    private fun updateHiddenForRecents(hidden: Boolean, animate: Boolean) {
        if (isClosing || isViewRemoved || isHiddenForRecents == hidden) return
        val layout = freeformLayout ?: return
        isHiddenForRecents = hidden
        if (hidden) dismissAppMenu()
        windowParams.flags = if (hidden) {
            windowParams.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            windowParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        runCatching { windowManager.updateViewLayout(layout, windowParams) }
            .onFailure { Slog.w(TAG, "updateViewLayout failed: $it") }
        layout.animate().cancel()
        if (!hidden) layout.visibility = View.VISIBLE
        layout.animate()
            .alpha(if (hidden) 0f else 1f)
            .setDuration(if (animate) RECENTS_FADE_DURATION_MS else 0)
            .setInterpolator(RECENTS_FADE_INTERPOLATOR)
            .setUpdateListener { setContentAlpha(layout.alpha) }
            .withEndAction { if (isHiddenForRecents) layout.visibility = View.INVISIBLE }
            .start()
    }

    /**
     * Raises the window above the other freeform windows once the user interacted with it.
     * Window manager can only restack overlays by adding them again.
     * Called in system handler
     */
    fun onUserInteraction() {
        if (isClosing || isViewRemoved) return
        if (!FreeformWindowManager.moveToTop(this)) return
        val layout = freeformLayout ?: return
        dlog(TAG, "bring ${getFreeformId()} to front")
        handler.removeCallbacks(clearWindowAnimationsRunnable)
        clearWindowAnimationsRunnable.run()
        val removed = runCatching { windowManager.removeViewImmediate(layout) }
            .onFailure { Slog.e(TAG, "removeViewImmediate failed: $it") }
            .isSuccess
        if (!removed) return
        runCatching {
            windowManager.addView(layout, windowParams)
        }.onFailure {
            Slog.e(TAG, "addView failed: $it")
            isViewRemoved = true
            destroy("onUserInteraction:addView failed", shouldRemoveTask = true)
        }
    }

    /**
     * The task went away without closing the window, e.g. the app finished or it was removed
     * from recents. Animate the window out like a closing one instead of dropping it.
     */
    fun onTaskRemoved() {
        handler.post {
            if (isRestarting) return@post
            if (isClosing) {
                destroy("onTaskRemoved", shouldRemoveTask = true)
                return@post
            }
            isTaskRemoved = true
            close()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showMinimizedViews(minimized: Boolean) {
        val chromeVisibility = if (minimized) View.GONE else View.VISIBLE
        topBarView?.visibility = chromeVisibility
        bottomBarView?.visibility = chromeVisibility
        freeformRootView?.visibility = chromeVisibility
        if (minimized) veilView?.visibility = View.GONE
        minimizedIconContainer?.apply {
            visibility = if (minimized) View.VISIBLE else View.GONE
            setOnTouchListener(if (minimized) MinimizedIconTouchListener(this@FreeformWindow) else null)
        }
    }

    /**
     * Called in system handler
     */
    @SuppressLint("ClickableViewAccessibility")
    fun handleHangUp() {
        val rootView = freeformRootView ?: return
        val layout = freeformLayout ?: return
        val view = freeformView ?: return

        dlog(TAG, "handleHangUp isHangUp=${freeformConfig.isHangUp}")
        cancelPositionSprings()
        dismissAppMenu()
        if (freeformConfig.isHangUp) {
            freeformConfig.apply {
                inHangUpX = windowParams.x
                inHangUpY = windowParams.y
            }
            windowParams.apply {
                x = freeformConfig.notInHangUpX
                y = freeformConfig.notInHangUpY
                width = WindowManager.LayoutParams.WRAP_CONTENT
                height = WindowManager.LayoutParams.WRAP_CONTENT
                flags = flags or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            }
            rootView.layoutParams = rootView.layoutParams.apply {
                width = freeformConfig.width
                height = freeformConfig.height
            }
            windowManager.updateViewLayout(layout, windowParams)
            showMinimizedViews(false)
            freeformConfig.isHangUp = false
            view.setOnTouchListener(this)
        } else {
            freeformConfig.apply {
                notInHangUpX = windowParams.x
                notInHangUpY = windowParams.y
            }
            showMinimizedViews(true)
            windowParams.flags = windowParams.flags and
                    WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM.inv()
            freeformConfig.isHangUp = true
            toMinimizedIcon()
        }
    }

    /**
     * Called in system handler
     */
    fun toMinimizedIcon() {
        val layout = freeformLayout ?: return
        val containerWidth = MINIMIZED_CONTAINER_WIDTH_DP.dpToPx(context).roundToInt()
        val containerHeight = MINIMIZED_CONTAINER_HEIGHT_DP.dpToPx(context).roundToInt()
        val peekOffset = MINIMIZED_PEEK_OFFSET_DP.dpToPx(context).roundToInt()
        minimizedIconImage?.setImageDrawable(appIcon ?: context.packageManager.defaultActivityIcon)
        windowParams.apply {
            width = containerWidth
            height = containerHeight
            x = if (freeformConfig.inHangUpX != -1) freeformConfig.inHangUpX
                else defaultDisplayWidth / 2 - containerWidth / 2 + peekOffset
            y = if (freeformConfig.inHangUpY != -1) freeformConfig.inHangUpY
                else (-defaultDisplayHeight / 2 * 0.7).roundToInt()
        }
        runCatching { windowManager.updateViewLayout(layout, windowParams) }
            .onFailure { Slog.e(TAG, "$it") }
    }

    /**
     * Called in uiHandler
     */
    fun makeSureFreeformInScreen() {
        val rootView = freeformRootView ?: return
        if (freeformConfig.isHangUp) return

        val maxWidth = defaultDisplayWidth
        val maxHeight = (defaultDisplayHeight * 0.9).roundToInt()
        if (rootView.layoutParams.width > maxWidth || rootView.layoutParams.height > maxHeight) {
            rootView.layoutParams = rootView.layoutParams.apply {
                width = min(rootView.width, maxWidth)
                height = min(rootView.height, maxHeight)
            }
        }
        val x = windowParams.x.coerceIn(-(defaultDisplayWidth / 2), defaultDisplayWidth / 2)
        val y = windowParams.y.coerceIn(-(defaultDisplayHeight / 2), defaultDisplayHeight / 2)
        if (x != windowParams.x) xSpring.animateToFinalPosition(x.toFloat())
        if (y != windowParams.y) ySpring.animateToFinalPosition(y.toFloat())
    }

    /**
     * Called in system handler
     */
    fun cancelPositionSprings() {
        xSpring.cancel()
        ySpring.cancel()
    }

    private fun positionSpring(moveX: Boolean) = SpringAnimation(this,
        object : FloatProperty<FreeformWindow>(if (moveX) "x" else "y") {
            override fun setValue(window: FreeformWindow, value: Float) {
                val layout = freeformLayout ?: return
                if (isClosing || isViewRemoved) return
                if (moveX) windowParams.x = value.roundToInt() else windowParams.y = value.roundToInt()
                runCatching { windowManager.updateViewLayout(layout, windowParams) }
            }

            override fun get(window: FreeformWindow): Float =
                (if (moveX) windowParams.x else windowParams.y).toFloat()
        }).apply {
            setSpring(SpringForce()
                .setStiffness(POSITION_SPRING_STIFFNESS)
                .setDampingRatio(POSITION_SPRING_DAMPING))
        }

    fun resizeFreeformDisplay() {
        workerHandler.post {
            LMOFreeformServiceHolder.resizeFreeform(
                this@FreeformWindow,
                freeformConfig.freeformWidth,
                freeformConfig.freeformHeight,
                freeformConfig.densityDpi
            )
            val width = freeformConfig.freeformWidth
            val height = freeformConfig.freeformHeight
            handler.post { updateContentBufferSize(width, height) }
        }
    }

    /**
     * Change freeform orientation
     * Called in system handler
     */
    fun changeOrientation() {
        val rootView = freeformRootView ?: return
        if (freeformConfig.isHangUp) return

        rootView.layoutParams = rootView.layoutParams.apply {
            width = freeformConfig.width
            height = freeformConfig.height
        }
    }

    /**
     * Called in system handler
     */
    private fun showAppMenu(anchor: View) {
        if (isClosing || isViewRemoved || freeformConfig.isHangUp) return
        dismissAppMenu(false)
        appMenu = FreeformMenu(this, resourceHolder).also { it.show(anchor) }
    }

    /**
     * Called in system handler
     */
    private fun dismissAppMenu(animate: Boolean = true) {
        appMenu?.dismiss(animate)
        appMenu = null
    }

    /** Moves the task to the default display, which closes the window. */
    fun maximize() {
        val taskId = freeformTaskStackListener?.taskId ?: -1
        if (taskId == -1) {
            Slog.e(TAG, "taskId is -1, cannot move")
            return
        }
        postOnWorkerHandler {
            runCatching {
                SystemServiceHolder.activityTaskManager.moveRootTaskToDisplay(taskId, Display.DEFAULT_DISPLAY)
            }.onFailure { Slog.e(TAG, "moveRootTaskToDisplay failed: $it") }
        }
    }

    /** Whether a screenshot may show the content, which a secure window does not allow. */
    fun canTakeScreenshot() =
        windowParams.flags and WindowManager.LayoutParams.FLAG_SECURE == 0

    /**
     * Hands the content of the window to the screenshot UI of SystemUI.
     * Called in system handler
     */
    fun takeScreenshot() {
        if (isClosing || !canTakeScreenshot()) return
        val sc = contentSurfaceControl ?: return
        val view = freeformView ?: return
        val location = IntArray(2).also { view.getLocationOnScreen(it) }
        val bounds = Rect(location[0], location[1],
            location[0] + view.width, location[1] + view.height)
        val taskId = freeformTaskStackListener?.taskId ?: -1
        val userId = if (appConfig.userId >= 0) appConfig.userId else ActivityManager.getCurrentUser()
        val topComponent = if (appConfig.activityName.isEmpty()) null
            else ComponentName(appConfig.packageName, appConfig.activityName)
        postOnWorkerHandler {
            if (!sc.isValid) return@postOnWorkerHandler
            val bitmap = runCatching {
                ScreenCaptureInternal.captureLayers(
                    ScreenCaptureInternal.LayerCaptureArgs.Builder(sc)
                        .setChildrenOnly(false)
                        .build()
                )?.asBitmap()?.let {
                    // SystemUI receives the image as a HardwareBuffer.
                    if (it.config == Bitmap.Config.HARDWARE) it
                    else it.copy(Bitmap.Config.HARDWARE, false)
                }
            }.onFailure { Slog.e(TAG, "captureLayers failed: $it") }.getOrNull()
            if (bitmap == null) return@postOnWorkerHandler
            val request = ScreenshotRequest.Builder(
                WindowManager.TAKE_SCREENSHOT_PROVIDED_IMAGE,
                WindowManager.ScreenshotSource.SCREENSHOT_OTHER)
                .setTopComponent(topComponent)
                .setTaskId(taskId)
                .setUserId(userId)
                .setBitmap(bitmap)
                .setBoundsOnScreen(bounds)
                .setInsets(Insets.NONE)
                .build()
            runCatching { screenshotHelper.takeScreenshot(request, workerHandler, null) }
                .onFailure { Slog.e(TAG, "takeScreenshot failed: $it") }
        }
    }

    /** Opens the app info page of the app in a window of its own. */
    fun openAppInfo() {
        val userId = if (appConfig.userId >= 0) appConfig.userId else ActivityManager.getCurrentUser()
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", appConfig.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        val settingsPackage = context.packageManager
            .resolveActivityAsUser(intent, 0, userId)?.activityInfo?.packageName
        if (settingsPackage == null) {
            Slog.e(TAG, "openAppInfo: no app info activity")
            return
        }
        val pendingIntent = PendingIntent.getActivityAsUser(context, 0, intent,
            PendingIntent.FLAG_IMMUTABLE, null, UserHandle.of(userId))
        FreeformWindowManager.addWindow(handler, context, settingsPackage, "", -100, -1,
            pendingIntent, freeformConfig.width, freeformConfig.height, freeformConfig.densityDpi)
    }

    /** Whether the app can be launched again, which a pending intent might not allow. */
    fun canRestartApp() = appConfig.userId != -100

    /**
     * Force stops the app and launches it again in this window, behind the veil.
     * Called in system handler
     */
    fun restartApp() {
        if (isClosing || isRestarting || !canRestartApp()) return
        isRestarting = true
        handler.removeCallbacks(revealContentRunnable)
        contentBufferQueue?.clearSyncTransaction()
        isAwaitingFirstFrame = true
        if (!freeformConfig.isHangUp) {
            veilView?.apply {
                animate().cancel()
                alpha = 1f
                visibility = View.VISIBLE
            }
        }
        forceStopApp(removeTask = true) { relaunchApp() }
    }

    /**
     * Called in system handler
     */
    private fun relaunchApp() {
        if (!isRestarting || isClosing) return
        isRestarting = false
        isRelaunching = true
        freeformTaskStackListener?.taskId = -1
        awaitFirstFrame()
        handler.postDelayed(revealContentRunnable, FIRST_FRAME_TIMEOUT_MS)
        startApp()
    }

    /**
     * Force stops the app and closes the window, which removes the task the app left empty
     * instead of sending it home.
     * Called in system handler
     */
    fun forceCloseApp() {
        if (isClosing || isRestarting) return
        isTaskRemoved = true
        forceStopApp(removeTask = false)
        close()
    }

    /**
     * Force stopping finishes the activities of the app but leaves its task on this display.
     */
    private fun forceStopApp(removeTask: Boolean, onStopped: (() -> Unit)? = null) {
        val userId = if (appConfig.userId >= 0) appConfig.userId else UserHandle.USER_CURRENT
        val taskId = freeformTaskStackListener?.taskId ?: -1
        postOnWorkerHandler {
            runCatching {
                SystemServiceHolder.activityManager.forceStopPackage(appConfig.packageName, userId)
            }.onFailure { Slog.e(TAG, "forceStopPackage failed: $it") }
            if (removeTask && taskId != -1) {
                runCatching { SystemServiceHolder.activityTaskManager.removeTask(taskId) }
                    .onFailure { Slog.e(TAG, "removeTask failed: $it") }
            }
            onStopped?.let { handler.post(it) }
        }
    }

    private fun isSidebarAllApps() =
        appConfig.packageName == SIDEBAR_PACKAGE && appConfig.activityName == ALL_APP_ACTIVITY

    fun getFreeformId(): String {
        return "${appConfig.packageName},${appConfig.activityName},${appConfig.userId}"
    }

    fun postOnHandler(action: FreeformWindow.() -> Unit) {
        handler.post { action() }
    }

    fun postOnWorkerHandler(action: FreeformWindow.() -> Unit) {
        workerHandler.post { action() }
    }

    /**
     * Animates the whole window out before sending the task home, so the app content does not
     * disappear ahead of its frame. The launcher closes it into its app icon or the Dynamic Bar
     * island like any app going home, otherwise it scales and fades out in place.
     */
    fun close() {
        dlog(TAG, "close()")
        handler.post {
            if (isClosing) return@post
            isClosing = true
            isRestarting = false
            cancelPositionSprings()
            dismissAppMenu()
            val layout = freeformLayout
            if (layout == null || !layout.isAttachedToWindow) {
                finishCloseRunnable.run()
                return@post
            }
            if (!startLeashCloseAnimation(layout)) playCloseAnimation(layout)
        }
    }

    /**
     * Animates the views in place, for when the window cannot be put under a leash.
     * Called in system handler
     */
    private fun playCloseAnimation(layout: View) {
        // In case the animation never ends, e.g. the view gets detached meanwhile.
        handler.postDelayed(finishCloseRunnable, CLOSE_ANIM_DURATION_MS * 2)
        layout.animate().cancel()
        layout.animate()
            .scaleX(CLOSE_ANIM_SCALE)
            .scaleY(CLOSE_ANIM_SCALE)
            .alpha(0f)
            .setDuration(CLOSE_ANIM_DURATION_MS)
            .setInterpolator(CLOSE_ANIM_INTERPOLATOR)
            .setUpdateListener { setContentAlpha(layout.alpha) }
            .withEndAction {
                handler.removeCallbacks(finishCloseRunnable)
                finishCloseRunnable.run()
            }
            .start()
    }

    /**
     * Puts the window under a leash and lets the launcher close it like an app going home, or
     * scales and fades the leash itself. Animating the leash moves the frame and the app content
     * together, while animating the views lets the content surface lag behind its frame.
     * Called in system handler
     */
    private fun startLeashCloseAnimation(layout: View): Boolean {
        val windowToken = layout.windowToken ?: return false
        lateinit var leashAnimator: LMOFreeformWindowAnimator
        var localAnimator: ValueAnimator? = null
        var done = false

        // Remove the window while the leash still hides it, then hand the leash back.
        fun finishClose() {
            if (done) return
            done = true
            localAnimator?.cancel()
            finishCloseRunnable.run()
            leashAnimator.finish(true /* hideWindow */)
        }
        val finishTimeout = Runnable { finishClose() }

        val location = IntArray(2)
        layout.getLocationOnScreen(location)
        val bounds = Rect(location[0], location[1],
            location[0] + layout.width, location[1] + layout.height)

        fun animateLocally() {
            if (done || localAnimator != null) return
            handler.removeCallbacks(finishTimeout)
            handler.postDelayed(finishTimeout, HOME_CLOSE_FINISH_TIMEOUT_MS)
            val leash = leashAnimator.leash
            val centerX = bounds.exactCenterX()
            val centerY = bounds.exactCenterY()
            val t = SurfaceControl.Transaction()
            localAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = CLOSE_ANIM_DURATION_MS
                interpolator = CLOSE_ANIM_INTERPOLATOR
                addUpdateListener {
                    if (done || !leash.isValid) return@addUpdateListener
                    val progress = it.animatedValue as Float
                    val scale = 1f + (CLOSE_ANIM_SCALE - 1f) * progress
                    t.setMatrix(leash, scale, 0f, 0f, scale)
                        .setPosition(leash, centerX * (1f - scale), centerY * (1f - scale))
                        .setAlpha(leash, 1f - progress)
                        .apply()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        handler.removeCallbacks(finishTimeout)
                        finishClose()
                    }
                })
                start()
            }
        }
        val startTimeout = Runnable { animateLocally() }

        // Removing the window must not play an exit animation, which would take over the leash
        // and bring the window back after it was animated away.
        windowParams.windowAnimations = 0
        runCatching { windowManager.updateViewLayout(layout, windowParams) }
            .onFailure { Slog.w(TAG, "updateViewLayout failed: $it") }

        leashAnimator = LMOFreeformWindowAnimator.start(windowToken) {
            handler.post {
                handler.removeCallbacks(startTimeout)
                handler.removeCallbacks(finishTimeout)
                finishClose()
            }
        } ?: return false

        val animator = FreeformCloseAnimation.animator
        if (animator == null) {
            animateLocally()
            return true
        }
        val cornerRadius = (if (freeformConfig.isHangUp) MINIMIZED_CORNER_RADIUS_DP
            else WINDOW_CORNER_RADIUS_DP).dpToPx(context)
        val callback = object : ILMOFreeformCloseCallback.Stub() {
            override fun onAnimationStarted(started: Boolean) {
                handler.post {
                    handler.removeCallbacks(startTimeout)
                    if (started) {
                        handler.postDelayed(finishTimeout, HOME_CLOSE_FINISH_TIMEOUT_MS)
                    } else {
                        animateLocally()
                    }
                }
            }

            override fun onAnimationFinished() {
                handler.post {
                    handler.removeCallbacks(finishTimeout)
                    finishClose()
                }
            }
        }
        handler.postDelayed(startTimeout, HOME_CLOSE_START_TIMEOUT_MS)
        runCatching {
            animator.animateClose(appConfig.packageName, appConfig.userId,
                leashAnimator.leash, bounds, cornerRadius, callback)
        }.onFailure {
            Slog.w(TAG, "animateClose failed: $it")
            handler.removeCallbacks(startTimeout)
            animateLocally()
        }
        return true
    }

    /**
     * Sends the task behind home on the default display, so closing the window works like
     * going home and keeps the app in recents instead of removing it.
     */
    private fun moveTaskHome() {
        val taskId = freeformTaskStackListener?.taskId ?: -1
        if (taskId == -1) {
            removeTask()
            return
        }
        workerHandler.post {
            runCatching {
                SystemServiceHolder.activityTaskManager.moveRootTaskToDisplayOnTopOrBottom(
                    taskId, Display.DEFAULT_DISPLAY, false /* onTop */)
            }.onSuccess {
                handler.post {
                    if (!isInitialized) return@post
                    isTaskMovedHome = true
                    handler.removeCallbacks(destroyRunnable)
                    handler.postDelayed(destroyRunnable, WINDOW_DESTROY_WAIT_MS)
                }
            }.onFailure { exception ->
                Slog.e(TAG, "moveTaskHome failed, removing task: ", exception)
                removeTask()
            }
        }
    }

    private fun removeTask() {
        workerHandler.post {
            runCatching {
                SystemServiceHolder.activityTaskManager.removeTask(freeformTaskStackListener!!.taskId)
                handler.removeCallbacks(destroyRunnable)
                handler.postDelayed(destroyRunnable, WINDOW_DESTROY_WAIT_MS)
            }.onFailure { exception ->
                Slog.e(TAG, "removeTask failed: ", exception)
                handler.post { destroy("window.close() fallback") }
            }
        }
    }

    fun removeView(runDestroy: Boolean = true) {
        dlog(TAG, "removeView($runDestroy)")
        handler.removeCallbacks(destroyRunnable)
        handler.post { removeViewNow() }

        // wait for onTaskRemoved(), but take it into our own hands in case its never triggered.
        if (runDestroy)
            handler.postDelayed(destroyRunnable, WINDOW_DESTROY_WAIT_MS)
    }

    /**
     * Called in system handler
     */
    private fun removeViewNow() {
        if (isViewRemoved) return
        val layout = freeformLayout ?: return
        runCatching {
            windowManager.removeViewImmediate(layout)
            isViewRemoved = true
            dlog(TAG, "removeView success")
        }.onFailure { exception ->
            Slog.e(TAG, "removeView failed $exception")
        }
    }

    @JvmOverloads
    fun destroy(
        callReason: String,
        shouldRemoveTask: Boolean = false,
        delayDisplayRelease: Boolean = false,
    ) {
        Slog.i(TAG, "destroy ${getFreeformId()}, displayId=$displayId callReason: $callReason")
        
        if (!isInitialized) {
            Slog.w(TAG, "destroy called on uninitialized window")
            workerThread.quitSafely()
            // Once requested, the display owns the content until releaseDisplayRunnable.
            if (!isDisplayRequested) handler.post { releaseContentSurface() }
            return
        }
        
        handler.removeCallbacks(destroyRunnable)
        handler.post { dismissAppMenu(false) }
        
        // After the worker thread registered it.
        freeformTaskStackListener?.let { listener ->
            workerHandler.post {
                runCatching { SystemServiceHolder.activityTaskManager.unregisterTaskStackListener(listener) }
                    .onFailure { Slog.w(TAG, "Could not unregister the freeform task listener", it) }
            }
        }
        
        displayManager.unregisterDisplayListener(displayListener)
        runCatching { context.unregisterReceiver(configReceiver) }
        
        FreeformWindowManager.removeWindow(getFreeformId())
        windowManagerInt.unregisterDisplaySecureContentListener(this)
        windowManagerInt.unregisterWindowFocusChangeListener(focusChangeListener)
        // The task leaving this display still hangs from its hierarchy until the transition ends.
        workerHandler.removeCallbacks(releaseDisplayRunnable)
        workerHandler.postDelayed(releaseDisplayRunnable,
            if (delayDisplayRelease) DISPLAY_RELEASE_DELAY_MS else 0)
        
        freeformTaskStackListener?.taskId?.let {
            if (it != -1 && shouldRemoveTask) {
                Slog.i(TAG, "destroy: remove taskId $it again")
                runCatching { SystemServiceHolder.activityTaskManager.removeTask(it) }
            }
        }
        
        isInitialized = false
    }
    
    private fun extractPackageInfo() {
        try {
            val pm = context.packageManager
            val ai = pm.getApplicationInfo(appConfig.packageName, 0)
            appPackageName = pm.getApplicationLabel(ai).toString()
            appIcon = pm.getApplicationIcon(ai)
        } catch (e: Exception) {
            Slog.e(TAG, "Failed to retrieve app info: ${e.message}")
            appPackageName = ""
            appIcon = null
        }
    }
    
    private fun setSidebarAwarePosition() {
        val isLandscape = defaultDisplayWidth > defaultDisplayHeight
        val windowWidth = freeformConfig.width
        val margin = 80 // pixels from edge
        
        windowParams.apply {
            if (isLandscape) {
                // Landscape: position on left side of screen
                x = -(defaultDisplayWidth / 2) + (windowWidth / 2) + margin
                y = 0 // center vertically
            } else {
                // Portrait: center on screen
                x = 0 // center horizontally
                y = -(defaultDisplayHeight / 8) // slightly above center
            }
        }
        
        val mode = if (isLandscape) "landscape (left side)" else "portrait (center)"
        dlog(TAG, "Orientation-aware positioning: $mode, windowX=${windowParams.x}, windowY=${windowParams.y}, screenSize=${defaultDisplayWidth}x${defaultDisplayHeight}")
    }
    
    private fun setDefaultPosition() {
        // Use the same left side positioning as default
        setSidebarAwarePosition()
    }
}
