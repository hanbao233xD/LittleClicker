package com.example.littleclicker.autoclick

import android.content.Context
import com.example.littleclicker.service.AutoClickAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale

data class ScheduleAtHmsResult(
    val scheduledAtMillis: Long,
    val rolledToNextDay: Boolean,
)

object AutoClickCoordinator {

    private const val AUTO_NAME_PREFIX = "点击配置_"
    private const val SCHEDULE_POLL_INTERVAL_MS = 30L
    private const val AUTO_SAVE_INTERVAL_MS = 1_000L
    private const val FIRST_RECORDED_ACTION_DELAY_MS = 100L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val saveLock = Any()

    private var appContext: Context? = null
    private var initialized = false
    private var scheduleJob: Job? = null
    private var timeSyncJob: Job? = null
    private var timeSyncTargetServer: String? = null
    private var autoSaveJob: Job? = null
    /** 最近一次写入磁盘的活动配置，用于跳过无变化的自动保存。受 [saveLock] 保护。 */
    private var lastPersistedProfile: AutoClickProfile? = null
    @Volatile
    private var overlayCoordinateOffsetX: Int = 0
    @Volatile
    private var overlayCoordinateOffsetY: Int = 0

    private val _profile = MutableStateFlow(AutoClickProfile())
    val profile: StateFlow<AutoClickProfile> = _profile.asStateFlow()

    private val _profiles = MutableStateFlow<List<AutoClickProfile>>(emptyList())
    val profiles: StateFlow<List<AutoClickProfile>> = _profiles.asStateFlow()

    private val _runtime = MutableStateFlow(AutoClickRuntime())
    val runtime: StateFlow<AutoClickRuntime> = _runtime.asStateFlow()

    private val _recording = MutableStateFlow(AutoClickRecordingState())
    val recording: StateFlow<AutoClickRecordingState> = _recording.asStateFlow()

    private val _timeSync = MutableStateFlow(TimeSyncState())
    val timeSync: StateFlow<TimeSyncState> = _timeSync.asStateFlow()

    @Synchronized
    fun initialize(context: Context) {
        val applicationContext = context.applicationContext
        appContext = applicationContext
        if (initialized) {
            refreshProfiles()
            refreshTimeSyncServerFromProfile()
            startAutoSaveLoopIfNeeded()
            return
        }

        GlobalPreferences.initialize(applicationContext)
        val loaded = AutoClickRepository.loadActiveProfile(applicationContext)
        // 必须在恢复计时任务之前清理，避免旧任务抢先触发。
        _profile.value = if (GlobalPreferences.clearScheduleOnRestart.value) {
            AutoClickRepository.clearAllScheduleTimes(applicationContext)
            loaded.copy(startAtMillis = null, scheduleRuleHms = null)
        } else {
            loaded
        }
        lastPersistedProfile = _profile.value
        refreshProfiles()
        initialized = true
        refreshTimeSyncServerFromProfile()
        syncNtpTime(force = false)
        restoreScheduleForCurrentProfile()
        startAutoSaveLoopIfNeeded()
    }

    fun refreshProfiles() {
        val context = appContext ?: return
        _profiles.value = AutoClickRepository.listProfiles(context)
    }

    fun loadProfile(profileId: String): Result<AutoClickProfile> = withAppContext { context ->
        runCatching {
            stop()
            val loaded = AutoClickRepository.loadProfile(context, profileId)
                ?: throw IllegalArgumentException("找不到指定配置")
            AutoClickRepository.setActiveProfileId(context, loaded.id)
            synchronized(saveLock) {
                _profile.value = loaded
                lastPersistedProfile = loaded
            }
            refreshProfiles()
            refreshTimeSyncServerFromProfile()
            syncNtpTime(force = false)
            restoreScheduleForCurrentProfile()
            loaded
        }
    }

    fun saveAsNewProfile(name: String): Result<AutoClickProfile> = withAppContext { context ->
        stop()
        val newProfile = forkProfile(_profile.value, name.ifBlank { nextAutoProfileName(context) })
        runCatching { activateNewProfile(context, newProfile, "已切换到新配置：${newProfile.name}") }
    }

    fun saveAsEmptyProfile(name: String): Result<AutoClickProfile> = withAppContext { context ->
        stop()
        val newProfile = forkProfile(_profile.value, name.ifBlank { nextAutoProfileName(context) })
            .copy(points = emptyList())
        runCatching { activateNewProfile(context, newProfile, "已保存为空配置：${newProfile.name}") }
    }

