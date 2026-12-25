package com.example.littleclicker.autoclick

data class AutoClickPoint(
    val id: Int,
    val x: Int,
    val y: Int,
    val actionType: AutoClickActionType = AutoClickActionType.Click,
    val endX: Int? = null,
    val endY: Int? = null,
    val delayMs: Long = 200L,
    val touchDurationMs: Long = DEFAULT_TOUCH_DURATION_MS,
    val repeatCount: Int = 1,
    val targetText: String = "",
    val textFindRetryCount: Int = DEFAULT_TEXT_FIND_RETRY_COUNT,
    val textFindRetryDelayMs: Long = DEFAULT_TEXT_FIND_RETRY_DELAY_MS,
    val continuousRetry: Boolean = false,
)

const val DEFAULT_TOUCH_DURATION_MS = 50L
/** 菜单“长按”创建的点击点所用的触摸时长。 */
const val LONG_PRESS_DURATION_MS = 1_000L
const val DEFAULT_NTP_SERVER_HOST = "ntp.aliyun.com"
const val DEFAULT_LOOP_INTERVAL_DELAY_MS = 200L
const val DEFAULT_CLICK_RANDOM_OFFSET_PX = 6
const val DEFAULT_RANDOM_DELAY_MS = 10L
const val DEFAULT_SCHEDULE_ADVANCE_MS = 0L
const val DEFAULT_TEXT_FIND_RETRY_COUNT = 3
const val DEFAULT_TEXT_FIND_RETRY_DELAY_MS = 500L

data class AutoClickProfile(
    val id: String = "default",
    val name: String = "默认自动点击配置",
    val points: List<AutoClickPoint> = emptyList(),
    val cycleCount: Int = 1,
    val layoutLocked: Boolean = false,
    val panelCollapsed: Boolean = false,
    val runMode: AutoClickRunMode = AutoClickRunMode.RunOnce,
    val loopIntervalDelayMs: Long = DEFAULT_LOOP_INTERVAL_DELAY_MS,
    val clickRandomOffsetPx: Int = DEFAULT_CLICK_RANDOM_OFFSET_PX,
    val randomDelayMs: Long = DEFAULT_RANDOM_DELAY_MS,
    val recordingMode: AutoClickRecordingMode = AutoClickRecordingMode.RecordAndPassThrough,
    val ntpServerHost: String = DEFAULT_NTP_SERVER_HOST,
    val scheduleAdvanceMs: Long = DEFAULT_SCHEDULE_ADVANCE_MS,
    val scheduleRuleHms: String? = null,
    val startAtMillis: Long? = null,
    val updatedAt: Long = System.currentTimeMillis(),
)

enum class AutoClickActionType {
    Click,
    Swipe,
    Home,
    Back,
    Recents,
    TextClick,
}

val AutoClickActionType.displayName: String
    get() = when (this) {
        AutoClickActionType.Click -> "点击"
        AutoClickActionType.Swipe -> "滑动"
        AutoClickActionType.Home -> "Home"
        AutoClickActionType.Back -> "Back"
        AutoClickActionType.Recents -> "多任务"
        AutoClickActionType.TextClick -> "识别文字点击"
    }

val AutoClickActionType.usesScreenCoordinates: Boolean
    get() = when (this) {
        AutoClickActionType.Click, AutoClickActionType.Swipe -> true
        AutoClickActionType.Home, AutoClickActionType.Back,
        AutoClickActionType.Recents, AutoClickActionType.TextClick -> false
    }

/** 识别文字点击最终也是一次点击，同样需要触摸时长。 */
val AutoClickActionType.usesTouchDuration: Boolean
    get() = usesScreenCoordinates || this == AutoClickActionType.TextClick

enum class AutoClickRunState {
    Idle,
    Scheduled,
    Running,
    Paused,
    Completed,
    Failed,
}

enum class AutoClickRunMode {
    RunOnce,
    LoopUntilStopped,
}

enum class AutoClickRecordingMode {
    RecordOnly,
    RecordAndPassThrough,
}

val AutoClickRecordingMode.displayName: String
    get() = when (this) {
        AutoClickRecordingMode.RecordOnly -> "仅录制"
        AutoClickRecordingMode.RecordAndPassThrough -> "录制时穿透到应用"
    }

