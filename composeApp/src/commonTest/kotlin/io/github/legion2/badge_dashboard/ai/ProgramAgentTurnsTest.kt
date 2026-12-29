package io.github.legion2.badge_dashboard.ai

import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import io.github.legion2.badge_dashboard.wasm.APP_EXAMPLES
import io.github.legion2.badge_dashboard.wasm.NEW_PROGRAM_SOURCE
import io.github.legion2.badge_dashboard.wasm.RamFit
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MOVING =
    """(module
  (import "badge" "set" (func ${'$'}set (param i32 i32 i32)))
  (func (export "frame") (param ${'$'}t i32)
    (call ${'$'}set (i32.and (i32.div_u (local.get ${'$'}t) (i32.const 50)) (i32.const 31)) (i32.const 5) (i32.const 1))))
"""

/** A picture that never changes, like the checkerboard a model once wrote. */
private const val STILL =
    """(module
  (import "badge" "set" (func ${'$'}set (param i32 i32 i32)))
  (func (export "frame") (param ${'$'}t i32)
    (call ${'$'}set (i32.const 3) (i32.const 5) (i32.const 1))))
"""

private val DARK = STILL.replace("(i32.const 1))))", "(i32.const 0))))")
private val BROKEN = MOVING.replace("i32.and", "i32.nand")
private val SNAKE = APP_EXAMPLES.first { it.id == "example-snake" }.source

/** What a run shows of itself, what it is told about earlier turns, and what it leaves when it does not get there. */
class ProgramAgentTurnsTest {
    private fun agent(
        model: ScriptedModel,
        limits: AgentLimits = AgentLimits(),
    ) = ProgramAgent(model, openRouterModel(DEFAULT_MODEL), limits)

    private fun entries(events: List<AgentEvent>) = events.filterIsInstance<AgentEvent.Entry>().map { it.entry }

    @Test
    fun everyStepOfARunIsToldInPlainWordsWithItsDetails() =
        runTest {
            val events = ArrayList<AgentEvent>()
            val model =
                ScriptedModel { turn ->
                    when (turn) {
                        1 -> thinking("A dot is one set call.", write(BROKEN))
                        2 -> edit("i32.nand", "i32.and")
                        3 -> call("read_program", "{}")
                        else -> say("A dot moving along the middle row.")
                    }
                }
            val outcome = agent(model).run("a moving dot", "", events::add)
            assertTrue(outcome.passed && outcome.changed)
            val entries = entries(events)
            assertEquals(TimelineEntry.Request(TurnKind.REQUEST, "a moving dot"), entries[0])
            assertEquals(TimelineEntry.Reasoning("A dot is one set call."), entries[1])

            val wrote = assertIs<TimelineEntry.Tool>(entries[2])
            assertEquals("Wrote the program", wrote.title)
            assertEquals(BROKEN, wrote.detail)
            assertEquals(false, wrote.check?.ok)
            assertEquals(listOf("Line 4, column 17: unknown instruction i32.nand."), wrote.check?.lines)
            assertEquals(4, wrote.check?.line)

            val edited = assertIs<TimelineEntry.Tool>(entries[3])
            assertEquals("Changed 1 line", edited.title)
            assertEquals("- i32.nand\n+ i32.and", edited.detail)
            val check = assertIs<CheckSummary>(edited.check)
            assertTrue(check.ok)
            assertEquals("Runs on the badge at 20.0 frames per second.", check.lines.first())
            assertTrue(check.lines.any { "fuel" in it } && check.lines.any { "fits the badge's memory" in it }, check.lines.toString())
            // The frames the model saw can be looked at
            assertEquals(SAMPLE_TIMES, check.frames.map { it.timeMillis })
            assertEquals(1, check.frames.first().toColumns().sumOf { it.countOneBits() })

            assertEquals(TimelineEntry.Tool("read_program", "Read the program"), entries[4])
            assertEquals(TimelineEntry.Said("A dot moving along the middle row."), entries[5])
            val ended = assertIs<TimelineEntry.Ended>(entries[6])
            assertEquals(AgentEnd.FINISHED, ended.end)
            assertTrue(ended.passed)
            assertEquals(4, ended.steps)
            assertEquals(7, entries.size)

            // While the model was at work, what arrived was shown, and nothing is left showing afterwards
            val live = events.filterIsInstance<AgentEvent.Live>().map { it.activity }
            assertEquals(Activity.Kind.WAITING, live.first()?.kind)
            assertTrue(live.any { it?.kind == Activity.Kind.THINKING && it.text == "A dot is one set call." })
            assertTrue(live.any { it?.kind == Activity.Kind.WRITING && it.characters > 100 })
            assertTrue(live.any { it?.kind == Activity.Kind.ANSWERING && it.text.startsWith("A dot moving") })
            assertNull(live.last())
        }

