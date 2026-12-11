package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.service.BixbyWakeWordService
import com.example.ui.screens.AssistantScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.BixbyBlack
import com.example.ui.theme.BixbyCyan
import com.example.ui.theme.BixbyMutedSlate
import com.example.ui.theme.BixbyObsidian
import com.example.ui.theme.BixbySurfaceElevated
import com.example.ui.theme.BixbyTheme
import com.example.ui.viewmodel.BixbyViewModel

const val ROUTE_ASSISTANT = "assistant"
const val ROUTE_HISTORY = "history"
const val ROUTE_SETTINGS = "settings"

private data class BixbyNavDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val bixbyDestinations = listOf(
    BixbyNavDestination(
        route = ROUTE_ASSISTANT,
        labelRes = R.string.nav_assistant,
        selectedIcon = Icons.Filled.GraphicEq,
        unselectedIcon = Icons.Outlined.GraphicEq
    ),
    BixbyNavDestination(
        route = ROUTE_HISTORY,
        labelRes = R.string.nav_history,
        selectedIcon = Icons.Filled.History,
        unselectedIcon = Icons.Outlined.History
    ),
    BixbyNavDestination(
        route = ROUTE_SETTINGS,
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings
    )
)

class MainActivity : ComponentActivity() {

    private val viewModel: BixbyViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before any UI or Firebase calls.
        configureAppCheck(this, intent)

        enableEdgeToEdge()

        val initialCommand = intent?.getStringExtra(BixbyWakeWordService.EXTRA_PENDING_COMMAND)

        setContent {
            BixbyTheme {
                BixbyAppRoot(
                    viewModel = viewModel,
                    initialPendingCommand = initialCommand
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val pending = intent.getStringExtra(BixbyWakeWordService.EXTRA_PENDING_COMMAND)
        if (!pending.isNullOrBlank()) {
            viewModel.handlePendingIntentCommand(pending)
        }
    }
}

@Composable
private fun BixbyAppRoot(
    viewModel: BixbyViewModel,
    initialPendingCommand: String?
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val navController = rememberNavController()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onMicPermissionResult(granted)
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.refreshSystemStatuses()
    }

    val modelPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importWakeWordModels(uris)
        }
    }

    // Request microphone permission cleanly on first launch if not granted
    LaunchedEffect(Unit) {
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
        if (!initialPendingCommand.isNullOrBlank()) {
            viewModel.handlePendingIntentCommand(initialPendingCommand)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.onUiForegroundChanged(true)
                Lifecycle.Event.ON_PAUSE -> viewModel.onUiForegroundChanged(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: ROUTE_ASSISTANT
    val isExpandedWidth = LocalConfiguration.current.screenWidthDp >= 840

    val navigateTo: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        containerColor = BixbyBlack,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (!isExpandedWidth) {
                NavigationBar(
                    containerColor = BixbyObsidian,
                    contentColor = BixbyCyan
                ) {
                    bixbyDestinations.forEach { dest ->
                        val selected = currentRoute == dest.route
                        val label = stringResource(dest.labelRes)
                        NavigationBarItem(
                            selected = selected,
                            onClick = { navigateTo(dest.route) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                    contentDescription = label
                                )
                            },
                            label = { Text(label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = BixbyBlack,
                                selectedTextColor = BixbyCyan,
                                indicatorColor = BixbyCyan,
                                unselectedIconColor = BixbyMutedSlate,
                                unselectedTextColor = BixbyMutedSlate
                            ),
                            modifier = Modifier.testTag("nav_${dest.route}")
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isExpandedWidth) {
                NavigationRail(
                    containerColor = BixbyObsidian
                ) {
                    bixbyDestinations.forEach { dest ->
                        val selected = currentRoute == dest.route
                        val label = stringResource(dest.labelRes)
                        NavigationRailItem(
                            selected = selected,
                            onClick = { navigateTo(dest.route) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                    contentDescription = label
                                )
                            },
                            label = { Text(label) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = BixbyBlack,
                                selectedTextColor = BixbyCyan,
                                indicatorColor = BixbyCyan,
                                unselectedIconColor = BixbyMutedSlate,
                                unselectedTextColor = BixbyMutedSlate
                            ),
                            modifier = Modifier.testTag("rail_${dest.route}")
                        )
                    }
                }
            }

            Box(modifier = Modifier.fillMaxSize()) {
                NavHost(
                    navController = navController,
                    startDestination = ROUTE_ASSISTANT
                ) {
                    composable(ROUTE_ASSISTANT) {
                        AssistantScreen(
                            uiState = uiState,
                            messages = messages,
                            onOrbOrMicClick = {
                                if (!uiState.hasMicPermission) {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                } else {
                                    viewModel.onOrbOrMicClicked()
                                }
                            },
                            onInterruptClick = { viewModel.interruptAssistant() },
                            onToggleLiveMode = { enabled ->
                                if (enabled && !uiState.hasMicPermission) {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                } else {
                                    viewModel.toggleLiveVoiceMode(enabled)
                                }
                            },
                            onToggleLanguage = { viewModel.setLanguage(it) },
                            onSubmitText = { viewModel.submitUserInput(it) },
                            onConfirmPending = { viewModel.confirmPendingAction() },
                            onCancelPending = { viewModel.cancelPendingAction() },
                            onDismissError = { viewModel.clearError() },
                            onRequestMicPermission = {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        )
                    }
                    composable(ROUTE_HISTORY) {
                        HistoryScreen(
                            messages = messages,
                            onClearHistory = { viewModel.clearHistory() }
                        )
                    }
                    composable(ROUTE_SETTINGS) {
                        SettingsScreen(
                            uiState = uiState,
                            onToggleWakeWord = { enabled ->
                                if (enabled && !uiState.hasMicPermission) {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                } else {
                                    viewModel.setWakeWordEnabled(enabled)
                                }
                            },
                            onToggleBackgroundService = { enabled ->
                                if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !uiState.hasNotificationPermission) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                if (enabled && !uiState.hasMicPermission) {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                } else {
                                    viewModel.setBackgroundServiceEnabled(enabled)
                                }
                            },
                            onSelectLanguage = { viewModel.setLanguage(it) },
                            onVoiceSpeedChange = { viewModel.setVoiceSpeed(it) },
                            onSelectVoice = { viewModel.setSelectedVoice(it) },
                            onToggleSpeakAloud = { viewModel.setSpeakResponsesAloud(it) },
                            onWakeThresholdChange = { viewModel.setWakeThreshold(it) },
                            onToggleVadGate = { viewModel.setVadGateEnabled(it) },
                            onImportWakeModels = {
                                modelPickerLauncher.launch(arrayOf("*/*"))
                            },
                            onClearWakeModels = { viewModel.clearImportedWakeWordModels() },
                            onTestVoice = { viewModel.testVoicePreview() },
                            onStopListeningImmediately = { viewModel.stopListeningImmediately() },
                            onRequestMicPermission = {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            onOpenAppSettings = { viewModel.openAppPermissionSettings(context) },
                            onOpenBatterySettings = { viewModel.openBatteryOptimizationSettings(context) }
                        )
                    }
                }
            }
        }
    }
}
