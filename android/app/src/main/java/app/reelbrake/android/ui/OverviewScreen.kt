package app.reelbrake.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbrake.android.model.FrictionEngine
import app.reelbrake.android.model.FrictionStage
import app.reelbrake.android.model.GuardEvent
import app.reelbrake.android.model.HistoryDay
import app.reelbrake.android.model.ReelBrakeSnapshot
import app.reelbrake.android.service.GuardServiceStatus
import app.reelbrake.android.update.ReleaseInfo
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
fun OverviewScreen(
    snapshot: ReelBrakeSnapshot,
    guardStatus: GuardServiceStatus,
    ignoringBatteryOptimizations: Boolean,
    isXiaomiDevice: Boolean,
    availableUpdate: ReleaseInfo?,
    onToggleGuard: (Boolean) -> Unit,
    onLockNow: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenXiaomiAutostart: () -> Unit,
    onOpenUpdatesTab: () -> Unit
) {
    val accessibilityEnabled = guardStatus == GuardServiceStatus.ACTIVE
    val friction = snapshot.friction
    val settings = snapshot.settings
    val today = snapshot.today

    val (stageAccent, stageBg) = when (friction.stage) {
        FrictionStage.PAUSED -> ReelBrakeColors.TextMuted to Color(0x16FFFFFF)
        FrictionStage.AWARE -> ReelBrakeColors.Sage to ReelBrakeColors.SageDim
        FrictionStage.FADE -> ReelBrakeColors.Amber to ReelBrakeColors.AmberDim
        FrictionStage.BREATHE, FrictionStage.LOCKED -> ReelBrakeColors.Coral to ReelBrakeColors.CoralDim
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelBrakeColors.BgCanvas),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ReelBrake",
                        color = ReelBrakeColors.TextPrimary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Instagram Reels Guard",
                        color = ReelBrakeColors.TextMuted,
                        fontSize = 12.5.sp
                    )
                }
                StagePill(
                    label = if (friction.quietHoursActive) "Quiet Hours" else friction.stage.label,
                    accent = stageAccent,
                    bg = stageBg
                )
            }
        }

        // Update available banner (if a new GitHub Release exists)
        if (availableUpdate != null) {
            item {
                CalmCard(
                    borderColor = ReelBrakeColors.Sage.copy(alpha = 0.45f),
                    containerColor = Color(0xFF15221B),
                    modifier = Modifier.clickable { onOpenUpdatesTab() }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            SectionEyebrow("Update Ready on GitHub")
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = "ReelBrake ${availableUpdate.tagName} is available",
                                color = ReelBrakeColors.TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Tap to view release notes and install in 1 tap.",
                                color = ReelBrakeColors.TextSoft,
                                fontSize = 12.sp
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Button(
                            onClick = onOpenUpdatesTab,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ReelBrakeColors.Sage,
                                contentColor = ReelBrakeColors.DarkInk
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text("Update", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Guided setup card (disappears automatically once Accessibility is ACTIVE)
        if (!accessibilityEnabled) {
            item {
                val killedBySystem = guardStatus == GuardServiceStatus.ENABLED_BUT_KILLED
                CalmCard(
                    borderColor = ReelBrakeColors.Amber.copy(alpha = 0.45f),
                    containerColor = Color(0xFF1C1812)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = ReelBrakeColors.Amber,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (killedBySystem) {
                                "Guard Paused by System Battery Saver"
                            } else {
                                "Enable Instagram Reels Guard"
                            },
                            color = ReelBrakeColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (killedBySystem) {
                            "Your phone stopped ReelBrake in the background. Allow unrestricted battery & Autostart below, then toggle ReelBrake OFF and ON once in Accessibility."
                        } else {
                            "ReelBrake uses Android Accessibility strictly on Instagram so it can protect Reels while leaving your DMs open."
                        },
                        color = ReelBrakeColors.TextSoft,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "1. Android 13–15 first install: tap App Info → top-right ⋮ menu → Allow restricted settings.\n2. Tap Accessibility → Downloaded/Installed apps → ReelBrake → turn ON \"Use ReelBrake\" only (leave the edge shortcut OFF).",
                        color = ReelBrakeColors.TextMuted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenAppInfo,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(11.dp)
                        ) {
                            Text("1. App Info", fontSize = 12.5.sp, color = ReelBrakeColors.TextPrimary)
                        }
                        Button(
                            onClick = onOpenAccessibilitySettings,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(11.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ReelBrakeColors.Sage,
                                contentColor = ReelBrakeColors.DarkInk
                            )
                        ) {
                            Text("2. Accessibility", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Background survival card (prevents Xiaomi HyperOS / MIUI / OEM battery killers from turning Accessibility OFF)
        if (!ignoringBatteryOptimizations || isXiaomiDevice) {
            item {
                val needsBatteryFix = !ignoringBatteryOptimizations
                CalmCard(
                    borderColor = if (needsBatteryFix) {
                        ReelBrakeColors.Amber.copy(alpha = 0.35f)
                    } else {
                        ReelBrakeColors.BorderSubtle
                    },
                    containerColor = if (needsBatteryFix) Color(0xFF191914) else ReelBrakeColors.BgCard
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (needsBatteryFix) Icons.Rounded.Warning else Icons.Rounded.Info,
                            contentDescription = null,
                            tint = if (needsBatteryFix) ReelBrakeColors.Amber else ReelBrakeColors.Sage,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isXiaomiDevice) {
                                "Keep Guard Active on Redmi / Xiaomi"
                            } else {
                                "Keep Guard Active in Background"
                            },
                            color = ReelBrakeColors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (isXiaomiDevice) {
                            "HyperOS / MIUI turns Accessibility OFF when apps are closed unless you set Battery to No restrictions and turn Background Autostart ON. You can also lock ReelBrake in Recents (long-press → Lock icon)."
                        } else {
                            "Allow unrestricted background battery so Android never turns off the Reels overlay when you close the app."
                        },
                        color = ReelBrakeColors.TextMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.5.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onOpenBatterySettings,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(11.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (needsBatteryFix) ReelBrakeColors.Amber else Color(0x20FFFFFF),
                                contentColor = if (needsBatteryFix) ReelBrakeColors.DarkInk else ReelBrakeColors.TextPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp)
                        ) {
                            Text(
                                text = if (needsBatteryFix) "No Battery Limits" else "Battery ✓",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (isXiaomiDevice) {
                            OutlinedButton(
                                onClick = onOpenXiaomiAutostart,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(11.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp)
                            ) {
                                Text("Xiaomi Autostart", fontSize = 12.sp, color = ReelBrakeColors.TextPrimary)
                            }
                        }
                    }
                }
            }
        }

        // Guard Active + Lock Reels Now control bar
        item {
            CalmCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Guard Active",
                            color = ReelBrakeColors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = when {
                                !accessibilityEnabled -> "Waiting for Accessibility setup"
                                settings.enabled -> "Protecting Instagram Reels (DMs stay open)"
                                else -> "Protection temporarily paused"
                            },
                            color = ReelBrakeColors.TextMuted,
                            fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = settings.enabled,
                        onCheckedChange = onToggleGuard,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ReelBrakeColors.DarkInk,
                            checkedTrackColor = ReelBrakeColors.Sage,
                            uncheckedThumbColor = ReelBrakeColors.TextSoft,
                            uncheckedTrackColor = Color(0x1FFFFFFF)
                        )
                    )
                }

                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onLockNow,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        ReelBrakeColors.Coral.copy(alpha = 0.4f)
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = ReelBrakeColors.CoralDim,
                        contentColor = Color(0xFFF3A18D)
                    )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text("Lock Reels Now for Today", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Today's Budget Ring Card (Resets at midnight — no reset loophole!)
        item {
            CalmCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column {
                        SectionEyebrow("Today's Budget")
                        Spacer(Modifier.height(3.dp))
                        val headline = when (friction.stage) {
                            FrictionStage.PAUSED -> "Guard paused"
                            FrictionStage.AWARE -> "Calm & in control"
                            FrictionStage.FADE -> "Dim veil slowing the scroll"
                            FrictionStage.BREATHE -> "Breathing pause threshold"
                            FrictionStage.LOCKED -> if (friction.quietHoursActive) "Quiet hours active" else "Daily budget complete"
                        }
                        Text(
                            text = headline,
                            color = ReelBrakeColors.TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "Resets at midnight",
                        color = ReelBrakeColors.TextMuted,
                        fontSize = 11.5.sp
                    )
                }

                Spacer(Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    BudgetRing(
                        progressPercent = friction.progressPercent.toFloat(),
                        accentColor = stageAccent,
                        reelsLabel = "${today.reelsWatched} / ${friction.effectiveReelLimit}",
                        timeLabel = "${FrictionEngine.formatDuration(today.secondsWatched)} / ${FrictionEngine.formatDuration(friction.effectiveSecondLimit)}"
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricTile(
                                label = "Budget used",
                                value = "${friction.progressPercent.roundToInt()}%",
                                modifier = Modifier.weight(1f)
                            )
                            MetricTile(
                                label = "Dim veil",
                                value = "${(friction.dimAlpha * 100).roundToInt()}%",
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MetricTile(
                                label = "Stepped away",
                                value = "${today.steppedAwayCount}×",
                                modifier = Modifier.weight(1f)
                            )
                            MetricTile(
                                label = "Breathes",
                                value = "${today.breathePausesCompleted}×",
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0x107ECEA0), RoundedCornerShape(12.dp))
                        .border(1.dp, Color(0x307ECEA0), RoundedCornerShape(12.dp))
                        .padding(horizontal = 13.dp, vertical = 11.dp)
                ) {
                    Column {
                        Text(
                            text = "YOUR INTENTION",
                            color = ReelBrakeColors.Sage,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.9.sp
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "\"${settings.intention}\"",
                            color = Color(0xFFDCE5DF),
                            fontSize = 13.sp,
                            fontStyle = FontStyle.Italic
                        )
                    }
                }
            }
        }

        // 4-Stage Progressive Friction Connected Timeline
        item {
            CalmCard {
                SectionEyebrow("Intervention Curve")
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "4-Stage Progressive Friction",
                    color = ReelBrakeColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(14.dp))

                val stages = listOf(
                    Triple(0, "Aware Counter Pill" to "0%", "Floating pill over Reels with a 1-tap Leave exit."),
                    Triple(1, "Warm Matte Dim Veil" to "${settings.fadeAtPercent}%", "Pass-through dim veil tones down bright Reels video pop."),
                    Triple(2, "Mindful Breathing Pause" to "${settings.breatheAtPercent}%", "Full-screen ${settings.breatheDurationSec}s breathing countdown over Reels."),
                    Triple(3, "Hard Brake Lock Shield" to "100%", "Locks Reels with 2-minute off-screen resets while DMs stay open.")
                )

                stages.forEachIndexed { idx, (stageNum, header, body) ->
                    val isActive = settings.enabled && friction.stage.index == stageNum && friction.stage != FrictionStage.PAUSED
                    val isDone = settings.enabled && stageNum < friction.stage.index
                    val badgeColor = when {
                        isActive && stageNum == 1 -> ReelBrakeColors.Amber
                        isActive && stageNum >= 2 -> ReelBrakeColors.Coral
                        isActive -> ReelBrakeColors.Sage
                        else -> ReelBrakeColors.BgPanel
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isActive) badgeColor.copy(alpha = 0.09f) else Color.Transparent)
                            .border(
                                width = 1.dp,
                                color = if (isActive) badgeColor.copy(alpha = 0.35f) else Color.Transparent,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(badgeColor)
                                .border(
                                    1.dp,
                                    if (isDone) ReelBrakeColors.Sage.copy(alpha = 0.55f) else ReelBrakeColors.BorderStrong,
                                    CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "$stageNum",
                                color = if (isActive) ReelBrakeColors.DarkInk else if (isDone) ReelBrakeColors.Sage else ReelBrakeColors.TextMuted,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = header.first,
                                    color = if (isActive || isDone) ReelBrakeColors.TextPrimary else ReelBrakeColors.TextSoft,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = header.second,
                                    color = ReelBrakeColors.TextMuted,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = body,
                                color = ReelBrakeColors.TextMuted,
                                fontSize = 12.sp,
                                lineHeight = 16.5.sp
                            )
                        }
                    }
                    if (idx < stages.lastIndex) {
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }

        // 7-Day Reels Bar Chart
        item {
            CalmCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column {
                        SectionEyebrow("Weekly Rhythm")
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "Last 7 Days of Reels",
                            color = ReelBrakeColors.TextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "Daily cap: ${settings.dailyReelLimit}",
                        color = ReelBrakeColors.TextMuted,
                        fontSize = 12.sp
                    )
                }
                Spacer(Modifier.height(16.dp))
                WeeklyBarChart(
                    history = snapshot.history,
                    dailyLimit = settings.dailyReelLimit
                )
            }
        }

        // Activity Stream
        item {
            CalmCard {
                SectionEyebrow("Activity Stream")
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "Recent Guard Events",
                    color = ReelBrakeColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(12.dp))

                if (snapshot.events.isEmpty()) {
                    Text(
                        text = "No Instagram Reels activity logged yet today. Open Instagram Reels after enabling Accessibility to see live protection.",
                        color = ReelBrakeColors.TextMuted,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        snapshot.events.take(8).forEach { ev ->
                            EventRow(ev)
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun BudgetRing(
    progressPercent: Float,
    accentColor: Color,
    reelsLabel: String,
    timeLabel: String
) {
    Box(
        modifier = Modifier.size(136.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 10.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)

            // Ambient radial glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accentColor.copy(alpha = 0.16f), Color.Transparent),
                    center = center,
                    radius = size.minDimension * 0.48f
                )
            )
            // Background track
            drawArc(
                color = Color(0x14FFFFFF),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            // Active progress arc (hidden at 0% so no stray dot appears at 12 o'clock)
            val clamped = progressPercent.coerceIn(0f, 100f)
            if (clamped > 0f) {
                drawArc(
                    color = accentColor,
                    startAngle = -90f,
                    sweepAngle = (clamped / 100f) * 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = reelsLabel,
                color = ReelBrakeColors.TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Reels",
                color = ReelBrakeColors.TextMuted,
                fontSize = 11.sp
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = timeLabel,
                color = ReelBrakeColors.TextSoft,
                fontSize = 10.5.sp
            )
        }
    }
}

@Composable
private fun MetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(ReelBrakeColors.BgPanel, RoundedCornerShape(12.dp))
            .border(1.dp, ReelBrakeColors.BorderSubtle, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp)
    ) {
        Text(text = label, color = ReelBrakeColors.TextMuted, fontSize = 10.5.sp, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            color = ReelBrakeColors.TextPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun WeeklyBarChart(history: List<HistoryDay>, dailyLimit: Int) {
    val maxVal = max(dailyLimit, max(1, history.maxOfOrNull { it.reelsWatched } ?: 1))
    val barHeightDp = 110.dp
    val capRatio = (dailyLimit.toFloat() / maxVal.toFloat()).coerceIn(0.1f, 1f)

    Box(modifier = Modifier.fillMaxWidth().height(152.dp)) {
        // Dashed daily-cap reference line across the bars
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp)
                .height(barHeightDp)
        ) {
            val y = size.height * (1f - capRatio)
            drawLine(
                color = ReelBrakeColors.Amber.copy(alpha = 0.35f),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
            )
        }

        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            history.forEach { day ->
                val fillFraction = if (day.reelsWatched <= 0) 0f else (day.reelsWatched.toFloat() / maxVal.toFloat()).coerceIn(0.06f, 1f)
                val isOver = day.reelsWatched >= dailyLimit
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom
                ) {
                    Text(
                        text = "${day.reelsWatched}",
                        color = ReelBrakeColors.TextMuted,
                        fontSize = 10.5.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(barHeightDp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0x0BFFFFFF))
                            .border(1.dp, ReelBrakeColors.BorderSubtle, RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        if (fillFraction > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .fillMaxHeight(fillFraction)
                                    .background(
                                        brush = Brush.verticalGradient(
                                            if (isOver) listOf(Color(0xFFEB8D77), Color(0xFFC85F48))
                                            else listOf(Color(0xFF8DE0B1), Color(0xFF55A97C))
                                        ),
                                        shape = RoundedCornerShape(topStart = 7.dp, topEnd = 7.dp)
                                    )
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = day.label,
                        color = if (day.isToday) ReelBrakeColors.Sage else ReelBrakeColors.TextSoft,
                        fontSize = 11.sp,
                        fontWeight = if (day.isToday) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun EventRow(ev: GuardEvent) {
    val dotColor = when (ev.kind) {
        "stepped_away", "breathe_completed" -> ReelBrakeColors.Sage
        "brake_engaged" -> ReelBrakeColors.Coral
        "fade_started", "breathe_triggered", "emergency_unlock" -> ReelBrakeColors.Amber
        else -> ReelBrakeColors.InfoBlue
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0x08FFFFFF), RoundedCornerShape(10.dp))
            .border(1.dp, ReelBrakeColors.BorderSubtle, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text = ev.detail,
                color = ReelBrakeColors.TextSoft,
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = formatRelativeTime(ev.timestamp),
            color = ReelBrakeColors.TextMuted,
            fontSize = 11.sp
        )
    }
}

private fun formatRelativeTime(timestampMs: Long): String {
    val diffSec = ((System.currentTimeMillis() - timestampMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 10 -> "just now"
        diffSec < 60 -> "${diffSec}s ago"
        diffSec < 3600 -> "${diffSec / 60}m ago"
        diffSec < 86400 -> "${diffSec / 3600}h ago"
        else -> "${diffSec / 86400}d ago"
    }
}
