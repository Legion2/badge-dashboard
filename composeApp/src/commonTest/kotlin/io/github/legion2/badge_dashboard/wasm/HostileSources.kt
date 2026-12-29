package io.github.legion2.badge_dashboard.wasm

/** The misbehaving programs of the firmware, as written in its src/wasm/programs. */
internal val hostileSources: Map<String, String> =
    mapOf(
        "hostile_loop" to
            $$"""
;; Never returns: has to be stopped by the fuel limit
(module
  (func (export "frame") (param i32)
    (loop $forever (br $forever))))
""".trimStart(),
        "hostile_memory" to
            $$"""
;; Asks for a 64 KB page, twice the RAM of the chip
(module
  (memory 1)
  (func (export "frame") (param i32)
    (i32.store (i32.const 60000) (local.get 0))))
""".trimStart(),
        "hostile_recursion" to
            $$"""
;; Recurses without end: has to trap before it eats the firmware's stack
(module
  (func $down (param i32) (result i32)
    (i32.add (call $down (i32.add (local.get 0) (i32.const 1))) (i32.const 1)))
  (func (export "frame") (param i32)
    (drop (call $down (local.get 0)))))
""".trimStart(),
        "hostile_trap" to
            $$"""
;; Draws half a frame, then divides by zero
(module
  (import "badge" "set" (func $set (param i32 i32 i32)))
  (func (export "frame") (param $t i32)
    (local $x i32)
    (loop $cols
      (call $set (local.get $x) (i32.const 5) (i32.const 1))
      (br_if $cols (i32.lt_u
        (local.tee $x (i32.add (local.get $x) (i32.const 1))) (i32.const 22))))
    (drop (i32.div_u (local.get $t) (i32.const 0)))))
""".trimStart(),
    )
