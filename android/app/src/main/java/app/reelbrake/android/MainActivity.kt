package app.reelbrake.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.reelbrake.android.data.ReelBrakeRepository
import app.reelbrake.android.service.GuardServiceStatus
import app.reelbrake.android.service.ReelBrakeAccessibilityService
import app.reelbrake.android.ui.OverviewScreen
import app.reelbrake.android.ui.ReelBrakeColors
import app.reelbrake.android.ui.ReelBrakeTheme
import app.reelbrake.android.ui.RulesScreen
import app.reelbrake.android.ui.UpdatesAndShareScreen
import app.reelbrake.android.update.GitHubUpdateManager
import app.reelbrake.android.update.ReleaseInfo
import app.reelbrake.android.update.UpdateCheckResult
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var notificationsPermissionState = mutableStateOf(true)
    private var initialTabState = mutableIntStateOf(0)

    private val requestNotificationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            notificationsPermissionState.value = granted
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Keep status bar & 3-button navigation icons bright white against ReelBrake's dark theme
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        notificationsPermissionState.value = isNotificationPermissionGranted()
        if (intent?.getBooleanExtra(GitHubUpdateManager.EXTRA_OPEN_UPDATES, false) == true) {
            initialTabState.intValue = 2
        }

        val repo = ReelBrakeRepository.getInstance(this)
        setContent {
            ReelBrakeTheme {
                ReelBrakeAppRoot(
                    repo = repo,
                    initialTab = initialTabState.intValue,
                    notificationsGranted = notificationsPermissionState.value,
                    onRequestNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            requestNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(GitHubUpdateManager.EXTRA_OPEN_UPDATES, false)) {
            initialTabState.intValue = 2
        }
    }

    private fun isNotificationPermissionGranted(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
}

@Composable
private fun ReelBrakeAppRoot(
    repo: ReelBrakeRepository,
    initialTab: Int,
    notificationsGranted: Boolean,
    onRequestNotificationPermission: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val snapshot by repo.snapshot.collectAsState()
    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab) }
    var guardStatus by remember {
        mutableStateOf(ReelBrakeAccessibilityService.getGuardStatus(context))
    }
    var ignoringBatteryOpt by remember {
        mutableStateOf(ReelBrakeAccessibilityService.isIgnoringBatteryOptimizations(context))
    }
    val isXiaomiDevice = remember { ReelBrakeAccessibilityService.isXiaomiFamilyDevice() }

    var checkingUpdates by remember { mutableStateOf(false) }
    var updateStatusMessage by remember { mutableStateOf<String?>(null) }
    var availableUpdate by remember { mutableStateOf<ReleaseInfo?>(null) }
    var downloadProgress by remember { mutableStateOf<Int?>(null) }

    fun runUpdateCheck(silent: Boolean) {
        scope.launch {
            checkingUpdates = true
            if (!silent) updateStatusMessage = "Checking GitHub Releases…"
            when (val res = GitHubUpdateManager.checkForUpdate()) {
                is UpdateCheckResult.UpdateAvailable -> {
                    availableUpdate = res.release
                    updateStatusMessage = "New release ${res.release.tagName} is ready."
                }
                is UpdateCheckResult.UpToDate -> {
                    availableUpdate = null
                    if (!silent) {
                        updateStatusMessage = "You're on the latest version (v${res.currentVersion})."
                    }
                }
                is UpdateCheckResult.Error -> {
                    if (!silent) {
                        updateStatusMessage = "Update check failed: ${res.message}"
                    }
                }
            }
            checkingUpdates = false
        }
    }

    // Re-check Accessibility, battery exemption & midnight date rollover every time user returns to app
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                guardStatus = ReelBrakeAccessibilityService.getGuardStatus(context)
                ignoringBatteryOpt = ReelBrakeAccessibilityService.isIgnoringBatteryOptimizations(context)
                repo.refreshDateRollover()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Automatic silent GitHub update check on app launch
    LaunchedEffect(Unit) {
        if (snapshot.settings.autoUpdateChecks) {
            runUpdateCheck(silent = true)
        }
    }

    Scaffold(
        containerColor = ReelBrakeColors.BgCanvas,
        bottomBar = {
            NavigationBar(
                containerColor = Color(0xFF101512),
                tonalElevation = 0.dp
            ) {
                val navColors = NavigationBarItemDefaults.colors(
                    selectedIconColor = ReelBrakeColors.Sage,
                    selectedTextColor = ReelBrakeColors.Sage,
                    indicatorColor = ReelBrakeColors.SageDim,
                    unselectedIconColor = ReelBrakeColors.TextMuted,
                    unselectedTextColor = ReelBrakeColors.TextMuted
                )
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.Home, contentDescription = "Overview") },
                    label = { Text("Overview", fontSize = 11.sp) },
                    colors = navColors
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = "Rules") },
                    label = { Text("Rules", fontSize = 11.sp) },
                    colors = navColors
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.Refresh, contentDescription = "Updates & Share") },
                    label = {
                        Text(
                            text = if (availableUpdate != null) "Update •" else "Updates",
                            fontSize = 11.sp
                        )
                    },
                    colors = navColors
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> OverviewScreen(
                    snapshot = snapshot,
                    guardStatus = guardStatus,
                    ignoringBatteryOptimizations = ignoringBatteryOpt,
                    isXiaomiDevice = isXiaomiDevice,
                    availableUpdate = availableUpdate,
                    onToggleGuard = { enabled ->
                        repo.updateSettings { it.copy(enabled = enabled) }
                    },
                    onLockNow = { repo.lockNow() },
                    onOpenAppInfo = {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${context.packageName}")
                        )
                        context.startActivity(intent)
                    },
                    onOpenAccessibilitySettings = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onOpenBatterySettings = {
                        ReelBrakeAccessibilityService.openBatteryOptimizationSettings(context)
                    },
                    onOpenXiaomiAutostart = {
                        ReelBrakeAccessibilityService.openXiaomiAutostartSettings(context)
                    },
                    onOpenUpdatesTab = { selectedTab = 2 }
                )

                1 -> RulesScreen(
                    settings = snapshot.settings,
                    onSaveSettings = { updated -> repo.updateSettings { updated } }
                )

                2 -> UpdatesAndShareScreen(
                    autoUpdateChecks = snapshot.settings.autoUpdateChecks,
                    notificationsGranted = notificationsGranted,
                    checkingUpdates = checkingUpdates,
                    statusMessage = updateStatusMessage,
                    availableUpdate = availableUpdate,
                    downloadProgress = downloadProgress,
                    onToggleAutoUpdates = { enabled ->
                        repo.updateSettings { it.copy(autoUpdateChecks = enabled) }
                    },
                    onRequestNotificationPermission = onRequestNotificationPermission,
                    onCheckUpdatesNow = { runUpdateCheck(silent = false) },
                    onDownloadAndInstall = { release ->
                        val url = release.apkDownloadUrl
                        if (url.isNullOrBlank()) {
                            val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl))
                            context.startActivity(browserIntent)
                        } else {
                            scope.launch {
                                downloadProgress = 0
                                updateStatusMessage = "Downloading ${release.tagName}…"
                                try {
                                    val apkFile = GitHubUpdateManager.downloadApk(context, url) { pct ->
                                        downloadProgress = pct
                                    }
                                    downloadProgress = null
                                    val launched = GitHubUpdateManager.launchApkInstaller(context, apkFile)
                                    updateStatusMessage = if (launched) {
                                        "Installer opened for ${release.tagName}."
                                    } else {
                                        "Allow 'Install unknown apps' for ReelBrake, then tap Download & Install again."
                                    }
                                } catch (e: Exception) {
                                    downloadProgress = null
                                    updateStatusMessage = "Download failed: ${e.localizedMessage ?: "error"}"
                                }
                            }
                        }
                    },
                    onOpenReleasesBrowser = {
                        val url = GitHubUpdateManager.latestReleaseWebUrl()
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    },
                    onShareWithFriend = {
                        val url = GitHubUpdateManager.latestReleaseWebUrl()
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "ReelBrake — Stop Instagram Reels Doomscrolling")
                            putExtra(
                                Intent.EXTRA_TEXT,
                                "Try ReelBrake for Android — it stops Instagram Reels doomscrolling while keeping DMs open. Download the latest APK for free here: $url"
                            )
                        }
                        context.startActivity(Intent.createChooser(shareIntent, "Share ReelBrake"))
                    }
                )
            }
        }
    }
}
