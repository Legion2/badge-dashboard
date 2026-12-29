package io.github.legion2.badge_dashboard.data

import io.github.legion2.badge_dashboard.ai.AgentEnd
import io.github.legion2.badge_dashboard.ai.DEFAULT_MODEL
import io.github.legion2.badge_dashboard.ai.RunRecord
import io.github.legion2.badge_dashboard.ai.TimelineEntry
import io.github.legion2.badge_dashboard.ai.TurnKind
import kotlinx.coroutines.test.runTest
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RunStoreTest {
    private val config = InMemoryPersistentConfig()

    @AfterTest
    fun tearDown() = stopKoin()

    private fun store(): RunStore {
        stopKoin()
        startKoin { modules(module { single<PersistentConfig> { config } }) }
        return RunStore()
    }

    private fun run(
        request: String,
        detail: String = "",
    ) = RunRecord(
        DEFAULT_MODEL,
        listOf(
            TimelineEntry.Request(TurnKind.REQUEST, request),
            TimelineEntry.Tool("write_program", "Wrote the program", detail),
            TimelineEntry.Ended(AgentEnd.STEP_LIMIT, "Stopped after 14 steps.", false, 14, 5000, 700, 61),
        ),
    )

    @Test
    fun whatIsKeptIsThereAfterARestart() =
        runTest {
            val store = store()
            val history = AssistantHistory(runs = listOf(run("a snake")), undo = listOf("(module)"))
            store.keep("program-1", history)
            val again = store()
            assertEquals(history, again.history("program-1"))
            assertEquals(AssistantHistory(), again.history("program-2"))
        }

    @Test
    fun onlyTheLastFiveRunsAndFiveVersionsToGoBackToAreKept() =
        runTest {
            val store = store()
            store.keep("program-1", AssistantHistory(runs = (1..8).map { run("request $it") }, undo = (1..8).map { "(module) $it" }))
            val kept = store.history("program-1")
            assertEquals((4..8).map { "request $it" }, kept.runs.map { it.entries.first().let { entry -> (entry as TimelineEntry.Request).text } })
            assertEquals((4..8).map { "(module) $it" }, kept.undo)
        }

    @Test
    fun longTextsAreShortenedAndTheOldestRunsGoWhenItIsTooLarge() =
        runTest {
            val store = store()
            val long = "x".repeat(10_000)
            store.keep("program-1", AssistantHistory(runs = listOf(run("a snake", long))))
            val entry = store.history("program-1").runs.single().entries.filterIsInstance<TimelineEntry.Tool>().single()
            assertTrue(entry.detail.length < 4100, "${entry.detail.length}")
            assertTrue("more characters not kept" in entry.detail)

            // Five runs of ten long programs each: only the newest fits in 60_000 characters
            val big =
                (1..5).map { n ->
                    RunRecord(
                        DEFAULT_MODEL,
                        listOf(TimelineEntry.Request(TurnKind.REQUEST, "request $n")) +
                            (1..10).map { TimelineEntry.Tool("write_program", "Rewrote the program", "y".repeat(5000)) },
                    )
                }
            store.keep("program-2", AssistantHistory(runs = big))
            val kept = store.history("program-2").runs
            assertEquals(1, kept.size)
            assertEquals("request 5", (kept.single().entries.first() as TimelineEntry.Request).text)
            assertTrue(config.getConfig("program_runs")!!.length < 70_000)
        }

    @Test
    fun theRunsOfDeletedProgramsAreForgotten() =
        runTest {
            val store = store()
            store.keep("program-1", AssistantHistory(runs = listOf(run("a snake"))))
            store.keep("program-2", AssistantHistory(runs = listOf(run("a ball"))))
            val again = store()
            again.forgetAllBut(setOf("program-2"))
            assertEquals(AssistantHistory(), store().history("program-1"))
            assertEquals(listOf("a ball"), store().history("program-2").runs.map { (it.entries.first() as TimelineEntry.Request).text })
        }

    @Test
    fun theRecordOfARunHasNoKeyInIt() =
        runTest {
            val store = store()
            store.keep("program-1", AssistantHistory(runs = listOf(run("a snake"))))
            val stored = config.getConfig("program_runs")!!
            assertTrue("sk-" !in stored)
            assertTrue("openrouter" !in stored.lowercase())
            assertTrue(DEFAULT_MODEL in stored)
        }
}
