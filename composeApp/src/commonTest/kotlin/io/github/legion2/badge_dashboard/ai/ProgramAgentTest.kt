package io.github.legion2.badge_dashboard.ai

import io.github.legion2.badge_dashboard.wasm.EXAMPLE_PROGRAMS
import io.github.legion2.badge_dashboard.wasm.NEW_PROGRAM_SOURCE
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private const val GOOD =
    """(module
  (import "badge" "set" (func ${'$'}set (param i32 i32 i32)))
  (func (export "frame") (param ${'$'}t i32)
    (call ${'$'}set (i32.and (i32.div_u (local.get ${'$'}t) (i32.const 50)) (i32.const 31)) (i32.const 5) (i32.const 1))))
"""

private val DOES_NOT_COMPILE = GOOD.replace("i32.and", "i32.nand")
private val TRAPS = GOOD.replace("(call", "(unreachable) (call")
private val BURNS = GOOD.replace("(call", "(loop \$l (br \$l)) (call")

@OptIn(ExperimentalCoroutinesApi::class)
class ProgramAgentTest {
    private fun agent(
        model: ScriptedModel,
        limits: AgentLimits = AgentLimits(),
    ) = ProgramAgent(model, openRouterModel(DEFAULT_MODEL), limits)

    @Test
    fun theExamplesInThePromptCompileAndRunOnTheBadge() {
        assertEquals(2, PROMPT_EXAMPLES.size)
        PROMPT_EXAMPLES.forEach { example ->
            assertTrue(evaluate(example).passed, example)
            assertTrue(example.trim() in SYSTEM_PROMPT)
        }
        assertTrue(evaluate(GOOD).passed)
        assertEquals(NEW_PROGRAM_SOURCE, PROMPT_EXAMPLES.first())
    }

    @Test
    fun fixesAnErrorAfterBeingToldAboutIt() =
        runTest {
            val events = ArrayList<AgentEvent>()
            val model =
                ScriptedModel { turn ->
                    when (turn) {
                        1 -> write(DOES_NOT_COMPILE)
                        2 -> {
                            assertTrue(told.startsWith("COMPILE ERROR at line 4, column 17: unknown instruction i32.nand"), told)
                            assertTrue("4 |     (call" in told && "^" in told, told)
                            edit("i32.nand", "i32.and")
                        }
                        else -> {
                            assertTrue(told.startsWith("OK: ran for 10 s"), told)
                            assertTrue("fuel: the most expensive frame used" in told && "t = 0 ms, 1 lit" in told, told)
                            say("A dot that moves along the middle row.")
                        }
                    }
                }
            val outcome = agent(model).run("a moving dot", "", events::add)
            assertEquals(AgentEnd.FINISHED, outcome.end)
            assertTrue(outcome.passed)
            assertEquals(GOOD, outcome.source)
            assertEquals("A dot that moves along the middle row.", outcome.message)
            assertEquals(3, outcome.steps)
            assertEquals(300, outcome.inputTokens)
            assertEquals(60, outcome.outputTokens)
            assertEquals(listOf("write_program", "edit_program", "read_program"), model.toolNames.first())
            assertEquals(listOf(DOES_NOT_COMPILE, GOOD), events.filterIsInstance<AgentEvent.Draft>().map { it.evaluation.source })
            assertEquals(AgentEvent.Usage(3, 300, 60), events.filterIsInstance<AgentEvent.Usage>().last())
            // The first request carries the system prompt and the user's words, and nothing else
            assertEquals(listOf(SYSTEM_PROMPT, "a moving dot"), model.prompts.first().messages.map { it.parts.joinToString("") { part -> (part as ai.koog.prompt.message.MessagePart.Text).text } })
        }

    @Test
    fun aModelThatClaimsToBeDoneTooEarlyIsSentBackToWork() =
        runTest {
            val model =
                ScriptedModel { turn ->
                    when (turn) {
                        1 -> say("Here is your program!")
                        2 -> {
                            assertEquals("There is no program yet. Write it with write_program.", told)
                            write(TRAPS)
                        }
                        3 -> say("Done.")
                        4 -> {
                            assertTrue(told.startsWith("The program is not finished, it still fails its test:\nTRAPPED 0 ms after the start"), told)
                            write(GOOD)
                        }
                        else -> say("Now it works.")
                    }
                }
            val outcome = agent(model).run("a moving dot", "")
            assertEquals(AgentEnd.FINISHED, outcome.end)
            assertEquals(GOOD, outcome.source)
            assertEquals(5, outcome.steps)
        }

