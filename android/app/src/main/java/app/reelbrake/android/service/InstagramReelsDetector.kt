package app.reelbrake.android.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

data class ReelsDetectionResult(
    val inReels: Boolean,
    val reelSignature: String? = null
)

/**
 * Lightweight, multi-signal heuristic detector for Instagram Android (`com.instagram.android`).
 *
 * Targets the Reels tab AND full-screen vertical Reel viewers (including Reels opened from DMs),
 * while explicitly keeping Instagram Direct Messages, Stories, Camera, and Profile open.
 */
object InstagramReelsDetector {

    private const val MAX_NODES = 160
    private const val MAX_DEPTH = 12

    fun detect(root: AccessibilityNodeInfo?, screenHeightPx: Int): ReelsDetectionResult {
        if (root == null) return ReelsDetectionResult(false)

        var reelsTabSelected = false
        var hasClipsViewId = false
        var hasFullScreenVerticalPager = false
        var reelActionSignals = 0
        var hasDmComposer = false
        var hasStoryViewerMarker = false
        var hasCameraMarker = false
        var signatureCandidate: String? = null

        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        var visited = 0
        val bounds = Rect()

        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val (node, depth) = queue.removeFirst()
            visited++

            val viewId = node.viewIdResourceName?.lowercase() ?: ""
            val className = node.className?.toString()?.lowercase() ?: ""
            val contentDesc = node.contentDescription?.toString()?.lowercase() ?: ""
            val text = node.text?.toString()?.trim() ?: ""
            val textLower = text.lowercase()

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
            if (isReelsTabNode && node.isSelected) {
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

            // 4. Positive signal C: Full-screen vertical pager + Reels action rail
            if (
                !hasFullScreenVerticalPager &&
                (className.contains("viewpager") || className.contains("recyclerview"))
            ) {
                node.getBoundsInScreen(bounds)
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

            if (depth < MAX_DEPTH) {
                val childCount = node.childCount
                for (i in 0 until childCount) {
                    val child = node.getChild(i) ?: continue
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
            reelSignature = if (inReels) signatureCandidate else null
        )
    }
}
