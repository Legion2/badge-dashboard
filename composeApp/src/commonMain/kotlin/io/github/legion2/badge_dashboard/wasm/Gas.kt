package io.github.legion2.badge_dashboard.wasm

/** wasm3 counts gas in ten-thousandths, the unit of the ewasm cost table it uses. */
internal const val GAS_UNITS = 10_000

private const val NOMINAL = 1
private const val ARITHMETIC = 45
private const val SHIFT = 67
private const val BRANCH = 90
private const val MEMORY_SIZE = 100
private const val ACCESS = 120
private const val HEAVY = 10_000
private const val DIVIDE = 36_000

private val INTEGER_ARITHMETIC =
    intArrayOf(
        ARITHMETIC, ARITHMETIC, ARITHMETIC, // add, sub, mul
        DIVIDE, DIVIDE, DIVIDE, DIVIDE, // div_s, div_u, rem_s, rem_u
        ARITHMETIC, ARITHMETIC, ARITHMETIC, // and, or, xor
        SHIFT, SHIFT, SHIFT, // shl, shr_s, shr_u
        BRANCH, BRANCH, // rotl, rotr
    )

/** What the badge's interpreter charges for one instruction, so the simulator runs out of fuel where the badge does. */
internal fun gasCost(opcode: Int): Int =
    when (opcode) {
        0x00, 0x01, 0x02, 0x03, 0x04 -> NOMINAL
        0x0b -> 0
        0x05, 0x0c, 0x0d, 0x0f, 0x10 -> BRANCH
        0x0e, 0x1a, 0x1b -> ACCESS
        0x40 -> HEAVY
        0x3f -> MEMORY_SIZE
        in 0x6a..0x78 -> INTEGER_ARITHMETIC[opcode - 0x6a]
        in 0x7c..0x8a -> INTEGER_ARITHMETIC[opcode - 0x7c]
        in 0x20..0x3e -> ACCESS
        0x41, 0x42 -> NOMINAL
        else -> ARITHMETIC
    }

/** The instructions that can transfer control. A segment is charged in full when its first instruction runs. */
internal fun isSegmentEnd(opcode: Int): Boolean =
    when (opcode) {
        0x03, 0x04, 0x05, 0x0b, 0x0c, 0x0d, 0x0e, 0x0f -> true
        else -> false
    }
