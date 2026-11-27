package app.reelbrake.android.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.reelbrake.android.BuildConfig
import app.reelbrake.android.update.ReleaseInfo

@Composable
fun UpdatesAndShareScreen(
    autoUpdateChecks: Boolean,
    notificationsGranted: Boolean,
    checkingUpdates: Boolean,
    statusMessage: String?,
    availableUpdate: ReleaseInfo?,
    downloadProgress: Int?,
    onToggleAutoUpdates: (Boolean) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onCheckUpdatesNow: () -> Unit,
    onDownloadAndInstall: (ReleaseInfo) -> Unit,
    onOpenReleasesBrowser: () -> Unit,
    onShareWithFriend: () -> Unit
) {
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
                    text = "Updates & Share",
                    color = ReelBrakeColors.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Share ReelBrake with friends for free and receive automatic GitHub updates.",
                    color = ReelBrakeColors.TextMuted,
                    fontSize = 12.5.sp
                )
            }
        }

        // GitHub Auto-Update Card
        item {
            CalmCard(
                borderColor = if (availableUpdate != null) ReelBrakeColors.Sage.copy(alpha = 0.45f) else ReelBrakeColors.BorderSubtle
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        SectionEyebrow("GitHub Releases Updater")
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "Installed: v${BuildConfig.VERSION_NAME}",
                            color = ReelBrakeColors.TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Source: github.com/${BuildConfig.GITHUB_REPO}",
                            color = ReelBrakeColors.TextMuted,
                            fontSize = 11.5.sp
                        )
                    }
                    if (availableUpdate != null) {
                        StagePill(
                            label = "New ${availableUpdate.tagName}",
                            accent = ReelBrakeColors.Sage,
                            bg = ReelBrakeColors.SageDim
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = ReelBrakeColors.Sage,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                if (availableUpdate != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0x107ECEA0), RoundedCornerShape(12.dp))
                            .border(1.dp, Color(0x337ECEA0), RoundedCornerShape(12.dp))
                            .padding(13.dp)
                    ) {
                        Text(
                            text = availableUpdate.title,
                            color = ReelBrakeColors.TextPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (availableUpdate.apkSizeBytes > 0) {
                            val mb = availableUpdate.apkSizeBytes / (1024.0 * 1024.0)
                            Text(
                                text = "APK size: %.1f MB".format(mb),
                                color = ReelBrakeColors.TextMuted,
                                fontSize = 11.5.sp
                            )
                        }
                        if (availableUpdate.changelog.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = availableUpdate.changelog.take(400),
                                color = ReelBrakeColors.TextSoft,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    if (downloadProgress != null) {
                        LinearProgressIndicator(
                            progress = { (downloadProgress / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp),
                            color = ReelBrakeColors.Sage,
                            trackColor = Color(0x22FFFFFF)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Downloading update… $downloadProgress%",
                            color = ReelBrakeColors.Sage,
                            fontSize = 12.sp
                        )
                        Spacer(Modifier.height(10.dp))
                    }

                    Button(
                        onClick = { onDownloadAndInstall(availableUpdate) },
                        enabled = downloadProgress == null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ReelBrakeColors.Sage,
                            contentColor = ReelBrakeColors.DarkInk
                        )
                    ) {
                        Text(
                            text = if (downloadProgress != null) "Downloading…" else "Download & Install ${availableUpdate.tagName}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }

                if (!statusMessage.isNullOrBlank()) {
                    Text(
                        text = statusMessage,
                        color = ReelBrakeColors.TextSoft,
                        fontSize = 12.5.sp
                    )
                    Spacer(Modifier.height(10.dp))
                }

                OutlinedButton(
                    onClick = onCheckUpdatesNow,
                    enabled = !checkingUpdates && downloadProgress == null,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, ReelBrakeColors.BorderStrong)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = ReelBrakeColors.TextPrimary,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (checkingUpdates) "Checking GitHub…" else "Check for Updates Now",
                        color = ReelBrakeColors.TextPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Background Update Notifications Card
        item {
            CalmCard {
                SectionEyebrow("Update Alerts")
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "Automatic Notifications",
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
                            text = "Background update checks",
                            color = ReelBrakeColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Checks GitHub every 12 hours and notifies you when a new version drops.",
                            color = ReelBrakeColors.TextMuted,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Switch(
                        checked = autoUpdateChecks,
                        onCheckedChange = onToggleAutoUpdates,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ReelBrakeColors.DarkInk,
                            checkedTrackColor = ReelBrakeColors.Sage
                        )
                    )
                }

                if (!notificationsGranted) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = onRequestNotificationPermission,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(11.dp),
                        border = BorderStroke(1.dp, ReelBrakeColors.Amber.copy(alpha = 0.45f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = ReelBrakeColors.AmberDim,
                            contentColor = ReelBrakeColors.Amber
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Notifications,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Allow Update Notifications", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Zero-Cost Friend Sharing Card
        item {
            CalmCard {
                SectionEyebrow("Zero-Cost Sharing")
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "Share ReelBrake with a Friend",
                    color = ReelBrakeColors.TextPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Send your friend the direct GitHub Release link. They can install the APK for free and will automatically get notified whenever you publish an update.",
                    color = ReelBrakeColors.TextMuted,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(14.dp))

                Button(
                    onClick = onShareWithFriend,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ReelBrakeColors.Sage,
                        contentColor = ReelBrakeColors.DarkInk
                    )
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Share Download Link", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onOpenReleasesBrowser,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, ReelBrakeColors.BorderStrong)
                ) {
                    Text(
                        text = "Open GitHub Releases Page",
                        color = ReelBrakeColors.TextSoft,
                        fontSize = 13.sp
                    )
                }
            }
        }

        item { Spacer(Modifier.height(8.dp)) }
    }
}
