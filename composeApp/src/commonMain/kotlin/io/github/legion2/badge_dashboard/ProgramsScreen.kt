package io.github.legion2.badge_dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.legion2.badge_dashboard.ai.AgentEvent
import io.github.legion2.badge_dashboard.ai.Evaluation
import io.github.legion2.badge_dashboard.ai.ProgramAssistant
import io.github.legion2.badge_dashboard.ai.SampleFrame
import io.github.legion2.badge_dashboard.ai.evaluate
import io.github.legion2.badge_dashboard.dashboard.simulateOnBadge
import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import io.github.legion2.badge_dashboard.data.Program
import io.github.legion2.badge_dashboard.data.ProgramLibrary
import io.github.legion2.badge_dashboard.data.StreamManager
import io.github.legion2.badge_dashboard.data.UploadResult
import io.github.legion2.badge_dashboard.wasm.ProgramReport
import io.github.legion2.badge_dashboard.wasm.ProgramStatus
import io.github.legion2.badge_dashboard.wasm.RamFit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import kotlin.math.roundToInt

private fun Double.oneDecimal() = ((this * 10).roundToInt() / 10.0).toString()

/** What the badge would make of a program, in the words of someone who wants to fix it. */
internal fun ProgramReport.lines(): List<String> =
    listOfNotNull(
        when (status) {
            ProgramStatus.OK -> "Runs on the badge at ${framesPerSecond.oneDecimal()} frames per second."
            ProgramStatus.REJECTED -> "The badge rejects this program: $message."
            ProgramStatus.TRAPPED -> "Fails after ${failedAtMillis ?: 0} ms: $message."
            ProgramStatus.OUT_OF_FUEL -> "Stopped after ${failedAtMillis ?: 0} ms: a frame used all its fuel."
        },
        "Slowest frame about ${slowestFrameMillis.oneDecimal()} ms, using $highestGas of 1000 fuel."
            .takeIf { status != ProgramStatus.REJECTED },
        "Frames over 25 ms slow the animation down.".takeIf { status == ProgramStatus.OK && slowestFrameMillis > 25 },
        when (ramFit) {
            RamFit.FITS -> "$moduleBytes bytes, fits the badge's memory."
            RamFit.MAY_NOT_FIT -> "At $moduleBytes bytes it may not fit the badge's memory. Only the badge can tell."
            RamFit.TOO_LARGE -> "At $moduleBytes bytes it is too large for the badge's memory."
        },
    )

/** What to tell about a program text: where it does not compile, or what the badge makes of it. */
internal fun Evaluation.lines(): List<String> =
    when {
        problem != null -> listOf("Line ${position?.line}, column ${position?.column}: $problem.")
        report == null -> emptyList()
        else -> report.lines().mapIndexed { index, line -> if (index == 0 && position != null) "$line (line ${position.line}, column ${position.column})" else line }
    }

private fun SampleFrame.toBitMap() = FullScreenBitMap(UByteArray(columns.size * 2) { (columns[it / 2] ushr (8 * (it % 2))).toUByte() })

@Composable
private fun Display(
    bitmap: FullScreenBitMap?,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.aspectRatio(44f / 11f).clip(RoundedCornerShape(6.dp)).background(Color.Black)) {
        bitmap?.let { DashboardPreview(bitmap = it, modifier = Modifier.fillMaxSize()) }
    }
}

