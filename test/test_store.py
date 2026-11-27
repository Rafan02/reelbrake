"""Unit and HTTP integration tests for ReelBrake store & API."""

from __future__ import annotations

import datetime as dt
import json
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "server"))

from server import create_handler  # noqa: E402
from store import ReelBrakeStore, compute_friction_state, is_in_quiet_hours  # noqa: E402


class TestFrictionEngine(unittest.TestCase):
    def test_progressive_stages_by_reels(self) -> None:
        settings = {
            "enabled": True,
            "dailyReelLimit": 10,
            "dailyMinuteLimit": 10,
            "grayscaleAtPercent": 50,
            "breatheAtPercent": 80,
            "quietHoursEnabled": False,
        }
        # Stage 0: 3/10 (30%)
        s0 = compute_friction_state(settings, {"reelsWatched": 3, "secondsWatched": 20})
        self.assertEqual(s0["stage"], 0)
        self.assertEqual(s0["stageName"], "aware")
        self.assertEqual(s0["grayscale"], 0.0)

        # Stage 1: 6/10 (60%)
        s1 = compute_friction_state(settings, {"reelsWatched": 6, "secondsWatched": 20})
        self.assertEqual(s1["stage"], 1)
        self.assertEqual(s1["stageName"], "fade")
        self.assertGreater(s1["grayscale"], 0.15)

        # Stage 2: 8/10 (80%)
        s2 = compute_friction_state(settings, {"reelsWatched": 8, "secondsWatched": 20})
        self.assertEqual(s2["stage"], 2)
        self.assertEqual(s2["stageName"], "breathe")

        # Stage 3: 10/10 (100%)
        s3 = compute_friction_state(settings, {"reelsWatched": 10, "secondsWatched": 20})
        self.assertEqual(s3["stage"], 3)
        self.assertEqual(s3["stageName"], "locked")
        self.assertTrue(s3["locked"])

    def test_overnight_quiet_hours(self) -> None:
        settings = {"quietHoursEnabled": True, "quietStart": "22:30", "quietEnd": "07:30"}
        self.assertTrue(is_in_quiet_hours(settings, dt.datetime(2026, 11, 19, 23, 15)))
        self.assertTrue(is_in_quiet_hours(settings, dt.datetime(2026, 11, 20, 6, 45)))
        self.assertFalse(is_in_quiet_hours(settings, dt.datetime(2026, 11, 20, 14, 0)))


class TestStoreAndServer(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.store = ReelBrakeStore(Path(self._tmp.name) / "state.json")

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def test_usage_and_emergency_unlock_respects_strict_mode(self) -> None:
        self.store.update_settings({"dailyReelLimit": 4, "strictMode": False, "maxEmergencyUnlocksPerDay": 2})
        snap = self.store.record_usage(reels_delta=4, seconds_delta=40)
        self.assertTrue(snap["friction"]["locked"])
        self.assertEqual(snap["friction"]["emergencyUnlocksRemaining"], 2)

        # Unlock #1 adds +3 reels and leaves 1 remaining
        snap = self.store.record_action("emergency_unlock")
        self.assertFalse(snap["friction"]["locked"])
        self.assertEqual(snap["friction"]["effectiveReelLimit"], 7)
        self.assertEqual(snap["friction"]["emergencyUnlocksRemaining"], 1)

        # Unlock #2 adds +3 reels and exhausts daily unlock limit (0 remaining)
        snap = self.store.record_action("emergency_unlock")
        self.assertEqual(snap["friction"]["effectiveReelLimit"], 10)
        self.assertEqual(snap["friction"]["emergencyUnlocksRemaining"], 0)

        # Unlock #3 is blocked by daily cap even when strictMode is False
        snap = self.store.record_action("emergency_unlock")
        self.assertEqual(snap["friction"]["effectiveReelLimit"], 10)
        self.assertEqual(snap["today"]["emergencyUnlocks"], 2)

        # Strict mode prevents unlock even when cap is raised
        self.store.update_settings({"strictMode": True, "maxEmergencyUnlocksPerDay": 5})
        snap = self.store.record_action("emergency_unlock")
        self.assertEqual(snap["friction"]["effectiveReelLimit"], 10)

    def test_extension_two_way_sync(self) -> None:
        snap = self.store.get_snapshot()
        today_date = snap["todayKey"]
        synced = self.store.sync_from_extension(
            {
                "extensionVersion": "1.0.0",
                "today": {"date": today_date, "reelsWatched": 6, "secondsWatched": 95},
            }
        )
        self.assertTrue(synced["extension"]["connected"])
        self.assertEqual(synced["today"]["reelsWatched"], 6)
        self.assertEqual(synced["friction"]["stage"], 1)
        self.assertFalse(hasattr(self.store, "reset_today"))

    def test_http_api_roundtrip(self) -> None:
        handler = create_handler(self.store, ROOT / "web")
        srv = ThreadingHTTPServer(("127.0.0.1", 0), handler)
        port = srv.server_address[1]
        thread = threading.Thread(target=srv.serve_forever, daemon=True)
        thread.start()
        try:
            with urllib.request.urlopen(f"http://127.0.0.1:{port}/api/health") as resp:
                self.assertEqual(resp.status, 200)
                self.assertTrue(json.loads(resp.read())["ok"])

            req = urllib.request.Request(
                f"http://127.0.0.1:{port}/api/settings",
                data=json.dumps({"dailyReelLimit": 8, "grayscaleAtPercent": 40}).encode(),
                headers={"Content-Type": "application/json"},
                method="POST",
            )
            with urllib.request.urlopen(req) as resp:
                data = json.loads(resp.read())
                self.assertEqual(data["settings"]["dailyReelLimit"], 8)
                self.assertEqual(data["settings"]["grayscaleAtPercent"], 40)

            with urllib.request.urlopen(f"http://127.0.0.1:{port}/") as resp:
                html = resp.read().decode("utf-8")
                self.assertIn("ReelBrake", html)
                self.assertNotIn("btn-reset-today", html)

            # Confirm /api/reset is removed (returns 404)
            reset_req = urllib.request.Request(
                f"http://127.0.0.1:{port}/api/reset",
                data=b"{}",
                headers={"Content-Type": "application/json"},
                method="POST",
            )
            with self.assertRaises(urllib.error.HTTPError) as ctx:
                urllib.request.urlopen(reset_req)
            self.assertEqual(ctx.exception.code, 404)
        finally:
            srv.shutdown()
            srv.server_close()


if __name__ == "__main__":
    unittest.main()
