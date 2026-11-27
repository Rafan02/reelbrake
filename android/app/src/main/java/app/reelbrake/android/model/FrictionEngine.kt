package app.reelbrake.android.model

import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

enum class FrictionStage(val index: Int, val label: String) {
    PAUSED(0, "Guard Paused"),
    AWARE(0, "Stage 0 • Aware"),
    FADE(1, "Stage 1 • Dim Veil"),
    BREATHE(2, "Stage 2 • Mindful Pause"),
    LOCKED(3, "Stage 3 • Brake Locked")
}

data class ResetAlternative(
    val id: String,
    val label: String,
    val duration: String = "2 min"
)

data class ReelBrakeSettings(
    val enabled: Boolean = true,
    val dailyReelLimit: Int = 10,
    val dailyMinuteLimit: Int = 6,
    val fadeAtPercent: Int = 50,
    val breatheAtPercent: Int = 80,
    val breatheDurationSec: Int = 10,
    val strictMode: Boolean = false,
    val emergencyPhrase: String = "I am choosing to keep scrolling instead of my real priorities",
    val emergencyExtraReels: Int = 3,
    val emergencyExtraMinutes: Int = 2,
    val maxEmergencyUnlocksPerDay: Int = 2,
    val quietHoursEnabled: Boolean = false,
    val quietStart: String = "22:30",
    val quietEnd: String = "07:30",
    val intention: String = "Check DMs and close Instagram — protect my focus.",
    val autoUpdateChecks: Boolean = true,
    val alternatives: List<ResetAlternative> = defaultAlternatives()
) {
    companion object {
        fun defaultAlternatives(): List<ResetAlternative> = listOf(
            ResetAlternative("alt-1", "Drink a glass of water & stretch", "2 min"),
            ResetAlternative("alt-2", "Read 2 pages of a book or saved article", "5 min"),
            ResetAlternative("alt-3", "Step outside or look 20ft away for 20s", "1 min"),
            ResetAlternative("alt-4", "Write down the next tiny task to finish", "3 min")
        )
    }
}

data class DayRecord(
    val date: String,
    val reelsWatched: Int = 0,
    val secondsWatched: Int = 0,
    val breathePausesCompleted: Int = 0,
    val steppedAwayCount: Int = 0,
    val blocksTriggered: Int = 0,
    val emergencyUnlocks: Int = 0,
    val extraReelsGranted: Int = 0,
    val extraMinutesGranted: Int = 0
)

data class GuardEvent(
    val id: String,
    val timestamp: Long,
    val kind: String,
    val detail: String
)

data class HistoryDay(
    val date: String,
    val label: String,
    val reelsWatched: Int,
    val secondsWatched: Int,
    val isToday: Boolean
)

data class FrictionState(
    val stage: FrictionStage,
    val progressPercent: Double,
    val dimAlpha: Float,
    val quietHoursActive: Boolean,
    val reelsWatched: Int,
    val effectiveReelLimit: Int,
    val reelsRemaining: Int,
    val secondsWatched: Int,
    val effectiveSecondLimit: Int,
    val secondsRemaining: Int,
    val locked: Boolean,
    val emergencyUnlocksUsed: Int = 0,
    val maxEmergencyUnlocksPerDay: Int = 2,
    val emergencyUnlocksRemaining: Int = 2
)

data class ReelBrakeSnapshot(
    val todayKey: String,
    val settings: ReelBrakeSettings,
    val today: DayRecord,
    val friction: FrictionState,
    val history: List<HistoryDay>,
    val events: List<GuardEvent>
)

object FrictionEngine {
    private val dateFormatter: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun todayKey(date: LocalDate = LocalDate.now()): String = date.format(dateFormatter)

    fun formatDuration(totalSeconds: Int): String {
        val safe = max(0, totalSeconds)
        val minutes = safe / 60
        val seconds = safe % 60
        return "%02d:%02d".format(minutes, seconds)
    }

    fun isInQuietHours(
        settings: ReelBrakeSettings,
        now: LocalTime = LocalTime.now()
    ): Boolean {
        if (!settings.quietHoursEnabled) return false
        val startMin = parseMinutesOfDay(settings.quietStart) ?: return false
        val endMin = parseMinutesOfDay(settings.quietEnd) ?: return false
        if (startMin == endMin) return false

        val nowMin = now.hour * 60 + now.minute
        return if (startMin < endMin) {
            nowMin in startMin until endMin
        } else {
            // Overnight window, e.g. 22:30 -> 07:30
            nowMin >= startMin || nowMin < endMin
        }
    }