/** The programs of the user and the examples, and the editor of the one that is open. */
@Composable
fun ProgramsScreen(
    library: ProgramLibrary = koinInject(),
    streamManager: StreamManager = koinInject(),
    assistant: ProgramAssistant = koinInject(),
) {
    val scope = rememberCoroutineScope()
    val programs by library.all.collectAsState(emptyList())
    val selectedId by library.selectedId.collectAsState("")
    var openId by remember { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val open = programs.find { it.id == openId }

    fun delete(program: Program) {
        val index = programs.filterNot { it.builtIn }.indexOf(program)
        openId = null
        scope.launch {
            library.delete(program.id)
            val answer = snackbar.showSnackbar("Deleted \"${program.name}\"", actionLabel = "Undo", duration = SnackbarDuration.Long)
            if (answer == SnackbarResult.ActionPerformed) library.restore(program, index)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (open == null) {
                ExtendedFloatingActionButton(
                    onClick = { scope.launch { openId = library.create().id } },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("New program") },
                )
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            if (open == null) {
                ProgramList(
                    programs = programs,
                    selectedId = selectedId,
                    onOpen = { openId = it.id },
                    onDuplicate = { scope.launch { openId = library.duplicate(it).id } },
                    onDelete = ::delete,
                )
            } else {
                ProgramEditor(
                    program = open,
                    isOnDashboard = open.id == selectedId,
                    library = library,
                    streamManager = streamManager,
                    assistant = assistant,
                    onBack = { openId = null },
                    onDuplicate = { source -> scope.launch { openId = library.duplicate(open.copy(source = source)).id } },
                    onDelete = { delete(open) },
                )
            }
        }
    }
}

@Composable
private fun ProgramList(
    programs: List<Program>,
    selectedId: String,
    onOpen: (Program) -> Unit,
    onDuplicate: (Program) -> Unit,
    onDelete: (Program) -> Unit,
) {
    val own = programs.filterNot { it.builtIn }
    LazyColumn(modifier = Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text("Programs", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 16.dp))
            Text(
                "Small animations that run on the badge itself, without the phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 16.dp),
            )
            Text("Your programs", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
        }
        if (own.isEmpty()) {
            item {
                Text(
                    "None yet. Start a new one, or copy an example and change it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
        }
        items(own, key = { it.id }) { ProgramRow(it, it.id == selectedId, onOpen, onDuplicate, onDelete) }
        item { Text("Examples", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)) }
        items(programs.filter { it.builtIn }, key = { it.id }) { ProgramRow(it, it.id == selectedId, onOpen, onDuplicate, onDelete) }
        item { Spacer(Modifier.padding(bottom = 88.dp)) }
    }
}

@Composable
private fun ProgramRow(
    program: Program,
    isOnDashboard: Boolean,
    onOpen: (Program) -> Unit,
    onDuplicate: (Program) -> Unit,
    onDelete: (Program) -> Unit,
) {
    val evaluation by produceState<Evaluation?>(null, program.source) {
        value = withContext(Dispatchers.Default) { evaluate(program.source, sampleTimes = listOf(300, 900, 1500, 2100), checkMillis = 2500) }
    }
    Card(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable { onOpen(program) }) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)) {
            // The liveliest of a few frames stands for the program
            Display(evaluation?.samples?.maxByOrNull { it.lit }?.toBitMap(), modifier = Modifier.width(112.dp))
            Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(program.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val problem = evaluation?.takeIf { !it.passed }
                Text(
                    when {
                        problem != null -> if (problem.problem != null) "Does not compile" else "Does not run on the badge"
                        isOnDashboard -> "Shown by the Badge Program dashboard"
                        program.description.isNotEmpty() -> program.description
                        else -> evaluation?.report?.let { "${it.moduleBytes} bytes" }.orEmpty()
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { onDuplicate(program) }) { Icon(Icons.Default.ContentCopy, contentDescription = "Copy ${program.name}") }
            if (!program.builtIn) {
                IconButton(onClick = { onDelete(program) }) { Icon(Icons.Default.Delete, contentDescription = "Delete ${program.name}") }
            }
        }
    }
}

