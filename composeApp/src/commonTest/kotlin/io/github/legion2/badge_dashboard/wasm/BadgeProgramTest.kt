package io.github.legion2.badge_dashboard.wasm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalStdlibApi::class)
class BadgeProgramTest {
    private fun IntArray.hex() = joinToString("") { it.toString(16).padStart(4, '0') }

    private fun load(wasm: ByteArray) = assertIs<LoadResult.Loaded>(BadgeProgram.load(wasm)).program

    /** A module with one function, `frame`, made of [body] (locals and instructions). */
    private fun moduleWithFrame(vararg body: Int): ByteArray {
        val code = listOf(body.size + 2, 1, body.size) + body.toList()
        return (
            listOf(0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00) +
                listOf(0x01, 0x05, 0x01, 0x60, 0x01, 0x7f, 0x00) +
                listOf(0x03, 0x02, 0x01, 0x00) +
                listOf(0x07, 0x09, 0x01, 0x05) + "frame".map { it.code } + listOf(0x00, 0x00) +
                listOf(0x0a) + code
        ).map { it.toByte() }.toByteArray()
    }

    private fun statusOf(wasm: ByteArray) =
        when (val result = BadgeProgram.load(wasm)) {
            is LoadResult.Failed -> result.status
            is LoadResult.Loaded -> result.program.frame(0).status
        }

    @Test
    fun matchesTheBadgeInterpreterFrameByFrame() {
        recordings.forEach { (name, recording) ->
            val result = BadgeProgram.load(recording.wasm.hexToByteArray())
            if (recording.loadStatus != ProgramStatus.OK) {
                assertEquals(recording.loadStatus, assertIs<LoadResult.Failed>(result, name).status, name)
                return@forEach
            }
            val program = assertIs<LoadResult.Loaded>(result, name).program
            recording.frames.forEachIndexed { index, (status, gas, columns) ->
                val frame = program.frame(index * 50)
                assertEquals(status, frame.status, "$name frame $index")
                if (status == ProgramStatus.OK) {
                    assertEquals(gas, frame.gas, "$name frame $index gas")
                    assertEquals(columns, frame.columns?.hex(), "$name frame $index picture")
                }
            }
        }
    }

    @Test
    fun stopsAnEndlessLoopAtTheFuelLimit() {
        val frame = load(recordings.getValue("hostile_loop").wasm.hexToByteArray()).frame(0)
        assertEquals(ProgramStatus.OUT_OF_FUEL, frame.status)
        assertEquals(BadgeProgram.GAS_PER_FRAME, frame.gas)
    }

    @Test
    fun keepsAFailedProgramFailed() {
        val program = load(recordings.getValue("hostile_trap").wasm.hexToByteArray())
        assertEquals(ProgramStatus.TRAPPED, program.frame(0).status)
        assertEquals(ProgramStatus.TRAPPED, program.frame(50).status)
    }

    @Test
    fun rejectsWhatTheBadgeRejects() {
        // 12 nested blocks
        assertEquals(ProgramStatus.REJECTED, statusOf(moduleWithFrame(0x00, *IntArray(12) { 0x02 }.flatMap { listOf(it, 0x40) }.toIntArray(), *IntArray(13) { 0x0b })))
        // 11 are fine
        assertEquals(ProgramStatus.OK, statusOf(moduleWithFrame(0x00, *IntArray(11) { 0x02 }.flatMap { listOf(it, 0x40) }.toIntArray(), *IntArray(12) { 0x0b })))
        // a million i64 locals
        assertEquals(ProgramStatus.REJECTED, statusOf(moduleWithFrame(0x01, 0xc0, 0x84, 0x3d, 0x7e, 0x0b)))
        // f32.const
        assertEquals(ProgramStatus.REJECTED, statusOf(moduleWithFrame(0x00, 0x43, 0, 0, 0, 0, 0x1a, 0x0b)))
        // i32.add with nothing on the stack
        assertEquals(ProgramStatus.REJECTED, statusOf(moduleWithFrame(0x00, 0x6a, 0x0b)))
        // larger than the badge accepts
        assertEquals(ProgramStatus.REJECTED, statusOf(ByteArray(BadgeProgram.MAX_MODULE_BYTES + 1)))
        assertEquals(ProgramStatus.REJECTED, statusOf(ByteArray(0)))
    }

    @Test
    fun survivesDamagedModules() {
        val random = kotlin.random.Random(1)
        recordings.values.forEach { recording ->
            val original = recording.wasm.hexToByteArray()
            repeat(3000) {
                val damaged = original.copyOf()
                repeat(random.nextInt(1, 4)) { damaged[random.nextInt(damaged.size)] = random.nextInt().toByte() }
                val result = BadgeProgram.load(damaged)
                if (result is LoadResult.Loaded) repeat(3) { result.program.frame(it * 50) }
            }
        }
        assertTrue(true)
    }

    @Test
    fun examplesRun() {
        listOf(ExamplePrograms.ripple, ExamplePrograms.life, ExamplePrograms.rain).forEach { wasm ->
            val program = load(wasm)
            val frames = List(20) { program.frame(it * 50) }
            assertTrue(frames.all { it.status == ProgramStatus.OK })
            assertTrue(frames.any { frame -> frame.columns!!.any { it != 0 } })
        }
    }
}
