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
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.foundation.layout.size
import androidx.compose.ui.platform.testTag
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
import io.github.legion2.badge_dashboard.ai.lines
import io.github.legion2.badge_dashboard.ai.Evaluation
import io.github.legion2.badge_dashboard.ai.ProgramAssistant
import io.github.legion2.badge_dashboard.ai.SampleFrame
import io.github.legion2.badge_dashboard.ai.evaluate
import io.github.legion2.badge_dashboard.dashboard.simulateOnBadge
import io.github.legion2.badge_dashboard.data.BadgeShows
import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import io.github.legion2.badge_dashboard.data.Relation
import io.github.legion2.badge_dashboard.data.crc32
import io.github.legion2.badge_dashboard.data.kept
import io.github.legion2.badge_dashboard.data.relation
import io.github.legion2.badge_dashboard.data.Program
import io.github.legion2.badge_dashboard.data.ProgramLibrary
import io.github.legion2.badge_dashboard.data.RunStore
import io.github.legion2.badge_dashboard.data.StreamManager
import io.github.legion2.badge_dashboard.data.UploadResult
import io.github.legion2.badge_dashboard.wasm.ProgramReport
import io.github.legion2.badge_dashboard.wasm.ProgramStatus
import io.github.legion2.badge_dashboard.wasm.RamFit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import kotlin.math.roundToInt

private fun SampleFrame.toBitMap() = FullScreenBitMap(UByteArray(columns.size * 2) { (columns[it / 2] ushr (8 * (it % 2))).toUByte() })

@Composable
internal fun Display(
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
    runs: RunStore = koinInject(),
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
            if (answer == SnackbarResult.ActionPerformed) {
                library.restore(program, index)
            } else {
                // What the assistant did to a program that is gone for good is not kept
                runs.forgetAllBut(library.all.first().map { it.id }.toSet())
                assistant.forgetMissingPrograms()
            }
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
                    streamManager = streamManager,
                    onOpen = { openId = it.id },
                    onDuplicate = { scope.launch { openId = library.duplicate(it).id } },
                    onDelete = ::delete,
                )
            } else {
                ProgramEditor(
                    program = open,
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
    streamManager: StreamManager,
    onOpen: (Program) -> Unit,
    onDuplicate: (Program) -> Unit,
    onDelete: (Program) -> Unit,
) {
    val own = programs.filterNot { it.builtIn }
    val shows by streamManager.shows.collectAsState(BadgeShows.NoBadgeChosen)
    val known by streamManager.knownPrograms.collectAsState(emptyList())

    /** Where the program is besides this list: on the badge itself, or in the stream. */
    fun place(program: Program): String? {
        val kept = shows.kept
        val streamed = (shows as? BadgeShows.Streaming)?.program != null && program.id == selectedId
        return when {
            streamed -> "Streaming from this app"
            kept?.id == program.id && known.firstOrNull { it.id == program.id }?.crc != kept.crc -> "On the badge, in an earlier version"
            kept?.id == program.id && shows is BadgeShows.Running -> "Running on the badge"
            kept?.id == program.id -> "On the badge"
            else -> null
        }
    }
    LazyColumn(modifier = Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text("Programs", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 16.dp))
            Text(
                "Small animations that run on the badge itself, without the phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            BadgeStatusCard(streamManager, modifier = Modifier.padding(bottom = 16.dp))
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
        items(own, key = { it.id }) { ProgramRow(it, place(it), onOpen, onDuplicate, onDelete) }
        item { Text("Examples", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)) }
        items(programs.filter { it.builtIn }, key = { it.id }) { ProgramRow(it, place(it), onOpen, onDuplicate, onDelete) }
        item { Spacer(Modifier.padding(bottom = 88.dp)) }
    }
}

