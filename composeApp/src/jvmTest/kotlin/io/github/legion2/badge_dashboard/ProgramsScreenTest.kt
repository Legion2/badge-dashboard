package io.github.legion2.badge_dashboard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import dev.bluefalcon.core.BlueFalconEngine
import io.github.legion2.badge_dashboard.ai.ProgramAssistant
import io.github.legion2.badge_dashboard.ai.ScriptedModel
import io.github.legion2.badge_dashboard.data.AudioInput
import io.github.legion2.badge_dashboard.data.BLE
import io.github.legion2.badge_dashboard.data.DashboardManager
import io.github.legion2.badge_dashboard.data.FakeBlueFalconEngine
import io.github.legion2.badge_dashboard.data.InMemoryPersistentConfig
import io.github.legion2.badge_dashboard.data.MemorySecretStore
import io.github.legion2.badge_dashboard.data.PersistentConfig
import io.github.legion2.badge_dashboard.data.ProgramLibrary
import io.github.legion2.badge_dashboard.data.SecretStore
import io.github.legion2.badge_dashboard.data.StreamManager
import io.github.legion2.badge_dashboard.sensors.OrientationSensor
import io.github.legion2.badge_dashboard.sensors.StepCountSensor
import io.github.legion2.badge_dashboard.service.Service
import io.github.legion2.badge_dashboard.wasm.NEW_PROGRAM_SOURCE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.koin.core.Koin
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val BOUNCE =
    NEW_PROGRAM_SOURCE.replace(";; A bar that sweeps across the display.", ";; A bar that sweeps across the display, twice as fast.").replace("(i32.const 6)", "(i32.const 5)")

@OptIn(ExperimentalTestApi::class)
class ProgramsScreenTest {
    private var appScope: CoroutineScope? = null
    private val config = InMemoryPersistentConfig()
    private val secrets = MemorySecretStore()
    private var model: ScriptedModel = ScriptedModel { say("Nothing to do.") }

    @AfterTest
    fun tearDown() {
        appScope?.cancel()
        stopKoin()
    }

    private lateinit var engine: FakeBlueFalconEngine

    private fun koin(): Koin {
        stopKoin()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        appScope = scope
        engine = FakeBlueFalconEngine(scope)
        return startKoin {
            modules(
                module {
                    single<CoroutineScope> { scope }
                    single<OrientationSensor> { FakeOrientationSensor() }
                    single<StepCountSensor> { FakeStepCountSensor() }
                    single<PersistentConfig> { config }
                    single<BlueFalconEngine> { engine }
                    single<Service> { FakeService() }
                    single<AudioInput> { FakeAudioInput() }
                    single<SecretStore> { secrets }
                    singleOf(::BLE)
                    singleOf(::ProgramLibrary)
                    singleOf(::DashboardManager)
                    singleOf(::StreamManager)
                    single { ProgramAssistant { model } }
                },
            )
        }.koin
    }

