package io.github.legion2.badge_dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.text.input.PasswordVisualTransformation
import io.github.legion2.badge_dashboard.ai.DEFAULT_MODEL
import io.github.legion2.badge_dashboard.ai.ProgramAssistant
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.legion2.badge_dashboard.data.AudioInput
import io.github.legion2.badge_dashboard.data.BLE
import io.github.legion2.badge_dashboard.data.DashboardManager
import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import io.github.legion2.badge_dashboard.data.StreamManager
import io.github.legion2.badge_dashboard.service.Service
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.ui.tooling.preview.Preview
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Preview
fun App(
    ble: BLE = koinInject(),
    streamManager: StreamManager = koinInject(),
    dashboardManager: DashboardManager = koinInject(),
    service: Service = koinInject(),
    audioInput: AudioInput = koinInject(),
) {
    val coroutineScope =
        rememberCoroutineScope {
            Dispatchers.Default
        }
    val isScanning by ble.isScanning.collectAsState(false)
    val peripherals by ble.peripherals.collectAsState(emptySet())
    val targets by streamManager.targets.collectAsState(emptySet())
    val activeDashboardName by dashboardManager.activeDashboardName.collectAsState("")
    val dashboardBitmap by dashboardManager.dashboard.collectAsState(initial = null)

    var text by remember { mutableStateOf("Hello, World!") }
    val gitHubUser by dashboardManager.githubUser.collectAsState("")
    val grafanaPanelUrl by dashboardManager.grafanaPanelUrl.collectAsState("")
    val grafanaPanelName by dashboardManager.grafanaPanelName.collectAsState("")
    var showPrograms by remember { mutableStateOf(false) }

    var showSettingsSheet by remember { mutableStateOf(false) }
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)

    LaunchedEffect(Unit) {
        ble.startScan()
        service.startService()
    }

    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(),
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
            floatingActionButton = {
                if (!showPrograms) {
                    FloatingActionButton(
                        onClick = { showSettingsSheet = true },
                    ) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                }
            },
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(
                        selected = !showPrograms,
                        onClick = { showPrograms = false },
                        icon = { Icon(Icons.Default.Dashboard, contentDescription = null) },
                        label = { Text("Dashboard") },
                    )
                    NavigationBarItem(
                        selected = showPrograms,
                        onClick = { showPrograms = true },
                        icon = { Icon(Icons.Default.Code, contentDescription = null) },
                        label = { Text("Programs") },
                    )
                }
            },
        ) { paddingValues ->
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                color = MaterialTheme.colorScheme.background,
            ) {
                if (showPrograms) {
                    ProgramsScreen()
                } else {
                // Main content - show dashboard preview and selection
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(16.dp),
                    ) {
                        Text(
                            "Active Dashboard",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        Text(
                            dashboardManager.dashboardDisplayNames[activeDashboardName] ?: activeDashboardName,
                            style = MaterialTheme.typography.headlineLarge,
                            modifier = Modifier.padding(bottom = 16.dp),
                        )

                        // Dashboard preview
                        dashboardBitmap?.let { bitmap ->
                            DashboardPreview(
                                bitmap = bitmap,
                                modifier = Modifier
                                    .fillMaxWidth(0.9f)
                                    .aspectRatio(44f / 11f),
                            )
                        }
                        PreviewOnlyLabel("Preview in the app. What the badge shows is said below.", modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))

                        // Dashboard selection
                        DashboardSelector(
                            activeDashboardName = activeDashboardName,
                            dashboards = dashboardManager.dashboards.keys.toList(),
                            dashboardDisplayNames = dashboardManager.dashboardDisplayNames,
                            onDashboardSelected = { dashboard ->
                                coroutineScope.launch {
                                    dashboardManager.setDashboardSelectionOverride(dashboard)
                                }
                            },
                            onClearSelection = {
                                coroutineScope.launch {
                                    dashboardManager.setDashboardSelectionOverride(null)
                                }
                            },
                        )
                        BadgeStatusCard(streamManager, modifier = Modifier.padding(top = 16.dp))
                    }
                }
                }
            }

            // Settings modal bottom sheet
            if (showSettingsSheet) {
                ModalBottomSheet(
                    onDismissRequest = { showSettingsSheet = false },
                    sheetState = sheetState,
                ) {
                    SettingsContent(
                        text = text,
                        onTextChange = { text = it },
                        gitHubUser = gitHubUser,
                        onGitHubUserChange = {
                            coroutineScope.launch {
                                dashboardManager.setGitHubUser(it)
                            }
                        },
                        grafanaPanelUrl = grafanaPanelUrl,
                        grafanaPanelName = grafanaPanelName,
                        onGrafanaPanelUrlChange = {
                            coroutineScope.launch {
                                dashboardManager.setGrafanaPanelUrl(it)
                            }
                        },
                        onGrafanaPanelNameChange = {
                            coroutineScope.launch {
                                dashboardManager.setGrafanaPanelName(it)
                            }
                        },
                        audioInput = audioInput,
                        isScanning = isScanning,
                        onStartScan = { ble.startScan() },
                        onStopScan = { ble.stopScan() },
                        peripherals = peripherals.sortedBy { it.name },
                        targets = targets,
                        onToggleStream = { uuid ->
                            coroutineScope.launch {
                                if (uuid in targets) {
                                    streamManager.setTargets(targets - uuid)
                                } else {
                                    streamManager.setTargets(targets + uuid)
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsContent(
    text: String,
    onTextChange: (String) -> Unit,
    gitHubUser: String,
    onGitHubUserChange: (String) -> Unit,
    grafanaPanelUrl: String,
    grafanaPanelName: String,
    onGrafanaPanelUrlChange: (String) -> Unit,
    onGrafanaPanelNameChange: (String) -> Unit,
    audioInput: AudioInput,
    isScanning: Boolean,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    peripherals: List<io.github.legion2.badge_dashboard.data.Peripheral>,
    targets: Set<String>,
    onToggleStream: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
    ) {
        // Text Configuration Section
        item {
            Text(
                "Text Configuration",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    TextTab(
                        text = text,
                        onTextChange = onTextChange,
                    )
                }
            }
        }

        // GitHub Configuration Section
        item {
            Text(
                "GitHub",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    GitHubTab(
                        gitHubUser = gitHubUser,
                        onGitHubUserChange = onGitHubUserChange,
                    )
                }
            }
        }

        // Grafana Configuration Section
        item {
            Text(
                "Grafana",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    GrafanaTab(
                        grafanaPanelUrl = grafanaPanelUrl,
                        grafanaPanelName = grafanaPanelName,
                        onGrafanaPanelUrlChange = onGrafanaPanelUrlChange,
                        onGrafanaPanelNameChange = onGrafanaPanelNameChange,
                    )
                }
            }
        }

        // The programs themselves have their own tab; this is the key for writing them with a model
        item {
            Text(
                "AI Assistant",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    AssistantSettings()
                }
            }
        }

        // Audio Configuration Section
        item {
            Text(
                "Audio",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    AudioConfigTab(audioInput = audioInput)
                }
            }
        }

        // Bluetooth Devices Section
        item {
            Text(
                "Bluetooth Devices",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    DevicesTab(
                        isScanning = isScanning,
                        onStartScan = onStartScan,
                        onStopScan = onStopScan,
                        peripherals = peripherals,
                        targets = targets,
                        onToggleStream = onToggleStream,
                    )
                }
            }
        }

        // Add bottom spacing for FAB
        item {
            Spacer(modifier = Modifier.height(80.dp))
        }
    }
}

