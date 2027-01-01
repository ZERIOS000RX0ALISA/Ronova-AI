package com.example.overlay

import android.Manifest
import android.animation.ValueAnimator
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.MainActivity
import com.example.agent.RonovaAgentManager
import com.example.domain.agent.AgentSafetyMode
import com.example.domain.audio.AndroidVoiceRecorderController
import com.example.domain.overlay.ArcOrbId
import com.example.domain.overlay.CompanionState
import com.example.domain.overlay.FloatingOverlayPreferencesStore
import com.example.domain.overlay.FloatingScheduledAlarmScheduler
import com.example.domain.overlay.FloatingScheduledTask
import com.example.domain.overlay.OverlayAiFacade
import com.example.domain.overlay.OverlayKeyboardCalculator
import com.example.domain.overlay.PinnedBoxGeometryCalculator
import com.example.domain.overlay.QuickHubMiniOrbId
import com.example.domain.overlay.RadialArcLayoutCalculator
import com.example.domain.overlay.ScreenCaptureManager
import com.example.domain.overlay.ScreenInfoMiniOrbId
import com.example.domain.ronova.RonovaServerStore
import com.example.localization.RonovaLocalization
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Phase 3 lightweight Foreground Service powering the floating Crimson Orb / Chibi Companion,
 * Dynamic Radial Arc (5 Orbs + 3+3 Sub-Arcs), Quick Chat (<50% top card), Screen Translate,
 * Scheduled Tasks Notepad, Live Agent + Kill Switch, and Quick Hub.
 */
