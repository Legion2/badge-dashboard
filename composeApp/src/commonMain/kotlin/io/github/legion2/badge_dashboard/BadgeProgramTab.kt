package io.github.legion2.badge_dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.legion2.badge_dashboard.wasm.ExamplePrograms
import io.github.legion2.badge_dashboard.wasm.ProgramReport
import io.github.legion2.badge_dashboard.wasm.ProgramStatus
import io.github.legion2.badge_dashboard.wasm.RamFit
import io.github.legion2.badge_dashboard.wasm.checkProgram
import io.github.legion2.badge_dashboard.wasm.decodeProgram
import io.github.legion2.badge_dashboard.wasm.encodeProgram
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
            RamFit.FITS -> null
            RamFit.MAY_NOT_FIT -> "At $moduleBytes bytes it may not fit the badge's memory."
            RamFit.TOO_LARGE -> "At $moduleBytes bytes it is too large for the badge's memory."
        },
    )

@Composable
internal fun BadgeProgramTab(
    program: String,
    onProgramChange: (String) -> Unit,
) {
    val report by produceState<List<String>>(emptyList(), program) {
        value =
            when {
                program.isBlank() -> listOf("No program set. The Badge Program dashboard shows the Ripple example.")
                else ->
                    withContext(Dispatchers.Default) {
                        decodeProgram(program)?.let { checkProgram(it).lines() } ?: listOf("This is not Base64 text.")
                    }
            }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text("WebAssembly module (Base64):", modifier = Modifier.padding(bottom = 4.dp))
        TextField(
            value = program,
            onValueChange = onProgramChange,
            placeholder = { Text("Paste the output of: base64 < program.wasm") },
            maxLines = 4,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 8.dp),
        ) {
            listOf(
                "Ripple" to ExamplePrograms.ripple,
                "Life" to ExamplePrograms.life,
                "Rain" to ExamplePrograms.rain,
            ).forEach { (name, wasm) ->
                OutlinedButton(onClick = { onProgramChange(encodeProgram(wasm)) }) { Text(name) }
            }
        }
        report.forEach {
            Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        }
        Text(
            "Select the Badge Program dashboard to watch it at the badge's speed.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
