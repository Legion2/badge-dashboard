package io.github.legion2.badge_dashboard.wasm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalStdlibApi::class)
class WatTest {
    private fun hex(source: String) = compileWat(source).wasm.toHexString()

    private fun error(source: String) = assertFailsWith<WatError> { compileWat(source) }

    private fun assertError(
        source: String,
        line: Int,
        column: Int,
        message: String,
    ) {
        val error = error(source)
        val actual = "${error.position.line}:${error.position.column} ${error.message}"
        if (actual != "$line:$column $message") mismatches += "expected $line:$column $message\n but was $actual"
    }

    private val mismatches = ArrayList<String>()

    /** The modules in [recordings] were assembled by wabt's wat2wasm, as the firmware build does. */
    @Test
    fun compilesTheFirmwareProgramsToTheSameBytesAsWabt() {
        EXAMPLE_PROGRAMS.forEach { example ->
            assertEquals(recordings.getValue(example.name.lowercase()).wasm, hex(example.source), example.name)
        }
        hostileSources.forEach { (name, source) -> assertEquals(recordings.getValue(name).wasm, hex(source), name) }
    }

    @Test
    fun theExamplesAreTheModulesTheSimulatorKnows() {
        assertEquals(ExamplePrograms.ripple.toHexString(), hex(EXAMPLE_PROGRAMS[0].source))
        assertEquals(ExamplePrograms.life.toHexString(), hex(EXAMPLE_PROGRAMS[1].source))
        assertEquals(ExamplePrograms.rain.toHexString(), hex(EXAMPLE_PROGRAMS[2].source))
    }

    @Test
    fun theTemplateForNewProgramsRunsOnTheBadge() {
        val report = checkProgram(compileWat(NEW_PROGRAM_SOURCE).wasm)
        assertEquals(ProgramStatus.OK, report.status)
        assertEquals(RamFit.FITS, report.ramFit)
    }

    @Test
    fun instructionsCanBeWrittenWithoutParentheses() {
        val folded =
            $$"""
            (module
              (import "badge" "set" (func $set (param i32 i32 i32)))
              (func (export "frame") (param $t i32)
                (local $x i32)
                (block $done
                  (loop $cols
                    (br_if $done (i32.ge_u (local.get $x) (i32.const 44)))
                    (if (i32.and (local.get $x) (i32.const 1))
                      (then (call $set (local.get $x) (i32.const 0) (i32.const 1)))
                      (else (call $set (local.get $x) (i32.const 10) (i32.const 1))))
                    (local.set $x (i32.add (local.get $x) (i32.const 1)))
                    (br $cols)))))
            """
        val flat =
            $$"""
            (module
              (import "badge" "set" (func $set (param i32 i32 i32)))
              (func (export "frame") (param $t i32)
                (local $x i32)
                block $done
                  loop $cols
                    local.get $x
                    i32.const 44
                    i32.ge_u
                    br_if $done
                    local.get $x  i32.const 1  i32.and
                    if
                      local.get $x  i32.const 0  i32.const 1  call $set
                    else
                      local.get $x  i32.const 10  i32.const 1  call $set
                    end
                    local.get $x  i32.const 1  i32.add  local.set $x
                    br $cols
                  end $cols
                end $done))
            """
        assertEquals(hex(folded), hex(flat))
        assertEquals(ProgramStatus.OK, checkProgram(compileWat(flat).wasm).status)
    }

    @Test
    fun commentsAndNumbersAreRead() {
        val source =
            """
            (; a comment (; inside ;) another ;)
            (module ;; to the end of the line
              (global (mut i64) (i64.const -0x8000_0000_0000_0000))
              (func (export "frame") (param i32)
                (drop (i32.const 0xffff_ffff))
                (drop (i32.const -2147483648))
                (drop (i32.const 1_000))))
            """
        assertTrue("7e01428080808080808080807f0b" in hex(source))
        assertTrue("417f1a" in hex(source))
        assertTrue("41808080807" in hex(source))
        assertTrue("41e8071a" in hex(source))
    }