    fun importProfile(json: String): Result<AutoClickProfile> = withAppContext { context ->
        runCatching {
            val parsed = AutoClickRepository.profileFromJson(json)
            stop()
            val newProfile = forkProfile(parsed, "${parsed.name}_导入")
            activateNewProfile(context, newProfile, "已导入配置：${newProfile.name}")
        }
    }

    fun deleteProfile(profileId: String): Result<AutoClickProfile> = withAppContext { context ->
        runCatching {
            val activeId = AutoClickRepository.getActiveProfileId(context)
            val isDeletedActive = activeId == null || activeId == profileId || _profile.value.id == profileId
            if (isDeletedActive) stop()
            // 删除与切换在同一把锁内完成，防止自动保存把刚删除的配置重新写回磁盘。
            val nextActive = synchronized(saveLock) {
                if (!AutoClickRepository.deleteProfile(context, profileId)) {
                    throw IllegalArgumentException("删除失败：配置不存在")
                }
                val remaining = AutoClickRepository.listProfiles(context)
                val next = when {
                    remaining.isEmpty() -> AutoClickProfile(
                        id = generateProfileId(System.currentTimeMillis()),
                        name = nextAutoProfileName(0),
                    ).also { persistProfileToStorage(context, it, makeActive = true) }

                    isDeletedActive -> remaining.first().also {
                        AutoClickRepository.setActiveProfileId(context, it.id)
                    }

                    // 删除的是非活动配置：保留内存中的当前配置（可能含未落盘的修改）。
                    else -> _profile.value
                }
                _profile.value = next
                if (isDeletedActive) lastPersistedProfile = next
                next
            }

            refreshTimeSyncServerFromProfile()
            if (isDeletedActive) {
                syncNtpTime(force = false)
                restoreScheduleForCurrentProfile()
            }
            refreshProfiles()
            _runtime.value = AutoClickRuntime(
                state = AutoClickRunState.Idle,
                message = "配置已删除，当前配置：${nextActive.name}"
            )
            nextActive
        }
    }

    fun duplicateProfile(profileId: String): Result<AutoClickProfile> = withAppContext { context ->
        runCatching {
            val source = AutoClickRepository.loadProfile(context, profileId)
                ?: throw IllegalArgumentException("复制失败：找不到指定配置")
            val duplicated = forkProfile(source, "${source.name}_副本")
            persistProfileToStorage(context, duplicated, makeActive = false)
            refreshProfiles()
            duplicated
        }
    }

    fun renameProfile(profileId: String, newName: String): Result<AutoClickProfile> = withAppContext { context ->
        val normalizedName = newName.trim()
        if (normalizedName.isBlank()) {
            return@withAppContext Result.failure(IllegalArgumentException("配置名称不能为空"))
        }

        runCatching {
            val stored = AutoClickRepository.loadProfile(context, profileId)
                ?: throw IllegalArgumentException("重命名失败：找不到指定配置")
            val activeId = AutoClickRepository.getActiveProfileId(context)
            val isActive = activeId == profileId || _profile.value.id == profileId
            val base = if (_profile.value.id == profileId) _profile.value else stored
            val renamed = base.copy(
                name = normalizedName,
                updatedAt = System.currentTimeMillis()
            )
            persistProfileToStorage(context, renamed, makeActive = isActive)
            if (isActive) {
                _profile.value = renamed
            }
            refreshProfiles()
            renamed
        }
    }

    fun addAction(
        actionType: AutoClickActionType,
        touchDurationMs: Long = DEFAULT_TOUCH_DURATION_MS,
    ): AutoClickPoint {
        val metrics = appContext?.resources?.displayMetrics
        return appendPoint { nextId ->
            newPointAtScreenCenter(
                id = nextId,
                actionType = actionType,
                screenWidth = metrics?.widthPixels ?: 0,
                screenHeight = metrics?.heightPixels ?: 0,
            ).copy(touchDurationMs = touchDurationMs)
        }
    }

