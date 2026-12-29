package io.github.legion2.badge_dashboard.wasm

@OptIn(ExperimentalStdlibApi::class)
private fun module(hex: String): ByteArray = hex.hexToByteArray()

/**
 * The example animations of the badge firmware, as the modules it has built in.
 * Their sources are the .wat files in src/wasm/programs of the firmware repository.
 */
object ExamplePrograms {
    /** Rings spreading from the centre, computed per pixel. */
    val ripple: ByteArray =
        module(
            "0061736d01000000010b0260037f7f7f0060017f00020d0105626164676503736574000003020101070901056672616d" +
                "6500010a5c015a01047f03404100210103402001410174412b6b21032002410174410a6b210420012002200320036c20" +
                "0420046c6a41057620004106766b4107714103491000200141016a2201412c490d000b200241016a2202410b490d000b" +
                "0b",
        )

    /** Conway's Game of Life, with the previous frame as its only state. */
    val life: ByteArray =
        module(
            "0061736d0100000001150460037f7f7f0060027f7f017f6000017f60017f000226030562616467650373657400000562" +
                "616467650367657400010562616467650472616e6400020303020103060b027f0141000b7f0141000b07090105667261" +
                "6d6500040ad801025701047f200041016b2102200041016a2103200141016b2104200141016a21052002200410012000" +
                "200410016a2003200410016a2002200110016a2003200110016a2002200510016a2000200510016a2003200510016a0b" +
                "7e01057f200023004f21042004230141960170457121052004044020004196016a2400230141016a24010b0340410021" +
                "0103402001200210012103200504401002410371452103052004044041032001200210032003724621030b0b20012002" +
                "20031000200141016a2201412c490d000b200241016a2202410b490d000b0b",
        )

    /** Falling drops, kept in 44 bytes of memory. */
    val rain: ByteArray =
        module(
            "0061736d01000000010f0360037f7f7f006000017f60017f00021a020562616467650373657400000562616467650472" +
                "616e64000103020102050501092c2c000606017f0141000b070901056672616d6500020a7a017801037f200023004f21" +
                "0320030440200041d0006a24000b034020012d000021022003044020020440200241016a410f702102051001410f7145" +
                "21020b200120023a00000b200204402001200241016b410110002001200241026b410110002001200241036b41011000" +
                "0b200141016a2201412c490d000b0b",
        )
}

/** A program that comes with the app, as the text it was written in. */
class ExampleProgram(
    val id: String,
    val name: String,
    val description: String,
    val source: String,
)

