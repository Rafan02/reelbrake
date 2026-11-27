package app.reelbrake.android.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlaySafeZoneFinderTest {

    @Test
    fun avoidsInstagramHeaderFriendsAndSettingsOnRedmiTallDisplay() {
        // Simulates a Redmi Note 15 Pro style 1080x2400 @ 3.0 density screen
        val density = 3.0f
        val safeTop = 108 // 36dp status bar / cutout
        val safeBottom = 2256 // above 48dp 3-button nav bar
        val pillW = 468 // ~156dp
        val pillH = 102 // ~34dp

        // Instagram top header ("Reels", "Friends", Settings/Camera icons)
        val headerObstacles = listOf(
            ScreenRect(42, 120, 240, 230),   // "Reels"
            ScreenRect(260, 120, 500, 230),  // "Friends"
            ScreenRect(920, 120, 1040, 230), // Camera / Settings icon
            ScreenRect(910, 1280, 1060, 1980), // Right action rail (Like/Comment/Share)
            ScreenRect(24, 1820, 880, 2120)  // Bottom author & caption
        )

        val placement = OverlaySafeZoneFinder.findBestPosition(
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            density = density,
            safeTopPx = safeTop,
            safeBottomPx = safeBottom,
            pillWidthPx = pillW,
            pillHeightPx = pillH,
            topHeaderBottomPx = 230,
            obstacles = headerObstacles
        )

        assertEquals(0L, placement.overlapArea)
        // Must clear Instagram's header bottom (230px) + padding
        assertTrue("Pill top (${placement.screenY}) should be well below Instagram header (230)", placement.screenY >= 230 + 30)
        // Must stay above lower half caption / action rail
        assertTrue("Pill bottom should stay in upper clear band", placement.screenY + pillH < 1280)
    }

    @Test
    fun shiftsDownOrAcrossWhenExtraBannerAppearsBelowHeader() {
        val density = 2.5f
        val pillW = 390
        val pillH = 85

        // Suppose Instagram shows a promotional / filter chip right below header on the left side
        val obstacles = listOf(
            ScreenRect(30, 90, 420, 200),   // Top header "Reels / Friends"
            ScreenRect(20, 240, 520, 390)   // Extra left-side chip right below header
        )

        val placement = OverlaySafeZoneFinder.findBestPosition(
            screenWidthPx = 1080,
            screenHeightPx = 2340,
            density = density,
            safeTopPx = 90,
            safeBottomPx = 2220,
            pillWidthPx = pillW,
            pillHeightPx = pillH,
            topHeaderBottomPx = 200,
            obstacles = obstacles
        )

        assertEquals(0L, placement.overlapArea)
        val pillLeft = if (placement.side == PillAnchorSide.LEFT) {
            placement.marginHorizontalPx
        } else {
            1080 - placement.marginHorizontalPx - pillW
        }
        val pillRect = ScreenRect(pillLeft, placement.screenY, pillLeft + pillW, placement.screenY + pillH)
        assertFalse(OverlaySafeZoneFinder.hasCollision(pillRect, obstacles, density))
    }

    @Test
    fun respectsMinimumHeaderClearanceEvenWhenNoHeaderNodesDetected() {
        val density = 2.0f
        val safeTop = 56
        val placement = OverlaySafeZoneFinder.findBestPosition(
            screenWidthPx = 720,
            screenHeightPx = 1280,
            density = density,
            safeTopPx = safeTop,
            safeBottomPx = 1184,
            pillWidthPx = 312,
            pillHeightPx = 68,
            topHeaderBottomPx = 0,
            obstacles = emptyList()
        )

        assertEquals(0L, placement.overlapArea)
        assertTrue(placement.screenY >= safeTop + 140)
    }
}