    fun addRecordedAction(
        actionType: AutoClickActionType,
        startX: Int,
        startY: Int,
        endX: Int? = null,
        endY: Int? = null,
        touchDurationMs: Long? = null,
        actionStartAtMillis: Long? = null,
    ): AutoClickPoint? {
        val recordState = _recording.value
        if (!recordState.isRecording) return null
        val now = System.currentTimeMillis()
        val actionStartedAt = actionStartAtMillis ?: now
        val delay = if (recordState.recordedCount == 0) {
            FIRST_RECORDED_ACTION_DELAY_MS
        } else {
            (actionStartedAt - (recordState.lastTapAtMillis ?: actionStartedAt)).coerceAtLeast(0L)
        }

        val created = appendPoint { nextId ->
            AutoClickPoint(
                id = nextId,
                x = startX,
                y = startY,
                actionType = actionType,
                // 录制的滑动未提供终点时视为原地滑动，而不是缺省的向右 200px。
                endX = endX ?: startX,
                endY = endY ?: startY,
                delayMs = delay,
                touchDurationMs = touchDurationMs ?: DEFAULT_TOUCH_DURATION_MS,
            ).normalized()
        }

        _recording.value = AutoClickRecordingState(
            isRecording = true,
            recordedCount = recordState.recordedCount + 1,
            lastTapAtMillis = now
        )
        return created
    }

    fun startRecording(): Boolean {
        if (_recording.value.isRecording) return false
        if (_runtime.value.state.isExecuting || AutoClickAccessibilityService.isExecuting()) {
            setRuntime(AutoClickRunState.Failed, "执行中不可录制，请先停止")
            return false
        }
        _recording.value = AutoClickRecordingState(isRecording = true)
        setRuntime(AutoClickRunState.Idle, "录制中：点击屏幕可添加动作")
        return true
    }

    fun stopRecording(): Boolean {
        if (!_recording.value.isRecording) return false
        val count = _recording.value.recordedCount
        _recording.value = AutoClickRecordingState(isRecording = false)
        setRuntime(AutoClickRunState.Idle, "录制结束，共记录 $count 个动作")
        return true
    }

    fun removeLatestPoint(): AutoClickPoint? {
        val latest = _profile.value.points.lastOrNull() ?: return null
        removePoint(latest.id)
        return latest
    }

    fun removePoint(pointId: Int) {
        updateProfile { current ->
            current.copy(points = current.points.filterNot { it.id == pointId })
        }
    }

    fun movePointOrder(pointId: Int, offset: Int): Result<Boolean> {
        if (offset == 0) return Result.success(false)

        var moved = false
        updateProfile { current ->
            val currentIndex = current.points.indexOfFirst { it.id == pointId }
            if (currentIndex < 0) return@updateProfile current

            val targetIndex = (currentIndex + offset).coerceIn(0, current.points.lastIndex)
            if (targetIndex == currentIndex) return@updateProfile current

            moved = true
            val reordered = current.points.toMutableList()
            val point = reordered.removeAt(currentIndex)
            reordered.add(targetIndex, point)
            current.copy(points = reordered)
        }

        if (!moved) return Result.success(false)
        return saveProfile().map { true }
    }

    /** 修改指定动作；结果会经过统一的范围裁剪。 */
    fun updatePoint(pointId: Int, transform: (AutoClickPoint) -> AutoClickPoint) {
        updateProfile { current ->
            current.copy(points = current.points.map { if (it.id == pointId) transform(it) else it })
        }
    }

    fun updateProfileName(name: String) {
        updateProfile { current ->
            current.copy(name = name)
        }
    }

    fun updateCycleCount(cycleCount: Int) {
        updateProfile { current ->
            current.copy(cycleCount = cycleCount)
        }
    }

    fun updateLayoutLocked(layoutLocked: Boolean) {
        updateProfile { current ->
            current.copy(layoutLocked = layoutLocked)
        }
    }

    fun updatePanelCollapsed(collapsed: Boolean) {
        updateProfile { current ->
            current.copy(panelCollapsed = collapsed)
        }
    }

    fun updateRunMode(runMode: AutoClickRunMode) {
        updateProfile { current ->
            current.copy(runMode = runMode)
        }
    }

    fun updateLoopIntervalDelay(loopIntervalDelayMs: Long) {
        updateProfile { current ->
            current.copy(loopIntervalDelayMs = loopIntervalDelayMs)
        }
    }

    fun updateClickRandomOffsetPx(clickRandomOffsetPx: Int) {
        updateProfile { current ->
            current.copy(clickRandomOffsetPx = clickRandomOffsetPx)
        }
    }