    @Test
    fun aModelThatCannotStreamIsAskedThePlainWay() =
        runTest {
            val events = ArrayList<AgentEvent>()
            val model = ScriptedModel(streams = false) { turn -> if (turn == 1) thinking("Hm.", write(MOVING)) else say("Done.") }
            val outcome = agent(model).run("a moving dot", "", events::add)
            assertEquals(AgentEnd.FINISHED, outcome.end)
            assertEquals(2, outcome.steps)
            assertEquals(TimelineEntry.Reasoning("Hm."), entries(events)[1])
        }

    @Test
    fun anAnswerWithoutAProgramToANewRequestIsSentBackAndTheStarterIsNotTakenForTheResult() =
        runTest {
            // The editor of a new program holds the starter. A model that only talks must not end the run as finished.
            val model = ScriptedModel { say("Here is your snake:\n```wat\n(module)\n```") }
            val events = ArrayList<AgentEvent>()
            val outcome = agent(model).run("a snake chasing a dot", NEW_PROGRAM_SOURCE, events::add)
            assertEquals(AgentEnd.STUCK, outcome.end)
            assertFalse(outcome.changed)
            assertEquals(NEW_PROGRAM_SOURCE, outcome.source)
            assertEquals("Stopped because the model did not write a program.", outcome.message)
            assertEquals("a snake chasing a dot", model.prompts.first().messages.last().textContent())
            assertEquals("There is no program yet. Write it with write_program.", model.told)
            assertTrue(entries(events).any { it is TimelineEntry.Note && it.text.startsWith("The model stopped without writing a program") })
        }

    @Test
    fun atALimitTheModelsAttemptIsKeptAndNotTheProgramFromBefore() =
        runTest {
            val model = ScriptedModel { turn -> write(BROKEN + ";; attempt $turn\n") }
            listOf(NEW_PROGRAM_SOURCE, MOVING).forEach { before ->
                val outcome = agent(model, AgentLimits(steps = 3, sameFailure = 9)).run("a snake chasing a dot", before)
                assertEquals(AgentEnd.STEP_LIMIT, outcome.end)
                assertFalse(outcome.passed)
                assertTrue(outcome.changed)
                // What the model made is there to look at and to fix; the user's version comes back with undo
                assertTrue(outcome.source.startsWith(BROKEN), outcome.source)
                assertTrue(outcome.message.startsWith("Stopped after 3 steps. Still wrong: COMPILE ERROR at line 4"), outcome.message)
            }
        }

    @Test
    fun aPictureThatNeverChangesIsPointedOutOnceAndThenAccepted() =
        runTest {
            val events = ArrayList<AgentEvent>()
            val model =
                ScriptedModel { turn ->
                    when (turn) {
                        1 -> write(STILL)
                        2 -> {
                            assertTrue("HINT: The picture never changes in 10 s." in told, told)
                            assertTrue("pictures: 1 different in 201 frames, LEDs lit in columns 3..3 and rows 5..5" in told, told)
                            say("A snake.")
                        }
                        3 -> {
                            assertTrue(told.startsWith("The program runs, but the check noticed:\n- The picture never changes in 10 s."), told)
                            say("It is a still picture, as asked.")
                        }
                        else -> error("asked again")
                    }
                }
            val outcome = agent(model).run("a dot", "", events::add)
            // A still picture may be what was asked for, so it passes
            assertEquals(AgentEnd.FINISHED, outcome.end)
            assertTrue(outcome.passed)
            assertEquals("It is a still picture, as asked.", outcome.message)
            val wrote = entries(events).filterIsInstance<TimelineEntry.Tool>().single()
            assertTrue(wrote.check!!.ok)
            assertTrue(wrote.check!!.hints.single().startsWith("The picture never changes"))
        }

