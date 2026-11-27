"""
ReelBrake persistent state store and progressive-friction engine.
Zero external dependencies — standard library Python only.
"""

from __future__ import annotations

import copy
import datetime as dt
import json
import os
import threading
import time
from pathlib import Path
from typing import Any


DEFAULT_SETTINGS: dict[str, Any] = {
    "enabled": True,
    "dailyReelLimit": 10,
    "dailyMinuteLimit": 6,
    "grayscaleAtPercent": 50,
    "breatheAtPercent": 80,
    "breatheDurationSec": 10,
    "hardAction": "redirect",  # "redirect" | "overlay"
    "strictMode": False,  # Disables emergency extension when True
    "emergencyPhrase": "I am choosing to keep scrolling instead of my real priorities",
    "emergencyExtraReels": 3,
    "emergencyExtraMinutes": 2,
    "maxEmergencyUnlocksPerDay": 2,
    "hideReelsNav": True,
    "hideFeedReels": False,
    "quietHoursEnabled": False,
    "quietStart": "22:30",
    "quietEnd": "07:30",
    "intention": "Check DMs and close Instagram — protect my focus.",
    "alternatives": [
        {"id": "alt-1", "label": "Drink a glass of water & stretch", "duration": "2 min"},
        {"id": "alt-2", "label": "Read 2 pages of a book or saved article", "duration": "5 min"},
        {"id": "alt-3", "label": "Step outside or look 20ft away for 20s", "duration": "1 min"},
        {"id": "alt-4", "label": "Write down the next tiny task to finish", "duration": "3 min"},
    ],
}


def today_key(now: dt.datetime | None = None) -> str:
    current = now or dt.datetime.now()
    return current.strftime("%Y-%m-%d")


def _new_day_record(date_str: str, reset_at: int = 0) -> dict[str, Any]:
    return {
        "date": date_str,
        "resetAt": reset_at,
        "reelsWatched": 0,
        "secondsWatched": 0,
        "breathePausesCompleted": 0,
        "steppedAwayCount": 0,
        "blocksTriggered": 0,
        "emergencyUnlocks": 0,
        "extraReelsGranted": 0,
        "extraMinutesGranted": 0,
        "sessions": [],
        "recentReels": [],
    }


def is_in_quiet_hours(settings: dict[str, Any], now: dt.datetime | None = None) -> bool:
    if not settings.get("quietHoursEnabled"):
        return False
    current = now or dt.datetime.now()
    try:
        sh, sm = map(int, str(settings.get("quietStart", "22:30")).split(":"))
        eh, em = map(int, str(settings.get("quietEnd", "07:30")).split(":"))
    except (ValueError, AttributeError):
        return False

    now_min = current.hour * 60 + current.minute
    start_min = sh * 60 + sm
    end_min = eh * 60 + em

    if start_min == end_min:
        return False
    if start_min < end_min:
        return start_min <= now_min < end_min
    # Overnight window (e.g. 22:30 -> 07:30)
    return now_min >= start_min or now_min < end_min


