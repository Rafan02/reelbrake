package app.reelbrake.android.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class FrictionEngineTest {

    @Test
    fun progressiveStagesAdvanceWithReelCount() {
        val settings = ReelBrakeSettings(
            enabled = true,
            dailyReelLimit = 10,
            dailyMinuteLimit = 10,
            fadeAtPercent = 50,
            breatheAtPercent = 80,
            quietHoursEnabled = false
        )

        val s0 = FrictionEngine.computeFrictionState(settings, DayRecord("2026-11-27", reelsWatched = 3, secondsWatched = 30))
        assertEquals(FrictionStage.AWARE, s0.stage)
        assertEquals(0f, s0.dimAlpha, 0.001f)

        val s1 = FrictionEngine.computeFrictionState(settings, DayRecord("2026-11-27", reelsWatched = 6, secondsWatched = 30))
        assertEquals(FrictionStage.FADE, s1.stage)
        assertTrue(s1.dimAlpha > 0.1f)

        val s2 = FrictionEngine.computeFrictionState(settings, DayRecord("2026-11-27", reelsWatched = 8, secondsWatched = 30))
        assertEquals(FrictionStage.BREATHE, s2.stage)

        val s3 = FrictionEngine.computeFrictionState(settings, DayRecord("2026-11-27", reelsWatched = 10, secondsWatched = 30))
        assertEquals(FrictionStage.LOCKED, s3.stage)
        assertTrue(s3.locked)
    }

    @Test
    fun overnightQuietHoursLockProperly() {
        val settings = ReelBrakeSettings(
            enabled = true,
            quietHoursEnabled = true,
            quietStart = "22:30",
            quietEnd = "07:30"
        )

        assertTrue(FrictionEngine.isInQuietHours(settings, LocalTime.of(23, 15)))
        assertTrue(FrictionEngine.isInQuietHours(settings, LocalTime.of(6, 45)))
        assertFalse(FrictionEngine.isInQuietHours(settings, LocalTime.of(14, 0)))

        val state = FrictionEngine.computeFrictionState(
            settings,
            DayRecord("2026-11-27", reelsWatched = 0),
            LocalTime.of(23, 30)
        )
        assertEquals(FrictionStage.LOCKED, state.stage)
        assertTrue(state.quietHoursActive)
    }

    @Test
    fun emergencyExtraReelsExpandBudgetAndTrackDailyCap() {
        val settings = ReelBrakeSettings(dailyReelLimit = 5, dailyMinuteLimit = 10, maxEmergencyUnlocksPerDay = 2)
        val locked = FrictionEngine.computeFrictionState(settings, DayRecord("2026-11-27", reelsWatched = 5))
        assertTrue(locked.locked)
        assertEquals(2, locked.emergencyUnlocksRemaining)

        val extended = FrictionEngine.computeFrictionState(
            settings,
            DayRecord("2026-11-27", reelsWatched = 5, emergencyUnlocks = 1, extraReelsGranted = 3)
        )
        assertFalse(extended.locked)
        assertEquals(8, extended.effectiveReelLimit)
        assertEquals(1, extended.emergencyUnlocksRemaining)

        val exhausted = FrictionEngine.computeFrictionState(
            settings,
            DayRecord("2026-11-27", reelsWatched = 11, emergencyUnlocks = 2, extraReelsGranted = 6)
        )
        assertTrue(exhausted.locked)
        assertEquals(0, exhausted.emergencyUnlocksRemaining)
    }
}