    @Test
    fun aModelThatKeepsGivingUpIsStopped() =
        runTest {
            val outcome = agent(ScriptedModel { say("I cannot do that.") }).run("a moving dot", "")
            assertEquals(AgentEnd.STUCK, outcome.end)
            assertFalse(outcome.passed)
            assertEquals(4, outcome.steps)
        }

    @Test
    fun malformedToolCallsAreAnsweredAndDoNotChangeTheProgram() =
        runTest {
            val model =
                ScriptedModel { turn ->
                    when (turn) {
                        1 -> call("write_program", "{\"source\": \"(module")
                        2 -> {
                            assertTrue(lastWasError && "not a JSON object" in told, told)
                            call("write_program", "{\"code\": \"(module)\"}")
                        }
                        3 -> {
                            assertTrue(lastWasError && "needs the argument \"source\"" in told, told)
                            call("send_to_badge", "{}")
                        }
                        4 -> {
                            assertTrue(lastWasError && "no tool named send_to_badge" in told, told)
                            call("edit_program", "{\"old_text\": 5, \"new_text\": \"x\"}")
                        }
                        5 -> {
                            assertTrue(lastWasError && "needs the arguments" in told, told)
                            edit("i32.nand", "i32.and")
                        }
                        6 -> {
                            assertTrue(lastWasError && "does not occur in the program" in told, told)
                            edit("i32.const", "i32.const")
                        }
                        7 -> {
                            assertTrue(lastWasError && "more than once" in told, told)
                            call("read_program", "")
                        }
                        8 -> {
                            assertTrue(!lastWasError && told.startsWith("1 | (module\n2 |   (import"), told)
                            edit("(i32.const 5)", "(i32.const 6)")
                        }
                        9 -> {
                            assertTrue(!lastWasError && told.startsWith("OK: ran for 10 s"), told)
                            say("Moved it down a row.")
                        }
                        else -> say("Moved it down a row.")
                    }
                }
            val outcome = agent(model).run("move the dot one row down", GOOD)
            assertEquals(AgentEnd.FINISHED, outcome.end)
            assertEquals(GOOD.replace("(i32.const 5)", "(i32.const 6)"), outcome.source)
        }

    @Test
    fun aRequestToChangeAProgramStartsFromTheUsersText() =
        runTest {
            val model =
                ScriptedModel { turn ->
                    if (turn == 1) {
                        assertTrue(told.startsWith("make it slower\n\nThis is the current program."), told)
                        assertTrue(GOOD.trim() in told && "Its test result:\nOK: ran for 10 s" in told, told)
                        edit("(i32.const 50)", "(i32.const 200)")
                    } else {
                        say("It now moves a quarter as fast.")
                    }
                }
            val outcome = agent(model).run("make it slower", GOOD)
            assertEquals(GOOD.replace("(i32.const 50)", "(i32.const 200)"), outcome.source)
            assertTrue(outcome.passed)
        }

    @Test
    fun aModelThatAnswersWithoutChangingAWorkingProgramIsDone() =
        runTest {
            val model =
                ScriptedModel { turn ->
                    if (turn == 2) assertTrue(told.startsWith("You have not changed the program."), told)
                    say("It already does that.")
                }
            val outcome = agent(model).run("make it move", GOOD)
            assertEquals(AgentEnd.FINISHED, outcome.end)
            assertEquals(GOOD, outcome.source)
            assertFalse(outcome.changed)
            // Asked once whether no change is meant, and then believed
            assertEquals(2, outcome.steps)
        }

