package com.example.littleclicker.service

import android.app.AlertDialog
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.littleclicker.autoclick.AutoClickCoordinator
import com.example.littleclicker.autoclick.AutoClickActionType
import com.example.littleclicker.autoclick.AutoClickPoint
import com.example.littleclicker.autoclick.AutoClickRecordingMode
import com.example.littleclicker.autoclick.AutoClickRunState
import com.example.littleclicker.autoclick.displayName
import com.example.littleclicker.autoclick.isExecuting
import com.example.littleclicker.autoclick.resolvedEndX
import com.example.littleclicker.autoclick.resolvedEndY
import com.example.littleclicker.ui.createAddActionDialog
import com.example.littleclicker.ui.createPointEditDialog
import com.example.littleclicker.autoclick.usesScreenCoordinates
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val FLOATING_PANEL_SCALE_FACTOR = 1f
private const val POINT_BUBBLE_SCALE_FACTOR = 0.75f
private const val CENTER_DOT_SIZE_DP = 6f
private const val CENTER_DOT_COLOR = 0xFFFF3B30.toInt()

class FloatingWindowService : LifecycleService() {

    private lateinit var windowManager: WindowManager

    private var panelView: ComposeView? = null
    private var panelLayoutParams: WindowManager.LayoutParams? = null
    private var recordCaptureView: ComposeView? = null
    private var recordCaptureLayoutParams: WindowManager.LayoutParams? = null
    private var panelSize: IntSize = IntSize.Zero
    private var panelOffset: IntOffset = IntOffset(72, 180)
    /** 悬浮窗坐标原点在屏幕上的位置（通常位于状态栏下方），由面板实际位置测得。 */
    private var overlayOrigin: IntOffset = IntOffset.Zero

    private val pointViews = linkedMapOf<Int, PointOverlayGroup>()
    /** 是否隐藏屏幕上的全部点位；仅本次悬浮窗有效，重新打开后恢复显示，不影响执行。 */
    private val pointsHidden = MutableStateFlow(false)
    /** 点位中心红点，始终位于所有点位窗口之上；键为（点位 id，是否为滑动终点）。 */
    private val centerDots = linkedMapOf<Pair<Int, Boolean>, CenterDot>()
    /** 新增气泡窗口会盖住已有红点，置位后下次同步时重建红点以恢复置顶。 */
    private var centerDotsCovered = false
    private val viewHosts = mutableMapOf<View, OverlayHost>()
    private var profileCollectJob: Job? = null
    private var runtimeCollectJob: Job? = null
    private var recordingCollectJob: Job? = null
    private var displayMonitorJob: Job? = null
    private var recordCapturePassthroughJob: Job? = null
    private var pointEditDialog: AlertDialog? = null
    private var overlaysLoweredForDialog: Boolean = false
    @Volatile
    private var ignoreRecordInputUntilMillis: Long = 0L

    private val bubbleSizePx by lazy {
        (76f * POINT_BUBBLE_SCALE_FACTOR * resources.displayMetrics.density).roundToInt()
    }
    private val bubbleHalfPx: Int
        get() = bubbleSizePx / 2

    private val centerDotSizePx by lazy {
        (CENTER_DOT_SIZE_DP * resources.displayMetrics.density).roundToInt().coerceAtLeast(2)
    }

    private lateinit var viewTreeSavedStateOwner: OverlaySavedStateOwner

    override fun onCreate() {
        super.onCreate()
        AutoClickCoordinator.initialize(this)
        viewTreeSavedStateOwner = OverlaySavedStateOwner()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                persistProfileBeforeClose(showFailureToast = false)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START, null -> showOverlayIfNeeded()
            else -> showOverlayIfNeeded()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        removeAllOverlays()
        pointEditDialog?.dismiss()
        pointEditDialog = null
        if (::viewTreeSavedStateOwner.isInitialized) {
            viewTreeSavedStateOwner.markDestroyed()
        }
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        panelView?.post { onDisplayChanged() }
    }

    private fun showOverlayIfNeeded() {
        if (panelView != null) return
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
            _overlayVisible.value = false
            stopSelf()
            return
        }

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createRecordCaptureOverlay()
        createPanelOverlay()
        syncPointOverlays(AutoClickCoordinator.profile.value.points)
        _overlayVisible.value = true

        profileCollectJob?.cancel()
        profileCollectJob = lifecycleScope.launch {
            AutoClickCoordinator.profile.collect { profile ->
                syncPointOverlays(profile.points)
                setPointOverlaysTouchable(shouldPointOverlaysBeTouchableNow())
            }
        }

        runtimeCollectJob?.cancel()
        runtimeCollectJob = lifecycleScope.launch {
            AutoClickCoordinator.runtime.collect {
                setPointOverlaysTouchable(shouldPointOverlaysBeTouchableNow())
            }
        }

        recordingCollectJob?.cancel()
        recordingCollectJob = lifecycleScope.launch {
            AutoClickCoordinator.recording.collect { recording ->
                if (!recording.isRecording) {
                    recordCapturePassthroughJob?.cancel()
                    recordCapturePassthroughJob = null
                }
                val shouldCaptureInput = recording.isRecording && !shouldIgnoreRecordedInput()
                setRecordCaptureTouchable(shouldCaptureInput)
                setPointOverlaysTouchable(shouldPointOverlaysBeTouchableNow())
            }
        }