    fun updateRandomDelayMs(randomDelayMs: Long) {
        updateProfile { current ->
            current.copy(randomDelayMs = randomDelayMs)
        }
    }

    fun updateScheduleAdvanceMs(scheduleAdvanceMs: Long) {
        updateProfile { current ->
            current.copy(scheduleAdvanceMs = scheduleAdvanceMs)
        }
    }

    fun updateRecordingMode(recordingMode: AutoClickRecordingMode) {
        updateProfile { current ->
            current.copy(recordingMode = recordingMode)
        }
    }

    fun updateNtpServer(host: String) {
        val normalized = host.trim().ifBlank { DEFAULT_NTP_SERVER_HOST }
        updateProfile { current -> current.copy(ntpServerHost = normalized) }
        _timeSync.update {
            it.copy(
                serverHost = normalized,
                isSynced = false,
                offsetMillis = 0L,
                delayMillis = null,
                fallbackToDeviceTime = true,
                errorMessage = "正在校时..."
            )
        }
        syncNtpTime(force = true)
    }

    @Synchronized
    fun syncNtpTime(force: Boolean = true) {
        val targetServer = currentNtpServer()
        if (!force && _timeSync.value.serverHost == targetServer && _timeSync.value.isSynced) {
            return
        }
        if (timeSyncJob?.isActive == true) {
            if (!force && timeSyncTargetServer == targetServer) return
            timeSyncJob?.cancel()
        }
        timeSyncTargetServer = targetServer

        _timeSync.update {
            it.copy(
                serverHost = targetServer,
                errorMessage = if (force) "正在校时..." else it.errorMessage
            )
        }

        timeSyncJob = scope.launch {
            runCatching {
                SntpClient.query(targetServer)
            }.onSuccess { result ->
                if (currentNtpServer() != targetServer) return@launch
                _timeSync.value = TimeSyncState(
                    serverHost = result.serverHost,
                    isSynced = true,
                    offsetMillis = result.offsetMillis,
                    delayMillis = result.delayMillis,
                    fallbackToDeviceTime = false,
                    errorMessage = null
                )
            }.onFailure { error ->
                if (error is CancellationException) throw error
                if (currentNtpServer() != targetServer) return@launch
                val previous = _timeSync.value
                _timeSync.value = if (previous.isSynced && previous.serverHost == targetServer) {
                    // 刷新失败时保留此前偏移，避免临近触发时突然跳回本机时间。
                    previous.copy(errorMessage = "重新校时失败，沿用上次校时")
                } else TimeSyncState(
                    serverHost = targetServer,
                    isSynced = false,
                    offsetMillis = 0L,
                    delayMillis = null,
                    fallbackToDeviceTime = true,
                    errorMessage = error.message ?: "NTP 校时失败"
                )
            }
        }
    }

    fun currentAlignedNowMillis(): Long = System.currentTimeMillis() + _timeSync.value.offsetMillis

    fun clearScheduleTime() {
        cancelSchedule()
        updateProfile { current -> current.copy(startAtMillis = null, scheduleRuleHms = null) }
        saveProfile()
        setRuntime(AutoClickRunState.Idle, "检测到App重启，已清除定时")
    }

