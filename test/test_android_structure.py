"""Structural, XML, security, and CI validation tests for the ReelBrake Android app."""

from __future__ import annotations

import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ANDROID_DIR = ROOT / "android"
WORKFLOW_FILE = ROOT / ".github" / "workflows" / "android-release.yml"


class TestAndroidProjectStructure(unittest.TestCase):
    def test_all_android_xml_files_are_well_formed(self) -> None:
        xml_files = list((ANDROID_DIR / "app" / "src" / "main").rglob("*.xml"))
        self.assertGreaterEqual(len(xml_files), 7, "Expected Android manifest, xml configs, values, and drawables")
        for xml_file in xml_files:
            try:
                ET.parse(xml_file)
            except ET.ParseError as exc:
                self.fail(f"Malformed XML in {xml_file}: {exc}")

    def test_manifest_contains_accessibility_fileprovider_and_permissions(self) -> None:
        manifest_text = (ANDROID_DIR / "app" / "src" / "main" / "AndroidManifest.xml").read_text(encoding="utf-8")
        for required in (
            "android.permission.INTERNET",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
            'android:stopWithTask="false"',
            "com.instagram.android",
            "ReelBrakeAccessibilityService",
            "androidx.core.content.FileProvider",
        ):
            self.assertIn(required, manifest_text)

    def test_overlays_preserve_nav_bar_and_avoid_instagram_ui(self) -> None:
        overlay_text = (
            ANDROID_DIR / "app" / "src" / "main" / "java" / "app" / "reelbrake" / "android" / "service" / "ReelsOverlayController.kt"
        ).read_text(encoding="utf-8")
        # Never paint over system 3-button nav bar or status bar
        self.assertNotIn("WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN", overlay_text)
        self.assertIn("setFitInsetsTypes", overlay_text)
        self.assertIn("WindowInsets.Type.ime()", overlay_text)
        self.assertIn("OverlaySafeZoneFinder.findBestPosition", overlay_text)
        self.assertIn("setOnApplyWindowInsetsListener", overlay_text)

    def test_accessibility_config_is_scoped_only_to_instagram(self) -> None:
        acc_text = (
            ANDROID_DIR / "app" / "src" / "main" / "res" / "xml" / "accessibility_service_config.xml"
        ).read_text(encoding="utf-8")
        self.assertIn('android:packageNames="com.instagram.android"', acc_text)

    def test_kotlin_files_have_balanced_braces_and_no_reset_loophole(self) -> None:
        kt_files = list((ANDROID_DIR / "app" / "src").rglob("*.kt"))
        self.assertGreaterEqual(len(kt_files), 12)
        for kt_file in kt_files:
            src = kt_file.read_text(encoding="utf-8")
            self.assertTrue(
                src.startswith("package app.reelbrake.android"),
                f"Unexpected package header in {kt_file}",
            )
            # Strip comments/strings loosely and ensure top-level brace balance
            opens = src.count("{")
            closes = src.count("}")
            self.assertEqual(opens, closes, f"Unbalanced braces in {kt_file}: {opens} != {closes}")
            self.assertNotIn("fun resetToday", src, f"Reset loophole should not exist in {kt_file}")

    def test_github_workflow_and_gitignore_protect_signing_keys(self) -> None:
        workflow = WORKFLOW_FILE.read_text(encoding="utf-8")
        self.assertIn("gradle testDebugUnitTest", workflow)
        self.assertIn("gradle assembleRelease", workflow)
        self.assertIn("softprops/action-gh-release@v2", workflow)
        self.assertIn("SIGNING_KEYSTORE_BASE64", workflow)

        gitignore = (ROOT / ".gitignore").read_text(encoding="utf-8")
        self.assertIn("signing/", gitignore)
        self.assertIn("*.p12", gitignore)
        self.assertIn("*.keystore", gitignore)


if __name__ == "__main__":
    unittest.main()
