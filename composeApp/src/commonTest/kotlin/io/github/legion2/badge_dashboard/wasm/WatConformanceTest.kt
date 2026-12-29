package io.github.legion2.badge_dashboard.wasm

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Programs that use the corners of the text format, with the module wabt 1.0.42 makes of each
 * (wat2wasm --enable-custom-page-sizes). The compiler has to produce the same bytes.
 */
@OptIn(ExperimentalStdlibApi::class)
class WatConformanceTest {
    private fun assertCompilesTo(
        expected: String,
        source: String,
    ) = assertEquals(expected, compileWat(source).wasm.toHexString())

    @Test
    fun instructionsWithoutParenthesesTypesGlobalsDataAndMemoryAccess() =
        assertCompilesTo(
            "0061736d01000000011f0660037f7f7f0060027f7f017f60027f7e017f60017f0060000060017e017e02190205626164" +
                "6765037365740000056261646765036765740001030605020304050005060109408001000616037f01417f0b7e0042bc" +
                "b5e2b3c5c6040b7e01427f0b071904056672616d6500030266320003036d656d020002676103000801040abf01054d03" +
                "027f017e017f20004103742202ad20017c2104027f410720000d001a034020024504400c0105010b200241016b22020d" +
                "000b41090b02400240024020000e03000102000b0b0b2004a76a0f0b5700410020003a0003410020003b000441104100" +
                "29031037020041022e01001a3f001a410040001a230041016a2400200023011002410141024100410010011b20004103" +
                "77c01000200041ff7e4e047f41c00005000b1a0b02000b110020007b428080808080808080807f7e0b02000b0b130200" +
                "41080b08686900ffc3a909220041000b00",
            $$"""
            (module
              (type $draw (func (param i32 i32 i32)))
              (import "badge" "set" (func $set (type $draw)))
              (import "badge" "get" (func $get (param i32 i32) (result i32)))
              (memory $m 64 128 (pagesize 1))
              (global $a (mut i32) (i32.const -1))
              (global $b i64 (i64.const 0x1234_5678_9abc))
              (global (mut i64) i64.const -1)
              (data (i32.const 8) "hi\00\ff" "\u{e9}\t\"")
              (data (offset (i32.const 0)) "")
              (func $helper (param $x i32) (param i64) (result i32)
                (local i32 i32) (local $w i64) (local i32)
                local.get $x
                i32.const 3
                i32.shl
                local.tee 2
                i64.extend_i32_u
                local.get 1
                i64.add
                local.set $w
                block $out (result i32)
                  i32.const 7
                  local.get $x
                  br_if $out
                  drop
                  loop $again
                    local.get 2
                    i32.eqz
                    if
                      br $again
                    else
                      nop
                    end
                    local.get 2
                    i32.const 1
                    i32.sub
                    local.tee 2
                    br_if $again
                  end
                  i32.const 9
                end
                block
                  block
                    block
                      local.get $x
                      br_table 0 1 2 0
                    end
                  end
                end
                local.get $w
                i32.wrap_i64
                i32.add
                return)
              (func $frame (export "frame") (export "f2") (param $t i32)
                (i32.store8 offset=3 (i32.const 0) (local.get $t))
                (i32.store16 offset=4 align=1 (i32.const 0) (local.get $t))
                (i64.store align=4 (i32.const 16) (i64.load offset=16 (i32.const 0)))
                (drop (i32.load16_s (i32.const 2)))
                (drop (memory.size))
                (drop (memory.grow (i32.const 0)))
                (global.set $a (i32.add (global.get $a) (i32.const 1)))
                (call $set
                  (call $helper (local.get $t) (global.get $b))
                  (select (i32.const 1) (i32.const 2) (call $get (i32.const 0) (i32.const 0)))
                  (i32.extend8_s (i32.rotl (local.get $t) (i32.const 3))))
                (if (result i32) (i32.ge_s (local.get $t) (i32.const -129))
                  (then (i32.const 64))
                  (else (unreachable)))
                (drop))
              (export "mem" (memory 0))
              (export "ga" (global $a))
              (func $init)
              (start $init)
              (func (param i64) (result i64)
                (i64.mul (i64.popcnt (local.get 0)) (i64.const -9223372036854775808)))
              (func (type $draw)))
            """,
        )

    @Test
    fun aModuleWithoutTheModuleKeywordAndNumbersAtTheEdgesOfTheirEncoding() =
        assertCompilesTo(
            "0061736d0100000001050160017f0003020100070901056672616d6500000a26012403027e027f017e41ff0021034180" +
                "0121044140210441bf7f2104427f2101423fc421050b",
            $$"""
            (func (export "frame") (param i32) (local i64 i64 i32 i32 i64)
              (local.set 3 (i32.const 127))
              (local.set 4 (i32.const 128))
              (local.set 4 (i32.const -64))
              (local.set 4 (i32.const -65))
              (local.set 1 (i64.const 0xffffffffffffffff))
              (local.set 5 (i64.extend32_s (i64.const 63))))
            """,
        )

    @Test
    fun aNamedModuleAnInlineImportAndRepeatedBlockNames() =
        assertCompilesTo(
            "0061736d010000000109026000017f60017f00020e010562616467650472616e64000003020101070901056672616d65" +
                "00010a160114000240024002400c000c010c020b0b0b10001a0b",
            $$"""
            (module $badge
              (func $f (import "badge" "rand") (result i32))
              (func (export "frame") (param i32)
                (block $a (block $b (block $a (br $a) (br $b) (br 2))))
                (drop (call $f))))
            """,
        )

    @Test
    fun aMemoryOfWholePagesAndAnEmptyIf() =
        assertCompilesTo(
            "0061736d0100000001050160017f0003020100050401010307071202066d656d6f72790200056672616d6500000a1001" +
                "0e00200004400b410041013602000b",
            $$"""
            (module
              (memory (export "memory") 3 7)
              (func (export "frame") (param i32)
                (if (local.get 0) (then) (else))
                (i32.store (i32.const 0) (i32.const 1))))
            """,
        )
}