    fun scheduleAtHms(hour: Int, minute: Int, second: Int): ScheduleAtHmsResult {
        val safeHour = hour.coerceIn(0, 23)
        val safeMinute = minute.coerceIn(0, 59)
        val safeSecond = second.coerceIn(0, 59)
        val rule = formatHms(safeHour, safeMinute, safeSecond)
        val now = currentAlignedNowMillis()
        val advanceMs = _profile.value.scheduleAdvanceMs.coerceAtLeast(0L)
        val targetCalendar = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, safeHour)
            set(Calendar.MINUTE, safeMinute)
            set(Calendar.SECOND, safeSecond)
            set(Calendar.MILLISECOND, 0)
        }
        var rolledToNextDay = false
        var target = targetCalendar.timeInMillis - advanceMs
        while (target <= now) {
            targetCalendar.add(Calendar.DAY_OF_YEAR, 1)
            rolledToNextDay = true
            target = targetCalendar.timeInMillis - advanceMs
        }

        updateProfile { current ->
            current.copy(
                scheduleRuleHms = rule,
                startAtMillis = target
            )
        }
        armSchedule(target)
        // 一分钟以内的定时由计时循环立即校时，避免重复取消同一次请求。
        if (target - now > 60_000L) syncNtpTime(force = true)
        saveProfile()
        return ScheduleAtHmsResult(
            scheduledAtMillis = target,
            rolledToNextDay = rolledToNextDay
        )
    }

    fun startNow(fromSchedule: Boolean = false): Boolean {
        cancelSchedule()
        consumePendingSchedule(persistImmediately = false)

        if (_recording.value.isRecording) {
            setRuntime(AutoClickRunState.Failed, "录制中，禁止执行脚本")
            return false
        }

        val profileSnapshot = _profile.value
        if (profileSnapshot.points.isEmpty()) {
            setRuntime(AutoClickRunState.Failed, "请先添加至少一个点击点")
            return false
        }

        val started = AutoClickAccessibilityService.start(profileSnapshot)
        if (started) {
            val runModeLabel = when (profileSnapshot.runMode) {
                AutoClickRunMode.RunOnce -> "运行一次（${profileSnapshot.cycleCount}次）"
                AutoClickRunMode.LoopUntilStopped -> "循环运行"
            }
            setRuntime(
                AutoClickRunState.Running,
                if (fromSchedule) "定时触发，按运行方式：$runModeLabel" else "正在执行自动点击（$runModeLabel）"
            )
        } else {
            setRuntime(AutoClickRunState.Failed, "无障碍服务不可用或已有任务在运行")
        }
        return started
    }

    fun stop(): Boolean {
        val wasScheduled = _runtime.value.state == AutoClickRunState.Scheduled
        cancelSchedule()
        consumePendingSchedule()
        if (_recording.value.isRecording) {
            _recording.value = AutoClickRecordingState(isRecording = false)
        }
        val stopped = AutoClickAccessibilityService.stop()
        if (stopped || wasScheduled) {
            setRuntime(AutoClickRunState.Idle, "自动点击已停止")
        }
        return stopped
    }

    fun saveProfile(): Result<Unit> = withAppContext { context ->
        val snapshot = _profile.value
        val normalized = if (snapshot.name.isBlank()) {
            snapshot.copy(name = nextAutoProfileName(context))
        } else {
            snapshot
        }
        runCatching {
            persistProfileToStorage(context, normalized, makeActive = true)
            _profile.value = normalized
            refreshProfiles()
        }
    }

    fun reportExecutionState(state: AutoClickRunState, message: String? = null) {
        val scheduledAt = if (state == AutoClickRunState.Scheduled) _profile.value.startAtMillis else null
        setRuntime(state, message, scheduledAt)
    }

    fun updateOverlayCoordinateOffset(offsetX: Int, offsetY: Int) {
        overlayCoordinateOffsetX = offsetX
        overlayCoordinateOffsetY = offsetY
    }

    fun toScreenCoordinateX(windowX: Int): Int {
        return (windowX + overlayCoordinateOffsetX).coerceAtLeast(0)
    }

    fun toScreenCoordinateY(windowY: Int): Int {
        return (windowY + overlayCoordinateOffsetY).coerceAtLeast(0)
    }

    private fun restoreScheduleForCurrentProfile() {
        val pendingStartAt = _profile.value.startAtMillis
        if (pendingStartAt == null) {
            if (_runtime.value.state == AutoClickRunState.Scheduled) {
                setRuntime(AutoClickRunState.Idle, "配置已加载")
            }
            return
        }

        if (pendingStartAt > currentAlignedNowMillis()) {
            armSchedule(pendingStartAt)
        } else {
            setRuntime(AutoClickRunState.Failed, "当前配置中的定时已过期，请重新设置", pendingStartAt)
        }
    }

    private fun armSchedule(startAtMillis: Long) {
        cancelSchedule()
        setRuntime(AutoClickRunState.Scheduled, "已定时，等待开始", startAtMillis)

        scheduleJob = scope.launch {
            val timeSyncGate = ScheduleTimeSyncGate()
            while (isActive) {
                val delta = startAtMillis - currentAlignedNowMillis()
                if (delta <= 0L) {
                    startNow(fromSchedule = true)
                    break
                }
                if (timeSyncGate.shouldSync(delta)) {
                    // 校时独立异步执行，计时循环继续使用最新偏移判断实际触发点。
                    syncNtpTime(force = true)
                }
                delay(minOf(SCHEDULE_POLL_INTERVAL_MS, delta))
            }
        }
    }

    private fun refreshTimeSyncServerFromProfile() {
        val server = currentNtpServer()
        _timeSync.update {
            if (it.serverHost == server) it else TimeSyncState(serverHost = server)
        }
    }

    private fun cancelSchedule() {
        scheduleJob?.cancel()
        scheduleJob = null
    }

    private fun consumePendingSchedule(persistImmediately: Boolean = true) {
        if (_profile.value.startAtMillis == null) return
        updateProfile { it.copy(startAtMillis = null) }
        if (persistImmediately) {
            saveProfile()
        } else {
            // 到点触发时先发出点击，磁盘写入在后台执行，避免保存配置拖慢触发。
            scope.launch { autoSaveCurrentProfile() }
        }
    }

    private fun startAutoSaveLoopIfNeeded() {
        if (autoSaveJob?.isActive == true) return
        autoSaveJob = scope.launch {
            while (isActive) {
                delay(AUTO_SAVE_INTERVAL_MS)
                autoSaveCurrentProfile()
            }
        }
    }

    /** 仅在内存配置与上次落盘内容不同时写入，避免每秒重写配置文件。 */
    private fun autoSaveCurrentProfile() {
        val context = appContext ?: return
        runCatching {
            synchronized(saveLock) {
                val snapshot = _profile.value
                if (snapshot != lastPersistedProfile) {
                    persistProfileToStorage(context, snapshot, makeActive = true)
                }
            }
        }
    }

    private fun persistProfileToStorage(
        context: Context,
        profile: AutoClickProfile,
        makeActive: Boolean,
    ) {
        synchronized(saveLock) {
            AutoClickRepository.saveProfile(context, profile, makeActive)
            if (makeActive) lastPersistedProfile = profile
        }
    }

    /** 新配置写盘、设为活动配置并切换到内存。 */
    private fun activateNewProfile(context: Context, profile: AutoClickProfile, message: String): AutoClickProfile {
        persistProfileToStorage(context, profile, makeActive = true)
        _profile.value = profile
        refreshProfiles()
        refreshTimeSyncServerFromProfile()
        setRuntime(AutoClickRunState.Idle, message)
        return profile
    }

    /** 复制配置为新 id；导入、复制、另存均不继承待执行的定时。 */
    private fun forkProfile(source: AutoClickProfile, name: String): AutoClickProfile {
        val now = System.currentTimeMillis()
        return source.copy(
            id = generateProfileId(now),
            name = name,
            startAtMillis = null,
            scheduleRuleHms = null,
            updatedAt = now
        )
    }

    private inline fun <T> withAppContext(block: (Context) -> Result<T>): Result<T> {
        val context = appContext ?: return Result.failure(IllegalStateException("Coordinator not initialized"))
        return block(context)
    }

    private fun setRuntime(state: AutoClickRunState, message: String?, scheduledAtMillis: Long? = null) {
        _runtime.value = AutoClickRuntime(state = state, message = message, scheduledAtMillis = scheduledAtMillis)
    }

    private fun currentNtpServer(): String = _profile.value.ntpServerHost.ifBlank { DEFAULT_NTP_SERVER_HOST }

    private fun nextAutoProfileName(context: Context): String =
        nextAutoProfileName(AutoClickRepository.listProfiles(context).size)

    private fun nextAutoProfileName(existingCount: Int): String = "$AUTO_NAME_PREFIX${existingCount + 1}"

    private fun generateProfileId(timestampMillis: Long): String {
        return "profile_${timestampMillis}_${(1000..9999).random()}"
    }

    private fun updateProfile(transform: (AutoClickProfile) -> AutoClickProfile) {
        _profile.update { current ->
            transform(current).normalized().copy(updatedAt = System.currentTimeMillis())
        }
    }

    /** 以当前最大 id + 1 生成并追加一个动作。 */
    private fun appendPoint(factory: (nextId: Int) -> AutoClickPoint): AutoClickPoint {
        var created: AutoClickPoint? = null
        updateProfile { current ->
            val point = factory((current.points.maxOfOrNull { it.id } ?: 0) + 1)
            created = point
            current.copy(points = current.points + point)
        }
        return checkNotNull(created)
    }

    private fun formatHms(hour: Int, minute: Int, second: Int): String {
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", hour, minute, second)
    }
}
