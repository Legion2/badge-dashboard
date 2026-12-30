package io.github.legion2.badge_dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.sp
import io.github.legion2.badge_dashboard.ai.Activity
import io.github.legion2.badge_dashboard.ai.AgentEnd
import io.github.legion2.badge_dashboard.ai.AssistantSession
import io.github.legion2.badge_dashboard.ai.CheckSummary
import io.github.legion2.badge_dashboard.ai.Evaluation
import io.github.legion2.badge_dashboard.ai.KeptFrame
import io.github.legion2.badge_dashboard.ai.ProgramAssistant
import io.github.legion2.badge_dashboard.ai.TimelineEntry
import io.github.legion2.badge_dashboard.ai.TurnKind
import io.github.legion2.badge_dashboard.ai.asText
import io.github.legion2.badge_dashboard.ai.inWords
import io.github.legion2.badge_dashboard.ai.knownProblem
import io.github.legion2.badge_dashboard.data.FullScreenBitMap

private fun KeptFrame.toBitMap(): FullScreenBitMap {
    val columns = toColumns()
    return FullScreenBitMap(UByteArray(columns.size * 2) { (columns[it / 2] ushr (8 * (it % 2))).toUByte() })
}

private val MONO = FontFamily.Monospace

/** Text that is shown as it was written, such as a program or a change to one. */
@Composable
private fun Verbatim(text: String) {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .horizontalScroll(rememberScrollState())
                .padding(8.dp),
    ) {
        Text(text.trimEnd(), fontFamily = MONO, fontSize = 11.sp, lineHeight = 15.sp)
    }
}

