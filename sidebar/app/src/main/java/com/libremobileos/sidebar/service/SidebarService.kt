package com.libremobileos.sidebar.service

import android.annotation.SuppressLint
import android.app.IActivityManager
import android.app.Service
import android.app.UserSwitchObserver
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Handler
import android.os.IBinder
import android.os.ServiceManager
import android.os.UserHandle
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.Toast
import androidx.appcompat.content.res.AppCompatResources
import com.android.internal.policy.SystemBarUtils
import com.libremobileos.sidebar.R
import com.libremobileos.sidebar.app.SidebarApplication
import com.libremobileos.sidebar.ui.theme.SidebarMotion
import com.libremobileos.sidebar.ui.theme.SidebarMotion.animateTo
import com.libremobileos.sidebar.utils.Logger

class SidebarService : Service(), SharedPreferences.OnSharedPreferenceChangeListener,
    GestureListener.Callback {
    private val logger = Logger(TAG)
    private lateinit var viewModel: ServiceViewModel
    private lateinit var windowManager: WindowManager
    private lateinit var iActivityManager: IActivityManager
    private lateinit var sharedPrefs: SharedPreferences
    private var userId = 0
    private var serviceStarted = false
    private var showSideline = false
    private var isShowingSidebar = false
    private var isShowingSideline = false
    private var sidelinePositionX = 0
    private var sidelinePositionY = 0
    private var screenWidth = 0
    private var screenHeight = 0
    private val layoutParams = LayoutParams()
    private val handler = Handler()
    private val sidelineSpring by lazy { SidebarMotion.translationXSpring(sideLineView) }
    private val sideLineView by lazy {
        val gestureManager = MGestureManager(this@SidebarService, GestureListener(this@SidebarService))
        View(this).apply {
            background = AppCompatResources.getDrawable(this@SidebarService, R.drawable.ic_line)
            setOnTouchListener { _, event ->
                gestureManager.onTouchEvent(event)
                true
            }
        }
    }

    private var sidebarView: SidebarView? = null

    private val userSwitchObserver = object : UserSwitchObserver() {
        override fun onUserSwitchComplete(newUserId: Int) {
            logger.d("onUserSwitchComplete($userId)")
            if (!showSideline) return
            if (newUserId != userId) {
                removeView()
            } else {
                showView()
            }
        }
    }

    private var isGameSpaceActive = false

    private val isPortrait: Boolean
        get() = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    private val offset: Int
        get() = if (isPortrait) OFFSET_PORTRAIT else OFFSET_LANDSCAPE

    companion object {
        private const val TAG = "SidebarService"
        private const val SIDELINE_WIDTH = 100
        //侧边条移动时的宽度
        private const val SIDELINE_MOVE_WIDTH = 200
        private const val DEFAULT_SIDELINE_HEIGHT = 200
        private const val OFFSET_PORTRAIT = 20
        private const val OFFSET_LANDSCAPE = 0

        const val SLIDER_TRANSPARENCY = "slider_transparency"
        const val SLIDER_LENGTH = "slider_length"
        const val SLIDER_WIDTH = "slider_width"
        const val SIDEBAR_COLUMNS = "sidebar_columns"
        const val SIDEBAR_ICON_SIZE = "sidebar_icon_size"
        const val SIDEBAR_ICON_PADDING = "sidebar_icon_padding"
        const val SIDEBAR_COLUMN_SPACING = "sidebar_column_spacing"
        const val SIDEBAR_CORNER_RADIUS = "sidebar_corner_radius"
        const val SIDEBAR_BACKGROUND_TRANSPARENCY = "sidebar_background_transparency"
        const val SIDEBAR_SHOW_SHADOW = "sidebar_show_shadow"
        const val SIDEBAR_TAP_TO_OPEN = "sidebar_tap_to_open"
        const val SIDEBAR_SWIPE_TO_OPEN = "sidebar_swipe_to_open"
        const val SIDEBAR_HIDE_ON_GAMESPACE = "sidebar_hide_on_gamespace"
        const val ACTION_GAME_START = "io.chaldeaprjkt.gamespace.action.GAME_START"
        const val ACTION_GAME_STOP = "io.chaldeaprjkt.gamespace.action.GAME_STOP"

        //是否展示侧边条
        const val SIDELINE = "sideline"
        const val SIDELINE_POSITION_X = "sideline_position_x"
        const val SIDELINE_POSITION_Y_PORTRAIT = "sideline_position_y_portrait"
        const val SIDELINE_POSITION_Y_LANDSCAPE = "sideline_position_y_landscape"
    }

    override fun onBind(intent: Intent): IBinder? {
        return null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (serviceStarted) {
            handleAction(intent?.action)
            return START_STICKY
        }

        userId = UserHandle.myUserId()
        if (userId != 0) {
            logger.d("not starting for non-system user $userId")
            stopSelf()
            return START_STICKY // this is just to skip the rest of the code
        }

        logger.d("starting service for user $userId")
        viewModel = ServiceViewModel(application)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        iActivityManager = IActivityManager.Stub.asInterface(ServiceManager.getService(Context.ACTIVITY_SERVICE))
        screenWidth = resources.displayMetrics.widthPixels
        screenHeight = resources.displayMetrics.heightPixels
        sharedPrefs = application.applicationContext.getSharedPreferences(SidebarApplication.CONFIG, Context.MODE_PRIVATE)
        sharedPrefs.registerOnSharedPreferenceChangeListener(this)
        iActivityManager.registerUserSwitchObserver(userSwitchObserver, TAG)
        
        serviceStarted = true
        handleAction(intent?.action)

        isShowingSidebar = false
        showSideline = sharedPrefs.getBoolean(SIDELINE, false)
        val autoEnabled = sharedPrefs.getBoolean(SidebarMonitorService.KEY_AUTO_ENABLED_TEMP, false)
        val shouldShow = showSideline || autoEnabled
        
        logger.d("screenWidth=$screenWidth screenHeight=$screenHeight showSideline=$showSideline autoEnabled=$autoEnabled")
        if (shouldShow) showView()
        return START_STICKY
    }

    private fun handleAction(action: String?) {
        when (action) {
            ACTION_GAME_START -> {
                logger.d("onStartCommand: GameSpace started")
                isGameSpaceActive = true
                updateSidebarVisibility()
            }
            ACTION_GAME_STOP -> {
                logger.d("onStartCommand: GameSpace stopped")
                isGameSpaceActive = false
                updateSidebarVisibility()
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        val newWidth = resources.displayMetrics.widthPixels
        val newHeight = resources.displayMetrics.heightPixels
        if (newWidth == screenWidth && newHeight == screenHeight) {
            return
        }
        screenWidth = newWidth
        screenHeight = newHeight
        logger.d("onConfigChanged: screenWidth=$screenWidth height=$screenHeight" +
                " isShowingSideline=$isShowingSideline isShowingSidebar=$isShowingSidebar")

        val masterEnabled = sharedPrefs.getBoolean(SIDELINE, false)
        val autoEnabled = sharedPrefs.getBoolean(SidebarMonitorService.KEY_AUTO_ENABLED_TEMP, false)
        val shouldShow = masterEnabled || autoEnabled
        
        if (shouldShow && isShowingSideline) {
            updateSidelinePosition()
        }
        if (isShowingSidebar) {
            sidebarView?.updateSidebarPosition()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!serviceStarted) return
        sharedPrefs.unregisterOnSharedPreferenceChangeListener(this)
        iActivityManager.unregisterUserSwitchObserver(userSwitchObserver)
        removeView()
        viewModel.destroy()
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences, key: String?) {
        when (key) {
            SIDELINE -> {
                showSideline = sharedPrefs.getBoolean(SIDELINE, false)
                val autoEnabled = sharedPrefs.getBoolean(SidebarMonitorService.KEY_AUTO_ENABLED_TEMP, false)
                val shouldShow = showSideline || autoEnabled
                
                if (shouldShow) {
                    showView()
                } else {
                    removeView()
                }
            }
            SidebarMonitorService.KEY_AUTO_ENABLED_TEMP -> {
                val masterEnabled = sharedPrefs.getBoolean(SIDELINE, false)
                val autoEnabled = sharedPrefs.getBoolean(SidebarMonitorService.KEY_AUTO_ENABLED_TEMP, false)
                val shouldShow = masterEnabled || autoEnabled
                
                if (shouldShow) {
                    showView()
                } else {
                    removeView()
                }
            }
            SLIDER_TRANSPARENCY -> {
                if (isShowingSideline) {
                    val transparency = sharedPrefs.getFloat(SLIDER_TRANSPARENCY, 1.0f)
                    sideLineView.alpha = transparency
                }
            }
            SLIDER_LENGTH, SLIDER_WIDTH, SIDELINE_POSITION_X -> {
                if (isShowingSideline) {
                    layoutParams.width = getSliderWidth()
                    layoutParams.height = getSliderLength()
                    updateSidelinePosition()
                    updateViewLayout()
                }
            }
            SIDEBAR_COLUMNS, SIDEBAR_ICON_SIZE, SIDEBAR_ICON_PADDING, SIDEBAR_COLUMN_SPACING, SIDEBAR_CORNER_RADIUS, SIDEBAR_BACKGROUND_TRANSPARENCY, SIDEBAR_SHOW_SHADOW -> {
                logger.d("Sidebar appearance setting changed: $key")
            }
            SIDEBAR_HIDE_ON_GAMESPACE -> {
                updateSidebarVisibility()
            }
        }
    }

    override fun showSidebar() {
        logger.d("showSidebar")
        if (isShowingSidebar) return
        sidebarView = createView().apply { showView() }
        isShowingSidebar = true
        animateHideSideline()
    }

    override fun onSwipeToOpen() {
        if (sharedPrefs.getBoolean(SIDEBAR_SWIPE_TO_OPEN, true)) {
            logger.d("onSwipeToOpen: showing sidebar")
            showSidebar()
        }
    }

    override fun beginMoveSideline() {
        logger.d("beginMoveSideline")
        layoutParams.apply {
            width = SIDELINE_MOVE_WIDTH
        }
        updateViewLayout()
    }

    /**
     * @param xChanged x轴变化
     * @param yChanged y轴变化
     * @param positionX 触摸的x轴绝对位置。用来判断是否需要变化侧边条展示位置
     * @param positionY 触摸的y轴绝对位置
     */
    override fun moveSideline(xChanged: Int, yChanged: Int, positionX: Int, positionY: Int) {
        logger.d("moveSideline xChanged=$xChanged yChanged=$yChanged x=$positionX y=$positionY")
        sidelinePositionX = if (positionX > screenWidth / 2) 1 else -1
        layoutParams.apply {
            x = sidelinePositionX * (screenWidth / 2 - offset)
            y = layoutParams.y + yChanged
        }
        updateViewLayout()
    }

    override fun endMoveSideline() {
        logger.d("endMoveSideline")
        layoutParams.apply {
            width = getSliderWidth()
            y = constrainY(y)
        }
        updateViewLayout()
        setIntSp(SIDELINE_POSITION_X, sidelinePositionX)
        if (isPortrait) {
            setIntSp(SIDELINE_POSITION_Y_PORTRAIT, layoutParams.y)
        } else {
            setIntSp(SIDELINE_POSITION_Y_LANDSCAPE, layoutParams.y)
        }
    }

    override fun onSingleTapUp() {
        if (sharedPrefs.getBoolean(SIDEBAR_TAP_TO_OPEN, false)) {
            logger.d("onSingleTapUp: showing sidebar")
            showSidebar()
        }
    }

    private fun constrainY(y: Int): Int {
        // Avoid moving sideline into statusbar or navbar region
        val sbHeight = SystemBarUtils.getStatusBarHeight(this)
        val navbarHeight = if (isPortrait) {
            resources.getDimensionPixelSize(com.android.internal.R.dimen.navigation_bar_height)
        } else 0

        val half = getSliderLength() / 2
        val minVal = -(screenHeight / 2 - sbHeight - half)
        val maxVal = screenHeight / 2 - navbarHeight - half
        val newY = y.coerceIn(minVal, maxVal)
        logger.d("constrainY: $y -> $newY")
        return newY
    }

    private fun getSliderLength(): Int {
        return sharedPrefs.getInt(SLIDER_LENGTH, DEFAULT_SIDELINE_HEIGHT)
    }

    private fun getSliderWidth(): Int {
        return sharedPrefs.getInt(SLIDER_WIDTH, SIDELINE_WIDTH)
    }

    private fun createView() =
        SidebarView(this@SidebarService, viewModel, object : SidebarView.Callback {
            override fun onRemove() {
                logger.d("sidebar view removed")
                sidebarView = null
                isShowingSidebar = false
                val masterEnabled = sharedPrefs.getBoolean(SIDELINE, false)
                val autoEnabled = sharedPrefs.getBoolean(SidebarMonitorService.KEY_AUTO_ENABLED_TEMP, false)
                val shouldShowService = masterEnabled || autoEnabled

                logger.d("onRemove - masterEnabled: $masterEnabled, autoEnabled: $autoEnabled, shouldShowService: $shouldShowService, isShowingSideline: $isShowingSideline")

                val hideOnGameSpace = sharedPrefs.getBoolean(SIDEBAR_HIDE_ON_GAMESPACE, false)
                if (shouldShowService && isShowingSideline && !(isGameSpaceActive && hideOnGameSpace)) {
                    animateShowSideline()
                }
            }
        })

    /**
     * 启动侧边条
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun showView() {
        if (isShowingSideline) return
        if (isGameSpaceActive && sharedPrefs.getBoolean(SIDEBAR_HIDE_ON_GAMESPACE, false)) {
            logger.d("showView: GameSpace is active and hide toggle is on, skipping")
            return
        }

        logger.d("showView")

        layoutParams.apply {
            type = LayoutParams.TYPE_APPLICATION_OVERLAY
            width = getSliderWidth()
            height = getSliderLength()
            flags = LayoutParams.FLAG_NOT_FOCUSABLE or
                    LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    LayoutParams.FLAG_HARDWARE_ACCELERATED
            privateFlags = LayoutParams.SYSTEM_FLAG_SHOW_FOR_ALL_USERS or
                    LayoutParams.PRIVATE_FLAG_TRUSTED_OVERLAY or
                    LayoutParams.PRIVATE_FLAG_SYSTEM_APPLICATION_OVERLAY
            format = PixelFormat.RGBA_8888
            windowAnimations = android.R.style.Animation_Dialog
        }

        val transparency = sharedPrefs.getFloat(SLIDER_TRANSPARENCY, 1.0f)
        sideLineView.alpha = transparency

        val currentWidth = getSliderWidth()
        sideLineView.setSystemGestureExclusionRects(
            listOf(Rect(0, 0, currentWidth, getSliderLength()))
        )

        updateSidelinePosition()

        isShowingSideline = true
        handler.post {
            runCatching {
                windowManager.addView(sideLineView, layoutParams)
                viewModel.registerCallbacks()
            }.onFailure { e ->
                logger.e("failed to add sideline view: ", e)
                isShowingSideline = false
            }
        }
    }

    private fun updateSidelinePosition() {
        sidelinePositionX = sharedPrefs.getInt(SIDELINE_POSITION_X, 1)
        sidelinePositionY =
            if (isPortrait)
                sharedPrefs.getInt(SIDELINE_POSITION_Y_PORTRAIT, -screenHeight / 6)
            else
                sharedPrefs.getInt(SIDELINE_POSITION_Y_LANDSCAPE, -screenHeight / 6)

        layoutParams.apply {
            x = sidelinePositionX * (screenWidth / 2 - offset)
            y = constrainY(sidelinePositionY)
            logger.d("updateSidelinePosition: ($x,$y)")

            if (isPortrait) {
                layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                flags = (flags and LayoutParams.FLAG_LAYOUT_IN_SCREEN.inv()) or
                    LayoutParams.FLAG_LAYOUT_NO_LIMITS
            } else {
                // avoid going into navbar in landscape
                layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                flags = (flags and LayoutParams.FLAG_LAYOUT_NO_LIMITS.inv()) or
                    LayoutParams.FLAG_LAYOUT_IN_SCREEN
            }
        }

        if (isShowingSideline) {
            updateViewLayout()
        }
    }

    private fun updateViewLayout() {
        handler.post {
            runCatching {
                windowManager.updateViewLayout(sideLineView, layoutParams)
            }.onFailure { e ->
                logger.e("failed to updateViewLayout: ", e)
            }
        }
    }

    private fun removeView() {
        logger.d("removeView")
        viewModel.unregisterCallbacks()

        if (isShowingSideline) {
            isShowingSideline = false
            handler.post {
                runCatching {
                    windowManager.removeViewImmediate(sideLineView)
                }.onFailure { e ->
                    logger.e("failed to remove sideline view: ${e.message}")
                }
            }
        }

        sidebarView?.removeView() ?: logger.d("sidebarView is null")
    }

    private fun updateSidebarVisibility() {
        if (!sharedPrefs.getBoolean(SIDEBAR_HIDE_ON_GAMESPACE, false)) {
            if (!isGameSpaceActive) {
                val masterEnabled = sharedPrefs.getBoolean(SIDELINE, false)
                val autoEnabled = sharedPrefs.getBoolean(SidebarMonitorService.KEY_AUTO_ENABLED_TEMP, false)
                if (masterEnabled || autoEnabled) {
                    showView()
                }
            }
            return
        }

        if (isGameSpaceActive) {
            logger.d("updateSidebarVisibility: GameSpace active, removing view")
            removeView()
        } else {
            logger.d("updateSidebarVisibility: GameSpace stopped, restoring view if needed")
            val masterEnabled = sharedPrefs.getBoolean(SIDELINE, false)
            val autoEnabled = sharedPrefs.getBoolean(SidebarMonitorService.KEY_AUTO_ENABLED_TEMP, false)
            if (masterEnabled || autoEnabled) {
                showView()
            }
        }
    }

    private fun animateHideSideline() {
        logger.d("animateHideSideline")
        sidelineSpring.animateTo(sidelinePositionX * 1.0f * getSliderWidth(), enter = false)
    }

    private fun animateShowSideline() {
        logger.d("animateShowSideline")
        sidelineSpring.animateTo(0f, enter = true)
    }

    private fun setIntSp(name: String, value: Int) {
        sharedPrefs.edit().apply {
            putInt(name, value)
            apply()
        }
    }
}