    @Test
    fun theCheckSaysWhatLooksOddAboutPictures() {
        assertEquals(emptyList(), evaluate(MOVING).hints)
        assertTrue(evaluate(DARK).hints.single().startsWith("Nothing is ever lit: all 201 frames are dark."))
        assertTrue(evaluate(DARK).passed)
        // Draws only in every other frame
        val flicker = MOVING.replace("(call", "(if (i32.and (i32.div_u (local.get \$t) (i32.const 50)) (i32.const 1)) (then (call").replace("(i32.const 1))))", "(i32.const 1))))))")
        assertTrue(evaluate(flicker).hints.any { "frames are completely dark" in it }, evaluate(flicker).describe())
        // Steps of 64 ms against frames of 50 ms
        val uneven = MOVING.replace("(i32.div_u (local.get \$t) (i32.const 50))", "(i32.shr_u (local.get \$t) (i32.const 6))")
        assertTrue(evaluate(uneven).hints.single().startsWith("The steps are uneven: the picture stays for 1 and for 2 frames in turn"), evaluate(uneven).describe())
        // Moves for a second and then stops
        val stops = MOVING.replace("(i32.and (i32.div_u (local.get \$t) (i32.const 50)) (i32.const 31))", "(select (i32.div_u (local.get \$t) (i32.const 50)) (i32.const 20) (i32.lt_u (local.get \$t) (i32.const 1000)))")
        assertEquals(listOf("The picture stops changing after 1.0 s and then stands still."), evaluate(stops).hints)
        // Nothing is said about a program that fails anyway
        assertEquals(emptyList(), evaluate(BROKEN).hints)
    }

    @Test
    fun aMemoryOfTheUsualSizeIsRejectedWithWhatToWriteInstead() {
        val source = MOVING.replace("(func (export", "(memory 1)\n  (func (export")
        val evaluation = evaluate(source)
        assertFalse(evaluation.passed)
        assertEquals(
            "REJECTED by the badge: memory of 65536 bytes exceeds the badge limit of 1024. Give the size in bytes, like (memory 64 64 (pagesize 1))",
            evaluation.describe().lines().first(),
        )
    }

    @Test
    fun theSnakeExampleFitsRunsAndKeepsChasing() {
        val evaluation = evaluate(SNAKE)
        assertTrue(evaluation.passed)
        assertEquals(emptyList(), evaluation.hints)
        val report = evaluation.report!!
        assertEquals(RamFit.FITS, report.ramFit)
        assertTrue(report.moduleBytes <= 281, "${report.moduleBytes} bytes")
        assertTrue(report.highestGas < 50, "${report.highestGas} fuel")
        assertEquals(20.0, report.framesPerSecond)
        val motion = evaluation.motion!!
        // It moves in every second frame, until the end
        assertTrue(motion.pictures > 90, "${motion.pictures} pictures")
        assertTrue(motion.lastChangeMillis!! > 9800)
        assertTrue(motion.holds.dropLast(1).all { it == 2 }, motion.holds.toString())
        // Eight segments and the dot, less where they lie on each other
        assertTrue(evaluation.samples.drop(1).all { it.lit in 7..9 }, evaluation.samples.map { it.lit }.toString())
        // The dot jumps when it is reached: over a minute it is seen in many places
        val long = evaluate(SNAKE, sampleTimes = (0 until 60_000 step 3000).toList(), checkMillis = 60_000)
        assertTrue(long.passed)
        assertTrue(long.motion!!.columns!!.last - long.motion!!.columns!!.first > 30 && long.motion!!.rows!!.last - long.motion!!.rows!!.first >= 8, long.motion!!.describe())
    }

    @Test
    fun feedbackContinuesWithTheConversationTheProgramAndWhatItShows() =
        runTest {
            val events = ArrayList<AgentEvent>()
            val model =
                ScriptedModel { turn ->
                    if (turn == 1) edit("(i32.const 50)", "(i32.const 200)") else say("It now moves a quarter as fast.")
                }
            val edited = MOVING.replace("(i32.const 5)", "(i32.const 7)")
            val history = (1..9).map { PastTurn("request $it " + "x".repeat(600), "answer $it") }
            val outcome = agent(model).run(Turn(TurnKind.FEEDBACK, "too fast", history), edited, onEvent = events::add)
            assertEquals(AgentEnd.FINISHED, outcome.end)
            assertEquals(edited.replace("(i32.const 50)", "(i32.const 200)"), outcome.source)
            val first = model.prompts.first().messages.last().textContent()
            // Only the last turns, shortened
            assertTrue(first.startsWith("Earlier in this conversation:\n- The user asked: request 4 xxx"), first.take(200))
            assertFalse("request 3 " in first)
            assertTrue("  You answered: answer 9\n\nThe user has looked at the program and says: too fast\n\nThis is the program now, the user may have changed it:" in first, first)
            // The program with the user's own change, its test result and frames from start to end
            assertTrue(edited.trim() in first && "Its test result:\nOK: ran for 10 s" in first && "t = 9500 ms, 1 lit" in first, first)
            assertTrue(first.length < 9000, "${first.length} characters")
            assertEquals(TimelineEntry.Request(TurnKind.FEEDBACK, "too fast"), entries(events).first())
        }

