package app.reelbrake.android.service

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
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
import kotlin.math.roundToInt

/**
 * Renders lightweight native system overlays directly over Instagram Android using
 * WindowManager TYPE_ACCESSIBILITY_OVERLAY (no Compose lifecycle overhead, zero crash risk).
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
    private val mainHandler = Handler(Looper.getMainLooper())

    private var dimVeilView: View? = null
    private var pillView: View? = null
    private var pillParams: WindowManager.LayoutParams? = null
    private var pillDotView: View? = null
    private var pillTitleView: TextView? = null
    private var pillSubView: TextView? = null

    private var modalContainer: FrameLayout? = null
    private var modalParams: WindowManager.LayoutParams? = null
    private var activeModalKind: String? = null // "breathe" | "lock"

    private var breatheAnimator: ObjectAnimator? = null
    private var breatheCountdownRunnable: Runnable? = null

    val isBlockingOverlayShowing: Boolean
        get() = modalContainer != null

    fun render(snapshot: ReelBrakeSnapshot, breatheDismissedForLimit: Int) {
        val friction = snapshot.friction
        if (!snapshot.settings.enabled) {
            hideAll()
            return
        }

        // 1. Stage 1+: Non-touch-blocking warm matte dim veil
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
            showOrUpdatePill(snapshot)
            if (activeModalKind != "breathe") {
                showBreatheModal(snapshot)
            }
            return
        }

        // 4. Stage 0 / 1 (or Stage 2 after completing breathing pause): Floating Corner Pill only
        removeModal()
        showOrUpdatePill(snapshot)
    }

    fun hideAll() {
        removeModal()
        removePill()
        removeDimVeil()
    }

    /* ------------------------------------------------------------------------
     * Layer 1: Warm Matte Dim Veil (Stage 1)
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
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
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
     * Layer 2: Floating Corner Counter Pill (Stages 0, 1, 2)
     * --------------------------------------------------------------------- */
    private fun showOrUpdatePill(snapshot: ReelBrakeSnapshot) {
        val friction = snapshot.friction
        val stageColor = when (friction.stage) {
            FrictionStage.FADE -> COLOR_AMBER
            FrictionStage.BREATHE, FrictionStage.LOCKED -> COLOR_CORAL
            else -> COLOR_SAGE
        }

        if (pillView == null) {
            val container = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(10), dp(8))
                background = roundedBg(COLOR_PILL_BG, strokeColor = stageColor, strokeWidthDp = 1, radiusDp = 999)
                elevation = dp(10).toFloat()
            }

            val dot = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply {
                    marginEnd = dp(9)
                }
                background = roundedBg(stageColor, radiusDp = 99)
            }
            pillDotView = dot

            val metricsCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(10)
                }
            }

            val title = TextView(context).apply {
                setTextColor(COLOR_TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val sub = TextView(context).apply {
                setTextColor(COLOR_MUTED)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            }
            pillTitleView = title
            pillSubView = sub
            metricsCol.addView(title)
            metricsCol.addView(sub)

            val leaveBtn = TextView(context).apply {
                text = "Leave"
                setTextColor(Color.parseColor("#CCF7DF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(11), dp(5), dp(11), dp(5))
                background = roundedBg(Color.parseColor("#287ECEA0"), strokeColor = Color.parseColor("#557ECEA0"), strokeWidthDp = 1, radiusDp = 999)
                setOnClickListener { onLeaveReels() }
            }

            container.addView(dot)
            container.addView(metricsCol)
            container.addView(leaveBtn)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = dp(12)
                y = dp(48)
            }

            // Allow vertical dragging so the user can reposition the pill if needed
            var initialY = 0
            var initialTouchY = 0f
            var dragging = false
            container.setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialY = params.y
                        initialTouchY = event.rawY
                        dragging = false
                        false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val deltaY = (event.rawY - initialTouchY).roundToInt()
                        if (abs(deltaY) > dp(6)) {
                            dragging = true
                            params.y = (initialY + deltaY).coerceIn(dp(28), dp(520))
                            runCatching { windowManager.updateViewLayout(container, params) }
                            true
                        } else {
                            false
                        }
                    }
                    MotionEvent.ACTION_UP -> dragging
                    else -> false
                }
            }

            try {
                windowManager.addView(container, params)
                pillView = container
                pillParams = params
            } catch (_: Exception) {
                return
            }
        }

        // Update live numbers & colors
        pillView?.background = roundedBg(COLOR_PILL_BG, strokeColor = withAlpha(stageColor, 145), strokeWidthDp = 1, radiusDp = 999)
        pillDotView?.background = roundedBg(stageColor, radiusDp = 99)
        pillTitleView?.text = "Reel ${friction.reelsWatched} / ${friction.effectiveReelLimit}"
        val stageTag = when (friction.stage) {
            FrictionStage.FADE -> "Dimming ${(friction.dimAlpha * 100).roundToInt()}%"
            FrictionStage.BREATHE -> "Mindful pause"
            else -> "Aware"
        }
        pillSubView?.text = "${FrictionEngine.formatDuration(friction.secondsWatched)} / ${FrictionEngine.formatDuration(friction.effectiveSecondLimit)} • $stageTag"
    }

    private fun removePill() {
        pillView?.let {
            runCatching { windowManager.removeViewImmediate(it) }
            pillView = null
            pillParams = null
            pillDotView = null
            pillTitleView = null
            pillSubView = null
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
            setPadding(dp(22), dp(36), dp(22), dp(36))
            isClickable = true
            isFocusable = true
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(28), dp(24), dp(24))
            background = roundedBg(COLOR_CARD, strokeColor = Color.parseColor("#24FFFFFF"), strokeWidthDp = 1, radiusDp = 24)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        val badge = makeBadge("STAGE 2 • MINDFUL PAUSE", COLOR_AMBER, Color.parseColor("#26F2B362"))
        val title = TextView(context).apply {
            text = "Take one slow breath"
            setTextColor(COLOR_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(8))
        }
        val desc = TextView(context).apply {
            text = "You've scrolled ${snapshot.friction.reelsWatched} of ${snapshot.friction.effectiveReelLimit} reels (${FrictionEngine.formatDuration(snapshot.friction.secondsWatched)}). Pause before the next clip pulls you in."
            setTextColor(COLOR_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(16))
        }
        val intentionBox = makeIntentionBox(snapshot.settings.intention)

        val breathCircle = TextView(context).apply {
            text = "Inhale…"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#D6F7E4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(Color.parseColor("#2A7ECEA0"), strokeColor = COLOR_SAGE, strokeWidthDp = 2, radiusDp = 999)
            layoutParams = LinearLayout.LayoutParams(dp(112), dp(112)).apply {
                topMargin = dp(10)
                bottomMargin = dp(10)
            }
        }

        val countdownLabel = TextView(context).apply {
            text = "${durationSec}s remaining"
            setTextColor(COLOR_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, dp(18))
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
            setPadding(dp(12), dp(14), dp(12), dp(6))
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
        root.addView(card)

        // Attach non-focusable touch-blocking modal
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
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
     * Layer 3B: Stage 3 — Hard Brake Lock Shield + Anti-Paste Reflection Box
     * --------------------------------------------------------------------- */
    private fun showLockModal(snapshot: ReelBrakeSnapshot) {
        removeModal()
        activeModalKind = "lock"

        val friction = snapshot.friction
        val settings = snapshot.settings
        val quiet = friction.quietHoursActive

        val root = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#F20B0F0D"))
            isClickable = true
            isFocusable = true
        }

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(44), dp(20), dp(44))
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(26), dp(22), dp(22))
            background = roundedBg(COLOR_CARD, strokeColor = Color.parseColor("#24FFFFFF"), strokeWidthDp = 1, radiusDp = 24)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val badgeText = if (quiet) "QUIET HOURS ACTIVE" else "STAGE 3 • REELS BRAKE ENGAGED"
        card.addView(makeBadge(badgeText, COLOR_CORAL, Color.parseColor("#29E47D65")))

        val title = TextView(context).apply {
            text = if (quiet) "Reels are resting tonight." else "You stopped the scroll."
            setTextColor(COLOR_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(8))
        }
        card.addView(title)

        val subtitle = TextView(context).apply {
            text = if (quiet) {
                "Quiet hours (${settings.quietStart}–${settings.quietEnd}) keep Reels closed while leaving DMs and your regular feed available."
            } else {
                "Daily budget complete (${friction.reelsWatched}/${friction.effectiveReelLimit} reels • ${FrictionEngine.formatDuration(friction.secondsWatched)}). DMs and posts stay open."
            }
            setTextColor(COLOR_MUTED)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(14))
        }
        card.addView(subtitle)
        card.addView(makeIntentionBox(settings.intention))

        // 2-Minute Reset Alternatives
        if (settings.alternatives.isNotEmpty()) {
            val altHeader = TextView(context).apply {
                text = "PICK A 2-MINUTE RESET INSTEAD"
                setTextColor(COLOR_MUTED)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(14); bottomMargin = dp(8) }
            }
            card.addView(altHeader)

            settings.alternatives.take(4).forEach { alt ->
                val row = TextView(context).apply {
                    text = "${alt.label}  •  ${alt.duration}"
                    setTextColor(COLOR_TEXT)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setPadding(dp(14), dp(11), dp(14), dp(11))
                    background = roundedBg(Color.parseColor("#0DFFFFFF"), strokeColor = Color.parseColor("#18FFFFFF"), strokeWidthDp = 1, radiusDp = 12)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(7) }
                    setOnClickListener {
                        background = roundedBg(Color.parseColor("#247ECEA0"), strokeColor = COLOR_SAGE, strokeWidthDp = 1, radiusDp = 12)
                        text = "✓ ${alt.label}"
                        onAlternativePicked(alt.label)
                        mainHandler.postDelayed({ onLeaveReels() }, 450L)
                    }
                }
                card.addView(row)
            }
        }

        // Primary exit actions
        val exitBtn = makePrimaryButton("Exit Reels (Keep DMs Open)", COLOR_SAGE, COLOR_DARK_INK) {
            onLeaveReels()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
        }
        card.addView(exitBtn)

        val dashBtn = makePrimaryButton("Open ReelBrake App", Color.parseColor("#14FFFFFF"), COLOR_TEXT) {
            onOpenApp()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(8)
        }
        card.addView(dashBtn)

        // Optional Anti-Paste Mindful Reflection Unlock (disabled in Strict Mode, Quiet Hours, or once daily cap hit)
        if (!settings.strictMode && !quiet) {
            if (friction.emergencyUnlocksRemaining <= 0) {
                val exhaustedNote = TextView(context).apply {
                    text = "Daily extension limit reached (${friction.emergencyUnlocksUsed}/${friction.maxEmergencyUnlocksPerDay} used) — Reels reset at midnight."
                    setTextColor(COLOR_MUTED)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(14), dp(8), dp(4))
                }
                card.addView(exhaustedNote)
            } else {
                val unlockContainer = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    visibility = View.GONE
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(12) }
                }

                val phrasePrompt = TextView(context).apply {
                    text = settings.emergencyPhrase
                    setTextColor(COLOR_AMBER)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextIsSelectable(false)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = roundedBg(Color.parseColor("#1CF2B362"), strokeColor = Color.parseColor("#44F2B362"), strokeWidthDp = 1, radiusDp = 10)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8) }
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
                    onEmergencyUnlock()
                }.apply {
                    isEnabled = false
                }

                val phraseInput = EditText(context).apply {
                    hint = "Type exact sentence above (spaces allowed)…"
                    setHintTextColor(Color.parseColor("#6E7873"))
                    setTextColor(COLOR_TEXT)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    isSingleLine = false
                    maxLines = 3
                    isLongClickable = false
                    setPadding(dp(12), dp(11), dp(12), dp(11))
                    background = roundedBg(Color.parseColor("#FF0E1310"), strokeColor = Color.parseColor("#33FFFFFF"), strokeWidthDp = 1, radiusDp = 10)
                    // Block Android text-selection paste menu
                    val blockActionMode = object : ActionMode.Callback {
                        override fun onCreateActionMode(mode: ActionMode?, menu: Menu?) = false
                        override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?) = false
                        override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?) = false
                        override fun onDestroyActionMode(mode: ActionMode?) = Unit
                    }
                    customSelectionActionModeCallback = blockActionMode
                    customInsertionActionModeCallback = blockActionMode

                    // Reject bulk clipboard-strip insertions (Gboard / Samsung clipboard chips)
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

                unlockContainer.addView(phrasePrompt)
                unlockContainer.addView(phraseInput)
                unlockContainer.addView(statusText)
                unlockContainer.addView(submitUnlockBtn)

                val toggleUnlock = TextView(context).apply {
                    text = "Need an intentional extension? (${friction.emergencyUnlocksRemaining} of ${friction.maxEmergencyUnlocksPerDay} left today)"
                    setTextColor(COLOR_MUTED)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(14), dp(12), dp(4))
                    setOnClickListener {
                        val opening = unlockContainer.visibility != View.VISIBLE
                        unlockContainer.visibility = if (opening) View.VISIBLE else View.GONE
                        // Dynamically allow keyboard focus ONLY while reflection box is open
                        setModalFocusable(opening)
                        if (opening) {
                            phraseInput.requestFocus()
                        }
                    }
                }
                card.addView(toggleUnlock)
                card.addView(unlockContainer)
            }
        }

        wrapper.addView(card)
        scroll.addView(wrapper)
        root.addView(scroll)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        try {
            windowManager.addView(root, params)
            modalContainer = root
            modalParams = params
        } catch (_: Exception) {
            activeModalKind = null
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(5), dp(12), dp(5))
            background = roundedBg(bgColor, strokeColor = withAlpha(textColor, 95), strokeWidthDp = 1, radiusDp = 999)
        }

    private fun makeIntentionBox(intention: String): TextView =
        TextView(context).apply {
            text = "\"${intention.ifBlank { "Protect your attention." }}\""
            setTextColor(Color.parseColor("#DCE5DF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(null, Typeface.ITALIC)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = roundedBg(Color.parseColor("#127ECEA0"), strokeColor = Color.parseColor("#357ECEA0"), strokeWidthDp = 1, radiusDp = 12)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }

    private fun makePrimaryButton(label: String, bgColor: Int, textColor: Int, onClick: () -> Unit): Button =
        Button(context).apply {
            text = label
            isAllCaps = false
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(bgColor, radiusDp = 13)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(46)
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