/** The sources of [ExamplePrograms], copied from src/wasm/programs of the firmware repository. */
val EXAMPLE_PROGRAMS: List<ExampleProgram> =
    listOf(
        ExampleProgram(
            id = "example-ripple",
            name = "Ripple",
            description = "Rings spreading from the centre, computed per pixel",
            source = $$"""
;; Rings spreading from the centre of the display, one draw call per LED
(module
  (import "badge" "set" (func $set (param i32 i32 i32)))
  (func (export "frame") (param $t i32)
    (local $x i32) (local $y i32) (local $dx i32) (local $dy i32)
    (loop $rows
      (local.set $x (i32.const 0))
      (loop $cols
        ;; distances in half LEDs, so the centre lies between LEDs
        (local.set $dx (i32.sub (i32.shl (local.get $x) (i32.const 1)) (i32.const 43)))
        (local.set $dy (i32.sub (i32.shl (local.get $y) (i32.const 1)) (i32.const 10)))
        (call $set (local.get $x) (local.get $y)
          (i32.lt_u
            (i32.and
              (i32.sub
                (i32.shr_u
                  (i32.add
                    (i32.mul (local.get $dx) (local.get $dx))
                    (i32.mul (local.get $dy) (local.get $dy)))
                  (i32.const 5))
                (i32.shr_u (local.get $t) (i32.const 6)))
              (i32.const 7))
            (i32.const 3)))
        (br_if $cols (i32.lt_u
          (local.tee $x (i32.add (local.get $x) (i32.const 1))) (i32.const 44))))
      (br_if $rows (i32.lt_u
        (local.tee $y (i32.add (local.get $y) (i32.const 1))) (i32.const 11))))))
""".trimStart(),
        ),
        ExampleProgram(
            id = "example-life",
            name = "Life",
            description = "Conway's Game of Life, with the previous frame as its only state",
            source = $$"""
;; Conway's Game of Life. The previous frame, read back through badge.get, is
;; the only state besides two globals. Cells beyond the edge read as dead.
(module
  (import "badge" "set" (func $set (param i32 i32 i32)))
  (import "badge" "get" (func $get (param i32 i32) (result i32)))
  (import "badge" "rand" (func $rand (result i32)))
  (global $next_step (mut i32) (i32.const 0))
  (global $generation (mut i32) (i32.const 0))

  (func $neighbours (param $x i32) (param $y i32) (result i32)
    (local $l i32) (local $r i32) (local $u i32) (local $d i32)
    (local.set $l (i32.sub (local.get $x) (i32.const 1)))
    (local.set $r (i32.add (local.get $x) (i32.const 1)))
    (local.set $u (i32.sub (local.get $y) (i32.const 1)))
    (local.set $d (i32.add (local.get $y) (i32.const 1)))
    (i32.add (i32.add (i32.add (i32.add (i32.add (i32.add (i32.add
      (call $get (local.get $l) (local.get $u))
      (call $get (local.get $x) (local.get $u)))
      (call $get (local.get $r) (local.get $u)))
      (call $get (local.get $l) (local.get $y)))
      (call $get (local.get $r) (local.get $y)))
      (call $get (local.get $l) (local.get $d)))
      (call $get (local.get $x) (local.get $d)))
      (call $get (local.get $r) (local.get $d))))

  (func (export "frame") (param $t i32)
    (local $x i32) (local $y i32) (local $n i32)
    (local $step i32) (local $seed i32)
    (local.set $step (i32.ge_u (local.get $t) (global.get $next_step)))
    ;; a fresh random field at the start and every 150 generations
    (local.set $seed (i32.and (local.get $step)
      (i32.eqz (i32.rem_u (global.get $generation) (i32.const 150)))))
    (if (local.get $step) (then
      (global.set $next_step (i32.add (local.get $t) (i32.const 150)))
      (global.set $generation (i32.add (global.get $generation) (i32.const 1)))))
    (loop $rows
      (local.set $x (i32.const 0))
      (loop $cols
        (local.set $n (call $get (local.get $x) (local.get $y)))
        (if (local.get $seed)
          (then (local.set $n (i32.eqz (i32.and (call $rand) (i32.const 3)))))
          (else (if (local.get $step) (then
            ;; alive next with 3 neighbours, or with 2 when alive now
            (local.set $n (i32.eq (i32.const 3)
              (i32.or (call $neighbours (local.get $x) (local.get $y)) (local.get $n))))))))
        (call $set (local.get $x) (local.get $y) (local.get $n))
        (br_if $cols (i32.lt_u
          (local.tee $x (i32.add (local.get $x) (i32.const 1))) (i32.const 44))))
      (br_if $rows (i32.lt_u
        (local.tee $y (i32.add (local.get $y) (i32.const 1))) (i32.const 11))))))
""".trimStart(),
        ),
        ExampleProgram(
            id = "example-rain",
            name = "Rain",
            description = "Falling drops, kept in 44 bytes of memory",
            source = $$"""
;; Falling drops. Each column keeps its drop position in a 44 byte memory,
;; declared with the custom-page-sizes proposal so it does not cost 64 KB.
(module
  (import "badge" "set" (func $set (param i32 i32 i32)))
  (import "badge" "rand" (func $rand (result i32)))
  (memory 44 44 (pagesize 1))
  (global $next_step (mut i32) (i32.const 0))

  (func (export "frame") (param $t i32)
    (local $x i32) (local $y i32) (local $step i32)
    (local.set $step (i32.ge_u (local.get $t) (global.get $next_step)))
    (if (local.get $step) (then
      (global.set $next_step (i32.add (local.get $t) (i32.const 80)))))
    (loop $cols
      ;; 0 = no drop, otherwise the row of its head plus one
      (local.set $y (i32.load8_u (local.get $x)))
      (if (local.get $step) (then
        (if (local.get $y)
          (then (local.set $y (i32.rem_u (i32.add (local.get $y) (i32.const 1)) (i32.const 15))))
          (else (local.set $y (i32.eqz (i32.and (call $rand) (i32.const 15))))))
        (i32.store8 (local.get $x) (local.get $y))))
      (if (local.get $y) (then
        ;; the host ignores the parts of the drop that are off the display
        (call $set (local.get $x) (i32.sub (local.get $y) (i32.const 1)) (i32.const 1))
        (call $set (local.get $x) (i32.sub (local.get $y) (i32.const 2)) (i32.const 1))
        (call $set (local.get $x) (i32.sub (local.get $y) (i32.const 3)) (i32.const 1))))
      (br_if $cols (i32.lt_u
        (local.tee $x (i32.add (local.get $x) (i32.const 1))) (i32.const 44))))))
""".trimStart(),
        ),
    )

/**
 * Examples that are not among the programs of the firmware. The snake was written to show that a small game
 * with state fits the badge: 260 bytes and 8 of 1000 fuel.
 */
