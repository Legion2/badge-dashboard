package io.github.legion2.badge_dashboard.wasm

// Limits of the badge firmware. A module beyond them is refused here as it would be there.
internal const val MAX_LOCALS = 63
private const val MAX_STACK = 63
private const val MAX_NESTING = 11

internal const val OP_UNREACHABLE = 0x00
internal const val OP_NOP = 0x01
internal const val OP_IF = 0x04
internal const val OP_BR = 0x0c
internal const val OP_BR_IF = 0x0d
internal const val OP_BR_TABLE = 0x0e
internal const val OP_RETURN = 0x0f
internal const val OP_CALL = 0x10
internal const val OP_JUMP = 0x100

/**
 * All function bodies, checked and flattened so that running them needs no further checks:
 * one entry per WebAssembly instruction, with branch targets resolved.
 */
internal class Code(
    val ops: IntArray,
    /** First immediate: a branch target, an index, a constant or a memory offset. */
    val a: IntArray,
    /** For branches: how many values to keep, and the operand height to keep them at. */
    val b: IntArray,
    /** Gas charged on reaching this instruction, which is then the first of a segment. */
    val gas: IntArray,
    val wide: LongArray,
    /** Branch tables as (target, keep and height) pairs. */
    val tables: IntArray,
    val entry: IntArray,
    val params: IntArray,
    val locals: IntArray,
    val results: IntArray,
    val maxStack: IntArray,
)

internal fun keepAndHeight(
    keep: Int,
    height: Int,
) = (keep shl 16) or height

private class Control(
    val opcode: Int,
    val height: Int,
    val result: Int,
    val start: Int,
) {
    var unreachable = false
    var hasElse = false

    /** Instructions (or, negative, branch table slots) waiting for the address of this block's end. */
    val patches = mutableListOf<Int>()

    val labelType get() = if (opcode == 0x03) 0 else result
}

