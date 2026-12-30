package io.github.legion2.badge_dashboard.wasm

const val BADGE_COLUMNS = 44
const val BADGE_ROWS = 11

/** How the badge firmware reports the fate of a program. */
enum class ProgramStatus {
    OK,

    /** The module is malformed or beyond what the badge accepts. */
    REJECTED,

    /** The program failed while running, for example by dividing by zero. */
    TRAPPED,

    /** A frame did not finish within its fuel. */
    OUT_OF_FUEL,
}

/**
 * One call of the program's `frame` function.
 *
 * @property columns the picture, one entry per column with row 0 in the lowest bit; null unless [status] is OK
 * @property gas fuel used, of [BadgeProgram.GAS_PER_FRAME]
 * @property instructions WebAssembly instructions executed
 * @property charges fuel charges made, one per straight-line stretch of code
 * @property hostCalls calls of set, get and rand
 */
class Frame(
    val status: ProgramStatus,
    val columns: IntArray?,
    val gas: Int,
    val instructions: Long,
    val charges: Long,
    val hostCalls: Long,
    val message: String? = null,
)

sealed interface LoadResult {
    class Loaded(
        val program: BadgeProgram,
    ) : LoadResult

    class Failed(
        val status: ProgramStatus,
        val message: String,
        /** The byte of the module that was refused, where that is known. */
        val offset: Int? = null,
    ) : LoadResult
}

/**
 * Runs a badge animation the way the badge firmware does: same host functions, same limits, same fuel.
 * What it cannot check is whether the program fits the badge's RAM.
 */
class BadgeProgram private constructor(
    module: Module,
    code: Code,
    private val frameFunction: Int,
    seed: Int,
) {
    private var random = seed
    private var previous = IntArray(BADGE_COLUMNS)
    private var next = IntArray(BADGE_COLUMNS)
    private var failure: Frame? = null

    private val host =
        object : Host {
            private fun onDisplay(
                x: Int,
                y: Int,
            ) = x in 0 until BADGE_COLUMNS && y in 0 until BADGE_ROWS

            override fun set(
                x: Int,
                y: Int,
                on: Int,
            ) {
                if (onDisplay(x, y)) next[x] = if (on != 0) next[x] or (1 shl y) else next[x] and (1 shl y).inv()
            }

            override fun get(
                x: Int,
                y: Int,
            ): Int = if (onDisplay(x, y)) (previous[x] ushr y) and 1 else 0

            // xorshift32, as in the firmware
            override fun rand(): Int {
                random = random xor (random shl 13)
                random = random xor (random ushr 17)
                random = random xor (random shl 5)
                return random
            }
        }

    private val machine = Machine(module, code, host)

    private fun run(
        function: Int,
        vararg arguments: Int,
    ): Frame {
        val instructions = machine.instructions
        val charges = machine.charges
        val hostCalls = machine.hostCalls
        machine.gasRemaining = GAS_PER_FRAME.toLong() * GAS_UNITS

        fun frame(
            status: ProgramStatus,
            message: String? = null,
        ) = Frame(
            status = status,
            columns = if (status == ProgramStatus.OK) next.copyOf() else null,
            gas = ((GAS_PER_FRAME.toLong() * GAS_UNITS - machine.gasRemaining) / GAS_UNITS).toInt().coerceAtMost(GAS_PER_FRAME),
            instructions = machine.instructions - instructions,
            charges = machine.charges - charges,
            hostCalls = machine.hostCalls - hostCalls,
            message = message,
        )
        return try {
            machine.call(function, *arguments)
            frame(ProgramStatus.OK)
        } catch (trap: Trap) {
            frame(if (trap.outOfFuel) ProgramStatus.OUT_OF_FUEL else ProgramStatus.TRAPPED, trap.message)
        }
    }

    /**
     * Draws the frame for [timeMs] milliseconds after the program started. The program can read back
     * [shown], the picture on the display, which is normally its own last frame.
     * A program that failed stays failed, as the badge unloads it.
     */
    fun frame(
        timeMs: Int,
        shown: IntArray = previous,
    ): Frame {
        failure?.let { return it }
        previous = shown
        next = IntArray(BADGE_COLUMNS)
        return run(frameFunction, timeMs).also {
            if (it.status == ProgramStatus.OK) previous = next else failure = it
        }
    }

    companion object {
        const val GAS_PER_FRAME = 1000
        const val MAX_MODULE_BYTES = 4096

        fun load(
            wasm: ByteArray,
            seed: Int = 0x2545f491,
        ): LoadResult =
            try {
                if (wasm.size > MAX_MODULE_BYTES) reject("module of ${wasm.size} bytes exceeds the badge limit of $MAX_MODULE_BYTES")
                val module = parseModule(wasm)
                val frameFunction = module.exports["frame"] ?: reject("the module does not export a function named frame")
                if (frameFunction < module.imports.size || module.typeOf(frameFunction) != FuncType(listOf(I32), emptyList())) {
                    reject("frame must take one i32 and return nothing")
                }
                module.start?.let {
                    if (it < module.imports.size || module.typeOf(it) != FuncType(emptyList(), emptyList())) reject("malformed start function")
                }
                val program = BadgeProgram(module, lower(module), frameFunction, seed)
                val started = module.start?.let { program.run(it) }
                if (started != null && started.status != ProgramStatus.OK) {
                    LoadResult.Failed(started.status, "start function: ${started.message}")
                } else {
                    program.next = IntArray(BADGE_COLUMNS)
                    LoadResult.Loaded(program)
                }
            } catch (rejected: Rejected) {
                LoadResult.Failed(ProgramStatus.REJECTED, rejected.message ?: "rejected", rejected.offset)
            }
    }
}