def compute_friction_state(
    settings: dict[str, Any],
    day: dict[str, Any],
    now: dt.datetime | None = None,
) -> dict[str, Any]:
    """
    Shared progressive-friction stage calculator:
      Stage 0 ("aware"):   Under grayscale threshold
      Stage 1 ("fade"):    Grayscale ramps smoothly from 0% to 95%
      Stage 2 ("breathe"): Breathing-pause interstitial triggered
      Stage 3 ("locked"):  Daily budget exhausted or Quiet Hours active
    """
    reel_limit = max(1, int(settings.get("dailyReelLimit", 10))) + int(day.get("extraReelsGranted", 0))
    minute_limit = max(1, int(settings.get("dailyMinuteLimit", 6))) + int(day.get("extraMinutesGranted", 0))
    second_limit = minute_limit * 60

    reels = max(0, int(day.get("reelsWatched", 0)))
    seconds = max(0, int(day.get("secondsWatched", 0)))

    reel_ratio = reels / reel_limit
    time_ratio = seconds / second_limit
    progress_ratio = max(reel_ratio, time_ratio)
    progress_percent = round(min(progress_ratio * 100.0, 100.0), 1)

    enabled = bool(settings.get("enabled", True))
    quiet_active = enabled and is_in_quiet_hours(settings, now=now)

    gray_threshold = max(10, min(90, int(settings.get("grayscaleAtPercent", 50))))
    breathe_threshold = max(gray_threshold + 5, min(98, int(settings.get("breatheAtPercent", 80))))

    if not enabled:
        stage = 0
        stage_name = "paused"
        grayscale = 0.0
    elif quiet_active or progress_ratio >= 1.0:
        stage = 3
        stage_name = "locked"
        grayscale = 1.0
    elif progress_percent >= breathe_threshold:
        stage = 2
        stage_name = "breathe"
        span = max(1.0, 100.0 - gray_threshold)
        grayscale = round(min(0.95, max(0.35, (progress_percent - gray_threshold) / span)), 3)
    elif progress_percent >= gray_threshold:
        stage = 1
        stage_name = "fade"
        span = max(1.0, 100.0 - gray_threshold)
        grayscale = round(min(0.9, max(0.18, (progress_percent - gray_threshold) / span)), 3)
    else:
        stage = 0
        stage_name = "aware"
        grayscale = 0.0

    unlocks_used = max(0, int(day.get("emergencyUnlocks", 0)))
    max_unlocks = max(1, min(10, int(settings.get("maxEmergencyUnlocksPerDay", 2))))

    return {
        "stage": stage,
        "stageName": stage_name,
        "progressPercent": progress_percent,
        "grayscale": grayscale,
        "quietHoursActive": quiet_active,
        "reelsWatched": reels,
        "effectiveReelLimit": reel_limit,
        "reelsRemaining": max(0, reel_limit - reels),
        "secondsWatched": seconds,
        "effectiveSecondLimit": second_limit,
        "secondsRemaining": max(0, second_limit - seconds),
        "locked": stage == 3,
        "emergencyUnlocksUsed": unlocks_used,
        "maxEmergencyUnlocksPerDay": max_unlocks,
        "emergencyUnlocksRemaining": max(0, max_unlocks - unlocks_used),
    }