    @Test
    fun pointsAtTheMistake() {
        assertError("", 1, 1, "the program is empty, it starts with (module")
        assertError("(module\n  (func (export \"frame\") (param i32)\n    (i32.ad (i32.const 1))))", 3, 6, "unknown instruction i32.ad")
        assertError("(module\n  (func (export \"frame\") (param i32)\n    (local.get \$x)))", 3, 16, "there is no parameter or local named \$x")
        assertError("(module\n  (func (export \"frame\") (param i32)\n    (call \$set)))", 3, 11, "there is no function named \$set")
        assertError("(module\n  (func (export \"frame\") (param i32)\n    (br \$out)))", 3, 9, "no block around this is named \$out")
        assertError("(module\n  (func (export \"frame\") (param f32)))", 2, 33, "floating point is not supported on the badge, use i32")
        assertError("(module\n  (func (export \"frame\") (param i32)\n    (drop (f32.const 1.5))))", 3, 12, "floating point is not supported on the badge, use i32 arithmetic")
        assertError("(module\n  (func (export \"frame\") (param i32)\n", 2, 3, "this ( is never closed")
        assertError("(module))", 1, 9, "this ) has no matching (")
        assertError("(module (func (drop (i32.const 99999999999))))", 1, 32, "this number does not fit in 32 bits")
        assertError("(module (func (i32.load8_u (i32.const 0)) drop))", 1, 16, "this needs a memory: add (memory 64 64 (pagesize 1)) to the module")
        assertError("(module (func loop nop))", 1, 15, "this loop is missing its end")
        assertError("(module (table 1 funcref))", 1, 9, "tables are not supported on the badge")
        assertError("(module (func \$a) (func \$a))", 1, 25, "there already is a function named \$a")
        assertError("(module (func (if (i32.const 1) (nop))))", 1, 38, "expected (then ...) in this if")
        assertError("(module (data (i32.const 0) \"abc))", 1, 29, "this string is never closed")
        assertError("(module (func (local.get 0)))", 1, 26, "parameter or local 0 does not exist")
        assertError("(module (func (i32.add (i32.const 1) 2)))", 1, 38, "unexpected \"2\", operands are written in parentheses")
        assertEquals(emptyList(), mismatches)
    }

    @Test
    fun aRejectedInstructionIsFoundInTheSource() {
        val source = "(module\n  (func (export \"frame\") (param \$t i32)\n    (drop (i32.add\n      (local.get \$t)\n      (i64.const 1)))))"
        val compiled = compileWat(source)
        val failed = BadgeProgram.load(compiled.wasm) as LoadResult.Failed
        assertEquals("an instruction got a value of the wrong type", failed.message)
        assertEquals(SourcePosition(3, 12), compiled.positionOf(assertNotNull(failed.offset)))
        assertNull(compiled.positionOf(0))
    }

    @Test
    fun dataAndMemoryAndStartAreAssembled() {
        val source =
            $$"""
            (module
              (import "badge" "set" (func $set (param i32 i32 i32)))
              (memory 16 16 (pagesize 1))
              (data (i32.const 2) "\01\02" "A\n")
              (global $ready (mut i32) (i32.const 0))
              (func $init (global.set $ready (i32.load8_u offset=2 (i32.const 0))))
              (func (export "frame") (param i32)
                (call $set (i32.load8_u (i32.const 3)) (global.get $ready) (i32.const 1)))
              (start $init))
            """
        val loaded = BadgeProgram.load(compileWat(source).wasm) as LoadResult.Loaded
        val columns = assertNotNull(loaded.program.frame(0).columns)
        assertEquals(1 shl 1, columns[2])
    }

    @Test
    fun aModuleTurnedIntoTextCompilesToTheSameModule() {
        (EXAMPLE_PROGRAMS.map { it.source } + hostileSources.filterKeys { it != "hostile_memory" }.values + NEW_PROGRAM_SOURCE).forEach { source ->
            val wasm = compileWat(source).wasm
            assertEquals(wasm.toHexString(), compileWat(wasmToWat(wasm)).wasm.toHexString(), wasmToWat(wasm))
        }
    }

    @Test
    fun aModuleTheBadgeRefusesIsNotTurnedIntoText() {
        assertFailsWith<IllegalArgumentException> { wasmToWat("hello".encodeToByteArray()) }
    }
}
