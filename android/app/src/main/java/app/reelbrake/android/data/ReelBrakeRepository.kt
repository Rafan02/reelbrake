package app.reelbrake.android.data

import android.content.Context
import android.content.SharedPreferences
import app.reelbrake.android.model.DayRecord
import app.reelbrake.android.model.FrictionEngine
import app.reelbrake.android.model.FrictionStage
import app.reelbrake.android.model.GuardEvent
import app.reelbrake.android.model.HistoryDay
import app.reelbrake.android.model.ReelBrakeSettings
import app.reelbrake.android.model.ReelBrakeSnapshot
import app.reelbrake.android.model.ResetAlternative
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale

/**
 * Thread-safe local repository storing ReelBrake settings, 30-day Reels history,
 * and recent guard events in SharedPreferences JSON.
 *
 * Intentionally provides NO "resetToday" method — daily budgets only roll over at midnight.
 */
class ReelBrakeRepository private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val lock = Any()
    private var settings: ReelBrakeSettings = ReelBrakeSettings()
    private val days: MutableMap<String, DayRecord> = mutableMapOf()
    private val events: MutableList<GuardEvent> = mutableListOf()

    private val _snapshot: MutableStateFlow<ReelBrakeSnapshot>
    val snapshot: StateFlow<ReelBrakeSnapshot>

    init {
        loadFromPrefs()
        _snapshot = MutableStateFlow(buildSnapshotLocked())
        snapshot = _snapshot.asStateFlow()
    }

    fun refreshDateRollover(): ReelBrakeSnapshot = synchronized(lock) {
        ensureTodayLocked()
        emitAndPersistLocked()
    }

    fun currentSnapshot(): ReelBrakeSnapshot = synchronized(lock) {
        val today = FrictionEngine.todayKey()
        if (today != _snapshot.value.todayKey) {
            ensureTodayLocked()
            return emitAndPersistLocked()
        }
        val fresh = buildSnapshotLocked()
        _snapshot.value = fresh
        fresh
    }

    fun updateSettings(transform: (ReelBrakeSettings) -> ReelBrakeSettings): ReelBrakeSnapshot =
        synchronized(lock) {
            val raw = transform(settings)
            val safeFade = raw.fadeAtPercent.coerceIn(15, 85)
            val safeBreathe = raw.breatheAtPercent.coerceIn(safeFade + 5, 95)
            val normalized = raw.copy(
                dailyReelLimit = raw.dailyReelLimit.coerceIn(1, 100),
                dailyMinuteLimit = raw.dailyMinuteLimit.coerceIn(1, 120),
                fadeAtPercent = safeFade,
                breatheAtPercent = safeBreathe,
                breatheDurationSec = raw.breatheDurationSec.coerceIn(4, 30),
                emergencyExtraReels = raw.emergencyExtraReels.coerceIn(1, 10),
                emergencyExtraMinutes = raw.emergencyExtraMinutes.coerceIn(1, 15),
                maxEmergencyUnlocksPerDay = raw.maxEmergencyUnlocksPerDay.coerceIn(1, 10)
            )
            if (normalized != settings) {
                settings = normalized
                addEventLocked("settings_updated", "Updated friction rules")
            }
            emitAndPersistLocked()
        }

    fun recordReelWatched(): ReelBrakeSnapshot = synchronized(lock) {
        val day = ensureTodayLocked()
        val before = FrictionEngine.computeFrictionState(settings, day)
        val updated = day.copy(reelsWatched = day.reelsWatched + 1)
        val after = FrictionEngine.computeFrictionState(settings, updated)

        val finalDay = if (before.stage != FrictionStage.LOCKED && after.stage == FrictionStage.LOCKED) {
            addEventLocked("brake_engaged", "Daily Reels budget reached — brake locked")
            updated.copy(blocksTriggered = updated.blocksTriggered + 1)
        } else {
            if (before.stage == FrictionStage.AWARE && after.stage == FrictionStage.FADE) {
                addEventLocked("fade_started", "Warm dim veil engaged to slow scrolling")
            } else if (before.stage.index < 2 && after.stage == FrictionStage.BREATHE) {
                addEventLocked("breathe_triggered", "Mindful breathing pause threshold reached")
            }
            updated
        }

        days[finalDay.date] = finalDay
        emitAndPersistLocked()
    }

    fun recordActiveSecond(deltaSeconds: Int = 1): ReelBrakeSnapshot = synchronized(lock) {
        if (deltaSeconds <= 0) return currentSnapshot()
        val day = ensureTodayLocked()
        val before = FrictionEngine.computeFrictionState(settings, day)
        val updated = day.copy(secondsWatched = day.secondsWatched + deltaSeconds)
        val after = FrictionEngine.computeFrictionState(settings, updated)

        val finalDay = if (before.stage != FrictionStage.LOCKED && after.stage == FrictionStage.LOCKED) {
            addEventLocked("brake_engaged", "Daily Reels time limit reached")
            updated.copy(blocksTriggered = updated.blocksTriggered + 1)
        } else {
            updated
        }

        days[finalDay.date] = finalDay
        emitAndPersistLocked()
    }

    fun recordSteppedAway(detail: String = "Chose to leave Reels early"): ReelBrakeSnapshot =
        synchronized(lock) {
            val day = ensureTodayLocked()
            days[day.date] = day.copy(steppedAwayCount = day.steppedAwayCount + 1)
            addEventLocked("stepped_away", detail)
            emitAndPersistLocked()
        }

    fun recordBreatheCompleted(detail: String = "Completed mindful breathing pause"): ReelBrakeSnapshot =
        synchronized(lock) {
            val day = ensureTodayLocked()
            days[day.date] = day.copy(breathePausesCompleted = day.breathePausesCompleted + 1)
            addEventLocked("breathe_completed", detail)
            emitAndPersistLocked()
        }

    fun lockNow(): ReelBrakeSnapshot = synchronized(lock) {
        val day = ensureTodayLocked()
        val friction = FrictionEngine.computeFrictionState(settings, day)
        days[day.date] = day.copy(
            reelsWatched = maxOf(day.reelsWatched, friction.effectiveReelLimit),
            blocksTriggered = day.blocksTriggered + 1
        )
        addEventLocked("brake_engaged", "Manual Reels lock engaged")
        emitAndPersistLocked()
    }

    fun grantEmergencyUnlock(): ReelBrakeSnapshot = synchronized(lock) {
        if (settings.strictMode) return currentSnapshot()
        val day = ensureTodayLocked()
        val maxUnlocks = settings.maxEmergencyUnlocksPerDay.coerceIn(1, 10)
        if (day.emergencyUnlocks >= maxUnlocks) return currentSnapshot()
        val nextCount = day.emergencyUnlocks + 1
        days[day.date] = day.copy(
            emergencyUnlocks = nextCount,
            extraReelsGranted = day.extraReelsGranted + settings.emergencyExtraReels,
            extraMinutesGranted = day.extraMinutesGranted + settings.emergencyExtraMinutes
        )
        addEventLocked(
            "emergency_unlock",
            "Typed reflection phrase (+${settings.emergencyExtraReels} reels / +${settings.emergencyExtraMinutes} min • $nextCount/$maxUnlocks used)"
        )
        emitAndPersistLocked()
    }

    private fun ensureTodayLocked(): DayRecord {
        val key = FrictionEngine.todayKey()
        val existing = days[key]
        if (existing != null) return existing
        val fresh = DayRecord(date = key)
        days[key] = fresh
        if (days.size > 30) {
            days.keys.sorted().dropLast(30).forEach { days.remove(it) }
        }
        return fresh
    }

    private fun addEventLocked(kind: String, detail: String) {
        events.add(
            0,
            GuardEvent(
                id = "ev-${System.currentTimeMillis()}-${events.size}",
                timestamp = System.currentTimeMillis(),
                kind = kind,
                detail = detail
            )
        )
        while (events.size > 30) {
            events.removeAt(events.lastIndex)
        }
    }

    private fun buildSnapshotLocked(): ReelBrakeSnapshot {
        val todayDate = LocalDate.now()
        val today = ensureTodayLocked()
        val friction = FrictionEngine.computeFrictionState(settings, today, LocalTime.now())

        val history = (6 downTo 0).map { offset ->
            val d = todayDate.minusDays(offset.toLong())
            val key = FrictionEngine.todayKey(d)
            val rec = days[key] ?: DayRecord(date = key)
            HistoryDay(
                date = key,
                label = if (offset == 0) "Today" else d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US),
                reelsWatched = rec.reelsWatched,
                secondsWatched = rec.secondsWatched,
                isToday = offset == 0
            )
        }

        return ReelBrakeSnapshot(
            todayKey = today.date,
            settings = settings,
            today = today,
            friction = friction,
            history = history,
            events = events.toList()
        )
    }

    private fun emitAndPersistLocked(): ReelBrakeSnapshot {
        val snap = buildSnapshotLocked()
        persistLocked()
        _snapshot.value = snap
        return snap
    }

    private fun persistLocked() {
        val root = JSONObject()
        val s = JSONObject().apply {
            put("enabled", settings.enabled)
            put("dailyReelLimit", settings.dailyReelLimit)
            put("dailyMinuteLimit", settings.dailyMinuteLimit)
            put("fadeAtPercent", settings.fadeAtPercent)
            put("breatheAtPercent", settings.breatheAtPercent)
            put("breatheDurationSec", settings.breatheDurationSec)
            put("strictMode", settings.strictMode)
            put("emergencyPhrase", settings.emergencyPhrase)
            put("emergencyExtraReels", settings.emergencyExtraReels)
            put("emergencyExtraMinutes", settings.emergencyExtraMinutes)
            put("maxEmergencyUnlocksPerDay", settings.maxEmergencyUnlocksPerDay)
            put("quietHoursEnabled", settings.quietHoursEnabled)
            put("quietStart", settings.quietStart)
            put("quietEnd", settings.quietEnd)
            put("intention", settings.intention)
            put("autoUpdateChecks", settings.autoUpdateChecks)
            val altArr = JSONArray()
            settings.alternatives.forEach { alt ->
                altArr.put(
                    JSONObject()
                        .put("id", alt.id)
                        .put("label", alt.label)
                        .put("duration", alt.duration)
                )
            }
            put("alternatives", altArr)
        }
        root.put("settings", s)

        val daysObj = JSONObject()
        days.forEach { (k, rec) ->
            daysObj.put(
                k,
                JSONObject()
                    .put("date", rec.date)
                    .put("reelsWatched", rec.reelsWatched)
                    .put("secondsWatched", rec.secondsWatched)
                    .put("breathePausesCompleted", rec.breathePausesCompleted)
                    .put("steppedAwayCount", rec.steppedAwayCount)
                    .put("blocksTriggered", rec.blocksTriggered)
                    .put("emergencyUnlocks", rec.emergencyUnlocks)
                    .put("extraReelsGranted", rec.extraReelsGranted)
                    .put("extraMinutesGranted", rec.extraMinutesGranted)
            )
        }
        root.put("days", daysObj)

        val evArr = JSONArray()
        events.forEach { ev ->
            evArr.put(
                JSONObject()
                    .put("id", ev.id)
                    .put("timestamp", ev.timestamp)
                    .put("kind", ev.kind)
                    .put("detail", ev.detail)
            )
        }
        root.put("events", evArr)

        prefs.edit().putString(KEY_STATE_JSON, root.toString()).apply()
    }

    private fun loadFromPrefs() {
        val raw = prefs.getString(KEY_STATE_JSON, null) ?: return
        try {
            val root = JSONObject(raw)
            root.optJSONObject("settings")?.let { s ->
                val alts = mutableListOf<ResetAlternative>()
                val arr = s.optJSONArray("alternatives")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val label = obj.optString("label", "").trim()
                        if (label.isNotEmpty()) {
                            alts.add(
                                ResetAlternative(
                                    id = obj.optString("id", "alt-$i"),
                                    label = label,
                                    duration = obj.optString("duration", "2 min")
                                )
                            )
                        }
                    }
                }
                settings = ReelBrakeSettings(
                    enabled = s.optBoolean("enabled", true),
                    dailyReelLimit = s.optInt("dailyReelLimit", 10),
                    dailyMinuteLimit = s.optInt("dailyMinuteLimit", 6),
                    fadeAtPercent = s.optInt("fadeAtPercent", 50),
                    breatheAtPercent = s.optInt("breatheAtPercent", 80),
                    breatheDurationSec = s.optInt("breatheDurationSec", 10),
                    strictMode = s.optBoolean("strictMode", false),
                    emergencyPhrase = s.optString("emergencyPhrase", ReelBrakeSettings().emergencyPhrase),
                    emergencyExtraReels = s.optInt("emergencyExtraReels", 3),
                    emergencyExtraMinutes = s.optInt("emergencyExtraMinutes", 2),
                    maxEmergencyUnlocksPerDay = s.optInt("maxEmergencyUnlocksPerDay", 2),
                    quietHoursEnabled = s.optBoolean("quietHoursEnabled", false),
                    quietStart = s.optString("quietStart", "22:30"),
                    quietEnd = s.optString("quietEnd", "07:30"),
                    intention = s.optString("intention", ReelBrakeSettings().intention),
                    autoUpdateChecks = s.optBoolean("autoUpdateChecks", true),
                    alternatives = if (alts.isNotEmpty()) alts else ReelBrakeSettings.defaultAlternatives()
                )
            }

            root.optJSONObject("days")?.let { dObj ->
                val keys = dObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val rec = dObj.optJSONObject(key) ?: continue
                    days[key] = DayRecord(
                        date = rec.optString("date", key),
                        reelsWatched = rec.optInt("reelsWatched", 0),
                        secondsWatched = rec.optInt("secondsWatched", 0),
                        breathePausesCompleted = rec.optInt("breathePausesCompleted", 0),
                        steppedAwayCount = rec.optInt("steppedAwayCount", 0),
                        blocksTriggered = rec.optInt("blocksTriggered", 0),
                        emergencyUnlocks = rec.optInt("emergencyUnlocks", 0),
                        extraReelsGranted = rec.optInt("extraReelsGranted", 0),
                        extraMinutesGranted = rec.optInt("extraMinutesGranted", 0)
                    )
                }
            }

            root.optJSONArray("events")?.let { eArr ->
                for (i in 0 until eArr.length()) {
                    val obj = eArr.optJSONObject(i) ?: continue
                    events.add(
                        GuardEvent(
                            id = obj.optString("id", "ev-$i"),
                            timestamp = obj.optLong("timestamp", 0L),
                            kind = obj.optString("kind", "info"),
                            detail = obj.optString("detail", "")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            // Keep clean defaults if stored JSON is corrupted
        }
    }

    companion object {
        private const val PREFS_NAME = "reelbrake_state_prefs"
        private const val KEY_STATE_JSON = "state_v1"

        @Volatile
        private var instance: ReelBrakeRepository? = null

        fun getInstance(context: Context): ReelBrakeRepository {
            return instance ?: synchronized(this) {
                instance ?: ReelBrakeRepository(context).also { instance = it }
            }
        }
    }
}
