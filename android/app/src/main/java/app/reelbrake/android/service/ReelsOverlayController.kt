package app.reelbrake.android.service

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.ActionMode
import android.view.Gravity
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.reelbrake.android.model.AntiPasteValidator
import app.reelbrake.android.model.FrictionEngine
import app.reelbrake.android.model.FrictionStage
import app.reelbrake.android.model.ReelBrakeSnapshot
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Renders lightweight native system overlays directly over Instagram Android using
 * WindowManager TYPE_ACCESSIBILITY_OVERLAY.
 *
 * Key design guarantees across all Android phones (including Android 13–15 & HyperOS/MIUI):
 * 1. Never paints over the status bar or 3-button / gesture bottom navigation bar
 *    (explicit `fitInsetsTypes = systemBars()` and NO `FLAG_LAYOUT_IN_SCREEN`).
 * 2. Smart auto-avoidance floating pill positioned using live Instagram UI node bounds
 *    so it never covers "Reels", "Friends", Settings, Camera, or action icons — plus 2D drag & snap.
 * 3. Focused reflection-phrase mode collapses reset rows and responds to live IME WindowInsets
 *    so the sentence, input box, match counter, and Unlock button always stay cleanly above the keyboard.
 */
class ReelsOverlayController(
    private val context: Context,
    private val onLeaveReels: () -> Unit,
    private val onOpenApp: () -> Unit,
    private val onBreatheCompleted: (steppedAway: Boolean) -> Unit,
    private val onAlternativePicked: (label: String) -> Unit,
    private val onEmergencyUnlock: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val inputMethodManager =
        context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var dimVeilView: View? = null
    private var pillView: View? = null
    private var pillParams: WindowManager.LayoutParams? = null
    private var pillDotView: View? = null
    private var pillMetricsView: TextView? = null
    private var pillOnLeft = true
    private var userDraggedPill = false
    private var lastAutoRepositionMs = 0L

    private var modalContainer: FrameLayout? = null
    private var modalParams: WindowManager.LayoutParams? = null
    private var activeModalKind: String? = null // "breathe" | "lock"

    private var breatheAnimator: ObjectAnimator? = null
    private var breatheCountdownRunnable: Runnable? = null

    val isBlockingOverlayShowing: Boolean
        get() = modalContainer != null

    fun render(
        snapshot: ReelBrakeSnapshot,
        breatheDismissedForLimit: Int,
        topHeaderBottomPx: Int = 0,
        uiObstacles: List<ScreenRect> = emptyList()
    ) {
        val friction = snapshot.friction
        if (!snapshot.settings.enabled) {
            hideAll()
            return
        }

        // 1. Stage 1+: Non-touch-blocking warm matte dim veil (bounded inside system bars)
        if (friction.dimAlpha > 0f && friction.stage != FrictionStage.LOCKED) {
            showOrUpdateDimVeil(friction.dimAlpha)
        } else {
            removeDimVeil()
        }

        // 2. Stage 3: Full-screen Lock Shield
        if (friction.stage == FrictionStage.LOCKED) {
            removePill()
            if (activeModalKind != "lock") {
                showLockModal(snapshot)
            }
            return
        }

        // 3. Stage 2: Mindful Breathing Pause (once per budget tier)
        if (friction.stage == FrictionStage.BREATHE && breatheDismissedForLimit != friction.effectiveReelLimit) {
            showOrUpdatePill(snapshot, topHeaderBottomPx, uiObstacles)
            if (activeModalKind != "breathe") {
                showBreatheModal(snapshot)
            }
            return
        }

        // 4. Stage 0 / 1 (or Stage 2 after completing breathing pause): Compact Floating Pill only
        removeModal()
        showOrUpdatePill(snapshot, topHeaderBottomPx, uiObstacles)
    }

    fun hideAll() {
        removeModal()
        removePill()
        removeDimVeil()
    }

    /* ------------------------------------------------------------------------
     * Screen Metrics & Safe System Insets Helper
     * --------------------------------------------------------------------- */
    private data class SafeDisplayMetrics(
        val screenWidthPx: Int,
        val screenHeightPx: Int,
        val safeTopPx: Int,
        val safeBottomPx: Int,
        val density: Float
    )

    private fun readSafeDisplayMetrics(): SafeDisplayMetrics {
        val dm = context.resources.displayMetrics
        val density = dm.density.coerceAtLeast(1f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = runCatching { windowManager.currentWindowMetrics }.getOrNull()
            if (metrics != null) {
                val bounds = metrics.bounds
                val sysInsets = metrics.windowInsets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                return SafeDisplayMetrics(
                    screenWidthPx = bounds.width().coerceAtLeast(1),
                    screenHeightPx = bounds.height().coerceAtLeast(1),
                    safeTopPx = sysInsets.top.coerceAtLeast(0),
                    safeBottomPx = (bounds.height() - sysInsets.bottom).coerceAtLeast(1),
                    density = density
                )
            }
        }
        val statusBarId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val navBarId = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val statusBarPx = if (statusBarId > 0) context.resources.getDimensionPixelSize(statusBarId) else dp(28)
        val navBarPx = if (navBarId > 0) context.resources.getDimensionPixelSize(navBarId) else dp(48)
        return SafeDisplayMetrics(
            screenWidthPx = dm.widthPixels.coerceAtLeast(1),
            screenHeightPx = dm.heightPixels.coerceAtLeast(1),
            safeTopPx = statusBarPx,
            safeBottomPx = (dm.heightPixels - navBarPx).coerceAtLeast(1),
            density = density
        )
    }

    /* ------------------------------------------------------------------------
     * Layer 1: Warm Matte Dim Veil (Stage 1) — never dims status/nav buttons
     * --------------------------------------------------------------------- */
    private fun showOrUpdateDimVeil(alpha: Float) {
        val existing = dimVeilView
        val clamped = alpha.coerceIn(0f, 0.62f)
        val color = Color.argb((clamped * 255f).roundToInt(), 18, 16, 13)
        if (existing != null) {
            existing.setBackgroundColor(color)
            return
        }
        val veil = View(context).apply {
            setBackgroundColor(color)
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setFitInsetsTypes(WindowInsets.Type.systemBars())
                setFitInsetsIgnoringVisibility(false)
            }
        }
        try {
            windowManager.addView(veil, params)
            dimVeilView = veil
        } catch (_: Exception) {
            // Ignore window manager attach errors during transitions
        }
    }

    private fun removeDimVeil() {
        dimVeilView?.let {
            runCatching { windowManager.removeViewImmediate(it) }
            dimVeilView = null
        }
    }

    /* ------------------------------------------------------------------------
     * Layer 2: Compact Auto-Avoiding Floating Pill (Stages 0, 1, 2)
     * --------------------------------------------------------------------- */
    private fun showOrUpdatePill(
        snapshot: ReelBrakeSnapshot,
        topHeaderBottomPx: Int,
        uiObstacles: List<ScreenRect>
    ) {
        val friction = snapshot.friction
        val stageColor = when (friction.stage) {
            FrictionStage.FADE -> COLOR_AMBER
            FrictionStage.BREATHE, FrictionStage.LOCKED -> COLOR_CORAL
            else -> COLOR_SAGE
        }

        val metrics = readSafeDisplayMetrics()
        val estPillW = dp(156)
        val estPillH = dp(34)

        if (pillView == null) {
            userDraggedPill = false
            val container = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(5), dp(6), dp(5))
                background = roundedBg(COLOR_PILL_BG, strokeColor = stageColor, strokeWidthDp = 1, radiusDp = 999)
                elevation = dp(8).toFloat()
            }

            val dot = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                    marginEnd = dp(7)
                }
                background = roundedBg(stageColor, radiusDp = 99)
            }
            pillDotView = dot

            val metricsLabel = TextView(context).apply {
                setTextColor(COLOR_TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(8)
                }
            }
            pillMetricsView = metricsLabel

            val leaveBtn = TextView(context).apply {
                text = "Exit"
                setTextColor(Color.parseColor("#CCF7DF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(9), dp(3), dp(9), dp(3))
                background = roundedBg(
                    Color.parseColor("#287ECEA0"),
                    strokeColor = Color.parseColor("#557ECEA0"),
                    strokeWidthDp = 1,
                    radiusDp = 999
                )
                setOnClickListener { onLeaveReels() }
            }

            container.addView(dot)
            container.addView(metricsLabel)
            container.addView(leaveBtn)

            val initialPlacement = OverlaySafeZoneFinder.findBestPosition(
                screenWidthPx = metrics.screenWidthPx,
                screenHeightPx = metrics.screenHeightPx,
                density = metrics.density,
                safeTopPx = metrics.safeTopPx,
                safeBottomPx = metrics.safeBottomPx,
                pillWidthPx = estPillW,
                pillHeightPx = estPillH,
                topHeaderBottomPx = topHeaderBottomPx,
                obstacles = uiObstacles
            )

            pillOnLeft = initialPlacement.side == PillAnchorSide.LEFT
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setFitInsetsTypes(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    setFitInsetsIgnoringVisibility(false)
                }
                gravity = Gravity.TOP or if (pillOnLeft) Gravity.START else Gravity.END
                x = initialPlacement.marginHorizontalPx
                y = (initialPlacement.screenY - metrics.safeTopPx).coerceAtLeast(dp(64))
            }

            // Smooth 2D drag with snap-to-edge so user can also slide the pill anywhere
            var startX = 0
            var startY = 0
            var startTouchX = 0f
            var startTouchY = 0f
            var dragging = false
            container.setOnTouchListener { view, event ->
                val curMetrics = readSafeDisplayMetrics()
                val usableHeight = (curMetrics.safeBottomPx - curMetrics.safeTopPx - view.height.coerceAtLeast(estPillH))
                    .coerceAtLeast(dp(120))
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = params.x
                        startY = params.y
                        startTouchX = event.rawX
                        startTouchY = event.rawY
                        dragging = false
                        false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - startTouchX).roundToInt()
                        val dy = (event.rawY - startTouchY).roundToInt()
                        if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                            dragging = true
                            userDraggedPill = true
                            params.y = (startY + dy).coerceIn(dp(6), usableHeight)
                            val signedDx = if (pillOnLeft) dx else -dx
                            val maxX = (curMetrics.screenWidthPx - view.width.coerceAtLeast(estPillW) - dp(8))
                                .coerceAtLeast(dp(10))
                            params.x = (startX + signedDx).coerceIn(dp(8), maxX)
                            runCatching { windowManager.updateViewLayout(container, params) }
                            true
                        } else {
                            false
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (dragging) {
                            // Snap cleanly to left or right edge based on release point
                            pillOnLeft = event.rawX < (curMetrics.screenWidthPx / 2f)
                            params.gravity = Gravity.TOP or if (pillOnLeft) Gravity.START else Gravity.END
                            params.x = dp(10)
                            params.y = params.y.coerceIn(dp(6), usableHeight)
                            runCatching { windowManager.updateViewLayout(container, params) }
                        }
                        dragging
                    }
                    else -> false
                }
            }

            try {
                windowManager.addView(container, params)
                pillView = container
                pillParams = params
                lastAutoRepositionMs = System.currentTimeMillis()
            } catch (_: Exception) {
                return
            }
        } else if (!userDraggedPill && (uiObstacles.isNotEmpty() || topHeaderBottomPx > 0)) {
            // Re-check live Instagram UI elements (throttled to avoid visual jitter)
            val now = System.currentTimeMillis()
            val existingView = pillView
            val existingParams = pillParams
            if (existingView != null && existingParams != null && now - lastAutoRepositionMs >= 450L) {
                val loc = IntArray(2)
                existingView.getLocationOnScreen(loc)
                val actualW = existingView.width.takeIf { it > 0 } ?: estPillW
                val actualH = existingView.height.takeIf { it > 0 } ?: estPillH
                val currentRect = ScreenRect(
                    left = loc[0],
                    top = loc[1],
                    right = loc[0] + actualW,
                    bottom = loc[1] + actualH
                )
                val overlapsHeader = topHeaderBottomPx > metrics.safeTopPx &&
                    currentRect.top < topHeaderBottomPx + dp(8)
                val overlapsNode = OverlaySafeZoneFinder.hasCollision(currentRect, uiObstacles, metrics.density)

                if (overlapsHeader || overlapsNode) {
                    val best = OverlaySafeZoneFinder.findBestPosition(
                        screenWidthPx = metrics.screenWidthPx,
                        screenHeightPx = metrics.screenHeightPx,
                        density = metrics.density,
                        safeTopPx = metrics.safeTopPx,
                        safeBottomPx = metrics.safeBottomPx,
                        pillWidthPx = actualW,
                        pillHeightPx = actualH,
                        topHeaderBottomPx = topHeaderBottomPx,
                        obstacles = uiObstacles
                    )
                    val targetLeft = best.side == PillAnchorSide.LEFT
                    val targetGravity = Gravity.TOP or if (targetLeft) Gravity.START else Gravity.END
                    val targetY = (best.screenY - metrics.safeTopPx).coerceAtLeast(dp(64))
                    if (existingParams.gravity != targetGravity || abs(existingParams.y - targetY) > dp(6)) {
                        pillOnLeft = targetLeft
                        existingParams.gravity = targetGravity
                        existingParams.x = best.marginHorizontalPx
                        existingParams.y = targetY
                        runCatching { windowManager.updateViewLayout(existingView, existingParams) }
                        lastAutoRepositionMs = now
                    }
                }
            }
        }

        // Update live numbers & colors
        pillView?.background = roundedBg(
            COLOR_PILL_BG,
            strokeColor = withAlpha(stageColor, 155),
            strokeWidthDp = 1,
            radiusDp = 999
        )
        pillDotView?.background = roundedBg(stageColor, radiusDp = 99)
        val timeText = FrictionEngine.formatDuration(friction.secondsWatched)
        pillMetricsView?.text = "${friction.reelsWatched}/${friction.effectiveReelLimit} • $timeText"
    }

    private fun removePill() {
        pillView?.let {
            runCatching { windowManager.removeViewImmediate(it) }
            pillView = null
            pillParams = null
            pillDotView = null
            pillMetricsView = null
            userDraggedPill = false
        }
    }

    /* ------------------------------------------------------------------------
     * Layer 3A: Stage 2 — Mindful Breathing Pause Modal
     * --------------------------------------------------------------------- */
    private fun showBreatheModal(snapshot: ReelBrakeSnapshot) {
        removeModal()
        activeModalKind = "breathe"

        val durationSec = snapshot.settings.breatheDurationSec.coerceIn(4, 30)
        val root = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#E60B0F0D"))
            isClickable = true
            isFocusable = true
        }

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            clipToPadding = false
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(24), dp(22), dp(22))
            background = roundedBg(COLOR_CARD, strokeColor = Color.parseColor("#24FFFFFF"), strokeWidthDp = 1, radiusDp = 24)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val badge = makeBadge("STAGE 2 • MINDFUL PAUSE", COLOR_AMBER, Color.parseColor("#26F2B362"))
        val title = TextView(context).apply {
            text = "Take one slow breath"
            setTextColor(COLOR_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(6))
        }
        val desc = TextView(context).apply {
            text = "You've scrolled ${snapshot.friction.reelsWatched} of ${snapshot.friction.effectiveReelLimit} reels (${FrictionEngine.formatDuration(snapshot.friction.secondsWatched)}). Pause before the next clip pulls you in."
            setTextColor(COLOR_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(14))
        }
        val intentionBox = makeIntentionBox(snapshot.settings.intention)

        val breathCircle = TextView(context).apply {
            text = "Inhale…"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#D6F7E4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(Color.parseColor("#2A7ECEA0"), strokeColor = COLOR_SAGE, strokeWidthDp = 2, radiusDp = 999)
            layoutParams = LinearLayout.LayoutParams(dp(106), dp(106)).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            }
        }

        val countdownLabel = TextView(context).apply {
            text = "${durationSec}s remaining"
            setTextColor(COLOR_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, dp(16))
        }

        val leaveBtn = makePrimaryButton("Step away now (Recommended)", COLOR_SAGE, COLOR_DARK_INK) {
            removeModal()
            onBreatheCompleted(true)
            onLeaveReels()
        }

        val continueBtn = TextView(context).apply {
            text = "Finish remaining budget (${durationSec}s)"
            setTextColor(Color.parseColor("#6E7873"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            isEnabled = false
            setPadding(dp(12), dp(12), dp(12), dp(4))
            setOnClickListener {
                if (isEnabled) {
                    removeModal()
                    onBreatheCompleted(false)
                }
            }
        }

        card.addView(badge)
        card.addView(title)
        card.addView(desc)
        card.addView(intentionBox)
        card.addView(breathCircle)
        card.addView(countdownLabel)
        card.addView(leaveBtn)
        card.addView(continueBtn)
        wrapper.addView(card)
        scroll.addView(wrapper)
        root.addView(scroll)

        // Attach non-focusable touch-blocking modal strictly inside system bars (nav bar stays visible!)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setFitInsetsTypes(WindowInsets.Type.systemBars())
                setFitInsetsIgnoringVisibility(false)
            }
        }
        try {
            windowManager.addView(root, params)
            modalContainer = root
            modalParams = params
        } catch (_: Exception) {
            activeModalKind = null
            return
        }

        // Smooth 4s Inhale / 4s Exhale pulse animation
        val scaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 0.85f, 1.12f)
        val scaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.85f, 1.12f)
        breatheAnimator = ObjectAnimator.ofPropertyValuesHolder(breathCircle, scaleX, scaleY).apply {
            duration = 4000L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }

        // Countdown ticker
        var elapsed = 0
        val tick = object : Runnable {
            override fun run() {
                if (modalContainer == null || activeModalKind != "breathe") return
                elapsed++
                val remaining = (durationSec - elapsed).coerceAtLeast(0)
                breathCircle.text = if ((elapsed / 4) % 2 == 0) "Inhale…" else "Exhale…"
                if (remaining > 0) {
                    countdownLabel.text = "${remaining}s remaining"
                    continueBtn.text = "Finish remaining budget (${remaining}s)"
                    mainHandler.postDelayed(this, 1000L)
                } else {
                    countdownLabel.text = "Ready when you are"
                    continueBtn.isEnabled = true
                    continueBtn.setTextColor(Color.parseColor("#C2CBC6"))
                    continueBtn.text = "Finish remaining budget"
                }
            }
        }
        breatheCountdownRunnable = tick
        mainHandler.postDelayed(tick, 1000L)
    }

    /* ------------------------------------------------------------------------
     * Layer 3B: Stage 3 — Hard Brake Lock Shield + Focused Keyboard Reflection Mode
     * --------------------------------------------------------------------- */
    private fun showLockModal(snapshot: ReelBrakeSnapshot) {
        removeModal()
        activeModalKind = "lock"

        val friction = snapshot.friction
        val settings = snapshot.settings
        val quiet = friction.quietHoursActive

        val root = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#EE0B0F0D"))
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
        }

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            clipToPadding = false
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Use TOP|CENTER_HORIZONTAL (never Gravity.CENTER!) so top content NEVER clips off-screen
        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(16), dp(18), dp(20))
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = roundedBg(COLOR_CARD, strokeColor = Color.parseColor("#24FFFFFF"), strokeWidthDp = 1, radiusDp = 24)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // --- NORMAL LOCK SHIELD CONTENT (hidden cleanly while typing reflection phrase) ---
        val normalContentGroup = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val badgeText = if (quiet) "QUIET HOURS ACTIVE" else "STAGE 3 • REELS BRAKE ENGAGED"
        normalContentGroup.addView(makeBadge(badgeText, COLOR_CORAL, Color.parseColor("#29E47D65")))

        val title = TextView(context).apply {
            text = if (quiet) "Reels are resting tonight." else "You stopped the scroll."
            setTextColor(COLOR_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(6))
        }
        normalContentGroup.addView(title)

        val subtitle = TextView(context).apply {
            text = if (quiet) {
                "Quiet hours (${settings.quietStart}–${settings.quietEnd}) keep Reels closed while leaving DMs and your regular feed available."
            } else {
                "Daily budget complete (${friction.reelsWatched}/${friction.effectiveReelLimit} reels • ${FrictionEngine.formatDuration(friction.secondsWatched)}). DMs and posts stay open."
            }
            setTextColor(COLOR_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        }
        normalContentGroup.addView(subtitle)
        normalContentGroup.addView(makeIntentionBox(settings.intention))

        // 2-Minute Reset Alternatives (compact rows so the full card fits comfortably without clipping)
        if (settings.alternatives.isNotEmpty()) {
            val altHeader = TextView(context).apply {
                text = "PICK A 2-MINUTE RESET INSTEAD"
                setTextColor(COLOR_MUTED)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10); bottomMargin = dp(6) }
            }
            normalContentGroup.addView(altHeader)

            settings.alternatives.take(4).forEach { alt ->
                val row = TextView(context).apply {
                    text = "${alt.label}  •  ${alt.duration}"
                    setTextColor(COLOR_TEXT)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                    background = roundedBg(Color.parseColor("#0DFFFFFF"), strokeColor = Color.parseColor("#18FFFFFF"), strokeWidthDp = 1, radiusDp = 11)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                    setOnClickListener {
                        background = roundedBg(Color.parseColor("#247ECEA0"), strokeColor = COLOR_SAGE, strokeWidthDp = 1, radiusDp = 11)
                        text = "✓ ${alt.label}"
                        onAlternativePicked(alt.label)
                        mainHandler.postDelayed({ onLeaveReels() }, 450L)
                    }
                }
                normalContentGroup.addView(row)
            }
        }

        val exitBtn = makePrimaryButton("Exit Reels (Keep DMs Open)", COLOR_SAGE, COLOR_DARK_INK) {
            onLeaveReels()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)
        }
        normalContentGroup.addView(exitBtn)

        val dashBtn = makePrimaryButton("Open ReelBrake App", Color.parseColor("#14FFFFFF"), COLOR_TEXT) {
            onOpenApp()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(8)
        }
        normalContentGroup.addView(dashBtn)

        card.addView(normalContentGroup)

        // --- FOCUSED ANTI-PASTE REFLECTION MODE (compact top-pinned panel that ALWAYS stays above the keyboard) ---
        var reflectionOpen = false
        var activePhraseInput: EditText? = null
        var closeReflectionPanel: (() -> Unit)? = null

        if (!settings.strictMode && !quiet) {
            if (friction.emergencyUnlocksRemaining <= 0) {
                val exhaustedNote = TextView(context).apply {
                    text = "Daily extension limit reached (${friction.emergencyUnlocksUsed}/${friction.maxEmergencyUnlocksPerDay} used) — Reels reset at midnight."
                    setTextColor(COLOR_MUTED)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(12), dp(8), dp(2))
                }
                normalContentGroup.addView(exhaustedNote)
            } else {
                val reflectionPanel = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    visibility = View.GONE
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }

                // Header row inside focused reflection view: Back button + remaining badge
                val reflectionHeaderRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(10) }
                }

                val backToOptionsBtn = TextView(context).apply {
                    text = "← Back"
                    setTextColor(COLOR_SAGE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(4), dp(6), dp(12), dp(6))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }

                val remainingBadge = makeBadge(
                    "${friction.emergencyUnlocksRemaining} OF ${friction.maxEmergencyUnlocksPerDay} LEFT TODAY",
                    COLOR_AMBER,
                    Color.parseColor("#26F2B362")
                )

                reflectionHeaderRow.addView(backToOptionsBtn)
                reflectionHeaderRow.addView(remainingBadge)

                val instructionTitle = TextView(context).apply {
                    text = "Type this sentence to unlock +${settings.emergencyExtraReels} reels / +${settings.emergencyExtraMinutes} min:"
                    setTextColor(COLOR_TEXT)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, 0, 0, dp(8))
                }

                val phrasePrompt = TextView(context).apply {
                    text = settings.emergencyPhrase
                    setTextColor(COLOR_AMBER)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    setTextIsSelectable(false)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = roundedBg(Color.parseColor("#1CF2B362"), strokeColor = Color.parseColor("#55F2B362"), strokeWidthDp = 1, radiusDp = 11)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(10) }
                }

                val statusText = TextView(context).apply {
                    text = "Type manually — copy & paste is disabled."
                    setTextColor(COLOR_MUTED)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setPadding(dp(2), dp(6), dp(2), dp(10))
                }

                val submitUnlockBtn = makePrimaryButton(
                    "Unlock +${settings.emergencyExtraReels} reels / +${settings.emergencyExtraMinutes} min",
                    Color.parseColor("#2AFFFFFF"),
                    Color.parseColor("#88948E")
                ) {
                    activePhraseInput?.let { hideKeyboard(it) }
                    onEmergencyUnlock()
                }.apply {
                    isEnabled = false
                }

                val phraseInput = EditText(context).apply {
                    hint = "Type the exact sentence above…"
                    setHintTextColor(Color.parseColor("#6E7873"))
                    setTextColor(COLOR_TEXT)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    isSingleLine = false
                    minLines = 2
                    maxLines = 3
                    gravity = Gravity.TOP or Gravity.START
                    isLongClickable = false
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = roundedBg(Color.parseColor("#FF0E1310"), strokeColor = Color.parseColor("#44FFFFFF"), strokeWidthDp = 1, radiusDp = 11)

                    // Block Android text-selection paste menu
                    val blockActionMode = object : ActionMode.Callback {
                        override fun onCreateActionMode(mode: ActionMode?, menu: Menu?) = false
                        override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?) = false
                        override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?) = false
                        override fun onDestroyActionMode(mode: ActionMode?) = Unit
                    }
                    customSelectionActionModeCallback = blockActionMode
                    customInsertionActionModeCallback = blockActionMode

                    // Reject bulk clipboard-strip insertions (Gboard / Xiaomi / Samsung clipboard chips)
                    filters = arrayOf(
                        InputFilter { source, start, end, _, _, _ ->
                            val insertedLen = end - start
                            if (AntiPasteValidator.isBulkPaste(insertedLen)) {
                                statusText.setTextColor(COLOR_CORAL)
                                statusText.text = "Copy & paste is disabled — type the phrase manually to reflect."
                                ""
                            } else {
                                null
                            }
                        }
                    )

                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                        override fun afterTextChanged(editable: Editable?) {
                            val entered = editable?.toString() ?: ""
                            val target = settings.emergencyPhrase.trim()
                            val matched = AntiPasteValidator.matchesPhrase(entered, target)
                            submitUnlockBtn.isEnabled = matched
                            if (matched) {
                                submitUnlockBtn.background = roundedBg(COLOR_AMBER, radiusDp = 12)
                                submitUnlockBtn.setTextColor(COLOR_DARK_INK)
                                statusText.setTextColor(COLOR_SAGE)
                                statusText.text = "Phrase matched — ready to unlock."
                            } else {
                                submitUnlockBtn.background = roundedBg(Color.parseColor("#18FFFFFF"), radiusDp = 12)
                                submitUnlockBtn.setTextColor(Color.parseColor("#7D8782"))
                                if (entered.isEmpty()) {
                                    statusText.setTextColor(COLOR_MUTED)
                                    statusText.text = "Type manually — copy & paste is disabled."
                                } else if (AntiPasteValidator.isPrefixMatch(entered, target)) {
                                    statusText.setTextColor(COLOR_MUTED)
                                    statusText.text = "${entered.length} / ${target.length} characters matched"
                                } else {
                                    statusText.setTextColor(COLOR_CORAL)
                                    statusText.text = "Doesn't match yet — check spelling and spaces."
                                }
                            }
                        }
                    })
                }
                activePhraseInput = phraseInput

                val closeAction = {
                    reflectionOpen = false
                    hideKeyboard(phraseInput)
                    reflectionPanel.visibility = View.GONE
                    normalContentGroup.visibility = View.VISIBLE
                    setModalFocusable(false)
                    scroll.scrollTo(0, 0)
                }
                closeReflectionPanel = closeAction

                backToOptionsBtn.setOnClickListener { closeAction() }

                // Pressing the phone Back button while typing exits reflection mode cleanly
                phraseInput.setOnKeyListener { _, keyCode, event ->
                    if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && reflectionOpen) {
                        closeAction()
                        true
                    } else {
                        false
                    }
                }

                reflectionPanel.addView(reflectionHeaderRow)
                reflectionPanel.addView(instructionTitle)
                reflectionPanel.addView(phrasePrompt)
                reflectionPanel.addView(phraseInput)
                reflectionPanel.addView(statusText)
                reflectionPanel.addView(submitUnlockBtn)
                card.addView(reflectionPanel)

                val toggleUnlock = TextView(context).apply {
                    text = "Need an intentional extension? (${friction.emergencyUnlocksRemaining} of ${friction.maxEmergencyUnlocksPerDay} left today)"
                    setTextColor(COLOR_MUTED)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    gravity = Gravity.CENTER
                    setPadding(dp(10), dp(12), dp(10), dp(2))
                    setOnClickListener {
                        reflectionOpen = true
                        normalContentGroup.visibility = View.GONE
                        reflectionPanel.visibility = View.VISIBLE
                        scroll.scrollTo(0, 0)
                        setModalFocusable(true)
                        mainHandler.postDelayed({
                            if (modalContainer != null && reflectionOpen) {
                                phraseInput.requestFocus()
                                showKeyboard(phraseInput)
                                scroll.post { scroll.smoothScrollTo(0, 0) }
                            }
                        }, 80L)
                    }
                }
                normalContentGroup.addView(toggleUnlock)
            }
        }

        // Pressing Back on root while focusable closes reflection panel cleanly
        root.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                if (reflectionOpen) {
                    closeReflectionPanel?.invoke()
                    true
                } else {
                    false
                }
            } else {
                false
            }
        }

        // Belt-and-suspenders WindowInsets listener: guarantees keyboard & nav bar padding on ALL Android 8–15 ROMs
        root.setOnApplyWindowInsetsListener { _, insets ->
            val imeBottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(WindowInsets.Type.ime()).bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetBottom
            }
            val extraBottom = max(0, imeBottom)
            scroll.setPadding(0, 0, 0, extraBottom + dp(12))
            if (extraBottom > 0 && reflectionOpen) {
                scroll.post {
                    activePhraseInput?.let { input ->
                        scroll.smoothScrollTo(0, (input.top - dp(40)).coerceAtLeast(0))
                    }
                }
            }
            insets
        }

        wrapper.addView(card)
        scroll.addView(wrapper)
        root.addView(scroll)

        // IMPORTANT: No FLAG_LAYOUT_IN_SCREEN! Explicit fitInsetsTypes keeps the 3-button nav bar
        // and status bar 100% visible, and automatically shrinks the overlay above the soft keyboard.
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setFitInsetsTypes(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                setFitInsetsIgnoringVisibility(false)
            }
        }

        try {
            windowManager.addView(root, params)
            modalContainer = root
            modalParams = params
            root.requestApplyInsets()
        } catch (_: Exception) {
            activeModalKind = null
        }
    }

    private fun showKeyboard(view: View) {
        runCatching {
            inputMethodManager?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideKeyboard(view: View) {
        runCatching {
            inputMethodManager?.hideSoftInputFromWindow(view.windowToken, 0)
        }
    }

    private fun setModalFocusable(focusable: Boolean) {
        val view = modalContainer ?: return
        val params = modalParams ?: return
        params.flags = if (focusable) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun removeModal() {
        breatheAnimator?.cancel()
        breatheAnimator = null
        breatheCountdownRunnable?.let { mainHandler.removeCallbacks(it) }
        breatheCountdownRunnable = null
        modalContainer?.let {
            runCatching { hideKeyboard(it) }
            runCatching { windowManager.removeViewImmediate(it) }
        }
        modalContainer = null
        modalParams = null
        activeModalKind = null
    }

    /* ------------------------------------------------------------------------
     * UI Helpers
     * --------------------------------------------------------------------- */
    private fun makeBadge(label: String, textColor: Int, bgColor: Int): TextView =
        TextView(context).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(11), dp(4), dp(11), dp(4))
            background = roundedBg(bgColor, strokeColor = withAlpha(textColor, 95), strokeWidthDp = 1, radiusDp = 999)
        }

    private fun makeIntentionBox(intention: String): TextView =
        TextView(context).apply {
            text = "\"${intention.ifBlank { "Protect your attention." }}\""
            setTextColor(Color.parseColor("#DCE5DF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(null, Typeface.ITALIC)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = roundedBg(Color.parseColor("#127ECEA0"), strokeColor = Color.parseColor("#357ECEA0"), strokeWidthDp = 1, radiusDp = 12)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }

    private fun makePrimaryButton(label: String, bgColor: Int, textColor: Int, onClick: () -> Unit): Button =
        Button(context).apply {
            text = label
            isAllCaps = false
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(bgColor, radiusDp = 13)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44)
            )
            setOnClickListener { onClick() }
        }

    private fun roundedBg(
        fillColor: Int,
        strokeColor: Int = Color.TRANSPARENT,
        strokeWidthDp: Int = 0,
        radiusDp: Int = 14
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fillColor)
        cornerRadius = dp(radiusDp).toFloat()
        if (strokeWidthDp > 0) {
            setStroke(dp(strokeWidthDp), strokeColor)
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).roundToInt()

    companion object {
        private val COLOR_PILL_BG = Color.parseColor("#E6121614")
        private val COLOR_CARD = Color.parseColor("#FF161C19")
        private val COLOR_TEXT = Color.parseColor("#FFF4F1EA")
        private val COLOR_MUTED = Color.parseColor("#FF9BA59F")
        private val COLOR_DARK_INK = Color.parseColor("#FF0E1D15")
        private val COLOR_SAGE = Color.parseColor("#FF7ECEA0")
        private val COLOR_AMBER = Color.parseColor("#FFF2B362")
        private val COLOR_CORAL = Color.parseColor("#FFE47D65")
    }
}