data class AutoClickRuntime(
    val state: AutoClickRunState = AutoClickRunState.Idle,
    val message: String? = null,
    val scheduledAtMillis: Long? = null,
)

data class TimeSyncState(
    val serverHost: String = DEFAULT_NTP_SERVER_HOST,
    val isSynced: Boolean = false,
    val offsetMillis: Long = 0L,
    val delayMillis: Long? = null,
    val fallbackToDeviceTime: Boolean = true,
    val errorMessage: String? = null,
)

data class AutoClickRecordingState(
    val isRecording: Boolean = false,
    val recordedCount: Int = 0,
    val lastTapAtMillis: Long? = null,
)

/** 滑动终点缺省值：起点右侧 200px。 */
const val DEFAULT_SWIPE_DISTANCE_PX = 200

private val SCHEDULE_RULE_HMS_REGEX = Regex("""^\d{2}:\d{2}:\d{2}$""")

/** 仅接受 `HH:mm:ss` 格式，其余返回 null。 */
fun normalizeScheduleRuleHms(raw: String?): String? {
    val value = raw?.trim().orEmpty()
    return value.takeIf { it.isNotEmpty() && SCHEDULE_RULE_HMS_REGEX.matches(it) }
}

/** 统一裁剪动作字段，非滑动动作不保留终点。 */
fun AutoClickPoint.normalized(): AutoClickPoint {
    val safeX = x.coerceAtLeast(0)
    val safeY = y.coerceAtLeast(0)
    val isSwipe = actionType == AutoClickActionType.Swipe
    return copy(
        x = safeX,
        y = safeY,
        endX = if (isSwipe) (endX ?: (safeX + DEFAULT_SWIPE_DISTANCE_PX)).coerceAtLeast(0) else null,
        endY = if (isSwipe) (endY ?: safeY).coerceAtLeast(0) else null,
        delayMs = delayMs.coerceAtLeast(0L),
        touchDurationMs = touchDurationMs.coerceAtLeast(1L),
        repeatCount = repeatCount.coerceAtLeast(1),
        textFindRetryCount = textFindRetryCount.coerceAtLeast(0),
        textFindRetryDelayMs = textFindRetryDelayMs.coerceAtLeast(0L),
    )
}

/** 新动作默认位于屏幕中心；滑动以中心为中点水平展开，非坐标动作不使用位置。 */
internal fun newPointAtScreenCenter(
    id: Int,
    actionType: AutoClickActionType,
    screenWidth: Int,
    screenHeight: Int,
): AutoClickPoint {
    if (!actionType.usesScreenCoordinates) return AutoClickPoint(id = id, x = 0, y = 0, actionType = actionType)
    val centerX = screenWidth / 2
    val centerY = screenHeight / 2
    val startX = if (actionType == AutoClickActionType.Swipe) centerX - DEFAULT_SWIPE_DISTANCE_PX / 2 else centerX
    return AutoClickPoint(id = id, x = startX, y = centerY, actionType = actionType).normalized()
}

/** 统一裁剪配置字段（不修改 id、name、updatedAt）。 */
fun AutoClickProfile.normalized(): AutoClickProfile = copy(
    points = points.map { it.normalized() },
    cycleCount = cycleCount.coerceAtLeast(1),
    loopIntervalDelayMs = loopIntervalDelayMs.coerceAtLeast(0L),
    clickRandomOffsetPx = clickRandomOffsetPx.coerceAtLeast(0),
    randomDelayMs = randomDelayMs.coerceAtLeast(0L),
    ntpServerHost = ntpServerHost.trim().ifBlank { DEFAULT_NTP_SERVER_HOST },
    scheduleAdvanceMs = scheduleAdvanceMs.coerceAtLeast(0L),
    scheduleRuleHms = normalizeScheduleRuleHms(scheduleRuleHms),
)

/** 滑动终点（未设置时使用缺省值）。 */
val AutoClickPoint.resolvedEndX: Int get() = endX ?: (x + DEFAULT_SWIPE_DISTANCE_PX)
val AutoClickPoint.resolvedEndY: Int get() = endY ?: y

val AutoClickRunState.isExecuting: Boolean
    get() = this == AutoClickRunState.Running || this == AutoClickRunState.Paused
