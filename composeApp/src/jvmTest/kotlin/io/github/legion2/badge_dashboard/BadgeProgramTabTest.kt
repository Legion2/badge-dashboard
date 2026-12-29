package io.github.legion2.badge_dashboard

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.legion2.badge_dashboard.wasm.encodeProgram
import io.github.legion2.badge_dashboard.wasm.recordings
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class, ExperimentalStdlibApi::class)
class BadgeProgramTabTest {
    private fun androidx.compose.ui.test.ComposeUiTest.showTab(initial: String = "") =
        setContent {
            var program by remember { mutableStateOf(initial) }
            MaterialTheme { BadgeProgramTab(program = program, onProgramChange = { program = it }) }
        }

    private fun androidx.compose.ui.test.ComposeUiTest.awaitText(text: String) {
        waitUntil(timeoutMillis = 5_000) { onAllNodes(androidx.compose.ui.test.hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(text, substring = true).assertIsDisplayed()
    }

    @Test
    fun reportsOnAnExampleChosenByButton() =
        runComposeUiTest {
            showTab()
            awaitText("No program set")
            onNodeWithText("Life").performClick()
            awaitText("Runs on the badge at 5")
            awaitText("Frames over 25 ms slow the animation down")
            awaitText("may not fit the badge's memory")
        }

    @Test
    fun explainsWhyAProgramFails() =
        runComposeUiTest {
            showTab(encodeProgram(recordings.getValue("hostile_loop").wasm.hexToByteArray()))
            awaitText("a frame used all its fuel")
        }

    @Test
    fun saysWhenTheTextIsNotAProgram() =
        runComposeUiTest {
            showTab("hello")
            awaitText("This is not Base64 text")
        }

    @Test
    fun saysWhenTheTextIsNotAModule() =
        runComposeUiTest {
            showTab("aGVsbG8=")
            awaitText("The badge rejects this program: not a WebAssembly module")
        }
}