    @Test
    fun aKnownProblemIsHandedOverWithoutTyping() =
        runTest {
            val problem = evaluate(BROKEN).knownProblem()
            assertEquals("Line 4, column 17: unknown instruction i32.nand.", problem)
            assertNull(evaluate(MOVING).knownProblem())
            val model = ScriptedModel { turn -> if (turn == 1) edit("i32.nand", "i32.and") else say("Fixed the instruction.") }
            val outcome = agent(model).run(Turn(TurnKind.FIX, problem!!), BROKEN)
            assertEquals(MOVING, outcome.source)
            val first = model.prompts.first().messages.last().textContent()
            assertTrue(first.startsWith("Fix this problem of the program: Line 4, column 17: unknown instruction i32.nand.\n\nThis is the program now"), first)
            assertTrue("COMPILE ERROR at line 4, column 17" in first, first)
        }

    @Test
    fun aRetryStartsFromNothing() =
        runTest {
            val model = ScriptedModel { turn -> if (turn == 1) write(MOVING) else say("A moving dot.") }
            val outcome = agent(model).run(Turn(TurnKind.RETRY, "a moving dot", listOf(PastTurn("a moving dot", "Nope."))), BROKEN)
            assertEquals(MOVING, outcome.source)
            val first = model.prompts.first().messages.last().textContent()
            assertEquals("a moving dot\n\nAn earlier attempt at this was thrown away. Start from nothing and keep it simple.", first)
        }

    @Test
    fun whatTheUserSaysDuringARunReachesTheModelAtItsNextStep() =
        runTest {
            val waiting = ArrayDeque<String>()
            val events = ArrayList<AgentEvent>()
            val model =
                ScriptedModel { turn ->
                    when (turn) {
                        1 -> write(MOVING).also { waiting += "make it the bottom row" }
                        2 -> {
                            val messages = prompts.last().messages
                            assertEquals("The user says while you work: make it the bottom row", messages.last().textContent())
                            // It comes after the result of the call, which stays the answer to that call
                            assertTrue(messages[messages.size - 2].parts.single() is MessagePart.Tool.Result)
                            edit("(i32.const 5)", "(i32.const 10)")
                        }
                        3 -> say("Done.").also { waiting += "and slower" }
                        4 -> {
                            assertEquals("The user says: and slower", told)
                            edit("(i32.const 50)", "(i32.const 100)")
                        }
                        else -> say("Slower, on the bottom row.")
                    }
                }
            val outcome = agent(model).run(Turn(TurnKind.REQUEST, "a moving dot"), "", nudge = { waiting.removeFirstOrNull() }, onEvent = events::add)
            assertEquals(AgentEnd.FINISHED, outcome.end)
            assertEquals(MOVING.replace("(i32.const 5)", "(i32.const 10)").replace("(i32.const 50)", "(i32.const 100)"), outcome.source)
            assertEquals(
                listOf("a moving dot", "make it the bottom row", "and slower"),
                entries(events).filterIsInstance<TimelineEntry.Request>().map { it.text },
            )
        }

    @Test
    fun aCallCutOffAtTheLengthLimitIsExplained() =
        runTest {
            val events = ArrayList<AgentEvent>()
            val model =
                ScriptedModel { turn ->
                    when (turn) {
                        1 -> cutOff("write_program", "{\"source\": \"(module (func")
                        2 -> {
                            assertTrue(lastWasError, told)
                            assertEquals("The call to write_program was cut off because the answer got too long. Write a shorter program, with fewer comments.", told)
                            write(MOVING)
                        }
                        else -> say("Done.")
                    }
                }
            assertTrue(agent(model).run("a moving dot", "", events::add).passed)
            val broken = entries(events).filterIsInstance<TimelineEntry.Tool>().first()
            assertEquals("Sent a broken tool call", broken.title)
            assertTrue(broken.error!!.startsWith("The call to write_program was cut off"))
        }

