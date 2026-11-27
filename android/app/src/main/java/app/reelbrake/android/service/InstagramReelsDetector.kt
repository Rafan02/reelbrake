package app.reelbrake.android.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

data class ReelsDetectionResult(
    val inReels: Boolean,
    val reelSignature: String? = null,
    val topHeaderBottomPx: Int = 0,
    val uiObstacles: List<ScreenRect> = emptyList()
)

/**
 * Lightweight, multi-signal heuristic detector for Instagram Android (`com.instagram.android`).
 *
 * Targets the Reels tab AND full-screen vertical Reel viewers (including Reels opened from DMs),
 * while explicitly keeping Instagram Direct Messages, Stories, Camera, and Profile open.
 *
 * In the same single-pass tree walk, also records the live screen bounds of Instagram's
 * header ("Reels", "Friends", settings/camera icons) and interactive controls so the
 * floating ReelBrake pill automatically positions itself in guaranteed empty space on every phone.
 */
object InstagramReelsDetector {

    private const val MAX_NODES = 180
    private const val MAX_DEPTH = 12
    private const val MAX_OBSTACLES = 48

    fun detect(
        root: AccessibilityNodeInfo?,
        screenWidthPx: Int,
        screenHeightPx: Int
    ): ReelsDetectionResult {
        if (root == null) return ReelsDetectionResult(false)

        var reelsTabSelected = false
        var hasClipsViewId = false
        var hasFullScreenVerticalPager = false
        var reelActionSignals = 0
        var hasDmComposer = false
        var hasStoryViewerMarker = false
        var hasCameraMarker = false
        var signatureCandidate: String? = null
        var topHeaderBottomPx = 0
        val obstacles = ArrayList<ScreenRect>(24)

        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        var visited = 0
        val bounds = Rect()

        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val (node, depth) = queue.removeFirst()
            visited++

            val viewId = runCatching { node.viewIdResourceName?.lowercase() }.getOrNull() ?: ""
            val className = runCatching { node.className?.toString()?.lowercase() }.getOrNull() ?: ""
            val contentDesc = runCatching { node.contentDescription?.toString()?.lowercase() }.getOrNull() ?: ""
            val text = runCatching { node.text?.toString()?.trim() }.getOrNull() ?: ""
            val textLower = text.lowercase()
            val isVisible = runCatching { node.isVisibleToUser }.getOrDefault(true)
            val isClickable = runCatching { node.isClickable }.getOrDefault(false)
            val isSelected = runCatching { node.isSelected }.getOrDefault(false)

            // 1. Explicit exclusions: DM thread composer / Stories / Camera
            if (className.contains("edittext")) {
                if (
                    viewId.contains("row_thread_composer") ||
                    viewId.contains("direct") ||
                    contentDesc.contains("message") ||
                    textLower.contains("message")
                ) {
                    hasDmComposer = true
                }
            }
            if (viewId.contains("direct_thread") || viewId.contains("inbox_search")) {
                hasDmComposer = true
            }
            if (viewId.contains("reel_viewer_progress_bar") || contentDesc.contains("story by")) {
                hasStoryViewerMarker = true
            }
            if (viewId.contains("camera_shutter") || contentDesc.contains("take a photo")) {
                hasCameraMarker = true
            }

            // 2. Positive signal A: Bottom nav "Reels" tab is currently selected
            val isReelsTabNode =
                viewId.contains("clips_tab") ||
                    viewId.contains("reels_tab") ||
                    contentDesc == "reels" ||
                    contentDesc.startsWith("reels,") ||
                    contentDesc.startsWith("reels ")
            if (isReelsTabNode && isSelected) {
                reelsTabSelected = true
            }

            // 3. Positive signal B: Instagram internal "clips_*" Reels player IDs
            if (
                viewId.contains("clips_video") ||
                viewId.contains("clips_viewer") ||
                viewId.contains("clips_ufi") ||
                viewId.contains("clips_caption") ||
                viewId.contains("clips_author")
            ) {
                hasClipsViewId = true
            }

            // Extract lightweight Reel author/caption signature for unique-reel swipe counting
            if (signatureCandidate == null) {
                if (
                    (viewId.contains("clips_author") || viewId.contains("username")) &&
                    text.length in 2..40
                ) {
                    signatureCandidate = "author:$text"
                } else if (contentDesc.startsWith("reel by ") && contentDesc.length > 9) {
                    signatureCandidate = contentDesc.take(48)
                }
            }

            // Read screen bounds once for pager check + live UI obstacle collection
            val gotBounds = runCatching {
                node.getBoundsInScreen(bounds)
                true
            }.getOrDefault(false)

            // 4. Positive signal C: Full-screen vertical pager + Reels action rail
            if (
                gotBounds &&
                !hasFullScreenVerticalPager &&
                (className.contains("viewpager") || className.contains("recyclerview"))
            ) {
                if (screenHeightPx > 0 && bounds.height() >= (screenHeightPx * 0.68f)) {
                    hasFullScreenVerticalPager = true
                }
            }

            if (
                contentDesc == "like" ||
                contentDesc == "unlike" ||
                contentDesc == "comment" ||
                contentDesc == "reshare" ||
                contentDesc == "send" ||
                contentDesc.contains("original audio") ||
                contentDesc.contains("reel by")
            ) {
                reelActionSignals++
            }

            // 5. Collect live Instagram UI element bounds (text labels, tabs, icons, buttons)
            //    so the floating ReelBrake pill never overlaps "Reels", "Friends", settings, etc.
            if (gotBounds && isVisible && screenWidthPx > 0 && screenHeightPx > 0) {
                val bw = bounds.width()
                val bh = bounds.height()
                val isGiantContainer =
                    (bw >= screenWidthPx * 0.80f && bh >= screenHeightPx * 0.25f) ||
                        bh >= screenHeightPx * 0.45f
                val isInteractiveOrLabeled =
                    text.isNotEmpty() ||
                        contentDesc.isNotEmpty() ||
                        isClickable ||
                        className.contains("textview") ||
                        className.contains("imageview") ||
                        className.contains("button")

                if (!isGiantContainer && isInteractiveOrLabeled && bw > 6 && bh > 6) {
                    val clampedTop = bounds.top.coerceIn(0, screenHeightPx)
                    val clampedBottom = bounds.bottom.coerceIn(0, screenHeightPx)
                    val clampedLeft = bounds.left.coerceIn(0, screenWidthPx)
                    val clampedRight = bounds.right.coerceIn(0, screenWidthPx)

                    if (clampedRight > clampedLeft && clampedBottom > clampedTop) {
                        // Track Instagram top header bar bottom ("Reels", "Friends", Settings, Camera, etc.)
                        val topZoneLimit = (screenHeightPx * 0.20f).toInt()
                        if (clampedTop < topZoneLimit && clampedBottom <= (screenHeightPx * 0.26f).toInt()) {
                            if (clampedBottom > topHeaderBottomPx) {
                                topHeaderBottomPx = clampedBottom
                            }
                        }

                        if (obstacles.size < MAX_OBSTACLES) {
                            obstacles.add(
                                ScreenRect(
                                    left = clampedLeft,
                                    top = clampedTop,
                                    right = clampedRight,
                                    bottom = clampedBottom
                                )
                            )
                        }
                    }
                }
            }

            if (depth < MAX_DEPTH) {
                val childCount = runCatching { node.childCount }.getOrDefault(0)
                for (i in 0 until childCount) {
                    val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                    queue.add(child to depth + 1)
                }
            }
        }

        // Never block DM chats, Stories, or Camera screens
        if (hasDmComposer || hasCameraMarker || (hasStoryViewerMarker && !reelsTabSelected && !hasClipsViewId)) {
            return ReelsDetectionResult(false)
        }

        val inReels = reelsTabSelected ||
            hasClipsViewId ||
            (hasFullScreenVerticalPager && reelActionSignals >= 3)

        return ReelsDetectionResult(
            inReels = inReels,
            reelSignature = if (inReels) signatureCandidate else null,
            topHeaderBottomPx = if (inReels) topHeaderBottomPx else 0,
            uiObstacles = if (inReels) obstacles else emptyList()
        )
    }
}