        startDisplayMonitor()
    }

    private fun createPanelOverlay() {
        val view = createThemedComposeView { isDarkTheme ->
                    val runtime by AutoClickCoordinator.runtime.collectAsState()
                    val recording by AutoClickCoordinator.recording.collectAsState()
                    val profile by AutoClickCoordinator.profile.collectAsState()
                    val isPointsHidden by pointsHidden.collectAsState()
                    FloatingPanel(
                        runState = runtime.state,
                        runMessage = runtime.message,
                        isRecording = recording.isRecording,
                        isLayoutLocked = profile.layoutLocked,
                        isCollapsed = profile.panelCollapsed,
                        isPointsHidden = isPointsHidden,
                        onToggleCollapse = {
                            AutoClickCoordinator.updatePanelCollapsed(!profile.panelCollapsed)
                        },
                        onSizeChanged = { size ->
                            panelSize = size
                            updatePanelOffset(panelOffset)
                        },
                        onDrag = { drag ->
                            val desired = IntOffset(panelOffset.x + drag.x, panelOffset.y + drag.y)
                            updatePanelOffset(desired)
                        },
                        onToggleRun = {
                            if (recording.isRecording) {
                                toast("录制中禁止执行脚本")
                                return@FloatingPanel
                            }
                            val changed = if (runtime.state.isExecuting) {
                                AutoClickCoordinator.stop()
                            } else {
                                AutoClickCoordinator.startNow()
                            }
                            if (!changed) toast("操作失败，请先检查无障碍服务")
                        },
                        onToggleRecord = {
                            if (!recording.isRecording && runtime.state.isExecuting) {
                                toast("执行中禁止启动录制")
                                return@FloatingPanel
                            }
                            val changed = if (recording.isRecording) {
                                AutoClickCoordinator.stopRecording()
                            } else {
                                AutoClickCoordinator.startRecording()
                            }
                            if (!changed) toast("当前状态无法切换录制")
                        },
                        onAddAction = {
                            showAddActionDialog()
                        },
                        onDeleteLatest = {
                            val removed = AutoClickCoordinator.removeLatestPoint()
                            toast(
                                if (removed == null) "没有可删除的动作"
                                else "已删除最新动作：${removed.actionType.displayName}"
                            )
                        },
                        onToggleLayoutLock = {
                            val nextLocked = !profile.layoutLocked
                            AutoClickCoordinator.updateLayoutLocked(nextLocked)
                            val saveResult = AutoClickCoordinator.saveProfile()
                            setPointOverlaysTouchable(shouldPointOverlaysBeTouchableNow())
                            val tip = if (saveResult.isSuccess) {
                                if (nextLocked) {
                                    "布局已锁定"
                                } else {
                                    "布局已解锁"
                                }
                            } else {
                                val stateText = if (nextLocked) "锁定" else "解锁"
                                "布局已$stateText，但保存失败：${saveResult.exceptionOrNull()?.message ?: "未知错误"}"
                            }
                            toast(tip)
                        },
                        onTogglePointsHidden = {
                            val nextHidden = !isPointsHidden
                            setPointsHidden(nextHidden)
                            toast(if (nextHidden) "点位已隐藏" else "点位已显示")
                        },
                        onClosePanel = {
                            val saved = persistProfileBeforeClose(showFailureToast = true)
                            toast(if (saved) "动作悬浮窗已关闭" else "动作悬浮窗已关闭（本次保存失败）")
                            stopSelf()
                        },
                        isDarkTheme = isDarkTheme,
                        scaleFactor = FLOATING_PANEL_SCALE_FACTOR
                    )
        }

        val params = createLayoutParams(
            width = WindowManager.LayoutParams.WRAP_CONTENT,
            height = WindowManager.LayoutParams.WRAP_CONTENT
        ).apply {
            x = panelOffset.x
            y = panelOffset.y
        }

        addManagedOverlayView(view, params)
        panelView = view
        panelLayoutParams = params
        syncOverlayCoordinateOffset(view, params)
    }

    private fun setPointsHidden(hidden: Boolean) {
        if (pointsHidden.value == hidden) return
        pointsHidden.value = hidden
        rebuildPointOverlaysFromProfile()
    }

    private fun syncPointOverlays(points: List<AutoClickPoint>) {
        // 隐藏时直接移除点位窗口，既不显示也不拦截触摸。
        if (pointsHidden.value) {
            clearPointOverlays()
            return
        }
        val pointIds = points.map { it.id }.toSet()
        val removedIds = pointViews.keys.filter { it !in pointIds }
        removedIds.forEach { id ->
            removePointOverlayGroup(pointViews.remove(id))
        }

        points.forEach { point ->
            if (!point.actionType.usesScreenCoordinates) {
                removePointOverlayGroup(pointViews.remove(point.id))
                return@forEach
            }
            val pointCenter = IntOffset(point.x, point.y)
            if (point.actionType == AutoClickActionType.Swipe) {
                val pointEnd = IntOffset(point.resolvedEndX, point.resolvedEndY)
                if (!isPointCenterVisibleOnScreen(pointCenter) || !isPointCenterVisibleOnScreen(pointEnd)) {
                    removePointOverlayGroup(pointViews.remove(point.id))
                    return@forEach
                }
                syncSwipePointOverlay(
                    pointId = point.id,
                    start = clampPointCenter(pointCenter),
                    end = clampPointCenter(pointEnd)
                )
            } else {
                if (!isPointCenterVisibleOnScreen(pointCenter)) {
                    removePointOverlayGroup(pointViews.remove(point.id))
                    return@forEach
                }
                syncClickPointOverlay(pointId = point.id, center = clampPointCenter(pointCenter))
            }
        }
        syncCenterDots(points)
    }

    private fun syncCenterDots(points: List<AutoClickPoint>) {
        val centers = buildMap {
            points.filter { it.id in pointViews }.forEach { point ->
                put(point.id to false, clampPointCenter(IntOffset(point.x, point.y)))
                if (point.actionType == AutoClickActionType.Swipe) {
                    put(point.id to true, clampPointCenter(IntOffset(point.resolvedEndX, point.resolvedEndY)))
                }
            }
        }
        // 先添加新红点再移除旧红点，避免置顶时闪烁。
        val staleKeys = if (centerDotsCovered) centerDots.keys.toList() else centerDots.keys.filter { it !in centers }
        val staleDots = staleKeys.mapNotNull { centerDots.remove(it) }
        centerDotsCovered = false
        centers.forEach { (key, center) ->
            val dot = centerDots[key]
            if (dot == null) {
                centerDots[key] = createCenterDot(center)
            } else {
                updateOverlayWindow(
                    view = dot.view,
                    params = dot.layoutParams,
                    x = center.x - centerDotSizePx / 2,
                    y = center.y - centerDotSizePx / 2,
                    width = centerDotSizePx,
                    height = centerDotSizePx
                )
            }
        }
        staleDots.forEach { removeManagedOverlayView(it.view) }
    }

    private fun createCenterDot(center: IntOffset): CenterDot {
        val view = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(CENTER_DOT_COLOR)
            }
        }
        val params = createLayoutParams(width = centerDotSizePx, height = centerDotSizePx).apply {
            x = center.x - centerDotSizePx / 2
            y = center.y - centerDotSizePx / 2
            // 红点仅作标记，触摸始终交给下方气泡处理。
            setTouchable(false)
            if (overlaysLoweredForDialog) alpha = DIALOG_OVERLAY_ALPHA
        }
        addManagedOverlayView(view, params)
        return CenterDot(view = view, layoutParams = params)
    }

    private fun clearPointOverlays() {
        pointViews.values.forEach(::removePointOverlayGroup)
        pointViews.clear()
        centerDots.values.forEach { removeManagedOverlayView(it.view) }
        centerDots.clear()
    }

    private fun rebuildPointOverlaysFromProfile() {
        clearPointOverlays()
        syncPointOverlays(AutoClickCoordinator.profile.value.points)
        setPointOverlaysTouchable(shouldPointOverlaysBeTouchableNow())
    }

    /** 旋转或分辨率变化后重建点位并重新约束面板位置。 */
    private fun onDisplayChanged() {
        rebuildPointOverlaysFromProfile()
        updatePanelOffset(panelOffset)
        val view = panelView ?: return
        val params = panelLayoutParams ?: return
        syncOverlayCoordinateOffset(view, params)
    }

    private fun startDisplayMonitor() {
        displayMonitorJob?.cancel()
        displayMonitorJob = lifecycleScope.launch {
            var lastSignature = currentDisplaySignature()
            while (isActive) {
                delay(300L)
                val currentSignature = currentDisplaySignature()
                if (currentSignature == lastSignature) continue
                lastSignature = currentSignature
                onDisplayChanged()
            }
        }
    }

    private fun syncClickPointOverlay(pointId: Int, center: IntOffset) {
        val existing = pointViews[pointId]
        if (existing !is ClickPointOverlayGroup) {
            removePointOverlayGroup(existing)
            pointViews[pointId] = createClickPointOverlay(pointId, center)
            return
        }
        moveBubble(existing.bubble, center)
    }

    private fun syncSwipePointOverlay(pointId: Int, start: IntOffset, end: IntOffset) {
        val existing = pointViews[pointId]
        if (existing !is SwipePointOverlayGroup) {
            removePointOverlayGroup(existing)
            pointViews[pointId] = createSwipePointOverlay(pointId, start, end)
            return
        }

        moveBubble(existing.startBubble, start)
        moveBubble(existing.endBubble, end)

        val lineSpec = buildSwipeLineSpec(start = start, end = end)
        updateOverlayWindow(
            view = existing.line.view,
            params = existing.line.layoutParams,
            x = lineSpec.x,
            y = lineSpec.y,
            width = lineSpec.width,
            height = lineSpec.height
        )
        bindSwipeLineContent(existing.line.view, lineSpec)
    }

    private fun createClickPointOverlay(pointId: Int, center: IntOffset): ClickPointOverlayGroup {
        val bubble = createBubbleOverlay(pointId, center, labelSuffix = "", swipeOnly = false) { point, drag ->
            val bounded = clampPointCenter(IntOffset(point.x + drag.x, point.y + drag.y))
            AutoClickCoordinator.updatePoint(point.id) {
                it.copy(x = bounded.x, y = bounded.y, actionType = AutoClickActionType.Click)
            }
        }
        return ClickPointOverlayGroup(bubble = bubble)
    }

    private fun createSwipePointOverlay(pointId: Int, start: IntOffset, end: IntOffset): SwipePointOverlayGroup {
        // 先添加连线，后添加两端气泡，保证气泡位于连线上方。
        val lineSpec = buildSwipeLineSpec(start = start, end = end)
        val lineView = createComposeView()
        bindSwipeLineContent(lineView, lineSpec)
        val lineParams = createLayoutParams(width = lineSpec.width, height = lineSpec.height).apply {
            x = lineSpec.x
            y = lineSpec.y
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        addManagedOverlayView(lineView, lineParams)
        val lineOverlay = PointOverlay(view = lineView, layoutParams = lineParams, alwaysNotTouchable = true)

        val startOverlay = createBubbleOverlay(pointId, start, labelSuffix = "起", swipeOnly = true) { point, drag ->
            val bounded = clampPointCenter(IntOffset(point.x + drag.x, point.y + drag.y))
            AutoClickCoordinator.updatePoint(point.id) { it.copy(x = bounded.x, y = bounded.y) }
        }
        val endOverlay = createBubbleOverlay(pointId, end, labelSuffix = "终", swipeOnly = true) { point, drag ->
            val bounded = clampPointCenter(IntOffset(point.resolvedEndX + drag.x, point.resolvedEndY + drag.y))
            AutoClickCoordinator.updatePoint(point.id) { it.copy(endX = bounded.x, endY = bounded.y) }
        }

        return SwipePointOverlayGroup(
            startBubble = startOverlay,
            endBubble = endOverlay,
            line = lineOverlay
        )
    }

    /**
     * 创建一个可拖动、长按编辑的点位气泡。
     * [onDrag] 收到的是拖动时刻的最新动作，避免使用组合时捕获的旧坐标。
     */
    private fun createBubbleOverlay(
        pointId: Int,
        center: IntOffset,
        labelSuffix: String,
        swipeOnly: Boolean,
        onDrag: (AutoClickPoint, IntOffset) -> Unit,
    ): PointOverlay {
        val view = createThemedComposeView { isDarkTheme ->
            val profile by AutoClickCoordinator.profile.collectAsState()
            val index = profile.points.indexOfFirst { it.id == pointId }
            val point = profile.points.getOrNull(index)
            if (point != null && (!swipeOnly || point.actionType == AutoClickActionType.Swipe)) {
                TargetBubble(
                    label = "${index + 1}$labelSuffix",
                    onDrag = { drag ->
                        if (drag == IntOffset.Zero) return@TargetBubble
                        val latest = AutoClickCoordinator.profile.value.points
                            .firstOrNull { it.id == pointId } ?: return@TargetBubble
                        onDrag(latest, drag)
                    },
                    onLongPress = { showPointEditDialog(point) },
                    isDarkTheme = isDarkTheme,
                    scaleFactor = POINT_BUBBLE_SCALE_FACTOR
                )
            }
        }
        val windowOffset = centerToWindowOffset(center)
        val params = createLayoutParams(width = bubbleSizePx, height = bubbleSizePx).apply {
            x = windowOffset.x
            y = windowOffset.y
            setTouchable(shouldPointOverlaysBeTouchableNow())
        }
        addManagedOverlayView(view, params)
        centerDotsCovered = true
        return PointOverlay(view = view, layoutParams = params)
    }

    private fun moveBubble(overlay: PointOverlay, center: IntOffset) {
        val windowOffset = centerToWindowOffset(center)
        updateOverlayWindow(
            view = overlay.view,
            params = overlay.layoutParams,
            x = windowOffset.x,
            y = windowOffset.y,
            width = bubbleSizePx,
            height = bubbleSizePx
        )
    }

    private fun updateOverlayWindow(
        view: View,
        params: WindowManager.LayoutParams,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    ) {
        if (params.x == x && params.y == y && params.width == width && params.height == height) {
            return
        }
        params.x = x
        params.y = y
        params.width = width
        params.height = height
        updateManagedOverlayView(view, params)
    }

    private fun removePointOverlayGroup(group: PointOverlayGroup?) {
        group?.overlays()?.forEach { overlay ->
            removeManagedOverlayView(overlay.view)
        }
    }

    private fun bindSwipeLineContent(view: ComposeView, spec: SwipeLineSpec) {
        view.setContent {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawLine(
                    color = Color(0xFF3A86FF),
                    start = spec.startOffset,
                    end = spec.endOffset,
                    strokeWidth = 2.dp.toPx()
                )
            }
        }
    }

    private fun buildSwipeLineSpec(start: IntOffset, end: IntOffset): SwipeLineSpec {
        val density = resources.displayMetrics.density
        val padding = max(2, (2f * density).roundToInt())
        val x = (min(start.x, end.x) - padding).coerceAtLeast(0)
        val y = (min(start.y, end.y) - padding).coerceAtLeast(0)
        val width = (kotlin.math.abs(start.x - end.x).coerceAtLeast(1) + padding * 2)
        val height = (kotlin.math.abs(start.y - end.y).coerceAtLeast(1) + padding * 2)
        return SwipeLineSpec(
            x = x,
            y = y,
            width = width,
            height = height,
            startOffset = Offset((start.x - x).toFloat(), (start.y - y).toFloat()),
            endOffset = Offset((end.x - x).toFloat(), (end.y - y).toFloat())
        )
    }

    private fun updatePanelOffset(desiredOffset: IntOffset) {
        val bounded = clampPanel(desiredOffset)
        panelOffset = bounded

        val params = panelLayoutParams ?: return
        val view = panelView ?: return
        if (params.x != bounded.x || params.y != bounded.y) {
            params.x = bounded.x
            params.y = bounded.y
            updateManagedOverlayView(view, params)
            syncOverlayCoordinateOffset(view, params)
        }
    }

    private fun clampPanel(offset: IntOffset): IntOffset {
        val screen = getScreenSize()
        val maxX = (screen.width - overlayOrigin.x - panelSize.width).coerceAtLeast(0)
        val maxY = (screen.height - overlayOrigin.y - panelSize.height).coerceAtLeast(0)
        return IntOffset(
            x = offset.x.coerceIn(0, maxX),
            y = offset.y.coerceIn(0, maxY)
        )
    }

    /** 把点位中心限制在屏幕内；气泡自身可以越过屏幕边缘，因此中心能到达最边上的像素。 */
    private fun clampPointCenter(center: IntOffset): IntOffset {
        val screen = getScreenSize()
        val maxX = (screen.width - overlayOrigin.x - 1).coerceAtLeast(0)
        val maxY = (screen.height - overlayOrigin.y - 1).coerceAtLeast(0)
        return IntOffset(
            x = center.x.coerceIn(0, maxX),
            y = center.y.coerceIn(0, maxY)
        )
    }

    private fun centerToWindowOffset(center: IntOffset): IntOffset {
        return IntOffset(
            x = center.x - bubbleHalfPx,
            y = center.y - bubbleHalfPx
        )
    }

    private fun syncOverlayCoordinateOffset(
        view: ComposeView,
        params: WindowManager.LayoutParams,
    ) {
        view.post {
            val location = IntArray(2)
            runCatching { view.getLocationOnScreen(location) }
                .onSuccess {
                    val origin = IntOffset(location[0] - params.x, location[1] - params.y)
                    AutoClickCoordinator.updateOverlayCoordinateOffset(offsetX = origin.x, offsetY = origin.y)
                    if (origin != overlayOrigin) {
                        // 可用范围随原点变化，重新约束面板和点位。
                        overlayOrigin = origin
                        updatePanelOffset(panelOffset)
                        syncPointOverlays(AutoClickCoordinator.profile.value.points)
                    }
                }
        }
    }

    private fun getScreenSize(): IntSize = realScreenSize()

    private fun isPointCenterVisibleOnScreen(center: IntOffset): Boolean {
        val screen = getScreenSize()
        return center.x in 0 until screen.width && center.y in 0 until screen.height
    }

    private fun currentDisplaySignature(): String {
        val size = getScreenSize()
        val rotation = resources.configuration.orientation
        return "${size.width}x${size.height}:$rotation"
    }

    private fun showPointEditDialog(point: AutoClickPoint) {
        pointEditDialog?.dismiss()
        val dialog = createPointEditDialog(this, point, allowDelete = true)
        dialog.setOnDismissListener {
            if (pointEditDialog === dialog) {
                pointEditDialog = null
            }
            restoreOverlaysAfterDialog()
        }
        // 编辑期间隐藏动作悬浮层，避免遮挡弹窗。
        lowerOverlaysForDialog()
        pointEditDialog = dialog
        if (!showAsOverlay(dialog)) {
            pointEditDialog = null
            restoreOverlaysAfterDialog()
            toast("打开编辑框失败，请重试")
        }
    }

    private fun showAddActionDialog() {
        val dialog = createAddActionDialog(this) { added ->
            // 隐藏状态下新增点位时恢复显示，否则看不到新点位、无法调整位置。
            if (added.actionType.usesScreenCoordinates) setPointsHidden(false)
        }
        dialog.setOnDismissListener { restoreOverlaysAfterDialog() }
        // 新点位默认在屏幕中心，会挡住同样居中的菜单，需临时隐藏悬浮层。
        lowerOverlaysForDialog()
        if (!showAsOverlay(dialog)) restoreOverlaysAfterDialog()
    }

    /** Service 中弹出的对话框必须使用悬浮窗类型。 */
    private fun showAsOverlay(dialog: AlertDialog): Boolean {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        dialog.window?.setType(type)
        return runCatching { dialog.show() }.isSuccess
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun createRecordCaptureOverlay() {
        if (recordCaptureView != null) return
        val view = createComposeView().apply {
            setContent {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val start = down.position
                                val downUptime = down.uptimeMillis
                                val downWallClockMillis = System.currentTimeMillis()
                                var last = start
                                var upUptime = downUptime
                                var moved = false

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull()
                                        ?: break
                                    if (change.positionChanged()) {
                                        moved = true
                                        last = change.position
                                    }
                                    if (change.changedToUpIgnoreConsumed()) {
                                        last = change.position
                                        upUptime = change.uptimeMillis
                                        break
                                    }
                                    if (!change.pressed) {
                                        break
                                    }
                                }
                                if (shouldIgnoreRecordedInput()) return@awaitEachGesture

                                val rawDuration = (upUptime - downUptime).coerceAtLeast(1L)
                                val actionType = if (isSwipeGesture(start, last, moved, rawDuration)) {
                                    AutoClickActionType.Swipe
                                } else {
                                    AutoClickActionType.Click
                                }
                                val recorded = AutoClickCoordinator.addRecordedAction(
                                    actionType = actionType,
                                    startX = start.x.roundToInt(),
                                    startY = start.y.roundToInt(),
                                    endX = if (actionType == AutoClickActionType.Swipe) last.x.roundToInt() else null,
                                    endY = if (actionType == AutoClickActionType.Swipe) last.y.roundToInt() else null,
                                    touchDurationMs = rawDuration,
                                    actionStartAtMillis = downWallClockMillis
                                )
                                if (recorded != null) onActionRecorded(recorded)
                            }
                        }
                )
            }
        }

        val params = createLayoutParams(
            width = WindowManager.LayoutParams.MATCH_PARENT,
            height = WindowManager.LayoutParams.MATCH_PARENT
        ).apply {
            x = 0
            y = 0
            // 录制层铺满可用区域即可，不需要越界。
            flags = (flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS.inv()) or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        addManagedOverlayView(view, params)
        recordCaptureView = view
        recordCaptureLayoutParams = params
    }

    /** 录制成功后提示，并在“录制时穿透”模式下把动作回放到底层应用。 */
    private fun onActionRecorded(recorded: AutoClickPoint) {
        val count = AutoClickCoordinator.recording.value.recordedCount
        toast("已录制 $count.${recorded.actionType.displayName}")
        if (AutoClickCoordinator.profile.value.recordingMode != AutoClickRecordingMode.RecordAndPassThrough) return

        // 滑动回放前多等一会儿，降低悬浮层状态切换导致短滑动回放失败的概率。
        val replayDelayMs = if (recorded.actionType == AutoClickActionType.Swipe) {
            RECORDED_SWIPE_REPLAY_DELAY_MS
        } else {
            RECORDED_CLICK_REPLAY_DELAY_MS
        }
        val replayed = AutoClickAccessibilityService.replayRecordedAction(
            point = recorded,
            triggerDelayMs = replayDelayMs,
            allowWhenRecording = true
        )
        if (replayed) {
            armRecordReplayPassThroughWindow(
                triggerDelayMs = replayDelayMs,
                touchDurationMs = recorded.touchDurationMs
            )
        } else {
            toast("动作已录制，自动模拟失败（请检查无障碍）")
        }
    }

    private fun isSwipeGesture(start: Offset, end: Offset, moved: Boolean, durationMs: Long): Boolean {
        if (!moved) return false
        val dx = (end.x - start.x).toDouble()
        val dy = (end.y - start.y).toDouble()
        val distance = hypot(dx, dy)
        return distance >= RECORDED_SWIPE_MIN_DISTANCE_PX || (distance >= RECORDED_SWIPE_QUICK_DISTANCE_PX && durationMs <= RECORDED_SWIPE_QUICK_DURATION_MS)
    }

    private fun setRecordCaptureTouchable(touchable: Boolean) {
        val view = recordCaptureView ?: return
        val params = recordCaptureLayoutParams ?: return
        if (params.setTouchable(touchable)) updateManagedOverlayView(view, params)
    }

    private fun shouldIgnoreRecordedInput(): Boolean {
        return SystemClock.uptimeMillis() <= ignoreRecordInputUntilMillis
    }

    private fun armRecordReplayPassThroughWindow(triggerDelayMs: Long, touchDurationMs: Long) {
        val now = SystemClock.uptimeMillis()
        val until = now +
            triggerDelayMs.coerceAtLeast(0L) +
            touchDurationMs.coerceAtLeast(1L) +
            RECORD_CAPTURE_IGNORE_EXTRA_MS
        ignoreRecordInputUntilMillis = max(ignoreRecordInputUntilMillis, until)

        setRecordCaptureTouchable(false)
        recordCapturePassthroughJob?.cancel()
        recordCapturePassthroughJob = lifecycleScope.launch {
            while (isActive) {
                val remaining = ignoreRecordInputUntilMillis - SystemClock.uptimeMillis()
                if (remaining <= 0L) {
                    break
                }
                delay(remaining)
            }
            val stillRecording = AutoClickCoordinator.recording.value.isRecording
            if (stillRecording) {
                setRecordCaptureTouchable(true)
            }
        }
    }

    private fun createLayoutParams(width: Int, height: Int): WindowManager.LayoutParams {
        val type = resolveOverlayWindowType()

        return WindowManager.LayoutParams(
            width,
            height,
            type,
            // NO_LIMITS：允许窗口越过屏幕边缘。否则系统会把贴边的窗口推回屏幕内，
            // 气泡中心到不了边缘，按面板位置测得的坐标原点也会出错，导致点击偏移。
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.START or Gravity.TOP
        }
    }

    private fun resolveOverlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (AutoClickAccessibilityService.isConnected()) {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            }
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun addManagedOverlayView(
        view: View,
        params: WindowManager.LayoutParams,
    ): Boolean {
        val useAccessibilityOverlay = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            params.type == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        if (useAccessibilityOverlay && AutoClickAccessibilityService.addOverlayView(view, params)) {
            viewHosts[view] = OverlayHost.Accessibility
            return true
        }

        if (useAccessibilityOverlay && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            params.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }

        return runCatching {
            windowManager.addView(view, params)
            viewHosts[view] = OverlayHost.SystemAlert
            true
        }.getOrElse {
            viewHosts.remove(view)
            false
        }
    }

    private fun updateManagedOverlayView(
        view: View,
        params: WindowManager.LayoutParams,
    ) {
        when (viewHosts[view]) {
            OverlayHost.Accessibility -> {
                AutoClickAccessibilityService.updateOverlayView(view, params)
            }

            OverlayHost.SystemAlert -> {
                runCatching { windowManager.updateViewLayout(view, params) }
            }

            null -> {
                if (!AutoClickAccessibilityService.updateOverlayView(view, params)) {
                    runCatching { windowManager.updateViewLayout(view, params) }
                }
            }
        }
    }

    private fun removeManagedOverlayView(view: View) {
        when (viewHosts.remove(view)) {
            OverlayHost.Accessibility -> {
                AutoClickAccessibilityService.removeOverlayView(view)
            }

            OverlayHost.SystemAlert -> {
                runCatching { windowManager.removeView(view) }
            }

            null -> {
                if (!AutoClickAccessibilityService.removeOverlayView(view)) {
                    runCatching { windowManager.removeView(view) }
                }
            }
        }
    }

    /** 跟随系统深浅色的悬浮层内容。 */
    private fun createThemedComposeView(content: @Composable (isDarkTheme: Boolean) -> Unit): ComposeView {
        return createComposeView().apply {
            setContent {
                val isDarkTheme = isSystemInDarkTheme()
                MaterialTheme(colorScheme = if (isDarkTheme) darkColorScheme() else lightColorScheme()) {
                    content(isDarkTheme)
                }
            }
        }
    }

    private fun createComposeView(): ComposeView {
        return ComposeView(this).apply {
            setViewTreeLifecycleOwner(viewTreeSavedStateOwner)
            setViewTreeSavedStateRegistryOwner(viewTreeSavedStateOwner)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        }
    }

    private fun removeAllOverlays() {
        profileCollectJob?.cancel()
        profileCollectJob = null
        runtimeCollectJob?.cancel()
        runtimeCollectJob = null
        recordingCollectJob?.cancel()
        recordingCollectJob = null
        displayMonitorJob?.cancel()
        displayMonitorJob = null
        recordCapturePassthroughJob?.cancel()
        recordCapturePassthroughJob = null

        panelView?.let { removeManagedOverlayView(it) }
        panelView = null
        panelLayoutParams = null

        recordCaptureView?.let { removeManagedOverlayView(it) }
        recordCaptureView = null
        recordCaptureLayoutParams = null

        clearPointOverlays()
        viewHosts.clear()
        ignoreRecordInputUntilMillis = 0L
        overlaysLoweredForDialog = false
        AutoClickCoordinator.stopRecording()
        _overlayVisible.value = false
    }

    private fun shouldPointOverlaysBeTouchableNow(): Boolean {
        val runtimeState = AutoClickCoordinator.runtime.value.state
        val recording = AutoClickCoordinator.recording.value.isRecording
        val layoutLocked = AutoClickCoordinator.profile.value.layoutLocked
        return !layoutLocked && !recording && !runtimeState.isExecuting
    }

    private fun setPointOverlaysTouchable(touchable: Boolean) {
        pointViews.values.forEach { group ->
            group.overlays().forEach { overlay ->
                val effective = touchable && !overlaysLoweredForDialog && !overlay.alwaysNotTouchable
                if (overlay.layoutParams.setTouchable(effective)) {
                    updateManagedOverlayView(overlay.view, overlay.layoutParams)
                }
            }
        }
    }

    private fun lowerOverlaysForDialog() {
        if (overlaysLoweredForDialog) return
        overlaysLoweredForDialog = true
        setPanelOverlayTouchable(false)
        setPointOverlaysTouchable(false)
        setPanelOverlayAlpha(DIALOG_OVERLAY_ALPHA)
        setPointOverlaysAlpha(DIALOG_OVERLAY_ALPHA)
    }

    private fun restoreOverlaysAfterDialog() {
        if (!overlaysLoweredForDialog) return
        overlaysLoweredForDialog = false
        setPanelOverlayAlpha(1f)
        setPointOverlaysAlpha(1f)
        // 面板只在弹窗期间不可触摸；录制/执行中也必须能点“停止”。
        setPanelOverlayTouchable(true)
        setPointOverlaysTouchable(shouldPointOverlaysBeTouchableNow())
    }

    private fun setPanelOverlayTouchable(touchable: Boolean) {
        val view = panelView ?: return
        val params = panelLayoutParams ?: return
        if (params.setTouchable(touchable)) updateManagedOverlayView(view, params)
    }

    private fun setPanelOverlayAlpha(alpha: Float) {
        val view = panelView ?: return
        val params = panelLayoutParams ?: return
        val safeAlpha = alpha.coerceIn(0f, 1f)
        if (params.alpha == safeAlpha) return
        params.alpha = safeAlpha
        updateManagedOverlayView(view, params)
    }

    private fun setPointOverlaysAlpha(alpha: Float) {
        val safeAlpha = alpha.coerceIn(0f, 1f)
        fun apply(view: View, params: WindowManager.LayoutParams) {
            if (params.alpha == safeAlpha) return
            params.alpha = safeAlpha
            updateManagedOverlayView(view, params)
        }
        pointViews.values.forEach { group ->
            group.overlays().forEach { apply(it.view, it.layoutParams) }
        }
        centerDots.values.forEach { apply(it.view, it.layoutParams) }
    }

    private fun persistProfileBeforeClose(showFailureToast: Boolean): Boolean {
        val result = AutoClickCoordinator.saveProfile()
        if (showFailureToast && result.isFailure) {
            Toast.makeText(
                this,
                "自动保存失败：${result.exceptionOrNull()?.message ?: "未知错误"}",
                Toast.LENGTH_SHORT
            ).show()
        }
        return result.isSuccess
    }

    companion object {
        const val ACTION_START = "com.example.littleclicker.action.START_FLOATING_WINDOW"
        const val ACTION_STOP = "com.example.littleclicker.action.STOP_FLOATING_WINDOW"
        private const val RECORDED_CLICK_REPLAY_DELAY_MS = 80L
        private const val RECORDED_SWIPE_REPLAY_DELAY_MS = 200L
        private const val RECORDED_SWIPE_MIN_DISTANCE_PX = 12.0
        private const val RECORDED_SWIPE_QUICK_DISTANCE_PX = 8.0
        private const val RECORDED_SWIPE_QUICK_DURATION_MS = 120L
        private const val RECORD_CAPTURE_IGNORE_EXTRA_MS = 180L
        private const val DIALOG_OVERLAY_ALPHA = 0f

        private val _overlayVisible = MutableStateFlow(false)
        val overlayVisible: StateFlow<Boolean> = _overlayVisible.asStateFlow()

        fun start(context: Context) {
            context.startService(Intent(context, FloatingWindowService::class.java).apply {
                action = ACTION_START
            })
        }

        fun stop(context: Context) {
            context.startService(Intent(context, FloatingWindowService::class.java).apply {
                action = ACTION_STOP
            })
        }

        fun startAutoClickOverlay(context: Context) = start(context)

        fun stopAutoClickOverlay(context: Context) = stop(context)
    }

    private inner class OverlaySavedStateOwner : SavedStateRegistryOwner {
        private val controller = SavedStateRegistryController.create(this)
        private val lifecycleRegistry = LifecycleRegistry(this)

        init {
            controller.performAttach()
            controller.performRestore(null)
            lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        }

        override val lifecycle: Lifecycle
            get() = lifecycleRegistry

        override val savedStateRegistry: SavedStateRegistry
            get() = controller.savedStateRegistry

        fun markDestroyed() {
            lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        }
    }
}

