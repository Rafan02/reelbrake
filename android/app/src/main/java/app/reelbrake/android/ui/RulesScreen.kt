package app.reelbrake.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbrake.android.model.ReelBrakeSettings
import app.reelbrake.android.model.ResetAlternative
import kotlin.math.roundToInt

@Composable
fun RulesScreen(
    settings: ReelBrakeSettings,
    onSaveSettings: (ReelBrakeSettings) -> Unit
) {
    var dailyReelLimit by remember(settings) { mutableFloatStateOf(settings.dailyReelLimit.toFloat()) }
    var dailyMinuteLimit by remember(settings) { mutableFloatStateOf(settings.dailyMinuteLimit.toFloat()) }
    var fadeAtPercent by remember(settings) { mutableFloatStateOf(settings.fadeAtPercent.toFloat()) }
    var breatheAtPercent by remember(settings) { mutableFloatStateOf(settings.breatheAtPercent.toFloat()) }
    var breatheDurationSec by remember(settings) { mutableFloatStateOf(settings.breatheDurationSec.toFloat()) }
    var maxUnlocksPerDay by remember(settings) { mutableFloatStateOf(settings.maxEmergencyUnlocksPerDay.toFloat()) }
    var strictMode by remember(settings) { mutableStateOf(settings.strictMode) }
    var emergencyPhrase by remember(settings) { mutableStateOf(settings.emergencyPhrase) }
    var quietHoursEnabled by remember(settings) { mutableStateOf(settings.quietHoursEnabled) }
    var quietStart by remember(settings) { mutableStateOf(settings.quietStart) }
    var quietEnd by remember(settings) { mutableStateOf(settings.quietEnd) }
    var intention by remember(settings) { mutableStateOf(settings.intention) }
    val alternatives = remember(settings) {
        mutableStateListOf<ResetAlternative>().apply { addAll(settings.alternatives) }
    }
    var newAltLabel by remember { mutableStateOf("") }
    var savedBanner by remember { mutableStateOf(false) }

    val textFieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = ReelBrakeColors.Sage,
        unfocusedBorderColor = ReelBrakeColors.BorderStrong,
        focusedTextColor = ReelBrakeColors.TextPrimary,
        unfocusedTextColor = ReelBrakeColors.TextPrimary,
        cursorColor = ReelBrakeColors.Sage,
        focusedContainerColor = Color(0xFF101512),
        unfocusedContainerColor = Color(0xFF101512)
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(ReelBrakeColors.BgCanvas),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column {
                Text(
                    text = "Friction Rules",
                    color = ReelBrakeColors.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Tune your daily Reels allowance, dim veil, breathing pause, and quiet hours.",
                    color = ReelBrakeColors.TextMuted,
                    fontSize = 12.5.sp
                )
            }
        }

        // Budgets & Thresholds
        item {
            CalmCard {
                SectionEyebrow("Daily Allowance")
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "Budgets & Thresholds",
                    color = ReelBrakeColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(14.dp))

                RuleSlider(
                    label = "Daily Reel limit",
                    valueText = "${dailyReelLimit.roundToInt()} reels",
                    value = dailyReelLimit,
                    range = 3f..40f,
                    onValueChange = { dailyReelLimit = it; savedBanner = false }
                )
                RuleSlider(
                    label = "Daily Time limit",
                    valueText = "${dailyMinuteLimit.roundToInt()} min",
                    value = dailyMinuteLimit,
                    range = 1f..30f,
                    onValueChange = { dailyMinuteLimit = it; savedBanner = false }
                )
                RuleSlider(
                    label = "Stage 1: Start warm dim veil at",
                    valueText = "${fadeAtPercent.roundToInt()}%",
                    value = fadeAtPercent,
                    range = 20f..80f,
                    onValueChange = {
                        fadeAtPercent = it
                        if (breatheAtPercent <= fadeAtPercent + 5f) {
                            breatheAtPercent = (fadeAtPercent + 10f).coerceAtMost(95f)
                        }
                        savedBanner = false
                    }
                )
                RuleSlider(
                    label = "Stage 2: Breathing pause at",
                    valueText = "${breatheAtPercent.roundToInt()}%",
                    value = breatheAtPercent,
                    range = 40f..95f,
                    onValueChange = { breatheAtPercent = it; savedBanner = false }
                )
                RuleSlider(
                    label = "Breathing pause duration",
                    valueText = "${breatheDurationSec.roundToInt()} sec",
                    value = breatheDurationSec,
                    range = 4f..30f,
                    onValueChange = { breatheDurationSec = it; savedBanner = false }
                )
            }
        }

        // Protection Behavior
        item {
            CalmCard {
                SectionEyebrow("Hard Limit")
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "Lock & Reflection",
                    color = ReelBrakeColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Strict Lock Mode",
                            color = ReelBrakeColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Removes the reflection-phrase unlock once your daily budget runs out.",
                            color = ReelBrakeColors.TextMuted,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Switch(
                        checked = strictMode,
                        onCheckedChange = { strictMode = it; savedBanner = false },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ReelBrakeColors.DarkInk,
                            checkedTrackColor = ReelBrakeColors.Sage
                        )
                    )
                }

                Spacer(Modifier.height(14.dp))
                RuleSlider(
                    label = "Max reflection unlocks per day",
                    valueText = "${maxUnlocksPerDay.roundToInt()} / day",
                    value = maxUnlocksPerDay,
                    range = 1f..5f,
                    onValueChange = { maxUnlocksPerDay = it; savedBanner = false }
                )
                Text(
                    text = "Each reflection unlock adds +${settings.emergencyExtraReels} reels / +${settings.emergencyExtraMinutes} min. Once used up, Reels stay locked until midnight.",
                    color = ReelBrakeColors.TextMuted,
                    fontSize = 11.5.sp
                )

                Spacer(Modifier.height(14.dp))
                Text(
                    text = "Mindful unlock reflection sentence",
                    color = ReelBrakeColors.TextSoft,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = emergencyPhrase,
                    onValueChange = { emergencyPhrase = it; savedBanner = false },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = textFieldColors,
                    singleLine = false,
                    maxLines = 3
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Must be typed manually (copy & paste blocked) to unlock a small extension.",
                    color = ReelBrakeColors.TextMuted,
                    fontSize = 11.5.sp
                )
            }
        }

        // Quiet Hours & Personal Intention
        item {
            CalmCard {
                SectionEyebrow("Automatic Lockout")
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "Quiet Hours & Intention",
                    color = ReelBrakeColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Enable Quiet Hours",
                            color = ReelBrakeColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Immediately locks Reels during sleep or deep work (24h HH:MM).",
                            color = ReelBrakeColors.TextMuted,
                            fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = quietHoursEnabled,
                        onCheckedChange = { quietHoursEnabled = it; savedBanner = false },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ReelBrakeColors.DarkInk,
                            checkedTrackColor = ReelBrakeColors.Sage
                        )
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Starts (HH:MM)", color = ReelBrakeColors.TextSoft, fontSize = 12.sp)
                        Spacer(Modifier.height(4.dp))
                        OutlinedTextField(
                            value = quietStart,
                            onValueChange = { quietStart = it; savedBanner = false },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            colors = textFieldColors
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Ends (HH:MM)", color = ReelBrakeColors.TextSoft, fontSize = 12.sp)
                        Spacer(Modifier.height(4.dp))
                        OutlinedTextField(
                            value = quietEnd,
                            onValueChange = { quietEnd = it; savedBanner = false },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            colors = textFieldColors
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = ReelBrakeColors.BorderSubtle)
                Spacer(Modifier.height(14.dp))

                Text(
                    text = "Personal intention reminder",
                    color = ReelBrakeColors.TextSoft,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = intention,
                    onValueChange = { intention = it; savedBanner = false },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = textFieldColors,
                    maxLines = 3
                )
            }
        }

        // 2-Minute Reset Alternatives
        item {
            CalmCard {
                SectionEyebrow("Healthy Off-Ramps")
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "2-Minute Reset Alternatives",
                    color = ReelBrakeColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(12.dp))

                alternatives.forEachIndexed { idx, alt ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .background(Color(0x0AFFFFFF), RoundedCornerShape(10.dp))
                            .border(1.dp, ReelBrakeColors.BorderSubtle, RoundedCornerShape(10.dp))
                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = alt.label,
                            color = ReelBrakeColors.TextSoft,
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                alternatives.removeAt(idx)
                                savedBanner = false
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Delete,
                                contentDescription = "Remove alternative",
                                tint = ReelBrakeColors.TextMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newAltLabel,
                        onValueChange = { newAltLabel = it },
                        placeholder = { Text("Add a calm 2-min activity…", color = ReelBrakeColors.TextMuted, fontSize = 13.sp) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        colors = textFieldColors
                    )
                    Button(
                        onClick = {
                            val clean = newAltLabel.trim()
                            if (clean.isNotEmpty()) {
                                alternatives.add(ResetAlternative("alt-${System.currentTimeMillis()}", clean, "2 min"))
                                newAltLabel = ""
                                savedBanner = false
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ReelBrakeColors.BgPanel,
                            contentColor = ReelBrakeColors.TextPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Add", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Save button
        item {
            Button(
                onClick = {
                    onSaveSettings(
                        settings.copy(
                            dailyReelLimit = dailyReelLimit.roundToInt(),
                            dailyMinuteLimit = dailyMinuteLimit.roundToInt(),
                            fadeAtPercent = fadeAtPercent.roundToInt(),
                            breatheAtPercent = breatheAtPercent.roundToInt(),
                            breatheDurationSec = breatheDurationSec.roundToInt(),
                            maxEmergencyUnlocksPerDay = maxUnlocksPerDay.roundToInt(),
                            strictMode = strictMode,
                            emergencyPhrase = emergencyPhrase.trim().ifBlank { settings.emergencyPhrase },
                            quietHoursEnabled = quietHoursEnabled,
                            quietStart = quietStart.trim().ifBlank { "22:30" },
                            quietEnd = quietEnd.trim().ifBlank { "07:30" },
                            intention = intention.trim().ifBlank { settings.intention },
                            alternatives = alternatives.toList()
                        )
                    )
                    savedBanner = true
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ReelBrakeColors.Sage,
                    contentColor = ReelBrakeColors.DarkInk
                )
            ) {
                Text(
                    text = if (savedBanner) "Rules Saved ✓" else "Save Friction Rules",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun RuleSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.padding(bottom = 10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = label, color = ReelBrakeColors.TextSoft, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(text = valueText, color = ReelBrakeColors.Sage, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = ReelBrakeColors.TextPrimary,
                activeTrackColor = ReelBrakeColors.Sage,
                inactiveTrackColor = Color(0x1CFFFFFF)
            )
        )
    }
}