private class Lowering(
    private val module: Module,
) {
    val ops = ArrayList<Int>()
    val a = ArrayList<Int>()
    val b = ArrayList<Int>()
    val gas = ArrayList<Int>()
    val wide = ArrayList<Long>()
    val tables = ArrayList<Int>()

    private val types = IntArray(MAX_STACK + 1)
    private var height = 0
    private var deepest = 0
    private val controls = ArrayList<Control>()

    private fun emit(
        op: Int,
        first: Int = 0,
        second: Int = 0,
    ): Int {
        ops += op
        a += first
        b += second
        gas += 0
        return ops.size - 1
    }

    private fun push(type: Int) {
        if (height >= MAX_STACK) reject("operand stack deeper than $MAX_STACK values")
        types[height++] = type
        if (height > deepest) deepest = height
    }

    /** Type 0 stands for a value of unknown type, which only code that never runs can produce. */
    private fun pop(expected: Int = 0): Int {
        val frame = controls.last()
        if (height == frame.height) {
            if (!frame.unreachable) reject("an instruction needs a value that is not on the stack")
            return expected
        }
        val actual = types[--height]
        if (expected != 0 && actual != 0 && actual != expected) reject("an instruction got a value of the wrong type")
        return if (actual != 0) actual else expected
    }

    private fun unreachable() {
        height = controls.last().height
        controls.last().unreachable = true
    }

    private fun label(depth: Int): Control = controls.getOrNull(controls.size - 1 - depth) ?: reject("branch to a block that does not exist")

    private fun branch(
        op: Int,
        target: Control,
    ) {
        val keep = if (target.labelType != 0) 1 else 0
        val pc = emit(op, target.start, keepAndHeight(keep, target.height))
        if (target.opcode != 0x03) target.patches += pc
    }

    private fun Reader.blockType(): Int =
        when (val type = byte()) {
            0x40 -> 0
            I32, I64 -> type
            else -> reject("unsupported block type")
        }

    private fun open(
        opcode: Int,
        result: Int,
        start: Int,
    ) {
        if (controls.size > MAX_NESTING) reject("blocks nested deeper than $MAX_NESTING")
        controls += Control(opcode, height, result, start)
    }

    private fun closeArm(frame: Control) {
        if (frame.result != 0) pop(frame.result)
        if (height != frame.height) reject("a block leaves extra values on the stack")
    }

    fun function(body: Body): Int {
        val entry = ops.size
        val locals = body.type.params + body.locals
        if (locals.size > MAX_LOCALS) reject("more than $MAX_LOCALS parameters and locals")
        val reader = Reader(module.bytes, body.start, body.end)
        height = 0
        deepest = 0
        controls.clear()
        controls += Control(OP_CALL, 0, body.type.results.firstOrNull() ?: 0, 0)

        // wasm3 charges gas per straight-line segment, and for the locals with the first one
        var segmentStart = -1
        var segmentCost = body.locals.size

        while (controls.isNotEmpty()) {
            val opcode = reader.byte()
            if (segmentStart < 0) segmentStart = ops.size
            segmentCost += gasCost(opcode)
            val emitted = ops.size
            val at = reader.position - 1
            try {
                instruction(reader, opcode, locals)
            } catch (rejected: Rejected) {
                throw Rejected(rejected.message ?: "rejected", at)
            }
            if (ops.size != emitted + 1) error("instruction 0x${opcode.toString(16)} must lower to one instruction")
            if (isSegmentEnd(opcode)) {
                gas[segmentStart] = segmentCost
                segmentStart = -1
                segmentCost = 0
            }
        }
        if (!reader.isAtEnd) reject("function body has trailing bytes")
        maxStack += deepest
        return entry
    }

    val maxStack = ArrayList<Int>()

    private fun instruction(
        reader: Reader,
        opcode: Int,
        locals: List<Int>,
    ) = with(reader) {
        fun local(index: Int) = locals.getOrNull(index) ?: reject("local $index does not exist")

        fun global(index: Int) = module.globals.getOrNull(index) ?: reject("global $index does not exist")

        fun memoryOffset(): Int {
            if (module.memory == null) reject("the module uses memory but declares none")
            u32()
            return u32()
        }

        fun load(
            type: Int,
        ) {
            val offset = memoryOffset()
            pop(I32)
            push(type)
            emit(opcode, offset)
        }

        fun store(
            type: Int,
        ) {
            val offset = memoryOffset()
            pop(type)
            pop(I32)
            emit(opcode, offset)
        }

        fun unary(
            from: Int,
            to: Int,
        ) {
            pop(from)
            push(to)
            emit(opcode)
        }

        fun binary(
            from: Int,
            to: Int,
        ) {
            pop(from)
            pop(from)
            push(to)
            emit(opcode)
        }

        when (opcode) {
            OP_UNREACHABLE -> {
                emit(opcode)
                unreachable()
            }
            OP_NOP -> emit(opcode)
            0x02, 0x03 -> {
                val result = blockType()
                emit(OP_NOP)
                open(opcode, result, ops.size)
            }
            OP_IF -> {
                val result = blockType()
                pop(I32)
                val pc = emit(OP_IF)
                open(opcode, result, pc)
            }
            0x05 -> {
                val frame = controls.last()
                if (frame.opcode != OP_IF || frame.hasElse) reject("else without if")
                closeArm(frame)
                frame.patches += emit(OP_JUMP)
                a[frame.start] = ops.size
                frame.hasElse = true
                frame.unreachable = false
            }
            0x0b -> {
                val frame = controls.last()
                closeArm(frame)
                if (frame.opcode == OP_IF && !frame.hasElse) {
                    if (frame.result != 0) reject("if with a result needs an else")
                    a[frame.start] = ops.size + 1
                }
                controls.removeAt(controls.size - 1)
                val isFunctionEnd = controls.isEmpty()
                // A branch out of the function lands on its return, any other one behind the block
                val end = emit(if (isFunctionEnd) OP_RETURN else OP_NOP)
                val target = if (isFunctionEnd) end else end + 1
                frame.patches.forEach { if (it >= 0) a[it] = target else tables[-it - 1] = target }
                if (!isFunctionEnd && frame.result != 0) push(frame.result)
            }
            OP_BR -> {
                val target = label(u32())
                if (target.labelType != 0) pop(target.labelType)
                branch(OP_BR, target)
                unreachable()
            }
            OP_BR_IF -> {
                val target = label(u32())
                pop(I32)
                if (target.labelType != 0) push(pop(target.labelType))
                branch(OP_BR_IF, target)
            }
            OP_BR_TABLE -> {
                val targets = (vector { u32() } + u32()).map { label(it) }
                val type = targets.last().labelType
                if (targets.any { it.labelType != type }) reject("branch table targets disagree")
                pop(I32)
                if (type != 0) pop(type)
                emit(OP_BR_TABLE, tables.size, targets.size - 1)
                targets.forEach { target ->
                    if (target.opcode != 0x03) target.patches += -(tables.size + 1)
                    tables += target.start
                    tables += keepAndHeight(if (type != 0) 1 else 0, target.height)
                }
                unreachable()
            }
            OP_RETURN -> {
                controls.first().result.let { if (it != 0) pop(it) }
                emit(OP_RETURN)
                unreachable()
            }
            OP_CALL -> {
                val index = u32()
                val type = module.typeOf(index)
                type.params.asReversed().forEach { pop(it) }
                type.results.forEach { push(it) }
                emit(OP_CALL, index)
            }
            0x11 -> reject("indirect calls are not supported")
            0x1a -> {
                pop()
                emit(opcode)
            }
            0x1b -> {
                pop(I32)
                val type = pop()
                push(pop(type).let { if (it != 0) it else type })
                emit(opcode)
            }
            0x20 -> u32().let { push(local(it)).also { _ -> emit(opcode, it) } }
            0x21 -> u32().let { pop(local(it)).also { _ -> emit(opcode, it) } }
            0x22 ->
                u32().let {
                    push(pop(local(it)))
                    emit(opcode, it)
                }
            0x23 -> u32().let { push(global(it).type).also { _ -> emit(opcode, it) } }
            0x24 ->
                u32().let {
                    if (!global(it).mutable) reject("global $it cannot be changed")
                    pop(global(it).type)
                    emit(opcode, it)
                }
            0x28, 0x2c, 0x2d, 0x2e, 0x2f -> load(I32)
            0x29, in 0x30..0x35 -> load(I64)
            0x36, 0x3a, 0x3b -> store(I32)
            0x37, in 0x3c..0x3e -> store(I64)
            0x3f, 0x40 -> {
                if (module.memory == null) reject("the module uses memory but declares none")
                if (byte() != 0) reject("only one memory is supported")
                if (opcode == 0x40) pop(I32)
                push(I32)
                emit(opcode)
            }
            0x41 -> s32().let { push(I32).also { _ -> emit(opcode, it) } }
            0x42 ->
                s64().let {
                    push(I64)
                    emit(opcode, wide.size)
                    wide += it
                }
            0x45 -> unary(I32, I32)
            in 0x46..0x4f -> binary(I32, I32)
            0x50 -> unary(I64, I32)
            in 0x51..0x5a -> binary(I64, I32)
            in 0x67..0x69, 0xc0, 0xc1 -> unary(I32, I32)
            in 0x6a..0x78 -> binary(I32, I32)
            in 0x79..0x7b, in 0xc2..0xc4 -> unary(I64, I64)
            in 0x7c..0x8a -> binary(I64, I64)
            0xa7 -> unary(I64, I32)
            0xac, 0xad -> unary(I32, I64)
            0x2a, 0x2b, 0x38, 0x39, 0x43, 0x44, in 0x5b..0x66, in 0x8b..0xa6, in 0xa8..0xab, in 0xae..0xbf ->
                reject("floating point is not supported on the badge")
            else -> reject("unsupported instruction 0x${opcode.toString(16)}")
        }
    }
}

internal fun lower(module: Module): Code {
    val lowering = Lowering(module)
    val entry = module.bodies.map { lowering.function(it) }
    return Code(
        ops = lowering.ops.toIntArray(),
        a = lowering.a.toIntArray(),
        b = lowering.b.toIntArray(),
        gas = lowering.gas.toIntArray(),
        wide = lowering.wide.toLongArray(),
        tables = lowering.tables.toIntArray(),
        entry = entry.toIntArray(),
        params = module.bodies.map { it.type.params.size }.toIntArray(),
        locals = module.bodies.map { it.type.params.size + it.locals.size }.toIntArray(),
        results = module.bodies.map { it.type.results.size }.toIntArray(),
        maxStack = lowering.maxStack.toIntArray(),
    )
}