class RonovaFloatingOverlayService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var windowManager: WindowManager
    private lateinit var overlayStore: FloatingOverlayPreferencesStore
    private lateinit var serverStore: RonovaServerStore
    private lateinit var aiFacade: OverlayAiFacade
    private lateinit var captureManager: ScreenCaptureManager
    private val recorder = AndroidVoiceRecorderController()

    private var orbView: CompanionOrbView? = null
    private var orbLayoutParams: WindowManager.LayoutParams? = null
    private var arcOverlayView: FrameLayout? = null
    private var topCardView: View? = null
    private var topCardHandles: FloatingOverlayViews.QuickChatTopCardHandles? = null
    private var activePanelView: View? = null
    private var activePanelLayoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null
    private var activePanelListenerView: View? = null
    private var lastImeInsetPx: Int = 0
    private var lastNavInsetPx: Int = 0
    private var regionSelectorView: RegionSelectionOverlayView? = null

    private var activeTaskJob: Job? = null
    private var settingsWatchJob: Job? = null
    private var agentWatchJob: Job? = null
    private var pinBoxAutoWatchJob: Job? = null

    private var pinBoxController: PinnedTranslationFrameController? = null
    private var lastPinBoxFingerprint: String = ""

    private var isArcExpanded = false
    private var expandedSubArc: ArcOrbId? = null
    private var isAgentRunningNow = false
    private var isDockedLeft = true
    private var isDimmed = false
    private var isRecordingForTarget: String? = null
    private var lastExtractedSourceText: String = ""

    private val autoDimRunnable = Runnable {
        if (!isArcExpanded && activePanelView == null && !isAgentRunningNow) {
            applyDimmed(true)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        overlayStore = FloatingOverlayPreferencesStore.getInstance(applicationContext)
        serverStore = RonovaServerStore.getInstance(applicationContext)
        aiFacade = OverlayAiFacade(applicationContext, serverStore, overlayStore)
        captureManager = ScreenCaptureManager(applicationContext)
        isDockedLeft = overlayStore.settings.value.lastDockLeft

        startOverlayForeground(usingMicrophone = false)
        observeStores()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                overlayStore.setOverlayEnabled(false)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_HIDE -> {
                dismissArcAndPanels()
                overlayStore.setCompanionState(CompanionState.EDGE_PERCH)
                return START_STICKY
            }
        }

        if (!Settings.canDrawOverlays(this)) {
            overlayStore.setOverlayEnabled(false)
            stopSelf()
            return START_NOT_STICKY
        }

        ensureOrbAttached()
        return START_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(autoDimRunnable)
        activeTaskJob?.cancel()
        settingsWatchJob?.cancel()
        agentWatchJob?.cancel()
        pinBoxAutoWatchJob?.cancel()
        serviceScope.cancel()
        dismissArcAndPanels()
        dismissPinnedBox()
        dismissTopCard()
        dismissRegionSelector()
        removeOrb()
        recorder.release()
        aiFacade.release()
        captureManager.release()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    private fun startOverlayForeground(usingMicrophone: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Ronova Floating Overlay",
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
            }
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, RonovaFloatingOverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Ronova Assistant Active")
            .setContentText("Tap orb for Quick Chat, Translate, Schedule & Agent")
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Turn Off", stopIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val hasMicPerm = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            val fgType = if (usingMicrophone && hasMicPerm) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            startForeground(NOTIFICATION_ID, notif, fgType)
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }
    }

    private fun observeStores() {
        settingsWatchJob = serviceScope.launch {
            overlayStore.settings.collect { settings ->
                orbView?.overlayMode = settings.floatingMode
                if (!settings.overlayEnabled) {
                    stopSelf()
                }
            }
        }

        serviceScope.launch {
            overlayStore.companionState.collect { st ->
                orbView?.companionState = st
                if (st == CompanionState.EDGE_PERCH) {
                    mainHandler.removeCallbacks(autoDimRunnable)
                }
            }
        }

        agentWatchJob = serviceScope.launch {
            val agentMgr = RonovaAgentManager.getInstance(applicationContext, serverStore)
            agentMgr.uiState.collect { st ->
                val wasRunning = isAgentRunningNow
                isAgentRunningNow = st.isRunning
                orbView?.isAgentRunning = st.isRunning
                if (st.isRunning) {
                    applyDimmed(false)
                    overlayStore.setCompanionState(CompanionState.ACTION)
                } else if (wasRunning) {
                    overlayStore.setCompanionState(
                        if (st.errorMessage == null) CompanionState.SUCCESS else CompanionState.IDLE
                    )
                    delay(1_200L)
                    if (!isAgentRunningNow) {
                        overlayStore.setCompanionState(CompanionState.IDLE)
                        scheduleAutoDim()
                    }
                }
                if (isArcExpanded && wasRunning != st.isRunning) {
                    renderArcOverlay()
                }
            }
        }
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun getScreenMetrics(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = windowManager.currentWindowMetrics.bounds
            if (b.width() > 0 && b.height() > 0) return b.width() to b.height()
        }
        val dm = getSystemService(DisplayManager::class.java)
        val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        val pt = android.graphics.Point()
        @Suppress("DEPRECATION")
        display?.getRealSize(pt)
        if (pt.x > 0 && pt.y > 0) return pt.x to pt.y
        val m = resources.displayMetrics
        return m.widthPixels.coerceAtLeast(360) to m.heightPixels.coerceAtLeast(640)
    }

    private fun dp(v: Float): Int = FloatingOverlayViews.dp(this, v)

    private fun ensureOrbAttached() {
        if (orbView != null) return
        val orbSize = dp(ORB_SIZE_DP)
        val (screenW, screenH) = getScreenMetrics()
        val settings = overlayStore.settings.value
        isDockedLeft = settings.lastDockLeft
        val initialX = if (isDockedLeft) dp(EDGE_MARGIN_DP) else (screenW - orbSize - dp(EDGE_MARGIN_DP)).coerceAtLeast(0)
        val initialY = (screenH * settings.lastOrbYFraction).roundToInt()
            .coerceIn(dp(48f), (screenH - orbSize - dp(48f)).coerceAtLeast(dp(48f)))

        val view = CompanionOrbView(this).apply {
            overlayMode = settings.floatingMode
            companionState = overlayStore.companionState.value
            this.isDockedLeft = this@RonovaFloatingOverlayService.isDockedLeft
            this.isAgentRunning = isAgentRunningNow
        }

        val lp = WindowManager.LayoutParams(
            orbSize,
            orbSize,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }

        attachOrbTouchHandler(view, lp, orbSize)
        runCatching {
            windowManager.addView(view, lp)
            orbView = view
            orbLayoutParams = lp
            scheduleAutoDim()
        }
    }

    private fun removeOrb() {
        orbView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        orbView = null
        orbLayoutParams = null
    }

    private fun attachOrbTouchHandler(
        view: CompanionOrbView,
        lp: WindowManager.LayoutParams,
        orbSize: Int
    ) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var isDragging = false

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    applyDimmed(false)
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).roundToInt()
                    val dy = (event.rawY - downRawY).roundToInt()
                    if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isDragging = true
                        if (isArcExpanded) collapseArc()
                        if (overlayStore.companionState.value == CompanionState.EDGE_PERCH) {
                            overlayStore.setCompanionState(CompanionState.IDLE)
                        }
                    }
                    if (isDragging) {
                        val (screenW, screenH) = getScreenMetrics()
                        lp.x = (startX + dx).coerceIn(0, (screenW - orbSize).coerceAtLeast(0))
                        lp.y = (startY + dy).coerceIn(dp(24f), (screenH - orbSize - dp(24f)).coerceAtLeast(dp(24f)))
                        runCatching { windowManager.updateViewLayout(view, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (isDragging) {
                        snapOrbToNearestEdge(view, lp, orbSize)
                    } else {
                        onOrbTapped()
                    }
                    scheduleAutoDim()
                    true
                }
                else -> false
            }
        }
    }

    private fun snapOrbToNearestEdge(
        view: CompanionOrbView,
        lp: WindowManager.LayoutParams,
        orbSize: Int
    ) {
        val (screenW, screenH) = getScreenMetrics()
        val snap = RadialArcLayoutCalculator.snapToEdge(
            orbLeftX = lp.x,
            orbSizePx = orbSize,
            screenWidthPx = screenW,
            edgeMarginPx = dp(EDGE_MARGIN_DP)
        )
        isDockedLeft = snap.isDockedLeft
        view.isDockedLeft = snap.isDockedLeft
        val yFraction = (lp.y.toFloat() / screenH.coerceAtLeast(1).toFloat()).coerceIn(0.08f, 0.88f)
        overlayStore.updateDockPosition(isLeft = snap.isDockedLeft, yFraction = yFraction)

        val fromX = lp.x
        ValueAnimator.ofInt(fromX, snap.snappedX).apply {
            duration = 170L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                lp.x = anim.animatedValue as Int
                if (view.isAttachedToWindow) {
                    runCatching { windowManager.updateViewLayout(view, lp) }
                }
            }
            start()
        }
    }

    private fun applyDimmed(dimmed: Boolean) {
        isDimmed = dimmed
        val view = orbView ?: return
        val targetAlpha = if (dimmed) overlayStore.settings.value.dimmedAlpha else 1.0f
        if (abs(view.alpha - targetAlpha) > 0.02f) {
            view.animate().alpha(targetAlpha).setDuration(220L).start()
        }
        view.syncAnimatorState()
    }

    private fun scheduleAutoDim() {
        mainHandler.removeCallbacks(autoDimRunnable)
        if (!isArcExpanded && activePanelView == null && !isAgentRunningNow &&
            overlayStore.companionState.value != CompanionState.EDGE_PERCH
        ) {
            mainHandler.postDelayed(autoDimRunnable, overlayStore.settings.value.autoDimDelayMs)
        }
    }

    private fun onOrbTapped() {
        if (overlayStore.companionState.value == CompanionState.EDGE_PERCH) {
            overlayStore.setCompanionState(CompanionState.IDLE)
            applyDimmed(false)
            return
        }
        if (isArcExpanded) {
            collapseArc()
        } else {
            expandArc()
        }
    }

    private fun expandArc() {
        dismissPanelOnly()
        isArcExpanded = true
        expandedSubArc = null
        mainHandler.removeCallbacks(autoDimRunnable)
        applyDimmed(false)
        renderArcOverlay()
    }

    private fun collapseArc() {
        isArcExpanded = false
        expandedSubArc = null
        arcOverlayView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        arcOverlayView = null
        scheduleAutoDim()
    }

    private fun detachActivePanelLayoutListener() {
        val listenerView = activePanelListenerView
        val listener = activePanelLayoutListener
        if (listenerView != null && listener != null) {
            runCatching {
                val vto = listenerView.viewTreeObserver
                if (vto.isAlive) {
                    vto.removeOnGlobalLayoutListener(listener)
                }
            }
        }
        activePanelListenerView = null
        activePanelLayoutListener = null
        lastImeInsetPx = 0
        lastNavInsetPx = 0
    }

    private fun dismissPanelOnly() {
        stopRecordingIfAny()
        detachActivePanelLayoutListener()
        activePanelView?.let { v ->
            runCatching { ViewCompat.setOnApplyWindowInsetsListener(v, null) }
            runCatching { windowManager.removeView(v) }
        }
        activePanelView = null
    }

    private fun dismissArcAndPanels() {
        collapseArc()
        dismissPanelOnly()
    }

    private fun dismissTopCard() {
        topCardView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        topCardView = null
        topCardHandles = null
    }

    private fun dismissRegionSelector() {
        regionSelectorView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        regionSelectorView = null
    }

    private fun renderArcOverlay() {
        val lpOrb = orbLayoutParams ?: return
        val orbSize = dp(ORB_SIZE_DP)
        val (screenW, screenH) = getScreenMetrics()
        val strings = RonovaLocalization.currentStrings(this)
        val mainRadiusPx = dp(RadialArcLayoutCalculator.DEFAULT_MAIN_ARC_RADIUS_DP).toFloat()
        val verticalMargin = dp(156f)
        val anchorCx = lpOrb.x + orbSize / 2
        val anchorCy = (lpOrb.y + orbSize / 2).coerceIn(
            verticalMargin,
            (screenH - verticalMargin).coerceAtLeast(verticalMargin)
        )

        val container = arcOverlayView ?: FrameLayout(this).apply {
            setBackgroundColor(RadialArcLayoutCalculator.ARC_BACKDROP_ARGB)
            setOnClickListener { collapseArc() }
        }
        container.setBackgroundColor(RadialArcLayoutCalculator.ARC_BACKDROP_ARGB)
        container.removeAllViews()

        val mainPositions = RadialArcLayoutCalculator.computeMainArcPositions(
            isDockedLeft = isDockedLeft,
            anchorCenterX = anchorCx,
            anchorCenterY = anchorCy,
            radiusPx = mainRadiusPx,
            count = 5
        )
        val itemWidth = dp(64f)
        val itemHeight = dp(64f)

        val orbIds = listOf(
            ArcOrbId.QUICK_CHAT,
            ArcOrbId.SCREEN_INFO,
            ArcOrbId.SCHEDULED_TASKS,
            ArcOrbId.LIVE_AGENT,
            ArcOrbId.QUICK_HUB
        )
        val visibleMainOrbs = RadialArcLayoutCalculator.visibleMainOrbIds(expandedSubArc)

        orbIds.forEachIndexed { idx, orbId ->
            if (orbId !in visibleMainOrbs) return@forEachIndexed
            val pos = mainPositions[idx]
            val isKill = orbId == ArcOrbId.LIVE_AGENT && isAgentRunningNow
            val label = if (isKill) strings.arcStop else when (orbId) {
                ArcOrbId.QUICK_CHAT -> strings.arcQuick
                ArcOrbId.SCREEN_INFO -> strings.arcScreen
                ArcOrbId.SCHEDULED_TASKS -> strings.arcTasks
                ArcOrbId.LIVE_AGENT -> strings.arcAgent
                ArcOrbId.QUICK_HUB -> strings.arcHub
            }
            val iconRes = when (orbId) {
                ArcOrbId.QUICK_CHAT -> android.R.drawable.ic_menu_send
                ArcOrbId.SCREEN_INFO -> android.R.drawable.ic_menu_crop
                ArcOrbId.SCHEDULED_TASKS -> android.R.drawable.ic_menu_my_calendar
                ArcOrbId.LIVE_AGENT -> if (isKill) android.R.drawable.ic_menu_close_clear_cancel else android.R.drawable.ic_menu_compass
                ArcOrbId.QUICK_HUB -> android.R.drawable.ic_menu_manage
            }
            val itemView = FloatingOverlayViews.makeArcSubOrbView(
                context = this,
                label = label,
                iconRes = iconRes,
                isKillSwitch = isKill,
                isMini = false
            ) {
                handleMainOrbSelected(orbId, pos.centerX, pos.centerY)
            }
            val x = (pos.centerX - itemWidth / 2).coerceIn(dp(6f), (screenW - itemWidth - dp(6f)).coerceAtLeast(dp(6f)))
            val y = (pos.centerY - itemHeight / 2).coerceIn(dp(28f), (screenH - itemHeight - dp(28f)).coerceAtLeast(dp(28f)))
            container.addView(itemView, FrameLayout.LayoutParams(itemWidth, itemHeight).apply {
                leftMargin = x
                topMargin = y
            })
        }

        // Render 3-orb sub-arcs when Orb 2 or Orb 5 is selected (unselected main orbs are hidden to guarantee zero overlap)
        val activeParentIdx = when (expandedSubArc) {
            ArcOrbId.SCREEN_INFO -> 1
            ArcOrbId.QUICK_HUB -> 4
            else -> null
        }
        if (activeParentIdx != null) {
            val parentPos = mainPositions[activeParentIdx]
            val subPositions = RadialArcLayoutCalculator.computeSubArcPositions(
                isDockedLeft = isDockedLeft,
                parentCenterX = parentPos.centerX,
                parentCenterY = parentPos.centerY,
                radiusPx = dp(RadialArcLayoutCalculator.DEFAULT_SUB_ARC_RADIUS_DP).toFloat(),
                count = 3
            )
            val miniSizeW = dp(70f)
            val miniSizeH = dp(60f)
            if (expandedSubArc == ArcOrbId.SCREEN_INFO) {
                val minis = listOf(
                    Triple(ScreenInfoMiniOrbId.FULL_TRANSLATE, strings.miniFull, android.R.drawable.ic_menu_view),
                    Triple(ScreenInfoMiniOrbId.REGION_TRANSLATE, strings.miniRegion, android.R.drawable.ic_menu_crop),
                    Triple(ScreenInfoMiniOrbId.PIN_BOX, strings.miniPinBox, android.R.drawable.ic_menu_agenda)
                )
                minis.forEachIndexed { mIdx, (id, lbl, ic) ->
                    val pos = subPositions[mIdx]
                    val miniView = FloatingOverlayViews.makeArcSubOrbView(this, lbl, ic, isMini = true) {
                        handleScreenInfoMiniSelected(id)
                    }.apply {
                        alpha = 0f
                        animate().alpha(1f).setDuration(140L).start()
                    }
                    val mx = (pos.centerX - miniSizeW / 2).coerceIn(dp(4f), (screenW - miniSizeW - dp(4f)).coerceAtLeast(dp(4f)))
                    val my = (pos.centerY - miniSizeH / 2).coerceIn(dp(24f), (screenH - miniSizeH - dp(24f)).coerceAtLeast(dp(24f)))
                    container.addView(miniView, FrameLayout.LayoutParams(miniSizeW, miniSizeH).apply {
                        leftMargin = mx
                        topMargin = my
                    })
                }
            } else if (expandedSubArc == ArcOrbId.QUICK_HUB) {
                val minis = listOf(
                    Triple(QuickHubMiniOrbId.LIVE_VOICE, strings.miniVoice, android.R.drawable.ic_btn_speak_now),
                    Triple(QuickHubMiniOrbId.CLIPBOARD_MEMORY, strings.miniMemory, android.R.drawable.ic_menu_edit),
                    Triple(QuickHubMiniOrbId.STATUS_PERCH, strings.miniPerch, android.R.drawable.ic_menu_info_details)
                )
                minis.forEachIndexed { mIdx, (id, lbl, ic) ->
                    val pos = subPositions[mIdx]
                    val miniView = FloatingOverlayViews.makeArcSubOrbView(this, lbl, ic, isMini = true) {
                        handleQuickHubMiniSelected(id)
                    }.apply {
                        alpha = 0f
                        animate().alpha(1f).setDuration(140L).start()
                    }
                    val mx = (pos.centerX - miniSizeW / 2).coerceIn(dp(4f), (screenW - miniSizeW - dp(4f)).coerceAtLeast(dp(4f)))
                    val my = (pos.centerY - miniSizeH / 2).coerceIn(dp(24f), (screenH - miniSizeH - dp(24f)).coerceAtLeast(dp(24f)))
                    container.addView(miniView, FrameLayout.LayoutParams(miniSizeW, miniSizeH).apply {
                        leftMargin = mx
                        topMargin = my
                    })
                }
            }
        }

        if (arcOverlayView == null) {
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            runCatching {
                windowManager.addView(container, lp)
                arcOverlayView = container
            }
        }
    }

    private fun handleMainOrbSelected(orbId: ArcOrbId, @Suppress("UNUSED_PARAMETER") cx: Int, @Suppress("UNUSED_PARAMETER") cy: Int) {
        when (orbId) {
            ArcOrbId.QUICK_CHAT -> {
                collapseArc()
                openQuickChatPanel()
            }
            ArcOrbId.SCREEN_INFO -> {
                expandedSubArc = if (expandedSubArc == ArcOrbId.SCREEN_INFO) null else ArcOrbId.SCREEN_INFO
                renderArcOverlay()
            }
            ArcOrbId.SCHEDULED_TASKS -> {
                collapseArc()
                openScheduledTasksNotepad()
            }
            ArcOrbId.LIVE_AGENT -> {
                if (isAgentRunningNow) {
                    RonovaAgentManager.getInstanceOrNull()?.stopFromUser("floating_kill_switch")
                    collapseArc()
                    Toast.makeText(this, "Ronova Agent stopped", Toast.LENGTH_SHORT).show()
                } else {
                    collapseArc()
                    openLiveAgentBar()
                }
            }
            ArcOrbId.QUICK_HUB -> {
                expandedSubArc = if (expandedSubArc == ArcOrbId.QUICK_HUB) null else ArcOrbId.QUICK_HUB
                renderArcOverlay()
            }
        }
    }

    // --- ORB 1: QUICK CHAT (< 50% top response card + bottom input bar) ---

    private fun openQuickChatPanel() {
        dismissPanelOnly()
        val (screenW, _) = getScreenMetrics()
        val strings = RonovaLocalization.currentStrings(this)
        lateinit var handles: FloatingOverlayViews.BottomInputBarHandles
        handles = FloatingOverlayViews.createFloatingPromptBar(
            context = this,
            screenWidthPx = screenW,
            hintText = "${strings.quickChatAsk} Ronova (${overlayStore.settings.value.quickChatThinkingLevel.displayName})...",
            sendLabel = strings.quickChatAsk,
            onMicToggle = {
                toggleMicIntoInput("quick_chat", handles.micButton, handles.editText, autoSubmit = true) { prompt ->
                    submitQuickChat(prompt, imageBase64 = null)
                }
            },
            onSend = { prompt ->
                submitQuickChat(prompt, imageBase64 = null)
                handles.editText.setText("")
            },
            onClose = {
                dismissPanelOnly()
                scheduleAutoDim()
            }
        )
        showFocusableBottomPanel(handles.root, editTextToFocus = handles.editText)
    }

    private fun submitQuickChat(prompt: String, imageBase64: String?) {
        val clean = prompt.trim()
        if (clean.isEmpty() && imageBase64.isNullOrBlank()) return
        activeTaskJob?.cancel()
        val strings = RonovaLocalization.currentStrings(this)
        val card = ensureTopResponseCard(
            title = if (imageBase64 != null) strings.screenTranslationTitle else strings.quickChatTitle
        )
        card.bodyText.text = "..."
        overlayStore.setCompanionState(CompanionState.THINKING)

        activeTaskJob = serviceScope.launch {
            val res = aiFacade.askQuickChat(
                prompt = clean,
                imageBase64 = imageBase64,
                onDelta = { partial ->
                    topCardHandles?.bodyText?.text = partial
                }
            )
            res.onSuccess { full ->
                topCardHandles?.bodyText?.text = full
                overlayStore.setCompanionState(CompanionState.SUCCESS)
                delay(1_100L)
                if (!isAgentRunningNow) overlayStore.setCompanionState(CompanionState.IDLE)
            }.onFailure { err ->
                topCardHandles?.bodyText?.text = err.localizedMessage ?: "Request failed."
                overlayStore.setCompanionState(CompanionState.IDLE)
            }
        }
    }

    private fun ensureTopResponseCard(title: String): FloatingOverlayViews.QuickChatTopCardHandles {
        val existing = topCardHandles
        if (existing != null && topCardView?.isAttachedToWindow == true) {
            existing.headerLabel.text = title
            return existing
        }
        dismissTopCard()
        val (screenW, _) = getScreenMetrics()
        val handles = FloatingOverlayViews.createQuickChatTopCard(
            context = this,
            screenWidthPx = screenW,
            title = title,
            initialBody = "",
            onCopy = { copyToClipboard(it) },
            onSpeakToggle = { txt ->
                serviceScope.launch {
                    aiFacade.speakText(txt) { speaking ->
                        overlayStore.setCompanionState(if (speaking) CompanionState.SPEAKING else CompanionState.IDLE)
                        topCardHandles?.speakButton?.text = if (speaking) "Stop" else "Speak"
                    }
                }
            },
            onDismiss = {
                aiFacade.stopSpeaking()
                dismissTopCard()
                scheduleAutoDim()
            }
        )
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(40f)
        }
        runCatching {
            windowManager.addView(handles.root, lp)
            topCardView = handles.root
            topCardHandles = handles
        }
        return handles
    }

    // --- ORB 2: SCREEN INFO & TRANSLATION ---

    private fun handleScreenInfoMiniSelected(miniId: ScreenInfoMiniOrbId) {
        collapseArc()
        when (miniId) {
            ScreenInfoMiniOrbId.FULL_TRANSLATE -> runScreenTranslation(normalizedCrop = null)
            ScreenInfoMiniOrbId.REGION_TRANSLATE -> showRegionSelector()
            ScreenInfoMiniOrbId.PIN_BOX -> openPinnedTranslationBox()
        }
    }

    private fun showRegionSelector() {
        dismissRegionSelector()
        orbView?.visibility = View.INVISIBLE
        val selector = RegionSelectionOverlayView(
            context = this,
            onRegionSelected = { normRect ->
                dismissRegionSelector()
                orbView?.visibility = View.VISIBLE
                runScreenTranslation(normalizedCrop = normRect)
            },
            onCancel = {
                dismissRegionSelector()
                orbView?.visibility = View.VISIBLE
                scheduleAutoDim()
            }
        )
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        runCatching {
            windowManager.addView(selector, lp)
            regionSelectorView = selector
        }
    }

    private fun runScreenTranslation(normalizedCrop: RectF?) {
        activeTaskJob?.cancel()
        overlayStore.setCompanionState(CompanionState.THINKING)
        activeTaskJob = serviceScope.launch {
            orbView?.visibility = View.INVISIBLE
            delay(110L)
            val result = captureManager.extractScreenText(
                normalizedCrop = normalizedCrop,
                includeBase64Image = false,
                allowMediaProjectionPrompt = true
            )
            orbView?.visibility = View.VISIBLE

            if (result.blockedByBlacklist || result.errorMessage != null) {
                overlayStore.setCompanionState(CompanionState.IDLE)
                Toast.makeText(
                    this@RonovaFloatingOverlayService,
                    result.errorMessage ?: "Unable to capture text.",
                    Toast.LENGTH_LONG
                ).show()
                scheduleAutoDim()
                return@launch
            }
            lastExtractedSourceText = result.extractedText
            showTranslationBubble(lastExtractedSourceText)
        }
    }

    private fun showTranslationBubble(sourceText: String) {
        dismissPanelOnly()
        val (screenW, _) = getScreenMetrics()
        lateinit var bubble: FloatingOverlayViews.TranslationBubbleHandles
        fun triggerTranslate() {
            val targetArabic = overlayStore.settings.value.translateTargetArabic
            bubble.langChip.text = if (targetArabic) "→ Arabic" else "→ English"
            bubble.translatedText.text = "Translating..."
            overlayStore.setCompanionState(CompanionState.THINKING)
            activeTaskJob?.cancel()
            activeTaskJob = serviceScope.launch {
                val res = aiFacade.translateText(sourceText, targetArabic) { partial ->
                    bubble.translatedText.text = partial
                }
                res.onSuccess { full ->
                    bubble.translatedText.text = full
                    overlayStore.setCompanionState(CompanionState.SUCCESS)
                    delay(900L)
                    if (!isAgentRunningNow) overlayStore.setCompanionState(CompanionState.IDLE)
                }.onFailure { err ->
                    bubble.translatedText.text = err.localizedMessage ?: "Translation failed."
                    overlayStore.setCompanionState(CompanionState.IDLE)
                }
            }
        }

        bubble = FloatingOverlayViews.createTranslationBubble(
            context = this,
            screenWidthPx = screenW,
            sourceSnippet = sourceText,
            targetArabic = overlayStore.settings.value.translateTargetArabic,
            onToggleLanguage = {
                overlayStore.updateSettings { it.copy(translateTargetArabic = !it.translateTargetArabic) }
                triggerTranslate()
            },
            onCopy = { copyToClipboard(it) },
            onSpeak = { txt ->
                serviceScope.launch {
                    aiFacade.speakText(txt) { speaking ->
                        overlayStore.setCompanionState(if (speaking) CompanionState.SPEAKING else CompanionState.IDLE)
                    }
                }
            },
            onClose = {
                aiFacade.stopSpeaking()
                dismissPanelOnly()
                scheduleAutoDim()
            }
        )
        showNonFocusableCenterPanel(bubble.root)
        triggerTranslate()
    }

    private fun openPinnedTranslationBox() {
        dismissPinnedBox()
        lastPinBoxFingerprint = ""
        val controller = PinnedTranslationFrameController(
            context = this,
            windowManager = windowManager,
            windowType = overlayWindowType(),
            screenMetricsProvider = { getScreenMetrics() },
            onTranslateNow = {
                runPinnedBoxCaptureAndTranslate(isAutoTick = false)
            },
            onToggleAutoWatch = { enabled ->
                if (enabled) {
                    startPinBoxAutoWatch()
                } else {
                    stopPinBoxAutoWatch()
                }
            },
            onToggleLanguage = {
                overlayStore.updateSettings { it.copy(translateTargetArabic = !it.translateTargetArabic) }
                pinBoxController?.updateLanguageChip(overlayStore.settings.value.translateTargetArabic)
                lastPinBoxFingerprint = ""
                runPinnedBoxCaptureAndTranslate(isAutoTick = false)
            },
            onClose = {
                dismissPinnedBox()
                scheduleAutoDim()
            }
        )
        pinBoxController = controller
        controller.show(targetArabic = overlayStore.settings.value.translateTargetArabic)
    }

    private fun startPinBoxAutoWatch() {
        stopPinBoxAutoWatch()
        pinBoxAutoWatchJob = serviceScope.launch {
            while (isActive) {
                val ctrl = pinBoxController
                if (ctrl == null || !ctrl.isShowing || !ctrl.isAutoWatchEnabled) break
                runPinnedBoxCaptureAndTranslate(isAutoTick = true)
                delay(1_800L)
            }
        }
    }

    private fun stopPinBoxAutoWatch() {
        pinBoxAutoWatchJob?.cancel()
        pinBoxAutoWatchJob = null
    }

    private fun dismissPinnedBox() {
        stopPinBoxAutoWatch()
        pinBoxController?.dismiss()
        pinBoxController = null
        lastPinBoxFingerprint = ""
    }

    private fun runPinnedBoxCaptureAndTranslate(isAutoTick: Boolean) {
        val controller = pinBoxController ?: return
        val crop = controller.captureNormalizedCrop() ?: return
        if (!isAutoTick) {
            activeTaskJob?.cancel()
            overlayStore.setCompanionState(CompanionState.THINKING)
            controller.setTranslationText("...")
        }
        val task = serviceScope.launch {
            val captureResult = try {
                controller.setTemporarilyHiddenForCapture(true)
                orbView?.visibility = View.INVISIBLE
                delay(95L)
                captureManager.extractScreenText(
                    normalizedCrop = crop,
                    includeBase64Image = false,
                    allowMediaProjectionPrompt = !isAutoTick
                )
            } finally {
                controller.setTemporarilyHiddenForCapture(false)
                orbView?.visibility = View.VISIBLE
            }

            if (captureResult.blockedByBlacklist || captureResult.errorMessage != null) {
                if (!isAutoTick) {
                    overlayStore.setCompanionState(CompanionState.IDLE)
                    controller.setTranslationText(captureResult.errorMessage ?: "Unable to capture frame.")
                }
                return@launch
            }

            val fingerprint = PinnedBoxGeometryCalculator.computeOcrFingerprint(captureResult.extractedText)
            if (fingerprint.isEmpty()) {
                if (!isAutoTick) {
                    overlayStore.setCompanionState(CompanionState.IDLE)
                    controller.setTranslationText("No readable text in Pin Box.")
                }
                return@launch
            }

            // Deduplicate identical OCR dialogue lines in Auto-Watch mode to save battery & inference
            if (isAutoTick && fingerprint == lastPinBoxFingerprint) {
                return@launch
            }
            lastPinBoxFingerprint = fingerprint

            overlayStore.setCompanionState(CompanionState.THINKING)
            val targetArabic = overlayStore.settings.value.translateTargetArabic
            val res = aiFacade.translateText(captureResult.extractedText, targetArabic) { partial ->
                pinBoxController?.setTranslationText(partial)
            }
            res.onSuccess { full ->
                pinBoxController?.setTranslationText(full)
                overlayStore.setCompanionState(CompanionState.SUCCESS)
                delay(800L)
                if (!isAgentRunningNow) overlayStore.setCompanionState(CompanionState.IDLE)
            }.onFailure { err ->
                if (!isAutoTick) {
                    pinBoxController?.setTranslationText(err.localizedMessage ?: "Translation failed.")
                }
                overlayStore.setCompanionState(CompanionState.IDLE)
            }
        }
        if (!isAutoTick) {
            activeTaskJob = task
        }
    }

    // --- ORB 3: AUTOMATED SCHEDULED TASKS NOTEPAD ---

    private fun openScheduledTasksNotepad() {
        dismissPanelOnly()
        val (screenW, _) = getScreenMetrics()
        val notepad = FloatingOverlayViews.createScheduledTasksNotepad(
            context = this,
            screenWidthPx = screenW,
            tasks = overlayStore.scheduledTasks.value,
            onUpsertTask = { editId, timeHhMm, prompt ->
                val task = if (editId != null) {
                    val existing = overlayStore.scheduledTasks.value.firstOrNull { it.id == editId }
                    (existing ?: FloatingScheduledTask(id = editId, timeHhMm = timeHhMm, prompt = prompt))
                        .copy(timeHhMm = timeHhMm, prompt = prompt, enabled = true)
                } else {
                    FloatingScheduledTask(timeHhMm = timeHhMm, prompt = prompt, enabled = true)
                }
                val saved = overlayStore.upsertScheduledTask(task)
                FloatingScheduledAlarmScheduler.scheduleTaskAlarm(applicationContext, saved)
                Toast.makeText(this, "Scheduled for ${saved.timeHhMm}", Toast.LENGTH_SHORT).show()
                openScheduledTasksNotepad()
            },
            onToggleTask = { id, enabled ->
                val updated = overlayStore.toggleScheduledTask(id, enabled)
                if (updated != null) {
                    if (enabled) {
                        FloatingScheduledAlarmScheduler.scheduleTaskAlarm(applicationContext, updated)
                    } else {
                        FloatingScheduledAlarmScheduler.cancelTaskAlarm(applicationContext, id)
                    }
                }
            },
            onDeleteTask = { id ->
                FloatingScheduledAlarmScheduler.cancelTaskAlarm(applicationContext, id)
                overlayStore.deleteScheduledTask(id)
                openScheduledTasksNotepad()
            },
            onClose = {
                dismissPanelOnly()
                scheduleAutoDim()
            }
        )
        showFocusableBottomPanel(notepad, gravity = Gravity.CENTER)
    }

    // --- ORB 4: LIVE AGENT & KILL SWITCH ---

    private fun openLiveAgentBar() {
        dismissPanelOnly()
        val (screenW, _) = getScreenMetrics()
        val strings = RonovaLocalization.currentStrings(this)
        val agentMgr = RonovaAgentManager.getInstance(applicationContext, serverStore)
        lateinit var bar: FloatingOverlayViews.BottomInputBarHandles
        bar = FloatingOverlayViews.createFloatingPromptBar(
            context = this,
            screenWidthPx = screenW,
            hintText = strings.quickAgentHint,
            sendLabel = strings.quickAgentRun,
            safetyMode = agentMgr.uiState.value.safetyMode,
            onToggleSafetyMode = {
                val next = if (agentMgr.uiState.value.safetyMode == AgentSafetyMode.AUTO) {
                    AgentSafetyMode.ASK
                } else {
                    AgentSafetyMode.AUTO
                }
                agentMgr.setSafetyMode(next)
                next
            },
            onMicToggle = {
                toggleMicIntoInput("live_agent", bar.micButton, bar.editText, autoSubmit = false) { }
            },
            onSend = { cmd ->
                val clean = cmd.trim()
                if (clean.isNotEmpty()) {
                    dismissPanelOnly()
                    overlayStore.setCompanionState(CompanionState.ACTION)
                    agentMgr.startTask(goalOverride = clean)
                }
            },
            onClose = {
                dismissPanelOnly()
                scheduleAutoDim()
            }
        )
        showFocusableBottomPanel(bar.root, editTextToFocus = bar.editText)
    }

    // --- ORB 5: QUICK HUB (Live Voice, Smart Clipboard & Memory, Status & Edge Perch) ---

    private fun handleQuickHubMiniSelected(miniId: QuickHubMiniOrbId) {
        collapseArc()
        when (miniId) {
            QuickHubMiniOrbId.LIVE_VOICE -> openLiveVoicePill()
            QuickHubMiniOrbId.CLIPBOARD_MEMORY -> openClipboardMemoryPanel()
            QuickHubMiniOrbId.STATUS_PERCH -> openStatusPerchCard()
        }
    }

    private fun openLiveVoicePill() {
        dismissPanelOnly()
        lateinit var pill: FloatingOverlayViews.LiveVoicePillHandles
        pill = FloatingOverlayViews.createLiveVoicePill(
            context = this,
            onMicToggle = {
                if (isRecordingForTarget == "live_voice") {
                    isRecordingForTarget = null
                    pill.micButton.text = "Speak"
                    pill.statusText.text = "Thinking..."
                    overlayStore.setCompanionState(CompanionState.THINKING)
                    serviceScope.launch {
                        startOverlayForeground(usingMicrophone = false)
                        val wav = recorder.stopRecording()
                        if (wav == null || wav.isEmpty()) {
                            pill.statusText.text = "No audio captured"
                            overlayStore.setCompanionState(CompanionState.IDLE)
                            return@launch
                        }
                        val stt = aiFacade.transcribeAudioWav(wav)
                        val spokenText = stt.getOrNull()
                        if (spokenText.isNullOrBlank()) {
                            pill.statusText.text = stt.exceptionOrNull()?.localizedMessage ?: "STT failed"
                            overlayStore.setCompanionState(CompanionState.IDLE)
                            return@launch
                        }
                        pill.statusText.text = "You: ${spokenText.take(36)}"
                        val answer = aiFacade.askQuickChat(spokenText)
                        val reply = answer.getOrNull()
                        if (reply.isNullOrBlank()) {
                            pill.statusText.text = answer.exceptionOrNull()?.localizedMessage ?: "Reply failed"
                            overlayStore.setCompanionState(CompanionState.IDLE)
                            return@launch
                        }
                        pill.statusText.text = reply.take(64)
                        aiFacade.speakText(reply, key = "floating_live_voice") { speaking ->
                            overlayStore.setCompanionState(if (speaking) CompanionState.SPEAKING else CompanionState.IDLE)
                            if (!speaking) {
                                pill.statusText.text = "Voice Ready • Tap Mic"
                            }
                        }
                    }
                } else {
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        Toast.makeText(this, "Grant Microphone permission in Permissions & Diagnostics first.", Toast.LENGTH_LONG).show()
                        return@createLiveVoicePill
                    }
                    aiFacade.stopSpeaking()
                    startOverlayForeground(usingMicrophone = true)
                    isRecordingForTarget = "live_voice"
                    recorder.startRecording(maxDurationSeconds = 30f)
                    pill.micButton.text = "Send"
                    pill.statusText.text = "Listening..."
                    overlayStore.setCompanionState(CompanionState.PLAYFUL)
                }
            },
            onClose = {
                aiFacade.stopSpeaking()
                dismissPanelOnly()
                overlayStore.setCompanionState(CompanionState.IDLE)
                scheduleAutoDim()
            }
        )
        showNonFocusableCenterPanel(pill.root, gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, yOffsetDp = 42f)
    }

    private fun openClipboardMemoryPanel() {
        dismissPanelOnly()
        val (screenW, _) = getScreenMetrics()
        val initialClip = readClipboardText()
        lateinit var panel: FloatingOverlayViews.ClipboardPanelHandles
        panel = FloatingOverlayViews.createClipboardMemoryPanel(
            context = this,
            screenWidthPx = screenW,
            initialClipboardText = initialClip,
            onRefreshClipboard = { readClipboardText() },
            onSaveMemory = { note ->
                serviceScope.launch {
                    panel.outputText.visibility = View.VISIBLE
                    panel.outputText.text = "Saving to SilverPlace Memory..."
                    overlayStore.setCompanionState(CompanionState.THINKING)
                    val res = aiFacade.saveToSilverPlaceMemory(note)
                    res.onSuccess {
                        panel.outputText.text = "Saved to SilverPlace Memory."
                        overlayStore.setCompanionState(CompanionState.SUCCESS)
                        delay(900L)
                        if (!isAgentRunningNow) overlayStore.setCompanionState(CompanionState.IDLE)
                    }.onFailure { err ->
                        panel.outputText.text = err.localizedMessage ?: "Save failed."
                        overlayStore.setCompanionState(CompanionState.IDLE)
                    }
                }
            },
            onSummarize = { note ->
                runClipboardAiAction(panel, note, "summarize")
            },
            onExplain = { note ->
                runClipboardAiAction(panel, note, "explain")
            },
            onClose = {
                dismissPanelOnly()
                scheduleAutoDim()
            }
        )
        showFocusableBottomPanel(panel.root, gravity = Gravity.CENTER)
    }

    private fun runClipboardAiAction(
        panel: FloatingOverlayViews.ClipboardPanelHandles,
        text: String,
        mode: String
    ) {
        activeTaskJob?.cancel()
        panel.outputText.visibility = View.VISIBLE
        panel.outputText.text = "Processing..."
        overlayStore.setCompanionState(CompanionState.THINKING)
        activeTaskJob = serviceScope.launch {
            val res = aiFacade.processClipboardAction(text, mode) { partial ->
                panel.outputText.text = partial
            }
            res.onSuccess { full ->
                panel.outputText.text = full
                overlayStore.setCompanionState(CompanionState.SUCCESS)
                delay(900L)
                if (!isAgentRunningNow) overlayStore.setCompanionState(CompanionState.IDLE)
            }.onFailure { err ->
                panel.outputText.text = err.localizedMessage ?: "Action failed."
                overlayStore.setCompanionState(CompanionState.IDLE)
            }
        }
    }

    private fun openStatusPerchCard() {
        dismissPanelOnly()
        val handles = FloatingOverlayViews.createStatusPerchCard(
            context = this,
            modeLabel = overlayStore.settings.value.floatingMode.displayName,
            onPerchToEdge = {
                dismissPanelOnly()
                overlayStore.setCompanionState(CompanionState.EDGE_PERCH)
            },
            onHideOverlay = {
                dismissArcAndPanels()
                overlayStore.setOverlayEnabled(false)
                stopSelf()
            },
            onClose = {
                dismissPanelOnly()
                scheduleAutoDim()
            }
        )
        showNonFocusableCenterPanel(handles.root, gravity = Gravity.CENTER)
        serviceScope.launch {
            val online = aiFacade.probeServerOnline()
            handles.statusText.text = if (online) "ronova-server: Online" else "ronova-server: Offline"
            val dotBg = handles.dotView.background as? GradientDrawable
            dotBg?.setColor(if (online) FloatingOverlayViews.GREEN_ONLINE else FloatingOverlayViews.CRIMSON_PRIMARY)
        }
    }

    // --- Shared Window & Device Helpers ---

    private fun showFocusableBottomPanel(
        view: View,
        gravity: Int = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        editTextToFocus: EditText? = null
    ) {
        dismissPanelOnly()
        val baseBottomMargin = dp(16f)
        @Suppress("DEPRECATION")
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            this.gravity = gravity
            y = baseBottomMargin
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        }

        val isBottomAnchored = (gravity and Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM
        fun syncBottomPanelOffset(target: View) {
            if (!isBottomAnchored || !target.isAttachedToWindow) return
            val (_, screenH) = getScreenMetrics()
            val visibleRect = android.graphics.Rect()
            target.getWindowVisibleDisplayFrame(visibleRect)
            val nextY = OverlayKeyboardCalculator.computeBottomPanelOffsetPx(
                screenHeightPx = screenH,
                visibleFrameBottomPx = visibleRect.bottom,
                imeInsetBottomPx = lastImeInsetPx,
                navInsetBottomPx = lastNavInsetPx,
                baseMarginPx = baseBottomMargin,
                panelHeightPx = target.height,
                topSafeMarginPx = dp(32f)
            )
            if (lp.y != nextY) {
                lp.y = nextY
                runCatching { windowManager.updateViewLayout(target, lp) }
            }
        }

        if (isBottomAnchored) {
            ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
                lastImeInsetPx = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                lastNavInsetPx = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
                syncBottomPanelOffset(v)
                insets
            }
            val layoutListener = ViewTreeObserver.OnGlobalLayoutListener {
                syncBottomPanelOffset(view)
            }
            activePanelListenerView = view
            activePanelLayoutListener = layoutListener
            view.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        }

        runCatching {
            windowManager.addView(view, lp)
            activePanelView = view
            ViewCompat.requestApplyInsets(view)
            if (editTextToFocus != null) {
                view.post {
                    editTextToFocus.requestFocus()
                    val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.showSoftInput(editTextToFocus, InputMethodManager.SHOW_IMPLICIT)
                    syncBottomPanelOffset(view)
                }
                view.postDelayed({ syncBottomPanelOffset(view) }, 140L)
            }
        }
    }

    private fun showNonFocusableCenterPanel(
        view: View,
        gravity: Int = Gravity.CENTER,
        yOffsetDp: Float = 0f
    ) {
        dismissPanelOnly()
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            this.gravity = gravity
            y = dp(yOffsetDp)
        }
        runCatching {
            windowManager.addView(view, lp)
            activePanelView = view
        }
    }

    private fun toggleMicIntoInput(
        targetKey: String,
        micButton: android.widget.TextView,
        editText: android.widget.EditText,
        autoSubmit: Boolean,
        onTranscriptReady: (String) -> Unit
    ) {
        if (isRecordingForTarget == targetKey) {
            isRecordingForTarget = null
            micButton.text = "..."
            serviceScope.launch {
                startOverlayForeground(usingMicrophone = false)
                val wav = recorder.stopRecording()
                micButton.text = "Mic"
                if (wav == null || wav.isEmpty()) {
                    Toast.makeText(this@RonovaFloatingOverlayService, "No speech captured.", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                overlayStore.setCompanionState(CompanionState.THINKING)
                val sttRes = aiFacade.transcribeAudioWav(wav)
                val transcript = sttRes.getOrNull()
                if (!transcript.isNullOrBlank()) {
                    editText.setText(transcript)
                    editText.setSelection(transcript.length)
                    if (autoSubmit) {
                        onTranscriptReady(transcript)
                        editText.setText("")
                    } else {
                        overlayStore.setCompanionState(CompanionState.IDLE)
                    }
                } else {
                    overlayStore.setCompanionState(CompanionState.IDLE)
                    Toast.makeText(
                        this@RonovaFloatingOverlayService,
                        sttRes.exceptionOrNull()?.localizedMessage ?: "Unable to transcribe audio.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Grant Microphone permission in Settings -> Permissions first.", Toast.LENGTH_LONG).show()
                return
            }
            stopRecordingIfAny()
            startOverlayForeground(usingMicrophone = true)
            isRecordingForTarget = targetKey
            recorder.startRecording(maxDurationSeconds = 30f)
            micButton.text = "Stop"
            overlayStore.setCompanionState(CompanionState.PLAYFUL)
        }
    }

    private fun stopRecordingIfAny() {
        if (isRecordingForTarget != null) {
            isRecordingForTarget = null
            recorder.cancelRecording()
            startOverlayForeground(usingMicrophone = false)
        }
    }

    private fun readClipboardText(): String {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return ""
        if (clip.itemCount <= 0) return ""
        return runCatching { clip.getItemAt(0).coerceToText(this)?.toString().orEmpty() }.getOrDefault("")
    }

    private fun copyToClipboard(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        runCatching {
            cm.setPrimaryClip(ClipData.newPlainText("Ronova", clean))
            Toast.makeText(this, "Copied to clipboard", Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val CHANNEL_ID = "ronova_floating_overlay_channel"
        private const val NOTIFICATION_ID = 3901
        private const val ORB_SIZE_DP = 58f
        private const val EDGE_MARGIN_DP = 4f

        const val ACTION_START = "com.example.overlay.ACTION_START"
        const val ACTION_STOP = "com.example.overlay.ACTION_STOP"
        const val ACTION_TOGGLE_HIDE = "com.example.overlay.ACTION_TOGGLE_HIDE"

        fun start(context: Context): Boolean {
            val appCtx = context.applicationContext
            if (!Settings.canDrawOverlays(appCtx)) return false
            val intent = Intent(appCtx, RonovaFloatingOverlayService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(appCtx, intent)
            return true
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                appCtx.stopService(Intent(appCtx, RonovaFloatingOverlayService::class.java))
            }
        }
    }
}