private data class PointOverlay(
    val view: ComposeView,
    val layoutParams: WindowManager.LayoutParams,
    val alwaysNotTouchable: Boolean = false,
)

private data class CenterDot(
    val view: View,
    val layoutParams: WindowManager.LayoutParams,
)

private enum class OverlayHost {
    Accessibility,
    SystemAlert,
}

private sealed interface PointOverlayGroup {
    fun overlays(): List<PointOverlay>
}

private data class ClickPointOverlayGroup(
    val bubble: PointOverlay,
) : PointOverlayGroup {
    override fun overlays(): List<PointOverlay> = listOf(bubble)
}

private data class SwipePointOverlayGroup(
    val startBubble: PointOverlay,
    val endBubble: PointOverlay,
    val line: PointOverlay,
) : PointOverlayGroup {
    override fun overlays(): List<PointOverlay> = listOf(line, startBubble, endBubble)
}

private data class SwipeLineSpec(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val startOffset: Offset,
    val endOffset: Offset,
)

@Composable
private fun FloatingPanel(
    runState: AutoClickRunState,
    runMessage: String?,
    isRecording: Boolean,
    isLayoutLocked: Boolean,
    isCollapsed: Boolean,
    isPointsHidden: Boolean,
    onToggleCollapse: () -> Unit,
    onSizeChanged: (IntSize) -> Unit,
    onDrag: (IntOffset) -> Unit,
    onToggleRun: () -> Unit,
    onToggleRecord: () -> Unit,
    onAddAction: () -> Unit,
    onDeleteLatest: () -> Unit,
    onToggleLayoutLock: () -> Unit,
    onTogglePointsHidden: () -> Unit,
    onClosePanel: () -> Unit,
    isDarkTheme: Boolean,
    scaleFactor: Float,
) {
    val panelContainerColor = if (isDarkTheme) Color(0xE62A2D34) else Color(0xEFFFFAF2)
    val panelHandleColor = if (isDarkTheme) Color(0xFF3A404D) else Color(0xFFE0E0E0)
    val panelCorner = scaledDp(16.dp, scaleFactor)
    val panelPadding = scaledDp(10.dp, scaleFactor)
    val panelSpacing = scaledDp(8.dp, scaleFactor)
    val sideButtonSpacing = scaledDp(8.dp, scaleFactor)
    val handleHeight = scaledDp(16.dp, scaleFactor)
    val handleCorner = scaledDp(8.dp, scaleFactor)
    val panelWidth = scaledDp(68.dp, scaleFactor)

    Card(
        modifier = Modifier
            .width(panelWidth)
            .onSizeChanged(onSizeChanged),
        shape = RoundedCornerShape(panelCorner),
        colors = CardDefaults.cardColors(containerColor = panelContainerColor)
    ) {
        Column(
            modifier = Modifier.padding(panelPadding),
            verticalArrangement = Arrangement.spacedBy(panelSpacing)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(handleHeight)
                    .background(panelHandleColor, RoundedCornerShape(handleCorner))
                    .pointerInput(isLayoutLocked) {
                        detectTapGestures(
                            onTap = { onToggleCollapse() }
                        )
                    }
                    .then(
                        if (isLayoutLocked) {
                            Modifier
                        } else {
                            Modifier.pointerInput(Unit) {
                                detectDragGestures { change, dragAmount ->
                                    change.consume()
                                    onDrag(IntOffset(dragAmount.x.roundToInt(), dragAmount.y.roundToInt()))
                                }
                            }
                        }
                    )
            )
            Column(
                // 横屏高度不足以放下全部按钮时可滚动，保证底部按钮可达。
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(sideButtonSpacing),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val running = runState.isExecuting
                PanelActionButton(
                    icon = if (running) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                    contentDescription = if (running) "运行中，点击停止" else "运行",
                    onClick = onToggleRun,
                    // 运行中按下即停止，无需等待抬起。
                    triggerOnPressDown = running,
                    isDarkTheme = isDarkTheme,
                    scaleFactor = scaleFactor
                )
                if (!isCollapsed) {
                    PanelActionButton(
                        label = if (isRecording) "停" else "录",
                        contentDescription = if (isRecording) "停止录制" else "录制",
                        onClick = onToggleRecord,
                        isDarkTheme = isDarkTheme,
                        scaleFactor = scaleFactor
                    )
                    PanelActionButton(
                        icon = Icons.Filled.Add,
                        contentDescription = "添加动作",
                        onClick = onAddAction,
                        isDarkTheme = isDarkTheme,
                        scaleFactor = scaleFactor
                    )
                    PanelActionButton(
                        icon = Icons.Filled.Delete,
                        contentDescription = "删除最新动作",
                        onClick = onDeleteLatest,
                        isDarkTheme = isDarkTheme,
                        scaleFactor = scaleFactor
                    )
                    PanelActionButton(
                        icon = if (isLayoutLocked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                        contentDescription = if (isLayoutLocked) "布局已锁定，点击解锁" else "布局未锁定，点击锁定",
                        onClick = onToggleLayoutLock,
                        isDarkTheme = isDarkTheme,
                        scaleFactor = scaleFactor
                    )
                }
                // 折叠时也保留，便于与面板折叠配合，只留一个小悬浮窗。
                PanelActionButton(
                    icon = if (isPointsHidden) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (isPointsHidden) "点位已隐藏，点击显示" else "点位显示中，点击隐藏",
                    onClick = onTogglePointsHidden,
                    isDarkTheme = isDarkTheme,
                    scaleFactor = scaleFactor
                )
                PanelActionButton(
                    icon = Icons.Filled.Close,
                    contentDescription = "关闭悬浮窗",
                    onClick = onClosePanel,
                    isDarkTheme = isDarkTheme,
                    scaleFactor = scaleFactor
                )
                if (!isCollapsed && isLayoutLocked) {
                    Text(
                        text = "布局已锁定",
                        color = Color(0xFFFF3B30),
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun TargetBubble(
    label: String,
    onDrag: (IntOffset) -> Unit,
    onLongPress: () -> Unit,
    isDarkTheme: Boolean,
    scaleFactor: Float,
) {
    val bubbleFillColor = if (isDarkTheme) Color(0xCC4D84FF) else Color(0xCC1976D2)
    val bubbleBorderColor = if (isDarkTheme) Color(0xFFDDE7FF) else Color.White
    val containerSize = scaledDp(50.dp, scaleFactor)
    val centerSize = scaledDp(45.dp, scaleFactor)
    val centerBorder = scaledDp(1.dp, scaleFactor).coerceAtLeast(1.dp)

    Box(
        modifier = Modifier
            .size(containerSize)
            // 点位贴近左右边缘时，避免拖动被系统识别为返回手势。
            .systemGestureExclusion()
            .pointerInput(Unit) {
                detectTapGestures(onLongPress = { onLongPress() })
            }
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onDrag(IntOffset(dragAmount.x.roundToInt(), dragAmount.y.roundToInt()))
                }
            }
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(centerSize)
                .background(bubbleFillColor, CircleShape)
                .border(centerBorder, bubbleBorderColor, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            AutoResizeSingleLineText(
                text = label,
                modifier = Modifier.fillMaxWidth(0.8f),
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 24.sp),
                minFontSize = 5.sp,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Clip
            )
        }
    }
}

@Composable
private fun PanelActionButton(
    icon: ImageVector? = null,
    label: String? = null,
    contentDescription: String,
    onClick: () -> Unit,
    triggerOnPressDown: Boolean = false,
    isDarkTheme: Boolean,
    scaleFactor: Float,
) {
    val backgroundColor = if (isDarkTheme) Color(0xFF2D3542) else Color(0xFFF5F5F5)
    val borderColor = if (isDarkTheme) Color(0xFF4A5568) else Color(0xFFE0E0E0)
    val contentColor = if (isDarkTheme) Color(0xFFE2E8F0) else Color(0xFF37474F)
    val buttonSize = scaledDp(42.dp, scaleFactor)
    val iconSize = scaledDp(22.dp, scaleFactor).coerceAtLeast(12.dp)

    Box(
        modifier = Modifier
            .size(buttonSize)
            .background(backgroundColor, CircleShape)
            .border(1.dp, borderColor, CircleShape)
            .then(
                if (triggerOnPressDown) {
                    Modifier.pointerInput(onClick) {
                        detectTapGestures(
                            onPress = {
                                onClick()
                                tryAwaitRelease()
                            }
                        )
                    }
                } else {
                    Modifier.clickable(onClick = onClick)
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        if (label != null) {
            Text(
                text = label,
                color = contentColor,
                style = MaterialTheme.typography.bodySmall
            )
        } else {
            Icon(
                imageVector = icon ?: Icons.Filled.PlayArrow,
                contentDescription = contentDescription,
                tint = contentColor,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

@Composable
private fun AutoResizeSingleLineText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color,
    style: TextStyle,
    minFontSize: TextUnit = 9.sp,
    textAlign: TextAlign = TextAlign.Start,
    overflow: TextOverflow = TextOverflow.Ellipsis,
) {
    val baseFontSize = if (style.fontSize != TextUnit.Unspecified) style.fontSize else 14.sp
    val currentFontSize = remember(text, baseFontSize, minFontSize) { mutableStateOf(baseFontSize) }
    val readyToDraw = remember(text, baseFontSize, minFontSize) { mutableStateOf(false) }

    Text(
        text = text,
        modifier = modifier.drawWithContent {
            if (readyToDraw.value) {
                drawContent()
            }
        },
        color = color,
        style = style.copy(fontSize = currentFontSize.value),
        textAlign = textAlign,
        maxLines = 1,
        softWrap = false,
        overflow = overflow,
        onTextLayout = { textLayoutResult ->
            if (readyToDraw.value) {
                return@Text
            }
            if (textLayoutResult.hasVisualOverflow && currentFontSize.value > minFontSize) {
                val nextSize = (currentFontSize.value.value - 0.25f).coerceAtLeast(minFontSize.value)
                currentFontSize.value = nextSize.sp
                return@Text
            }
            readyToDraw.value = true
        }
    )
}

/** 设置是否可触摸，返回值表示 flags 是否发生变化（需要 updateViewLayout）。 */
private fun WindowManager.LayoutParams.setTouchable(touchable: Boolean): Boolean {
    val notTouchable = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    val newFlags = if (touchable) flags and notTouchable.inv() else flags or notTouchable
    if (newFlags == flags) return false
    flags = newFlags
    return true
}

private fun scaledDp(size: Dp, scaleFactor: Float): Dp {
    return (size.value * scaleFactor).dp
}
