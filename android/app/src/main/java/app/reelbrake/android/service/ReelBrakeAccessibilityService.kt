package app.reelbrake.android.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import app.reelbrake.android.MainActivity
import app.reelbrake.android.data.ReelBrakeRepository
import app.reelbrake.android.model.FrictionStage

/**
 * AccessibilityService scoped strictly to `com.instagram.android`.
 * Detects Reels viewing, tracks unique Reels & active watch seconds,
 * and drives the 4-stage progressive friction overlay.
 */
class ReelBrakeAccessibilityService : AccessibilityService() {

    private lateinit var repo: ReelBrakeRepository
    private lateinit var overlay: ReelsOverlayController
    private val mainHandler = Handler(Looper.getMainLooper())

    private var inReels = false
    private var lastInspectMs = 0L
    private var lastSwipeCountMs = 0L
    private var lastReelSignature: String? = null
    private var lastScrollFromIndex = -1
    private var breatheDismissedForLimit = -1

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                exitReelsSession()
            }
        }
    }

    private val secondTicker = object : Runnable {
        override fun run() {
            if (!inReels) return
            val snap = repo.currentSnapshot()
            if (!snap.settings.enabled) {
                overlay.hideAll()
                return
            }
            if (!overlay.isBlockingOverlayShowing && snap.friction.stage != FrictionStage.LOCKED) {
                val updated = repo.recordActiveSecond(1)
                overlay.render(updated, breatheDismissedForLimit)
            } else {
                overlay.render(snap, breatheDismissedForLimit)
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        repo = ReelBrakeRepository.getInstance(this)
        overlay = ReelsOverlayController(
            context = this,
            onLeaveReels = {
                repo.recordSteppedAway("Tapped Leave Reels on Android overlay")
                exitReelsSession()
                performGlobalAction(GLOBAL_ACTION_BACK)
            },
            onOpenApp = {
                exitReelsSession()
                val intent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                startActivity(intent)
            },
            onBreatheCompleted = { steppedAway ->
                val snap = repo.recordBreatheCompleted(
                    if (steppedAway) "Stepped away after breathing pause" else "Completed breathing pause"
                )
                if (!steppedAway) {
                    breatheDismissedForLimit = snap.friction.effectiveReelLimit
                    overlay.render(snap, breatheDismissedForLimit)
                }
            },
            onAlternativePicked = { label ->
                repo.recordSteppedAway("Picked reset: $label")
            },
            onEmergencyUnlock = {
                val snap = repo.grantEmergencyUnlock()
                overlay.render(snap, breatheDismissedForLimit)
            }
        )

        ContextCompat.registerReceiver(
            this,
            screenOffReceiver,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        isServiceAlive = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return

        // Hide immediately if user left Instagram (ignoring our own overlay window events)
        if (pkg != INSTAGRAM_PACKAGE) {
            if (pkg != packageName && inReels) {
                exitReelsSession()
            }
            return
        }

        val now = System.currentTimeMillis()
        val isScrollEvent = event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED

        // Throttle heavy tree inspections to every 280ms (always allow scroll/window state events)
        if (!isScrollEvent && event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && now - lastInspectMs < 280L) {
            return
        }
        lastInspectMs = now

        val screenHeight = resources.displayMetrics.heightPixels
        val detection = InstagramReelsDetector.detect(rootInActiveWindow, screenHeight)

        if (!detection.inReels) {
            if (inReels) {
                exitReelsSession()
            }
            return
        }

        val wasInReels = inReels
        inReels = true

        // First reel entered in this session
        if (!wasInReels) {
            lastReelSignature = detection.reelSignature
            lastScrollFromIndex = event.fromIndex
            lastSwipeCountMs = now
            val snap = repo.recordReelWatched()
            overlay.render(snap, breatheDismissedForLimit)
            mainHandler.removeCallbacks(secondTicker)
            mainHandler.postDelayed(secondTicker, 1000L)
            return
        }

        // Count subsequent unique reel swipes (debounced 1.2s so micro-scrolls never double count)
        val snap = repo.currentSnapshot()
        if (!overlay.isBlockingOverlayShowing && snap.friction.stage != FrictionStage.LOCKED) {
            val signatureChanged =
                detection.reelSignature != null && detection.reelSignature != lastReelSignature
            val pagerAdvanced =
                isScrollEvent && event.fromIndex >= 0 && event.fromIndex != lastScrollFromIndex

            if ((signatureChanged || pagerAdvanced) && now - lastSwipeCountMs > 1200L) {
                lastSwipeCountMs = now
                lastReelSignature = detection.reelSignature ?: lastReelSignature
                if (event.fromIndex >= 0) lastScrollFromIndex = event.fromIndex
                val updated = repo.recordReelWatched()
                overlay.render(updated, breatheDismissedForLimit)
                return
            }
        }

        overlay.render(snap, breatheDismissedForLimit)
    }

    override fun onInterrupt() {
        exitReelsSession()
    }

    override fun onDestroy() {
        isServiceAlive = false
        exitReelsSession()
        runCatching { unregisterReceiver(screenOffReceiver) }
        super.onDestroy()
    }

    private fun exitReelsSession() {
        inReels = false
        lastReelSignature = null
        lastScrollFromIndex = -1
        mainHandler.removeCallbacks(secondTicker)
        if (::overlay.isInitialized) {
            overlay.hideAll()
        }
    }

    companion object {
        const val INSTAGRAM_PACKAGE = "com.instagram.android"

        @Volatile
        var isServiceAlive: Boolean = false
            private set

        fun isEnabledInSettings(context: Context): Boolean {
            if (isServiceAlive) return true
            val expected = ComponentName(context, ReelBrakeAccessibilityService::class.java).flattenToString()
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabledServices)
            while (splitter.hasNext()) {
                val entry = splitter.next()
                if (entry.equals(expected, ignoreCase = true)) return true
            }
            return false
        }
    }
}