@Composable
private fun AssistantSettings(assistant: ProgramAssistant = koinInject()) {
    val scope = rememberCoroutineScope()
    val hasKey by assistant.hasKey.collectAsState()
    val model by assistant.model.collectAsState(DEFAULT_MODEL)
    var key by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            "The Programs tab can write badge programs from a description. That uses a model at OpenRouter, with your own API key from openrouter.ai, and costs what OpenRouter charges for it.",
            style = MaterialTheme.typography.bodyMedium,
        )
        TextField(
            value = key,
            onValueChange = { key = it },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            label = { Text("OpenRouter API key") },
            placeholder = { Text(if (hasKey) "A key is stored. Enter another to replace it." else "Paste the key here") },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        Row(modifier = Modifier.padding(top = 8.dp)) {
            Button(
                enabled = key.isNotBlank(),
                onClick = {
                    val entered = key
                    key = ""
                    scope.launch { assistant.setKey(entered) }
                },
            ) { Text("Save key") }
            if (hasKey) {
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { scope.launch { assistant.setKey("") } }) { Text("Remove key") }
            }
        }
        Text(
            (if (hasKey) "A key is stored. " else "No key is stored. ") + assistant.keyProtection,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        // The name is stored once the field is left or Done is pressed, not on every keystroke
        var typed by remember { mutableStateOf(model) }
        var editing by remember { mutableStateOf(false) }
        fun store() {
            if (typed != model) scope.launch { assistant.setModel(typed) }
        }
        LaunchedEffect(model) { if (!editing) typed = model }
        TextField(
            value = typed,
            onValueChange = { typed = it },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { store() }),
            label = { Text("Model") },
            supportingText = { Text("The name of a model at OpenRouter that can call tools. Empty for $DEFAULT_MODEL.") },
            modifier =
                Modifier.fillMaxWidth().padding(top = 8.dp).onFocusChanged { state ->
                    if (editing && !state.isFocused) store()
                    editing = state.isFocused
                },
        )
    }
}