    @Test
    fun theSameFailureOverAndOverEndsTheRun() =
        runTest {
            val model = ScriptedModel { turn -> write(TRAPS + ";; attempt $turn\n") }
            val outcome = agent(model).run("a moving dot", "")
            assertEquals(AgentEnd.STUCK, outcome.end)
            assertFalse(outcome.passed)
            assertEquals(4, outcome.steps)
            assertEquals("Stopped because the same problem kept coming back. Still wrong: TRAPPED 0 ms after the start: unreachable instruction reached", outcome.message)
            assertTrue(outcome.source.endsWith(";; attempt 4\n"))
        }

    @Test
    fun atTheStepLimitTheLastWorkingProgramIsKept() =
        runTest {
            val model =
                ScriptedModel { turn ->
                    when {
                        turn == 2 -> write(GOOD)
                        turn % 3 == 0 -> write(DOES_NOT_COMPILE)
                        turn % 3 == 1 -> write(TRAPS)
                        else -> write(BURNS)
                    }
                }
            val outcome = agent(model, AgentLimits(steps = 7)).run("a moving dot", "")
            assertEquals(AgentEnd.STEP_LIMIT, outcome.end)
            assertEquals(7, outcome.steps)
            assertTrue(outcome.passed)
            assertEquals(GOOD, outcome.source)
            assertEquals("Stopped after 7 steps. The last version that worked was kept.", outcome.message)
        }

    @Test
    fun atTheStepLimitWithoutAWorkingProgramTheLatestIsKeptAndWhatIsWrongIsSaid() =
        runTest {
            val model = ScriptedModel { turn -> if (turn % 2 == 0) write(BURNS) else write(DOES_NOT_COMPILE) }
            val outcome = agent(model, AgentLimits(steps = 4)).run("a moving dot", "")
            assertEquals(AgentEnd.STEP_LIMIT, outcome.end)
            assertFalse(outcome.passed)
            assertEquals(BURNS, outcome.source)
            assertTrue(outcome.message.startsWith("Stopped after 4 steps. Still wrong: OUT OF FUEL 0 ms after the start"), outcome.message)
        }

    @Test
    fun theTokenLimitEndsTheRun() =
        runTest {
            val model = ScriptedModel(inputTokens = 40_000, outputTokens = 2_000) { turn -> if (turn % 2 == 0) write(BURNS) else write(TRAPS) }
            val outcome = agent(model, AgentLimits(tokens = 100_000)).run("a moving dot", "")
            assertEquals(AgentEnd.TOKEN_LIMIT, outcome.end)
            assertEquals(3, outcome.steps)
            assertEquals(126_000, outcome.inputTokens + outcome.outputTokens)
        }

    @Test
    fun theTimeLimitEndsTheRun() =
        runTest {
            val model =
                ScriptedModel { turn ->
                    delay(50.seconds)
                    if (turn % 2 == 0) write(BURNS) else write(TRAPS)
                }
            val outcome = ProgramAgent(model, openRouterModel(DEFAULT_MODEL), AgentLimits(time = 120.seconds), testTimeSource).run("a moving dot", "")
            assertEquals(AgentEnd.TIME_LIMIT, outcome.end)
            assertEquals(3, outcome.steps)
        }

    @Test
    fun cancellingStopsTheRunAtOnce() =
        runTest {
            val model = ScriptedModel { turn -> if (turn == 1) write(GOOD) else awaitCancellation() }
            val drafts = ArrayList<String>()
            val run = async { agent(model).run("a moving dot", "") { if (it is AgentEvent.Draft) drafts += it.evaluation.source } }
            runCurrent()
            assertEquals(2, model.prompts.size)
            run.cancel()
            runCurrent()
            assertTrue(run.isCancelled)
            // What the model had written by then was handed out, so the user keeps it
            assertEquals(listOf(GOOD), drafts)
        }

    @Test
    fun aProgramTooLargeForTheBadgeDoesNotCountAsWorking() =
        runTest {
            val life = EXAMPLE_PROGRAMS.first { it.id == "example-life" }.source.trimEnd()
            val large = life.dropLast(1) + "(func \$pad ${"(drop (i32.const 123456789)) ".repeat(60)}))"
            val evaluation = evaluate(large)
            assertFalse(evaluation.passed)
            assertTrue(evaluation.describe().startsWith("FAILED: runs in the simulator but is too large for the badge"), evaluation.describe())
        }
}