@Composable
private fun ProgramRow(
    program: Program,
    place: String?,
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
                        program.description.isNotEmpty() -> program.description
                        else -> evaluation?.report?.let { "${it.moduleBytes} bytes" }.orEmpty()
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                place?.let {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                        Icon(
                            if (it.startsWith("Streaming")) Icons.Default.SettingsInputAntenna else Icons.Default.Memory,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp))
                    }
                }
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
    val session = remember(program.id) { assistant.session(program.id) }
    val assistantState by session.state.collectAsState()

    // What the assistant writes, and what an undo brings back, replaces the text in the editor
    LaunchedEffect(session) { session.drafts.collect { source = it } }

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
    // A draft that does not compile leaves the last one that did on the preview, and says so
    var lastGood by remember(program.id) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(wasm) { if (wasm != null) lastGood = wasm }
    val playing = wasm ?: lastGood
    var restarts by remember { mutableStateOf(0) }
    val frame by remember(playing, restarts) { playing?.let { simulateOnBadge(it) } ?: kotlinx.coroutines.flow.flowOf(null) }.collectAsState(null)

    Column(modifier = Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 16.dp)) {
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

        // The preview stays in view while the rest scrolls: the code, the assistant's steps, the keyboard
        Display(frame, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).testTag("preview"))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            PreviewOnlyLabel(
                when {
                    playing == null -> "Preview: nothing to play yet"
                    wasm == null -> "Preview of the last version that compiled, not on the badge"
                    assistantState.running -> "Preview of the model's draft, not on the badge"
                    else -> "Preview only, not on the badge"
                },
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { restarts++ }, enabled = playing != null) { Text("Restart") }
        }

        Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Column(modifier = Modifier.heightIn(min = 64.dp)) {
                evaluation?.lines()?.forEachIndexed { index, line ->
                    Text(
                        line,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (index == 0 && evaluation?.passed != true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
                evaluation?.hints?.forEach {
                    Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(top = 2.dp)) {
                        Icon(Icons.Default.WarningAmber, contentDescription = "Looks odd", tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(top = 2.dp).size(16.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }

            BadgeSection(
                program = program,
                source = source,
                wasm = wasm.takeIf { evaluation?.passed == true },
                library = library,
                streamManager = streamManager,
            )

            if (program.builtIn) {
                Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text("Examples cannot be changed. Copy this one to edit it or to change it with AI.", modifier = Modifier.weight(1f))
                        TextButton(onClick = { onDuplicate(source) }) { Text("Copy to edit") }
                    }
                }
            } else {
                AssistantSection(source = source, evaluation = evaluation, session = session, assistant = assistant)
            }

            Text("Code", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
            OutlinedTextField(
                value = source,
                onValueChange = { source = it },
                // While the model writes, two hands on one text would lose one of them
                readOnly = program.builtIn || assistantState.running,
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp).padding(bottom = 24.dp),
            )
        }
    }
}

/**
 * What the badge shows and how the open program gets there: stored on the badge to run by itself, or
 * streamed from the app as frames. Neither happens without a press here.
 */
@Composable
private fun BadgeSection(
    program: Program,
    source: String,
    wasm: ByteArray?,
    library: ProgramLibrary,
    streamManager: StreamManager,
) {
    val scope = rememberCoroutineScope()
    val shows by streamManager.shows.collectAsState(BadgeShows.NoBadgeChosen)
    val badges by streamManager.connectedTargets.collectAsState(emptyList())
    val paused by streamManager.paused.collectAsState()
    val selectedId by library.selectedId.collectAsState("")
    val shownSource by library.shownSource.collectAsState(null)
    var progress by remember { mutableStateOf<Float?>(null) }
    var result by remember { mutableStateOf<UploadResult?>(null) }

    val streamsThis = (shows as? BadgeShows.Streaming)?.program != null && selectedId == program.id
    val streamIsCurrent = streamsThis && shownSource == source
    val relation = relation(shows.kept, program.id, wasm?.let(::crc32))
    val extra =
        listOfNotNull(
            when {
                !streamsThis -> null
                streamIsCurrent -> "The stream shows this version."
                else -> "The stream still shows an earlier version of this program. Press Stream from app to update it."
            },
            when (relation) {
                Relation.THIS_VERSION -> if (shows is BadgeShows.Running) "That is this version." else "The badge keeps this version."
                Relation.OTHER_VERSION -> "The badge has an earlier version of this program than the editor. Press Run on badge to update it."
                Relation.OTHER_PROGRAM -> if (shows is BadgeShows.Streaming) null else "This program is not on the badge."
                Relation.NOTHING -> null
            },
        ).joinToString(" ").takeIf { it.isNotEmpty() }

    Text("On the badge", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
    BadgeStatus(shows, extra = extra)

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
        Button(
            enabled = wasm != null && progress == null && badges.isNotEmpty(),
            onClick = {
                val module = wasm ?: return@Button
                result = null
                progress = 0f
                scope.launch {
                    result = streamManager.sendProgram(module, program.copy(source = source)) { progress = it }
                    progress = null
                }
            },
        ) {
            Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("Run on badge", modifier = Modifier.padding(start = 6.dp))
        }
        OutlinedButton(
            enabled = wasm != null && progress == null && !(streamIsCurrent && !paused),
            onClick = {
                result = null
                scope.launch { streamManager.streamProgram(program.id, source) }
            },
        ) {
            Icon(Icons.Default.SettingsInputAntenna, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("Stream from app", modifier = Modifier.padding(start = 6.dp))
        }
    }
    progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
    val message =
        when (val it = result) {
            is UploadResult.Failed -> it.message
            UploadResult.Running -> "The badge has checked the program and keeps it when switched off. Dashboards are no longer streamed to it."
            null -> if (progress != null) "Sending..." else null
        }
    message?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = if (result is UploadResult.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
    Text(
        "Run on badge stores the program on the badge: it keeps running without the app and is as smooth as the badge can draw. " +
            "Stream from app plays it here and sends each frame over Bluetooth: it stops when the app or the connection does, and can skip frames. " +
            "Each replaces the other on the display.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp),
    )
}