/** What the check made of a draft: one line when closed, everything with the frames when open. */
@Composable
private fun CheckLines(
    check: CheckSummary,
    open: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(top = 2.dp)) {
        Icon(
            if (check.ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
            contentDescription = if (check.ok) "Works" else "Does not work",
            tint = if (check.ok) colors.primary else colors.error,
            modifier = Modifier.padding(top = 1.dp).size(16.dp),
        )
        Text(
            if (open || !check.ok) check.lines.joinToString(" ") else check.lines.first() + " " + check.lines.last(),
            style = MaterialTheme.typography.bodySmall,
            color = if (check.ok) colors.onSurface else colors.error,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
    check.hints.forEach { hint ->
        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(top = 2.dp)) {
            Icon(Icons.Default.WarningAmber, contentDescription = "Looks odd", tint = colors.tertiary, modifier = Modifier.padding(top = 1.dp).size(16.dp))
            Text(hint, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 6.dp))
        }
    }
    if (open && check.frames.isNotEmpty()) {
        Text("What the model saw of it:", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp)) {
            check.frames.forEach { frame ->
                Column {
                    Display(frame.toBitMap(), modifier = Modifier.width(132.dp))
                    Text("${frame.timeMillis / 100 / 10.0} s", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun EntryRow(
    icon: ImageVector?,
    tint: Color,
    expandable: Boolean,
    open: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth().then(if (expandable) Modifier.clickable(onClick = onToggle) else Modifier).padding(vertical = 5.dp),
    ) {
        Box(modifier = Modifier.width(24.dp).padding(top = 1.dp)) { icon?.let { Icon(it, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp)) } }
        Column(modifier = Modifier.weight(1f)) { content() }
        if (expandable) {
            Icon(
                if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (open) "Hide details" else "Show details",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun Entry(
    entry: TimelineEntry,
    open: Boolean,
    onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    when (entry) {
        is TimelineEntry.Request ->
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.secondaryContainer)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(
                    when (entry.kind) {
                        TurnKind.REQUEST -> "You asked"
                        TurnKind.FEEDBACK -> "You said"
                        TurnKind.FIX -> "You asked to fix"
                        TurnKind.RETRY -> "You asked to start over"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSecondaryContainer,
                )
                Text(entry.text, style = MaterialTheme.typography.bodyMedium, color = colors.onSecondaryContainer)
            }
        is TimelineEntry.Reasoning ->
            EntryRow(Icons.Default.Psychology, colors.onSurfaceVariant, true, open, onToggle) {
                Text("Thought about it", style = small, color = colors.onSurfaceVariant)
                if (open) Text(entry.text, style = small, fontStyle = FontStyle.Italic, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        is TimelineEntry.Said -> Text(entry.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 24.dp, top = 5.dp, bottom = 5.dp))
        is TimelineEntry.Tool ->
            EntryRow(Icons.Default.Build, colors.onSurfaceVariant, entry.detail.isNotEmpty() || entry.check != null, open, onToggle) {
                Text(entry.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                entry.error?.let { Text(it, style = small, color = colors.error) }
                entry.check?.let { CheckLines(it, open) }
                if (open && entry.detail.isNotEmpty()) Verbatim(entry.detail)
            }
        is TimelineEntry.Note ->
            EntryRow(Icons.Default.Info, colors.onSurfaceVariant, entry.detail.isNotEmpty(), open, onToggle) {
                Text(entry.text, style = small, color = colors.onSurfaceVariant)
                if (open && entry.detail.isNotEmpty()) {
                    Text("The model was told:", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                    Verbatim(entry.detail)
                }
            }
        is TimelineEntry.Ended -> {
            val good = entry.end == AgentEnd.FINISHED && entry.passed
            EntryRow(if (good) Icons.Default.Flag else Icons.Default.ErrorOutline, if (good) colors.primary else colors.error, false, false, {}) {
                Text(
                    entry.end.inWords() + if (entry.passed) ", the program works" else ", the program does not work",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = if (good) colors.onSurface else colors.error,
                )
                // What a model that finished said is already above
                if (entry.end != AgentEnd.FINISHED) Text(entry.message, style = small)
                if (entry.steps > 0) {
                    Text(
                        "${entry.steps} steps, ${entry.inputTokens + entry.outputTokens} tokens, ${entry.seconds} s",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
        }
    }
}

private fun Activity.inWords(): String =
    when (kind) {
        Activity.Kind.WAITING -> "Waiting for the model..."
        Activity.Kind.THINKING -> "The model is thinking..."
        Activity.Kind.ANSWERING -> "The model is answering..."
        Activity.Kind.WRITING -> "The model is writing the program, $characters characters so far..."
    }

/**
 * The conversation with the assistant about the open program: what was asked, every step the model took
 * with its result, and what to do next.
 *
 * @param source the program as it is in the editor
 * @param evaluation what the check makes of [source]
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AssistantSection(
    source: String,
    evaluation: Evaluation?,
    session: AssistantSession,
    assistant: ProgramAssistant,
) {
    val hasKey by assistant.hasKey.collectAsState()
    val state by session.state.collectAsState()
    var text by remember { mutableStateOf("") }
    val open = remember { mutableStateMapOf<Int, Boolean>() }
    val scroll = rememberScrollState()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    val entries = state.entries
    val problem = evaluation?.takeIf { it.source == source }?.knownProblem()

    // The newest step stays in view while the model works
    LaunchedEffect(entries.size, state.activity?.kind, state.activity?.characters, state.queued.size) { scroll.scrollTo(scroll.maxValue) }

    Card(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Write it with AI", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (entries.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(state.runs.plus(listOfNotNull(state.current.takeIf { it.isNotEmpty() }?.let { io.github.legion2.badge_dashboard.ai.RunRecord(assistant.modelId(), it) })).asText(source)))
                            copied = true
                        },
                    ) { Text(if (copied) "Copied" else "Copy log") }
                }
            }
            if (!hasKey) {
                Text(
                    "Describe an animation and let a model write the program. This needs your own OpenRouter API key: add it in the settings of the Dashboard tab.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                return@Column
            }

            if (entries.isNotEmpty() || state.running) {
                Column(modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(scroll).testTag("timeline")) {
                    entries.forEachIndexed { index, entry -> Entry(entry, open[index] == true) { open[index] = open[index] != true } }
                    state.activity?.takeIf { state.running }?.let { activity ->
                        Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 6.dp)) {
                            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.padding(top = 2.dp).size(16.dp))
                            Column(modifier = Modifier.padding(start = 8.dp)) {
                                Text(activity.inWords(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                // Always three lines high, showing the end of the text, so that nothing below moves while it grows
                                val lines = with(LocalDensity.current) { (MaterialTheme.typography.bodySmall.lineHeight * 3).toDp() }
                                Box(modifier = Modifier.fillMaxWidth().height(lines).clipToBounds()) {
                                    Text(
                                        activity.text.takeLast(600).trimEnd(),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontStyle = if (activity.kind == Activity.Kind.THINKING) FontStyle.Italic else FontStyle.Normal,
                                        modifier = Modifier.wrapContentHeight(align = Alignment.Bottom, unbounded = true),
                                    )
                                }
                            }
                        }
                    }
                    state.queued.forEach { queued ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "For the model's next step: $queued",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = session::unqueue) { Icon(Icons.Default.Close, contentDescription = "Take it back", modifier = Modifier.size(18.dp)) }
                        }
                    }
                }
                state.usage?.takeIf { state.running }?.let {
                    Text(
                        "${it.steps} steps, ${it.inputTokens + it.outputTokens} tokens so far",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }

            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text(if (entries.isEmpty()) "A ball bouncing off the edges" else "The snake does not move, or: make it slower") },
                label = {
                    Text(
                        when {
                            state.running -> "Tell the model something for its next step"
                            entries.isEmpty() -> "What should the badge show?"
                            else -> "What is wrong, or what should change?"
                        },
                    )
                },
                maxLines = 4,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                Button(
                    enabled = text.isNotBlank(),
                    onClick = {
                        session.send(if (entries.isEmpty()) TurnKind.REQUEST else TurnKind.FEEDBACK, text.trim(), source)
                        text = ""
                        copied = false
                    },
                ) {
                    Text(
                        when {
                            state.running -> "Tell the model"
                            entries.isEmpty() -> "Generate"
                            else -> "Send"
                        },
                    )
                }
                if (state.running) {
                    OutlinedButton(onClick = session::stop) { Text("Stop") }
                } else {
                    problem?.let {
                        OutlinedButton(onClick = { session.send(TurnKind.FIX, it, source) }) { Text("Fix this") }
                    }
                    state.firstRequest?.let { first ->
                        OutlinedButton(onClick = { session.send(TurnKind.RETRY, first, source) }) { Text("Start over") }
                    }
                    if (state.undo.isNotEmpty()) TextButton(onClick = session::undo) { Text("Undo AI change") }
                    if (state.runs.isNotEmpty()) TextButton(onClick = session::forget) { Text("New conversation") }
                }
            }
            problem?.takeIf { !state.running }?.let {
                Text(
                    "Fix this hands the problem to the model: $it",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Text(
                "Your words, the program and its test results go to OpenRouter. The model only changes the program in this editor. " +
                    "Nothing reaches the badge until you press Run on badge or Stream from app.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}