val APP_EXAMPLES: List<ExampleProgram> =
    listOf(
        ExampleProgram(
            id = "example-snake",
            name = "Snake",
            description = "A snake chasing a dot, with its body in 16 bytes of memory",
            source = $$"""
;; A snake that chases a dot. The dot jumps away when the snake reaches it.
;; The body is a ring of 8 positions in memory: x in bytes 0..7, y in 8..15.
(module
  (import "badge" "set" (func $set (param i32 i32 i32)))
  (import "badge" "rand" (func $rand (result i32)))
  (memory 16 16 (pagesize 1))
  (global $frames (mut i32) (i32.const 0))
  (global $head (mut i32) (i32.const 0))
  (global $dot_x (mut i32) (i32.const 30))
  (global $dot_y (mut i32) (i32.const 7))

  (func (export "frame") (param $t i32)
    (local $x i32) (local $y i32) (local $i i32)
    ;; counting frames gives even steps: one every second frame, 10 a second
    (global.set $frames (i32.add (global.get $frames) (i32.const 1)))
    (if (i32.and (global.get $frames) (i32.const 1)) (then
      (local.set $x (i32.load8_u (global.get $head)))
      (local.set $y (i32.load8_u offset=8 (global.get $head)))
      (if (i32.ne (local.get $x) (global.get $dot_x))
        (then (local.set $x (i32.add (local.get $x)
          (select (i32.const 1) (i32.const -1) (i32.lt_u (local.get $x) (global.get $dot_x))))))
        (else (if (i32.ne (local.get $y) (global.get $dot_y))
          (then (local.set $y (i32.add (local.get $y)
            (select (i32.const 1) (i32.const -1) (i32.lt_u (local.get $y) (global.get $dot_y))))))
          (else
            (global.set $dot_x (i32.rem_u (call $rand) (i32.const 44)))
            (global.set $dot_y (i32.rem_u (call $rand) (i32.const 11)))))))
      ;; the new head takes the place of the oldest position
      (global.set $head (i32.and (i32.add (global.get $head) (i32.const 1)) (i32.const 7)))
      (i32.store8 (global.get $head) (local.get $x))
      (i32.store8 offset=8 (global.get $head) (local.get $y))))
    ;; every frame starts dark, so the whole picture is drawn in every frame
    (loop $body
      (call $set (i32.load8_u (local.get $i)) (i32.load8_u offset=8 (local.get $i)) (i32.const 1))
      (br_if $body (i32.lt_u
        (local.tee $i (i32.add (local.get $i) (i32.const 1))) (i32.const 8))))
    (call $set (global.get $dot_x) (global.get $dot_y) (i32.const 1))))
""".trimStart(),
        ),
    )

/** What a new program starts as. */
val NEW_PROGRAM_SOURCE: String =
    $$"""
;; A bar that sweeps across the display.
;; The badge calls frame 20 times a second.
;; t is the time in milliseconds since the
;; program started. Every frame starts dark.
(module
  (import "badge" "set" (func $set (param i32 i32 i32)))
  (global $x (mut i32) (i32.const 0))
  (func (export "frame") (param $t i32)
    (local $y i32)
    (loop $rows
      (call $set (global.get $x) (local.get $y) (i32.const 1))
      (br_if $rows (i32.lt_u
        (local.tee $y (i32.add (local.get $y) (i32.const 1))) (i32.const 11))))
    ;; one column further in every frame
    (global.set $x (i32.rem_u (i32.add (global.get $x) (i32.const 1)) (i32.const 44)))))
""".trimStart()

/** What a new program started as in earlier versions. Its steps of 64 ms did not match the 50 ms of a frame. */
private val EARLIER_NEW_PROGRAM_SOURCE: String =
    $$"""
;; A bar that sweeps across the display.
;; The badge calls frame up to 20 times a
;; second. t is the time in milliseconds since
;; the program started. Every frame starts dark.
(module
  (import "badge" "set" (func $set (param i32 i32 i32)))
  (func (export "frame") (param $t i32)
    (local $x i32) (local $y i32)
    ;; one column further every 64 ms
    (local.set $x (i32.rem_u (i32.shr_u (local.get $t) (i32.const 6)) (i32.const 44)))
    (loop $rows
      (call $set (local.get $x) (local.get $y) (i32.const 1))
      (br_if $rows (i32.lt_u
        (local.tee $y (i32.add (local.get $y) (i32.const 1))) (i32.const 11))))))
""".trimStart()

/** True if [source] is what a new program starts as, so nothing the user wrote. */
fun isStarterProgram(source: String): Boolean = source == NEW_PROGRAM_SOURCE || source == EARLIER_NEW_PROGRAM_SOURCE