@Composable
private fun DashboardSelector(
    activeDashboardName: String,
    dashboards: List<String>,
    dashboardDisplayNames: Map<String, String>,
    onDashboardSelected: (String) -> Unit,
    onClearSelection: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Button(onClick = { expanded = !expanded }) {
            Text("Select Dashboard")
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                onClick = {
                    onClearSelection()
                    expanded = false
                },
                text = { Text("Auto (Cycle All)") },
            )
            dashboards.forEach { dashboard ->
                DropdownMenuItem(
                    onClick = {
                        onDashboardSelected(dashboard)
                        expanded = false
                    },
                    text = { Text(dashboardDisplayNames[dashboard] ?: dashboard) },
                )
            }
        }
    }
}

@Composable
private fun TextTab(
    text: String,
    onTextChange: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text("Custom Text:", modifier = Modifier.padding(bottom = 4.dp))
        TextField(
            value = text,
            onValueChange = onTextChange,
            placeholder = { Text("Enter custom text to display") },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun GitHubTab(
    gitHubUser: String,
    onGitHubUserChange: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text("Username:", modifier = Modifier.padding(bottom = 4.dp))
        TextField(
            value = gitHubUser,
            onValueChange = onGitHubUserChange,
            placeholder = { Text("Enter GitHub username") },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun GrafanaTab(
    grafanaPanelUrl: String,
    grafanaPanelName: String,
    onGrafanaPanelUrlChange: (String) -> Unit,
    onGrafanaPanelNameChange: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            Text("Panel URL:", modifier = Modifier.padding(bottom = 4.dp))
            TextField(
                value = grafanaPanelUrl,
                onValueChange = onGrafanaPanelUrlChange,
                placeholder = { Text("https://grafana.example.com/d/...") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
        Column(modifier = Modifier.fillMaxWidth()) {
            Text("Panel Name (for public dashboards):", modifier = Modifier.padding(bottom = 4.dp))
            TextField(
                value = grafanaPanelName,
                onValueChange = onGrafanaPanelNameChange,
                placeholder = { Text("Panel Title") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
    }
}

@Composable
private fun AudioConfigTab(audioInput: AudioInput) {
    var hasPermission by remember { mutableStateOf(audioInput.checkPermission()) }
    var audioStatus by remember { mutableStateOf(audioInput.getAudioStatus()) }
    var audioLevel by remember { mutableStateOf(0f) }

    LaunchedEffect(Unit) {
        audioInput.getAudioFlow().collect { samples ->
            // Calculate RMS (Root Mean Square) for audio level
            if (samples.isNotEmpty()) {
                val sumOfSquares =
                    samples.fold(0L) { acc, sample ->
                        acc + (sample.toLong() * sample.toLong())
                    }
                val rms = kotlin.math.sqrt(sumOfSquares.toDouble() / samples.size)
                audioLevel = (rms / Short.MAX_VALUE).toFloat()
            }
        }
    }

    val permissionLauncher = rememberPermissionLauncher { isGranted ->
        hasPermission = isGranted
        audioStatus = audioInput.getAudioStatus()
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Permission:", style = MaterialTheme.typography.bodyMedium)
            Text(
                if (hasPermission) "Granted" else "Not Granted",
                style = MaterialTheme.typography.bodyMedium,
                color = if (hasPermission) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }

        if (!hasPermission) {
            Button(
                onClick = { permissionLauncher() },
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            ) {
                Text("Request Microphone Permission")
            }

            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        "How to grant permission:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                    Text(
                        "1. Tap the button above to request permission\n2. If denied, go to Settings > Apps > Badge Dashboard > Permissions\n3. Enable Microphone permission",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                "Status:",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(end = 8.dp),
            )
            Text(
                audioStatus,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
        }

        if (hasPermission && audioLevel > 0) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Level:", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "${(audioLevel * 100).toInt()}%",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
expect fun rememberPermissionLauncher(onResult: (Boolean) -> Unit): () -> Unit

@Composable
internal fun DashboardPreview(
    bitmap: FullScreenBitMap,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val pixelWidth = size.width / 44f
        val pixelHeight = size.height / 11f

        // Decode and draw each pixel
        for (column in 0 until 44) {
            for (row in 0 until 11) {
                // Extract the pixel bit from the bitmap
                val byteIndex = column * 2 + (row / 8)
                val bitPosition = row % 8
                val isPixelOn = if (byteIndex < bitmap.bitmap.size) {
                    (bitmap.bitmap[byteIndex].toInt() and (1 shl bitPosition)) != 0
                } else {
                    false
                }

                // Draw the pixel in green if it's on
                if (isPixelOn) {
                    drawRect(
                        color = Color.Green,
                        topLeft = Offset(column * pixelWidth, row * pixelHeight),
                        size = Size(pixelWidth, pixelHeight),
                    )
                }
            }
        }
    }
}

@Composable
private fun DevicesTab(
    isScanning: Boolean,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    peripherals: List<io.github.legion2.badge_dashboard.data.Peripheral>,
    targets: Set<String>,
    onToggleStream: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Found: ${peripherals.size}",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (isScanning) {
                Button(onClick = onStopScan) {
                    Text("Stop Scan")
                }
            } else {
                Button(onClick = onStartScan) {
                    Text("Start Scan")
                }
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            peripherals.forEach { peripheral ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text(
                        peripheral.name.orEmpty().ifBlank { "Unknown Device" },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        peripheral.uuid,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (peripheral.isConnected) "Connected" else "Not Connected",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (peripheral.uuid in targets) {
                            Button(onClick = { onToggleStream(peripheral.uuid) }) {
                                Text("Stop Stream")
                            }
                        } else {
                            Button(onClick = { onToggleStream(peripheral.uuid) }) {
                                Text("Start Stream")
                            }
                        }
                    }
                }
                if (peripheral != peripherals.last()) {
                    HorizontalDivider()
                }
            }
        }
    }
}
