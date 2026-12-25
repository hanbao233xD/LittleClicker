package com.example.littleclicker.autoclick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class AutoClickSerializationTest {

    @Test
    fun profileSerialization_roundTrip_preservesValues() {
        val profile = AutoClickProfile(
            id = "profile-a",
            name = "测试配置",
            points = listOf(
                AutoClickPoint(id = 1, x = 100, y = 200, delayMs = 300, touchDurationMs = 80, repeatCount = 2),
                AutoClickPoint(id = 2, x = 500, y = 900, delayMs = 50, touchDurationMs = 20, repeatCount = 1)
            ),
            cycleCount = 3,
            layoutLocked = true,
            runMode = AutoClickRunMode.LoopUntilStopped,
            clickRandomOffsetPx = 9,
            ntpServerHost = "time.google.com",
            scheduleAdvanceMs = 120L,
            scheduleRuleHms = "11:22:33",
            startAtMillis = 1_735_000_000_000,
            updatedAt = 1_735_100_000_000
        )

        val json = AutoClickRepository.profileToJson(profile)
        val restored = AutoClickRepository.profileFromJson(json)

        assertEquals(profile.id, restored.id)
        assertEquals(profile.name, restored.name)
        assertEquals(profile.points, restored.points)
        assertEquals(profile.cycleCount, restored.cycleCount)
        assertEquals(profile.layoutLocked, restored.layoutLocked)
        assertEquals(profile.runMode, restored.runMode)
        assertEquals(profile.clickRandomOffsetPx, restored.clickRandomOffsetPx)
        assertEquals(profile.ntpServerHost, restored.ntpServerHost)
        assertEquals(profile.scheduleAdvanceMs, restored.scheduleAdvanceMs)
        assertEquals(profile.scheduleRuleHms, restored.scheduleRuleHms)
        assertEquals(profile.startAtMillis, restored.startAtMillis)
    }

    @Test
    fun profileFromJson_missingNewFields_usesDefaults() {
        val legacyJson = """
            {
              "id": "legacy",
              "name": "旧配置",
              "cycleCount": 1,
              "points": [
                { "id": 1, "x": 100, "y": 200 }
              ]
            }
        """.trimIndent()

        val restored = AutoClickRepository.profileFromJson(legacyJson)

        assertFalse(restored.layoutLocked)
        assertEquals(DEFAULT_CLICK_RANDOM_OFFSET_PX, restored.clickRandomOffsetPx)
        assertEquals(DEFAULT_NTP_SERVER_HOST, restored.ntpServerHost)
        assertEquals(DEFAULT_SCHEDULE_ADVANCE_MS, restored.scheduleAdvanceMs)
        assertNull(restored.scheduleRuleHms)
    }

    @Test
    fun scheduleAtHms_appliesScheduleAdvanceMs() {
        AutoClickCoordinator.updateScheduleAdvanceMs(100L)
        val nowMillis = AutoClickCoordinator.currentAlignedNowMillis()
        val baseToday = Calendar.getInstance().apply {
            timeInMillis = nowMillis
        }
        var targetHour = -1
        var targetMinute = -1
        var targetSecond = -1
        var expectedTarget = -1L
        for (offset in 1..3_600) {
            val fromNow = Calendar.getInstance().apply {
                timeInMillis = nowMillis + offset * 1_000L
            }
            val selectedAt = Calendar.getInstance().apply {
                timeInMillis = baseToday.timeInMillis
                set(Calendar.HOUR_OF_DAY, fromNow.get(Calendar.HOUR_OF_DAY))
                set(Calendar.MINUTE, fromNow.get(Calendar.MINUTE))
                set(Calendar.SECOND, fromNow.get(Calendar.SECOND))
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val candidateTarget = selectedAt - 100L
            if (candidateTarget > nowMillis) {
                targetHour = fromNow.get(Calendar.HOUR_OF_DAY)
                targetMinute = fromNow.get(Calendar.MINUTE)
                targetSecond = fromNow.get(Calendar.SECOND)
                expectedTarget = candidateTarget
                break
            }
        }
        assertTrue(targetHour >= 0)

        val result = AutoClickCoordinator.scheduleAtHms(targetHour, targetMinute, targetSecond)

        assertFalse(result.rolledToNextDay)
        assertEquals(expectedTarget, result.scheduledAtMillis)
        assertEquals(expectedTarget, AutoClickCoordinator.profile.value.startAtMillis)
        AutoClickCoordinator.clearScheduleTime()
        AutoClickCoordinator.updateScheduleAdvanceMs(0L)
    }

    @Test
    fun profileSerialization_roundTrip_preservesPanelCollapsed() {
        val restored = AutoClickRepository.profileFromJson(
            AutoClickRepository.profileToJson(AutoClickProfile(panelCollapsed = true))
        )

        assertTrue(restored.panelCollapsed)
    }

    @Test
    fun profileFromJson_normalizesInvalidPointValues() {
        val json = """
            {
              "points": [
                { "id": 1, "x": -5, "y": 10, "actionType": "Click", "endX": 50, "endY": 60,
                  "delayMs": -1, "touchDurationMs": 0, "repeatCount": 0 },
                { "id": 2, "x": 10, "y": 20, "actionType": "Swipe" },
                { "id": 3, "x": 0, "y": 0, "actionType": "Recent" }
              ]
            }
        """.trimIndent()

        val points = AutoClickRepository.profileFromJson(json).points

        assertEquals(0, points[0].x)
        assertNull(points[0].endX)
        assertNull(points[0].endY)
        assertEquals(0L, points[0].delayMs)
        assertEquals(1L, points[0].touchDurationMs)
        assertEquals(1, points[0].repeatCount)
        assertEquals(10 + DEFAULT_SWIPE_DISTANCE_PX, points[1].endX)
        assertEquals(20, points[1].endY)
        assertEquals(AutoClickActionType.Recents, points[2].actionType)
    }

    @Test
    fun newPointAtScreenCenter_placesPointInMiddle() {
        val click = newPointAtScreenCenter(1, AutoClickActionType.Click, 1080, 2400)
        assertEquals(540, click.x)
        assertEquals(1200, click.y)

        val swipe = newPointAtScreenCenter(2, AutoClickActionType.Swipe, 1080, 2400)
        assertEquals(440, swipe.x)
        assertEquals(640, swipe.endX)
        assertEquals(1200, swipe.y)
        assertEquals(1200, swipe.endY)

        val home = newPointAtScreenCenter(3, AutoClickActionType.Home, 1080, 2400)
        assertEquals(0, home.x)
        assertNull(home.endX)
    }

    @Test
    fun addAction_usesGivenTouchDuration() {
        val click = AutoClickCoordinator.addAction(AutoClickActionType.Click)
        val longPress = AutoClickCoordinator.addAction(AutoClickActionType.Click, LONG_PRESS_DURATION_MS)
        try {
            assertEquals(DEFAULT_TOUCH_DURATION_MS, click.touchDurationMs)
            assertEquals(AutoClickActionType.Click, longPress.actionType)
            assertEquals(1_000L, longPress.touchDurationMs)
            assertEquals(longPress, AutoClickCoordinator.profile.value.points.last())
        } finally {
            AutoClickCoordinator.removePoint(longPress.id)
            AutoClickCoordinator.removePoint(click.id)
        }
    }

    @Test
    fun scheduleAtHms_whenPast_rollsToNextDay() {
        val nowMillis = AutoClickCoordinator.currentAlignedNowMillis()
        val now = Calendar.getInstance().apply {
            timeInMillis = nowMillis
        }
        val hour = now.get(Calendar.HOUR_OF_DAY)
        val minute = now.get(Calendar.MINUTE)
        val second = now.get(Calendar.SECOND)

        val result = AutoClickCoordinator.scheduleAtHms(hour, minute, second)
        val expectedTarget = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, second)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= nowMillis) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }.timeInMillis

        assertTrue(result.rolledToNextDay)
        assertEquals(expectedTarget, result.scheduledAtMillis)
        assertEquals(
            String.format("%02d:%02d:%02d", hour, minute, second),
            AutoClickCoordinator.profile.value.scheduleRuleHms
        )
        assertEquals(expectedTarget, AutoClickCoordinator.profile.value.startAtMillis)
        assertEquals(AutoClickRunState.Scheduled, AutoClickCoordinator.runtime.value.state)
        AutoClickCoordinator.clearScheduleTime()
    }

    @Test
    fun scheduleAtHms_whenFuture_returnsTrue() {
        val nowMillis = AutoClickCoordinator.currentAlignedNowMillis()
        val baseToday = Calendar.getInstance().apply {
            timeInMillis = nowMillis
        }
        var targetHour = -1
        var targetMinute = -1
        var targetSecond = -1
        for (offset in 1..3_600) {
            val fromNow = Calendar.getInstance().apply {
                timeInMillis = nowMillis + offset * 1_000L
            }
            val candidate = Calendar.getInstance().apply {
                timeInMillis = baseToday.timeInMillis
                set(Calendar.HOUR_OF_DAY, fromNow.get(Calendar.HOUR_OF_DAY))
                set(Calendar.MINUTE, fromNow.get(Calendar.MINUTE))
                set(Calendar.SECOND, fromNow.get(Calendar.SECOND))
                set(Calendar.MILLISECOND, 0)
            }
            if (candidate.timeInMillis > nowMillis) {
                targetHour = fromNow.get(Calendar.HOUR_OF_DAY)
                targetMinute = fromNow.get(Calendar.MINUTE)
                targetSecond = fromNow.get(Calendar.SECOND)
                break
            }
        }
        assertTrue(targetHour >= 0)

        val result = AutoClickCoordinator.scheduleAtHms(targetHour, targetMinute, targetSecond)

        assertFalse(result.rolledToNextDay)
        assertEquals(
            String.format("%02d:%02d:%02d", targetHour, targetMinute, targetSecond),
            AutoClickCoordinator.profile.value.scheduleRuleHms
        )
        assertNotNull(AutoClickCoordinator.profile.value.startAtMillis)
        assertEquals(result.scheduledAtMillis, AutoClickCoordinator.profile.value.startAtMillis)
        assertEquals(AutoClickRunState.Scheduled, AutoClickCoordinator.runtime.value.state)
        AutoClickCoordinator.clearScheduleTime()
    }

    @Test
    fun startNow_whenRecordingActive_returnsFalse() {
        AutoClickCoordinator.reportExecutionState(AutoClickRunState.Idle, "test reset")
        AutoClickCoordinator.stopRecording()
        val startedRecording = AutoClickCoordinator.startRecording()
        assertTrue(startedRecording)

        val startedExecution = AutoClickCoordinator.startNow()

        assertFalse(startedExecution)
        assertEquals(AutoClickRunState.Failed, AutoClickCoordinator.runtime.value.state)
        assertEquals("录制中，禁止执行脚本", AutoClickCoordinator.runtime.value.message)
        AutoClickCoordinator.stopRecording()
    }

    @Test
    fun startRecording_whenExecutionRunning_returnsFalse() {
        AutoClickCoordinator.stopRecording()
        AutoClickCoordinator.reportExecutionState(AutoClickRunState.Running, "test running")

        val startedRecording = AutoClickCoordinator.startRecording()

        assertFalse(startedRecording)
        assertEquals(AutoClickRunState.Failed, AutoClickCoordinator.runtime.value.state)
        assertEquals("执行中不可录制，请先停止", AutoClickCoordinator.runtime.value.message)
        AutoClickCoordinator.reportExecutionState(AutoClickRunState.Idle, "test reset")
    }
}