class ReelBrakeStore:
    def __init__(self, data_path: str | Path) -> None:
        self.data_path = Path(data_path)
        self.data_path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self._state = self._load()

    def _default_state(self) -> dict[str, Any]:
        today = today_key()
        return {
            "version": 1,
            "settings": copy.deepcopy(DEFAULT_SETTINGS),
            "settingsUpdatedAt": int(time.time() * 1000),
            "days": {today: _new_day_record(today)},
            "extensionHeartbeatAt": 0,
            "extensionVersion": None,
            "events": [],
        }

    def _load(self) -> dict[str, Any]:
        if not self.data_path.exists():
            state = self._default_state()
            self._write_file(state)
            return state
        try:
            raw = json.loads(self.data_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            state = self._default_state()
            self._write_file(state)
            return state

        merged_settings = copy.deepcopy(DEFAULT_SETTINGS)
        merged_settings.update(raw.get("settings", {}))
        raw["settings"] = merged_settings
        raw.setdefault("settingsUpdatedAt", int(time.time() * 1000))
        raw.setdefault("days", {})
        raw.setdefault("extensionHeartbeatAt", 0)
        raw.setdefault("extensionVersion", None)
        raw.setdefault("events", [])
        return raw

    def _write_file(self, state: dict[str, Any]) -> None:
        tmp_path = self.data_path.with_suffix(".tmp")
        tmp_path.write_text(json.dumps(state, indent=2), encoding="utf-8")
        os.replace(tmp_path, self.data_path)

    def _ensure_today(self, now: dt.datetime | None = None) -> dict[str, Any]:
        key = today_key(now)
        if key not in self._state["days"]:
            self._state["days"][key] = _new_day_record(key)
        # Keep the latest 30 days so the JSON file stays small
        if len(self._state["days"]) > 30:
            for old_key in sorted(self._state["days"].keys())[:-30]:
                del self._state["days"][old_key]
        return self._state["days"][key]

    def _record_event(self, kind: str, detail: str = "", source: str = "web") -> None:
        self._state["events"].insert(
            0,
            {
                "id": f"ev-{int(time.time() * 1000)}",
                "timestamp": int(time.time() * 1000),
                "kind": kind,
                "detail": detail,
                "source": source,
            },
        )
        self._state["events"] = self._state["events"][:40]

    def get_snapshot(self, now: dt.datetime | None = None) -> dict[str, Any]:
        with self._lock:
            current = now or dt.datetime.now()
            day = self._ensure_today(current)
            friction = compute_friction_state(self._state["settings"], day, now=current)

            # Build 7-day trend array (oldest -> today)
            history = []
            for offset in range(6, -1, -1):
                d_key = (current - dt.timedelta(days=offset)).strftime("%Y-%m-%d")
                rec = self._state["days"].get(d_key) or _new_day_record(d_key)
                history.append(
                    {
                        "date": d_key,
                        "label": (current - dt.timedelta(days=offset)).strftime("%a"),
                        "reelsWatched": rec["reelsWatched"],
                        "secondsWatched": rec["secondsWatched"],
                        "steppedAwayCount": rec["steppedAwayCount"],
                        "blocksTriggered": rec["blocksTriggered"],
                    }
                )

            now_ms = int(time.time() * 1000)
            hb = int(self._state.get("extensionHeartbeatAt") or 0)
            extension_connected = hb > 0 and (now_ms - hb) < 45_000

            return {
                "todayKey": today_key(current),
                "settings": copy.deepcopy(self._state["settings"]),
                "settingsUpdatedAt": self._state["settingsUpdatedAt"],
                "today": copy.deepcopy(day),
                "friction": friction,
                "history": history,
                "events": copy.deepcopy(self._state["events"][:20]),
                "extension": {
                    "connected": extension_connected,
                    "lastSeenAt": hb,
                    "version": self._state.get("extensionVersion"),
                },
            }

    def update_settings(self, patch: dict[str, Any], source: str = "web") -> dict[str, Any]:
        with self._lock:
            settings = self._state["settings"]
            allowed_keys = set(DEFAULT_SETTINGS.keys())
            changed = []
            for key, value in patch.items():
                if key not in allowed_keys:
                    continue
                if key in ("dailyReelLimit", "dailyMinuteLimit", "breatheDurationSec", "emergencyExtraReels", "emergencyExtraMinutes"):
                    value = max(1, min(180, int(value)))
                elif key == "maxEmergencyUnlocksPerDay":
                    value = max(1, min(10, int(value)))
                elif key in ("grayscaleAtPercent", "breatheAtPercent"):
                    value = max(10, min(98, int(value)))
                elif key in ("enabled", "strictMode", "hideReelsNav", "hideFeedReels", "quietHoursEnabled"):
                    value = bool(value)
                elif key == "hardAction" and value not in ("redirect", "overlay"):
                    continue
                if settings.get(key) != value:
                    settings[key] = value
                    changed.append(key)

            # Enforce grayscaleAtPercent < breatheAtPercent
            if settings["breatheAtPercent"] <= settings["grayscaleAtPercent"]:
                settings["breatheAtPercent"] = min(98, settings["grayscaleAtPercent"] + 10)

            self._state["settingsUpdatedAt"] = int(time.time() * 1000)
            if changed:
                self._record_event("settings_updated", f"Updated {', '.join(changed[:4])}", source=source)
            self._write_file(self._state)
            return self.get_snapshot()

    def record_usage(
        self,
        reels_delta: int = 0,
        seconds_delta: int = 0,
        reel_id: str | None = None,
        source: str = "extension",
        now: dt.datetime | None = None,
    ) -> dict[str, Any]:
        with self._lock:
            current = now or dt.datetime.now()
            day = self._ensure_today(current)
            before = compute_friction_state(self._state["settings"], day, now=current)

            if reels_delta > 0:
                day["reelsWatched"] += int(reels_delta)
                if reel_id and reel_id not in day["recentReels"]:
                    day["recentReels"].insert(0, reel_id)
                    day["recentReels"] = day["recentReels"][:30]
            if seconds_delta > 0:
                day["secondsWatched"] += int(seconds_delta)

            after = compute_friction_state(self._state["settings"], day, now=current)
            if before["stage"] < 3 and after["stage"] == 3:
                day["blocksTriggered"] += 1
                self._record_event("brake_engaged", "Daily Reels budget reached — brake locked", source=source)
            elif before["stage"] < 2 and after["stage"] == 2:
                self._record_event("breathe_triggered", "Breathing pause threshold reached", source=source)
            elif before["stage"] < 1 and after["stage"] == 1:
                self._record_event("grayscale_started", "Color fade engaged to curb scrolling", source=source)

            self._write_file(self._state)
            return self.get_snapshot(now=current)

    def record_action(self, action: str, detail: str = "", source: str = "extension") -> dict[str, Any]:
        with self._lock:
            day = self._ensure_today()
            if action == "step_away":
                day["steppedAwayCount"] += 1
                self._record_event("stepped_away", detail or "Chose to leave Reels early", source=source)
            elif action == "breathe_completed":
                day["breathePausesCompleted"] += 1
                self._record_event("breathe_completed", detail or "Completed mindful breathing pause", source=source)
            elif action == "block_triggered":
                day["blocksTriggered"] += 1
                self._record_event("brake_engaged", detail or "Blocked access to Instagram Reels", source=source)
            elif action == "emergency_unlock":
                max_unlocks = max(1, min(10, int(self._state["settings"].get("maxEmergencyUnlocksPerDay", 2))))
                if not self._state["settings"].get("strictMode") and day["emergencyUnlocks"] < max_unlocks:
                    day["emergencyUnlocks"] += 1
                    day["extraReelsGranted"] += int(self._state["settings"].get("emergencyExtraReels", 3))
                    day["extraMinutesGranted"] += int(self._state["settings"].get("emergencyExtraMinutes", 2))
                    self._record_event(
                        "emergency_unlock",
                        f"Granted +{self._state['settings']['emergencyExtraReels']} reels / +{self._state['settings']['emergencyExtraMinutes']} min ({day['emergencyUnlocks']}/{max_unlocks} used)",
                        source=source,
                    )
            self._write_file(self._state)
            return self.get_snapshot()

    def sync_from_extension(self, payload: dict[str, Any]) -> dict[str, Any]:
        """
        Two-way sync endpoint called by the Chrome Extension background worker.
        Respects the latest resetAt timestamp so web-app or extension resets
        propagate cleanly; otherwise merges today's counters via max().
        """
        with self._lock:
            now_ms = int(time.time() * 1000)
            self._state["extensionHeartbeatAt"] = now_ms
            if payload.get("extensionVersion"):
                self._state["extensionVersion"] = str(payload["extensionVersion"])

            day = self._ensure_today()
            ext_day = payload.get("today")
            if isinstance(ext_day, dict) and ext_day.get("date") == day["date"]:
                srv_reset = int(day.get("resetAt") or 0)
                ext_reset = int(ext_day.get("resetAt") or 0)
                if ext_reset > srv_reset:
                    day["resetAt"] = ext_reset
                    for field in (
                        "reelsWatched",
                        "secondsWatched",
                        "breathePausesCompleted",
                        "steppedAwayCount",
                        "blocksTriggered",
                        "emergencyUnlocks",
                        "extraReelsGranted",
                        "extraMinutesGranted",
                    ):
                        day[field] = int(ext_day.get(field, 0) or 0)
                elif ext_reset == srv_reset:
                    before = compute_friction_state(self._state["settings"], day)
                    for field in (
                        "reelsWatched",
                        "secondsWatched",
                        "breathePausesCompleted",
                        "steppedAwayCount",
                        "blocksTriggered",
                        "emergencyUnlocks",
                        "extraReelsGranted",
                        "extraMinutesGranted",
                    ):
                        if field in ext_day and isinstance(ext_day[field], (int, float)):
                            day[field] = max(int(day[field]), int(ext_day[field]))
                    after = compute_friction_state(self._state["settings"], day)
                    if before["stage"] < 3 and after["stage"] == 3:
                        self._record_event("brake_engaged", "Budget reached in Instagram Reels", source="extension")
                # If srv_reset > ext_reset: server was reset more recently; keep server's reset state so extension adopts it.

            # If extension changed settings more recently than server, adopt them
            ext_settings = payload.get("settings")
            ext_updated = int(payload.get("settingsUpdatedAt") or 0)
            if isinstance(ext_settings, dict) and ext_updated > int(self._state["settingsUpdatedAt"]):
                self.update_settings(ext_settings, source="extension")
            else:
                self._write_file(self._state)

            return self.get_snapshot()