@Composable
private fun ProgramEditor(
    program: Program,
    isOnDashboard: Boolean,
    library: ProgramLibrary,
    streamManager: StreamManager,
    assistant: ProgramAssistant,
    onBack: () -> Unit,
    onDuplicate: (String) -> Unit,
    onDelete: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var source by remember(program.id) { mutableStateOf(program.source) }
    var name by remember(program.id) { mutableStateOf(program.name) }

    // Typing is saved after a short pause, and at the latest when the editor is left
    LaunchedEffect(program.id, source, name) {
        if (program.builtIn) return@LaunchedEffect
        delay(300)
        library.setSource(program.id, source)
        if (name.isNotBlank()) library.rename(program.id, name.trim())
    }

    fun leave() {
        if (!program.builtIn) {
            val text = source
            scope.launch(NonCancellable) { library.setSource(program.id, text) }
        }
        onBack()
    }

    val evaluation by produceState<Evaluation?>(null, source) {
        delay(150)
        value = withContext(Dispatchers.Default) { evaluate(source) }
    }
    val wasm = evaluation?.compiled?.wasm
    val frame by remember(wasm) { wasm?.let { simulateOnBadge(it) } ?: kotlinx.coroutines.flow.flowOf(null) }.collectAsState(null)

    Column(modifier = Modifier.widthIn(max = 720.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            IconButton(onClick = ::leave) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to the programs") }
            if (program.builtIn) {
                Text(program.name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f).padding(start = 8.dp))
            } else {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("Name") },
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
            }
            IconButton(onClick = { onDuplicate(source) }) { Icon(Icons.Default.ContentCopy, contentDescription = "Copy this program") }
            if (!program.builtIn) {
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "Delete this program") }
            }
        }

        Display(frame, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        Column(modifier = Modifier.padding(top = 8.dp).heightIn(min = 64.dp)) {
            evaluation?.lines()?.forEachIndexed { index, line ->
                Text(
                    line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (index == 0 && evaluation?.passed != true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        SendSection(
            wasm = wasm.takeIf { evaluation?.passed == true },
            isOnDashboard = isOnDashboard,
            streamManager = streamManager,
            onShowOnDashboard = { scope.launch { library.select(program.id) } },
        )

        if (program.builtIn) {
            Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("Examples cannot be changed. Copy this one to edit it or to change it with AI.", modifier = Modifier.weight(1f))
                    TextButton(onClick = { onDuplicate(source) }) { Text("Copy to edit") }
                }
            }
        } else {
            AssistantSection(source = source, onSourceChange = { source = it }, assistant = assistant)
        }

        Text("Code", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
        OutlinedTextField(
            value = source,
            onValueChange = { source = it },
            readOnly = program.builtIn,
            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp).padding(bottom = 24.dp),
        )
    }
}

@Composable
private fun SendSection(
    wasm: ByteArray?,
    isOnDashboard: Boolean,
    streamManager: StreamManager,
    onShowOnDashboard: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val badges by streamManager.connectedTargets.collectAsState(emptyList())
    val paused by streamManager.paused.collectAsState()
    var progress by remember { mutableStateOf<Float?>(null) }
    var result by remember { mutableStateOf<UploadResult?>(null) }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
        Button(
            enabled = wasm != null && progress == null && badges.isNotEmpty(),
            onClick = {
                val program = wasm ?: return@Button
                result = null
                progress = 0f
                scope.launch {
                    result = streamManager.sendProgram(program) { progress = it }
                    progress = null
                }
            },
        ) { Text("Send to badge") }
        OutlinedButton(enabled = !isOnDashboard, onClick = onShowOnDashboard) {
            Text(if (isOnDashboard) "On the dashboard" else "Show on dashboard")
        }
    }
    progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
    val message =
        when (val it = result) {
            is UploadResult.Failed -> it.message
            UploadResult.Running -> "The badge is playing the program and keeps it when switched off."
            null ->
                when {
                    progress != null -> "Sending..."
                    badges.isEmpty() -> "No badge is connected. Select your badge in the settings of the Dashboard tab to send programs to it."
                    else -> null
                }
        }
    message?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = if (result is UploadResult.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
    if (paused) StreamPausedNotice(streamManager)
}

/** Says that no dashboard reaches the badge while it plays its own program, and offers to change that. */
@Composable
internal fun StreamPausedNotice(streamManager: StreamManager) {
    Card(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text(
                "Dashboards are not sent to the badge while it plays its program.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { streamManager.paused.value = false }) { Text("Resume") }
        }
    }
}

@Composable
private fun AssistantSection(
    source: String,
    onSourceChange: (String) -> Unit,
    assistant: ProgramAssistant,
) {
    val scope = rememberCoroutineScope()
    val hasKey by assistant.hasKey.collectAsState()
    var request by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    val steps = remember { mutableStateListOf<String>() }
    var usage by remember { mutableStateOf<AgentEvent.Usage?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var before by remember { mutableStateOf<String?>(null) }

    Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Write it with AI", style = MaterialTheme.typography.titleMedium)
            if (!hasKey) {
                Text(
                    "Describe an animation and let a model write the program. This needs your own OpenRouter API key: add it in the settings of the Dashboard tab.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                return@Column
            }
            OutlinedTextField(
                value = request,
                onValueChange = { request = it },
                enabled = job == null,
                placeholder = { Text("A ball bouncing off the edges, or: make it slower") },
                label = { Text("What should the badge show?") },
                maxLines = 4,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                if (job == null) {
                    Button(
                        enabled = request.isNotBlank(),
                        onClick = {
                            before = source
                            steps.clear()
                            usage = null
                            message = null
                            failed = false
                            job =
                                scope.launch {
                                    val outcome =
                                        assistant.generate(request.trim(), source) { event ->
                                            when (event) {
                                                is AgentEvent.Step -> steps += event.text
                                                is AgentEvent.Draft -> onSourceChange(event.evaluation.source)
                                                is AgentEvent.Usage -> usage = event
                                            }
                                        }
                                    onSourceChange(outcome.source)
                                    message = outcome.message
                                    failed = !outcome.passed
                                    job = null
                                }
                        },
                    ) { Text(if (before == null) "Generate" else "Generate again") }
                } else {
                    OutlinedButton(
                        onClick = {
                            job?.cancel()
                            job = null
                            message = "Stopped. The program is as far as the model got."
                        },
                    ) { Text("Stop") }
                }
                before?.takeIf { job == null && it != source }?.let { previous ->
                    TextButton(
                        onClick = {
                            onSourceChange(previous)
                            before = null
                            message = "Back to the program from before."
                            failed = false
                        },
                    ) { Text("Undo AI changes") }
                }
            }
            if (job != null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            steps.takeLast(4).forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
            usage?.let {
                Text(
                    "${it.steps} steps, ${it.inputTokens + it.outputTokens} tokens",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            Text(
                "Your request, the program and its test results go to OpenRouter. Nothing is sent to the badge until you press Send to badge.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}