    @Test
    fun tokensAreEstimatedWhenTheServiceDoesNotCountThem() =
        runTest {
            val model = ScriptedModel(inputTokens = null, outputTokens = null) { turn -> if (turn == 1) write(MOVING) else say("Done.") }
            val outcome = agent(model).run("a moving dot", "")
            assertTrue(outcome.inputTokens > 2 * SYSTEM_PROMPT.length / 3, "${outcome.inputTokens}")
            assertTrue(outcome.outputTokens > MOVING.length / 3, "${outcome.outputTokens}")
            // So the limit still holds
            val limited = agent(ScriptedModel(inputTokens = null, outputTokens = null) { turn -> write(BROKEN + ";; $turn") }, AgentLimits(tokens = 6000, sameFailure = 99)).run("a dot", "")
            assertEquals(AgentEnd.TOKEN_LIMIT, limited.end)
        }

    @Test
    fun aLongRunDoesNotSendEveryOldVersionAgain() =
        runTest {
            val padding = ";; " + "padding ".repeat(40) + "\n"
            val model = ScriptedModel { turn -> write(BROKEN + padding.repeat(10) + ";; attempt $turn\n") }
            agent(model, AgentLimits(steps = 14, sameFailure = 99)).run("a moving dot", "")
            val sizes =
                model.prompts.map { prompt ->
                    prompt.messages.drop(1).sumOf { message ->
                        message.parts.sumOf {
                            when (it) {
                                is MessagePart.Text -> it.text.length
                                is MessagePart.Tool.Call -> it.args.length
                                is MessagePart.Tool.Result -> it.output.length
                                else -> 0
                            }
                        }
                    }
                }
            assertEquals(14, sizes.size)
            assertTrue(sizes.max() < 40_000, sizes.toString())
            val last = model.prompts.last().messages
            // The request and the latest steps are whole, older programs are left out, and every call still has its answer
            assertEquals("a moving dot", last[1].textContent())
            val calls = last.filterIsInstance<Message.Assistant>().flatMap { it.parts.filterIsInstance<MessagePart.Tool.Call>() }
            val results = last.filterIsInstance<Message.User>().flatMap { it.parts.filterIsInstance<MessagePart.Tool.Result>() }
            assertEquals(calls.map { it.id }, results.map { it.id })
            assertTrue(calls.first().args == """{"source":"(an earlier version, left out to save space)"}""", calls.first().args.take(80))
            assertTrue(";; attempt 13" in calls.last().args)
            assertTrue(results.all { it.output.startsWith("COMPILE ERROR at line 4") })
        }

    @Test
    fun theRecordOfARunIsBoundedAndReadable() {
        val long = "x".repeat(10_000)
        val entries =
            listOf<TimelineEntry>(TimelineEntry.Request(TurnKind.REQUEST, "a snake")) +
                (1..100).map { TimelineEntry.Tool("write_program", "Rewrote the program", long, evaluate(STILL).summary()) } +
                TimelineEntry.Ended(AgentEnd.STEP_LIMIT, "Stopped after 14 steps.", false, 14, 5000, 700, 61)
        val record = RunRecord(DEFAULT_MODEL, entries).bounded()
        assertEquals(60, record.entries.size)
        assertEquals(entries.first(), record.entries.first())
        assertEquals(entries.last(), record.entries.last())
        assertTrue(record.entries.any { it is TimelineEntry.Note && it.text == "43 steps in between were not kept." })
        assertTrue(record.entries.filterIsInstance<TimelineEntry.Tool>().all { it.detail.length < 4100 })
        val text = listOf(record).asText(STILL)
        assertTrue(text.startsWith("=== Run 1, model $DEFAULT_MODEL ===\nUSER (request): a snake\nTOOL write_program: Rewrote the program\n"), text.take(200))
        assertTrue("  CHECK: Runs on the badge at 20.0 frames per second." in text)
        assertTrue("  HINT: The picture never changes in 10 s." in text)
        assertTrue("END STEP_LIMIT: Stopped after 14 steps. (program does not work, 14 steps, 5000 + 700 tokens, 61 s)" in text)
        assertTrue(text.trimEnd().endsWith("=== Program now ===\n" + STILL.trimEnd()))
    }
}