    private fun ComposeUiTest.show() =
        setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                Box(Modifier.size(412.dp, 892.dp).testTag("screen")) { Surface { ProgramsScreen() } }
            }
        }

    private fun ComposeUiTest.await(text: String) {
        waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    /** Saves what is on the screen for looking at, next to the test reports. */
    private fun ComposeUiTest.screenshot(name: String) {
        val bitmap = onNodeWithTag("screen").captureToImage().asSkiaBitmap()
        val file = File("build/screenshots/$name.png").apply { parentFile.mkdirs() }
        file.writeBytes(requireNotNull(Image.makeFromBitmap(bitmap).encodeToData(EncodedImageFormat.PNG)).bytes)
    }

    @Test
    fun listsTheExamplesAndCreatesCopiesAndDeletesPrograms() =
        runComposeUiTest {
            val library = koin().get<ProgramLibrary>()
            show()
            await("Ripple")
            onNodeWithText("None yet. Start a new one, or copy an example and change it.").assertIsDisplayed()
            onNodeWithText("Shown by the Badge Program dashboard").assertIsDisplayed()

            onNodeWithContentDescription("Copy Life").performClick()
            await("Code")
            await("Runs on the badge at")
            onNodeWithText("Life copy").assertIsDisplayed()
            onNodeWithContentDescription("Back to the programs").performClick()
            await("Examples")

            onNodeWithText("New program", useUnmergedTree = true).performClick()
            await("Runs on the badge at 20")
            screenshot("editor")
            onNodeWithContentDescription("Back to the programs").performClick()
            await("Examples")
            assertEquals(listOf("Life copy", "New program"), runBlocking { library.own.first() }.map { it.name })
            screenshot("list")

            onNodeWithContentDescription("Delete Life copy").performClick()
            await("Deleted \"Life copy\"")
            assertEquals(listOf("New program"), runBlocking { library.own.first() }.map { it.name })
            onNodeWithText("Undo").performClick()
            waitUntil(timeoutMillis = 5_000) { runBlocking { library.own.first() }.size == 2 }
            assertEquals(listOf("Life copy", "New program"), runBlocking { library.own.first() }.map { it.name })
        }

    @Test
    fun showsWhereAProgramIsWrongAndKeepsWhatWasTyped() =
        runComposeUiTest {
            val library = koin().get<ProgramLibrary>()
            val program = runBlocking { library.create() }
            show()
            await("New program")
            onNodeWithText("New program").performClick()
            await("Runs on the badge at 20")
            // There is no badge to send to
            onNodeWithText("Send to badge").assertIsNotEnabled()
            onNodeWithText("No badge is connected", substring = true).assertIsDisplayed()

            val code = hasSetTextAction() and hasText("(module", substring = true)
            onNode(code).performTextReplacement(NEW_PROGRAM_SOURCE.replace("i32.rem_u", "i32.remainder"))
            await("Line 10, column 20: unknown instruction i32.remainder.")
            onNodeWithText("Send to badge").assertIsNotEnabled()
            screenshot("editor-error")

            onNode(code).performTextReplacement(NEW_PROGRAM_SOURCE.replace("(i32.const 44)", "(i32.const 0)"))
            await("Fails after 0 ms")
            onNodeWithText("Send to badge").assertIsNotEnabled()

            onNodeWithText("Name").performTextReplacement("Sweep")
            onNode(code).performTextReplacement(BOUNCE)
            await("Runs on the badge at 20")
            waitUntil(timeoutMillis = 5_000) { library.find(program.id)?.let { it.source == BOUNCE && it.name == "Sweep" } == true }

            onNodeWithText("Show on dashboard").performClick()
            await("On the dashboard")
            assertEquals(program.id, runBlocking { library.selectedId.first() })
        }

    @Test
    fun theProgramsHaveTheirOwnTabNextToTheDashboard() =
        runComposeUiTest {
            val koin = koin()
            runBlocking { koin.get<DashboardManager>().setDashboardSelectionOverride("dashboardTime") }
            setContent { Box(Modifier.size(412.dp, 760.dp).testTag("screen")) { App() } }
            await("Select Dashboard")
            screenshot("dashboard-tab")
            onNodeWithText("Programs").performClick()
            await("Your programs")
            // The settings belong to the dashboard, the plus to the programs
            assertTrue(onAllNodes(androidx.compose.ui.test.hasContentDescription("Settings")).fetchSemanticsNodes().isEmpty())
            onNodeWithText("New program", useUnmergedTree = true).assertIsDisplayed()
            Thread.sleep(1500)
            waitForIdle()
            screenshot("programs-tab")
            onNodeWithText("Dashboard").performClick()
            onNodeWithContentDescription("Settings").performClick()
            await("AI Assistant")
            onNodeWithText("AI Assistant").performScrollTo()
            await("No key is stored. Kept until the app is closed.")
            screenshot("settings")
        }

    @Test
    fun examplesCanBeReadButOnlyChangedAsACopy() =
        runComposeUiTest {
            koin()
            show()
            await("Rain")
            onNodeWithText("Rain").performClick()
            await("Examples cannot be changed.")
            await("(memory 44 44 (pagesize 1))")
            screenshot("example")
            onNodeWithText("Copy to edit").performClick()
            await("Rain copy")
            await("Write it with AI")
        }

    @Test
    fun withoutAKeyTheAssistantSaysWhatItNeeds() =
        runComposeUiTest {
            val library = koin().get<ProgramLibrary>()
            runBlocking { library.create() }
            show()
            await("New program")
            onNodeWithText("New program").performClick()
            await("This needs your own OpenRouter API key")
            assertTrue(onAllNodes(hasText("Generate")).fetchSemanticsNodes().isEmpty())
        }

    @Test
    fun theAssistantWritesTheProgramAndTheUserCanTakeItBack() =
        runComposeUiTest {
            model =
                ScriptedModel(inputTokens = 2100, outputTokens = 400) { turn ->
                    when (turn) {
                        1 -> write(BOUNCE.replace("i32.rem_u", "i32.mod_u"))
                        2 -> edit("i32.mod_u", "i32.rem_u")
                        else -> say("The bar now sweeps across twice as fast.")
                    }
                }
            runBlocking { secrets.set("openrouter", "test-key") }
            val library = koin().get<ProgramLibrary>()
            val program = runBlocking { library.create() }
            show()
            await("New program")
            onNodeWithText("New program").performClick()
            await("What should the badge show?")
            onNodeWithText("What should the badge show?").performTextInput("make it twice as fast")
            onNodeWithText("Generate").performClick()
            await("The bar now sweeps across twice as fast.")
            await("3 steps, 7500 tokens")
            await("Compiler: unknown instruction i32.mod_u (line 10)")
            await("The program runs on the simulated badge")
            await(";; A bar that sweeps across the display, twice as fast.")
            onNodeWithText("Undo AI changes").performScrollTo()
            screenshot("assistant")
            waitUntil(timeoutMillis = 5_000) { library.find(program.id)?.source == BOUNCE }
            // Nothing went to a badge: there is none, and the assistant has no way to send
            assertTrue(engine.recordedWrites.isEmpty())

            onNodeWithText("Undo AI changes").performClick()
            await("Back to the program from before.")
            waitUntil(timeoutMillis = 5_000) { library.find(program.id)?.source == NEW_PROGRAM_SOURCE }
        }
}