    fun computeFrictionState(
        settings: ReelBrakeSettings,
        day: DayRecord,
        now: LocalTime = LocalTime.now()
    ): FrictionState {
        val reelLimit = max(1, settings.dailyReelLimit) + max(0, day.extraReelsGranted)
        val minuteLimit = max(1, settings.dailyMinuteLimit) + max(0, day.extraMinutesGranted)
        val secondLimit = minuteLimit * 60

        val reels = max(0, day.reelsWatched)
        val seconds = max(0, day.secondsWatched)

        val reelRatio = reels.toDouble() / reelLimit.toDouble()
        val timeRatio = seconds.toDouble() / secondLimit.toDouble()
        val progressRatio = max(reelRatio, timeRatio)
        val progressPercent = round(min(progressRatio * 100.0, 100.0) * 10.0) / 10.0

        val quietActive = settings.enabled && isInQuietHours(settings, now)
        val fadeThreshold = settings.fadeAtPercent.coerceIn(10, 90)
        val breatheThreshold = settings.breatheAtPercent.coerceIn(fadeThreshold + 5, 98)

        val stage: FrictionStage
        val dimAlpha: Float

        when {
            !settings.enabled -> {
                stage = FrictionStage.PAUSED
                dimAlpha = 0f
            }
            quietActive || progressRatio >= 1.0 -> {
                stage = FrictionStage.LOCKED
                dimAlpha = 0.65f
            }
            progressPercent >= breatheThreshold -> {
                stage = FrictionStage.BREATHE
                val span = max(1.0, 100.0 - fadeThreshold.toDouble())
                val fraction = ((progressPercent - fadeThreshold) / span).coerceIn(0.35, 1.0)
                dimAlpha = (0.16 + fraction * 0.42).toFloat().coerceIn(0.25f, 0.58f)
            }
            progressPercent >= fadeThreshold -> {
                stage = FrictionStage.FADE
                val span = max(1.0, 100.0 - fadeThreshold.toDouble())
                val fraction = ((progressPercent - fadeThreshold) / span).coerceIn(0.0, 1.0)
                dimAlpha = (0.14 + fraction * 0.40).toFloat().coerceIn(0.14f, 0.54f)
            }
            else -> {
                stage = FrictionStage.AWARE
                dimAlpha = 0f
            }
        }

        val unlocksUsed = max(0, day.emergencyUnlocks)
        val maxUnlocks = settings.maxEmergencyUnlocksPerDay.coerceIn(1, 10)

        return FrictionState(
            stage = stage,
            progressPercent = progressPercent,
            dimAlpha = dimAlpha,
            quietHoursActive = quietActive,
            reelsWatched = reels,
            effectiveReelLimit = reelLimit,
            reelsRemaining = max(0, reelLimit - reels),
            secondsWatched = seconds,
            effectiveSecondLimit = secondLimit,
            secondsRemaining = max(0, secondLimit - seconds),
            locked = stage == FrictionStage.LOCKED,
            emergencyUnlocksUsed = unlocksUsed,
            maxEmergencyUnlocksPerDay = maxUnlocks,
            emergencyUnlocksRemaining = max(0, maxUnlocks - unlocksUsed)
        )
    }

    private fun parseMinutesOfDay(hhmm: String): Int? {
        val parts = hhmm.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }
}

/**
 * Prevents clipboard-strip and context-menu pasting into the reflection unlock field
 * while allowing completely normal manual typing (including spaces and backspace).
 */
object AntiPasteValidator {
    fun isBulkPaste(insertedLength: Int): Boolean {
        // Any single insertion larger than 2 characters indicates a clipboard paste / chip tap
        // rather than normal character-by-character typing or IME dead-key composition.
        return insertedLength > 2
    }

    fun matchesPhrase(entered: String, target: String): Boolean {
        val cleanTarget = target.trim()
        if (cleanTarget.isEmpty()) return false
        return entered.trim().equals(cleanTarget, ignoreCase = true)
    }

    fun isPrefixMatch(entered: String, target: String): Boolean {
        val cleanTarget = target.trim()
        if (cleanTarget.isEmpty()) return false
        return cleanTarget.startsWith(entered, ignoreCase = true)
    }
}
