package app.reelbrake.android.service

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-Kotlin screen rectangle (in physical pixels) so placement logic can be
 * thoroughly unit-tested on the JVM without Android framework stubs.
 */
data class ScreenRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)

    fun inflated(marginPx: Int): ScreenRect = ScreenRect(
        left = left - marginPx,
        top = top - marginPx,
        right = right + marginPx,
        bottom = bottom + marginPx
    )

    fun intersectionArea(other: ScreenRect): Long {
        val w = min(right, other.right) - max(left, other.left)
        val h = min(bottom, other.bottom) - max(top, other.top)
        if (w <= 0 || h <= 0) return 0L
        return w.toLong() * h.toLong()
    }
}

enum class PillAnchorSide {
    LEFT,
    RIGHT
}

data class PillPlacement(
    val side: PillAnchorSide,
    val marginHorizontalPx: Int,
    val screenY: Int,
    val overlapArea: Long
)

/**
 * Computes a guaranteed-clear floating pill location on any Android screen size,
 * aspect ratio, cutout height, or Instagram Reels UI layout.
 *
 * Strategy:
 * 1. Always clear the system status bar / display cutout AND Instagram's top header
 *    bar ("Reels", "Friends", "Following", Settings/Camera icons).
 * 2. Always stay above Instagram's lower caption/author/bottom-nav zone.
 * 3. Score candidate left-edge and right-edge slots against every live visible
 *    Instagram UI obstacle bounding box (inflated by a safety buffer) and choose
 *    the highest-priority slot with ZERO overlap (or minimum overlap if crowded).
 */
object OverlaySafeZoneFinder {

    fun findBestPosition(
        screenWidthPx: Int,
        screenHeightPx: Int,
        density: Float,
        safeTopPx: Int,
        safeBottomPx: Int,
        pillWidthPx: Int,
        pillHeightPx: Int,
        topHeaderBottomPx: Int,
        obstacles: List<ScreenRect>
    ): PillPlacement {
        val safeDensity = density.coerceAtLeast(1f)
        fun dp(v: Float): Int = (v * safeDensity).roundToInt()

        val marginX = dp(10f)
        val obstaclePadding = dp(8f)
        val headerClearPadding = dp(14f)
        val minHeaderAllowance = safeTopPx + dp(76f)

        // Start cleanly below BOTH the device cutout/status bar AND Instagram's top bar
        val effectiveTopHeaderBottom = if (topHeaderBottomPx > safeTopPx) {
            max(minHeaderAllowance, topHeaderBottomPx + headerClearPadding)
        } else {
            minHeaderAllowance
        }

        // Stay well above Instagram's bottom caption + audio + nav bar (lower ~36% of screen)
        val maxYByPercent = (screenHeightPx * 0.56f).roundToInt() - pillHeightPx
        val maxYByNav = safeBottomPx - pillHeightPx - dp(120f)
        val maxAllowedY = min(maxYByPercent, maxYByNav).coerceAtLeast(effectiveTopHeaderBottom)
        val minAllowedY = effectiveTopHeaderBottom.coerceAtMost(maxAllowedY)

        val paddedObstacles = obstacles.map { it.inflated(obstaclePadding) }
        val stepPx = dp(18f).coerceAtLeast(12)

        // Build ordered candidate positions:
        // Upper-left below header is naturally empty on Instagram Reels (all action icons are
        // on the bottom-right, caption on bottom-left, "Reels/Friends" in top header).
        val candidates = mutableListOf<Pair<PillAnchorSide, Int>>()
        var y = minAllowedY
        while (y <= maxAllowedY) {
            candidates.add(PillAnchorSide.LEFT to y)
            candidates.add(PillAnchorSide.RIGHT to y)
            y += stepPx
        }
        if (candidates.isEmpty()) {
            candidates.add(PillAnchorSide.LEFT to minAllowedY)
        }

        var bestPlacement: PillPlacement? = null
        var bestScore = Long.MAX_VALUE

        for ((index, candidate) in candidates.withIndex()) {
            val (side, candY) = candidate
            val left = if (side == PillAnchorSide.LEFT) {
                marginX
            } else {
                (screenWidthPx - marginX - pillWidthPx).coerceAtLeast(marginX)
            }
            val pillRect = ScreenRect(
                left = left,
                top = candY,
                right = left + pillWidthPx,
                bottom = candY + pillHeightPx
            )

            var overlap = 0L
            for (obs in paddedObstacles) {
                overlap += pillRect.intersectionArea(obs)
                if (overlap > 0L && bestPlacement != null && bestPlacement.overlapArea == 0L) {
                    break
                }
            }

            if (overlap == 0L) {
                // First zero-overlap candidate in priority order wins immediately
                return PillPlacement(
                    side = side,
                    marginHorizontalPx = marginX,
                    screenY = candY,
                    overlapArea = 0L
                )
            }

            // Tie-break slightly toward earlier priority candidates
            val score = overlap * 100L + index
            if (score < bestScore) {
                bestScore = score
                bestPlacement = PillPlacement(
                    side = side,
                    marginHorizontalPx = marginX,
                    screenY = candY,
                    overlapArea = overlap
                )
            }
        }

        return bestPlacement ?: PillPlacement(
            side = PillAnchorSide.LEFT,
            marginHorizontalPx = marginX,
            screenY = minAllowedY,
            overlapArea = 0L
        )
    }

    /**
     * Checks whether an existing pill rectangle currently collides with any live Instagram UI node.
     */
    fun hasCollision(
        pillRect: ScreenRect,
        obstacles: List<ScreenRect>,
        density: Float
    ): Boolean {
        val pad = (6f * density.coerceAtLeast(1f)).roundToInt()
        for (obs in obstacles) {
            if (pillRect.intersectionArea(obs.inflated(pad)) > 0L) {
                return true
            }
        }
        return false
    }
}
