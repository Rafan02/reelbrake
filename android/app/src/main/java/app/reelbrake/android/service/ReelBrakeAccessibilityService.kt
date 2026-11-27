package app.reelbrake.android.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat
import app.reelbrake.android.MainActivity
import app.reelbrake.android.data.ReelBrakeRepository
import app.reelbrake.android.model.FrictionStage

enum class GuardServiceStatus {
    ACTIVE,
    ENABLED_BUT_KILLED,
    DISABLED
}

/**
 * AccessibilityService scoped strictly to `com.instagram.android`.
 * Detects Reels viewing, tracks unique Reels & active watch seconds,
 * and drives the 4-stage progressive friction overlay.
 *
 * All callbacks are defensively guarded so OEM ROM quirks (HyperOS / MIUI / One UI)
 * can never crash and auto-disable the service.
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
    private var lastTopHeaderBottomPx = 0
    private var lastUiObstacles: List<ScreenRect> = emptyList()
    private var receiverRegistered = false

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                exitReelsSession()
            }
        }
    }

    private val secondTicker = object : Runnable {
        override fun run() {
            if (!inReels || !::repo.isInitialized || !::overlay.isInitialized) return
            runCatching {
                // Immediately dismiss overlays if user pressed Home / Recents or switched away from Instagram
                if (!isInstagramInForeground()) {
                    exitReelsSession()
                    return
                }
                val snap = repo.currentSnapshot()
                if (!snap.settings.enabled) {
                    overlay.hideAll()
                    return
                }
                if (!overlay.isBlockingOverlayShowing && snap.friction.stage != FrictionStage.LOCKED) {
                    val updated = repo.recordActiveSecond(1)
                    overlay.render(updated, breatheDismissedForLimit, lastTopHeaderBottomPx, lastUiObstacles)
                } else {
                    overlay.render(snap, breatheDismissedForLimit, lastTopHeaderBottomPx, lastUiObstacles)
                }
                mainHandler.postDelayed(this, 1000L)
            }
        }
    }

    private fun isInstagramInForeground(): Boolean {
        val activePkg = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
        if (activePkg == INSTAGRAM_PACKAGE) return true
        val appWindows = runCatching { windows }.getOrNull()
        if (appWindows.isNullOrEmpty()) {
            return activePkg == packageName
        }
        return appWindows.any { w ->
            w.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                runCatching { w.root?.packageName?.toString() }.getOrNull() == INSTAGRAM_PACKAGE
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        runCatching {
            repo = ReelBrakeRepository.getInstance(this)
            overlay = ReelsOverlayController(
                context = this,
                onLeaveReels = {
                    runCatching {
                        repo.recordSteppedAway("Tapped Leave Reels on Android overlay")
                        exitReelsSession()
                        performGlobalAction(GLOBAL_ACTION_BACK)
                    }
                },
                onOpenApp = {
                    runCatching {
                        exitReelsSession()
                        val intent = Intent(this, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        }
                        startActivity(intent)
                    }
                },
                onBreatheCompleted = { steppedAway ->
                    runCatching {
                        val snap = repo.recordBreatheCompleted(
                            if (steppedAway) "Stepped away after breathing pause" else "Completed breathing pause"
                        )
                        if (!steppedAway) {
                            breatheDismissedForLimit = snap.friction.effectiveReelLimit
                            overlay.render(snap, breatheDismissedForLimit, lastTopHeaderBottomPx, lastUiObstacles)
                        }
                    }
                },
                onAlternativePicked = { label ->
                    runCatching { repo.recordSteppedAway("Picked reset: $label") }
                },
                onEmergencyUnlock = {
                    runCatching {
                        val snap = repo.grantEmergencyUnlock()
                        overlay.render(snap, breatheDismissedForLimit, lastTopHeaderBottomPx, lastUiObstacles)
                    }
                }
            )

            if (!receiverRegistered) {
                ContextCompat.registerReceiver(
                    this,
                    screenOffReceiver,
                    IntentFilter(Intent.ACTION_SCREEN_OFF),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                receiverRegistered = true
            }
            isServiceAlive = true
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !::repo.isInitialized || !::overlay.isInitialized) return

        runCatching {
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

            val rootNode = runCatching { rootInActiveWindow }.getOrNull()
            val dm = resources.displayMetrics
            val detection = InstagramReelsDetector.detect(
                root = rootNode,
                screenWidthPx = dm.widthPixels,
                screenHeightPx = dm.heightPixels
            )

            if (!detection.inReels) {
                if (inReels) {
                    exitReelsSession()
                }
                return
            }

            if (detection.topHeaderBottomPx > 0) {
                lastTopHeaderBottomPx = detection.topHeaderBottomPx
            }
            if (detection.uiObstacles.isNotEmpty()) {
                lastUiObstacles = detection.uiObstacles
            }

            val wasInReels = inReels
            inReels = true

            // First reel entered in this session (never over-count past daily cap if already LOCKED)
            if (!wasInReels) {
                lastReelSignature = detection.reelSignature
                lastScrollFromIndex = event.fromIndex
                lastSwipeCountMs = now
                val current = repo.currentSnapshot()
                val snap = if (current.settings.enabled && current.friction.stage != FrictionStage.LOCKED) {
                    repo.recordReelWatched()
                } else {
                    current
                }
                overlay.render(snap, breatheDismissedForLimit, lastTopHeaderBottomPx, lastUiObstacles)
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
                    overlay.render(updated, breatheDismissedForLimit, lastTopHeaderBottomPx, lastUiObstacles)
                    return
                }
            }

            overlay.render(snap, breatheDismissedForLimit, lastTopHeaderBottomPx, lastUiObstacles)
        }
    }

    override fun onInterrupt() {
        runCatching { exitReelsSession() }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isServiceAlive = false
        runCatching { exitReelsSession() }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isServiceAlive = false
        runCatching { exitReelsSession() }
        if (receiverRegistered) {
            runCatching { unregisterReceiver(screenOffReceiver) }
            receiverRegistered = false
        }
        super.onDestroy()
    }

    private fun exitReelsSession() {
        inReels = false
        lastReelSignature = null
        lastScrollFromIndex = -1
        lastTopHeaderBottomPx = 0
        lastUiObstacles = emptyList()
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

        fun getGuardStatus(context: Context): GuardServiceStatus {
            if (isServiceAlive) return GuardServiceStatus.ACTIVE
            if (isBoundInAccessibilityManager(context)) return GuardServiceStatus.ACTIVE
            return if (isListedInSecureSettings(context)) {
                GuardServiceStatus.ENABLED_BUT_KILLED
            } else {
                GuardServiceStatus.DISABLED
            }
        }

        fun isEnabledInSettings(context: Context): Boolean {
            return getGuardStatus(context) == GuardServiceStatus.ACTIVE
        }

        private fun isBoundInAccessibilityManager(context: Context): Boolean {
            return runCatching {
                val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
                    ?: return false
                val enabled = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                enabled.any { info ->
                    val svc = info.resolveInfo?.serviceInfo
                    svc != null &&
                        svc.packageName == context.packageName &&
                        svc.name == ReelBrakeAccessibilityService::class.java.name
                }
            }.getOrDefault(false)
        }

        private fun isListedInSecureSettings(context: Context): Boolean {
            return runCatching {
                val component = ComponentName(context, ReelBrakeAccessibilityService::class.java)
                val fullName = component.flattenToString()
                val shortName = component.flattenToShortString()
                val enabledServices = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ) ?: return false
                val splitter = TextUtils.SimpleStringSplitter(':')
                splitter.setString(enabledServices)
                while (splitter.hasNext()) {
                    val entry = splitter.next()
                    if (entry.equals(fullName, ignoreCase = true) || entry.equals(shortName, ignoreCase = true)) {
                        return true
                    }
                }
                false
            }.getOrDefault(false)
        }

        fun isXiaomiFamilyDevice(): Boolean {
            val m = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()
            return m.contains("xiaomi") || m.contains("redmi") || m.contains("poco")
        }

        fun isIgnoringBatteryOptimizations(context: Context): Boolean {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
            return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(true)
        }

        /**
         * Opens the direct Android unrestricted-battery prompt or Xiaomi MIUI Battery Saver screen
         * ("No restrictions") with a safe fallback to App Info.
         */
        fun openBatteryOptimizationSettings(context: Context) {
            val alreadyIgnoringDoze = isIgnoringBatteryOptimizations(context)

            // If Doze isn't exempted yet, trigger the 1-tap system "Allow" prompt first
            if (!alreadyIgnoringDoze) {
                val directIntent = Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (runCatching { context.startActivity(directIntent); true }.getOrDefault(false)) {
                    return
                }
            }

            // On Xiaomi/Redmi/POCO (or if already Doze-exempt), open MIUI's own Battery Saver ("No restrictions") screen
            if (isXiaomiFamilyDevice()) {
                val miuiBattery = Intent().apply {
                    component = ComponentName(
                        "com.miui.powerkeeper",
                        "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"
                    )
                    putExtra("package_name", context.packageName)
                    putExtra("package_label", "ReelBrake")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (runCatching { context.startActivity(miuiBattery); true }.getOrDefault(false)) {
                    return
                }
            }

            // Generic fallback: App Info page
            val appInfo = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            runCatching { context.startActivity(appInfo) }
        }

        /**
         * Opens Xiaomi HyperOS / MIUI Background Autostart screen directly (with safe App Info fallback).
         */
        fun openXiaomiAutostartSettings(context: Context) {
            val candidates = listOf(
                ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"
                ),
                ComponentName(
                    "com.miui.securitycenter",
                    "com.miui.permcenter.permissions.PermissionsEditorActivity"
                )
            )
            for (comp in candidates) {
                val intent = Intent().apply {
                    component = comp
                    putExtra("extra_pkgname", context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) {
                    return
                }
            }
            val appInfo = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            runCatching { context.startActivity(appInfo) }
        }
    }
}
