package io.github.legion2.badge_dashboard.wasm

/** What a program can do to the badge. */
internal interface Host {
    fun set(
        x: Int,
        y: Int,
        on: Int,
    )

    fun get(
        x: Int,
        y: Int,
    ): Int

    fun rand(): Int
}

internal class Trap(
    val outOfFuel: Boolean,
    message: String,
) : Exception(message)

private fun trap(message: String): Nothing = throw Trap(false, message)

private const val STACK_SLOTS = 1024

// The badge traps on its native stack, at a depth that depends on the functions involved
private const val MAX_CALL_DEPTH = 32

private const val HOST_SET = 0
private const val HOST_GET = 1

/** Runs the functions of one instantiated module. */
internal class Machine(
    module: Module,
    private val code: Code,
    private val host: Host,
) {
    private val imports = module.imports.map { listOf("set", "get", "rand").indexOf(it.field) }.toIntArray()
    private val globals = module.globals.map { it.initial }.toLongArray()
    private val pageBytes = module.memory?.pageBytes ?: 1
    private val maximumBytes = module.memory?.maximumBytes ?: 0
    private var memory = ByteArray(module.memory?.initialBytes ?: 0)
    private val stack = LongArray(STACK_SLOTS)
    private val returnPc = IntArray(MAX_CALL_DEPTH)
    private val returnFp = IntArray(MAX_CALL_DEPTH)
    private val returnFunction = IntArray(MAX_CALL_DEPTH)

    /** In wasm3's units. May go below zero by the segment that used it up. */
    var gasRemaining = 0L
    var instructions = 0L
        private set

    /** Segments charged for; on the badge each charge costs about as much as several instructions. */
    var charges = 0L
        private set
    var hostCalls = 0L
        private set

    init {
        module.data.forEach { segment ->
            val offset = segment.offset.toUInt().toLong()
            if (offset + segment.bytes.size > memory.size) reject("a data segment lies outside the memory")
            segment.bytes.copyInto(memory, offset.toInt())
        }
    }

    private fun address(
        base: Long,
        offset: Int,
        size: Int,
    ): Int {
        val address = (base and 0xffffffffL) + offset.toUInt().toLong()
        if (address + size > memory.size) trap("memory access outside the ${memory.size} bytes of memory")
        return address.toInt()
    }

    private fun read(
        at: Int,
        size: Int,
    ): Long {
        var value = 0L
        for (i in 0 until size) value = value or ((memory[at + i].toLong() and 0xff) shl (8 * i))
        return value
    }

    private fun write(
        at: Int,
        size: Int,
        value: Long,
    ) {
        for (i in 0 until size) memory[at + i] = (value ushr (8 * i)).toByte()
    }

    private fun grow(pages: Int): Int {
        val before = memory.size / pageBytes
        val bytes = memory.size.toLong() + pages.toUInt().toLong() * pageBytes
        if (bytes > maximumBytes) return -1
        memory = memory.copyOf(bytes.toInt())
        return before
    }

    /** Calls a function of the module (not an import) and returns once it has. */
    fun call(
        function: Int,
        vararg arguments: Int,
    ) {
        val ops = code.ops
        val a = code.a
        val b = code.b
        val gas = code.gas
        val stack = stack

        var index = function - imports.size
        var depth = 0
        var fp = 0
        arguments.forEachIndexed { i, argument -> stack[i] = argument.toLong() }
        stack.fill(0, arguments.size, code.locals[index])
        var base = code.locals[index]
        var sp = base
        var pc = code.entry[index]

        while (true) {
            val charge = gas[pc]
            if (charge != 0) {
                gasRemaining -= charge
                charges++
                if (gasRemaining < 0) throw Trap(true, "out of fuel")
            }
            instructions++
            val op = ops[pc]
            when (op) {
                OP_UNREACHABLE -> trap("unreachable instruction reached")
                OP_NOP -> {}
                OP_IF -> if (stack[--sp].toInt() == 0) {
                    pc = a[pc]
                    continue
                }
                OP_JUMP -> {
                    pc = a[pc]
                    continue
                }
                OP_BR, OP_BR_IF, OP_BR_TABLE -> {
                    var target = a[pc]
                    var shape = b[pc]
                    if (op == OP_BR_IF && stack[--sp].toInt() == 0) {
                        pc++
                        continue
                    }
                    if (op == OP_BR_TABLE) {
                        val selector = stack[--sp].toInt()
                        val entry = target + 2 * (if (selector in 0 until shape) selector else shape)
                        target = code.tables[entry]
                        shape = code.tables[entry + 1]
                    }
                    val keep = shape ushr 16
                    val to = base + (shape and 0xffff)
                    if (keep == 1) stack[to] = stack[sp - 1]
                    sp = to + keep
                    pc = target
                    continue
                }
                OP_RETURN -> {
                    val results = code.results[index]
                    if (results == 1) stack[fp] = stack[sp - 1]
                    sp = fp + results
                    if (depth == 0) return
                    depth--
                    pc = returnPc[depth]
                    fp = returnFp[depth]
                    index = returnFunction[depth]
                    base = fp + code.locals[index]
                    continue
                }
                OP_CALL -> {
                    val callee = a[pc]
                    if (callee < imports.size) {
                        hostCalls++
                        when (imports[callee]) {
                            HOST_SET -> {
                                sp -= 3
                                host.set(stack[sp].toInt(), stack[sp + 1].toInt(), stack[sp + 2].toInt())
                            }
                            HOST_GET -> {
                                sp--
                                stack[sp - 1] = host.get(stack[sp - 1].toInt(), stack[sp].toInt()).toLong()
                            }
                            else -> stack[sp++] = host.rand().toLong()
                        }
                    } else {
                        val next = callee - imports.size
                        val frame = sp - code.params[next]
                        val operands = frame + code.locals[next]
                        if (depth == MAX_CALL_DEPTH || operands + code.maxStack[next] > STACK_SLOTS) trap("call stack overflow")
                        returnPc[depth] = pc + 1
                        returnFp[depth] = fp
                        returnFunction[depth] = index
                        depth++
                        stack.fill(0, sp, operands)
                        index = next
                        fp = frame
                        base = operands
                        sp = operands
                        pc = code.entry[next]
                        continue
                    }
                }
                0x1a -> sp--
                0x1b -> {
                    sp -= 2
                    if (stack[sp + 1].toInt() == 0) stack[sp - 1] = stack[sp]
                }
                0x20 -> stack[sp++] = stack[fp + a[pc]]
                0x21 -> stack[fp + a[pc]] = stack[--sp]
                0x22 -> stack[fp + a[pc]] = stack[sp - 1]
                0x23 -> stack[sp++] = globals[a[pc]]
                0x24 -> globals[a[pc]] = stack[--sp]
                0x28 -> stack[sp - 1] = read(address(stack[sp - 1], a[pc], 4), 4).toInt().toLong()
                0x29 -> stack[sp - 1] = read(address(stack[sp - 1], a[pc], 8), 8)
                0x2c, 0x30 -> stack[sp - 1] = read(address(stack[sp - 1], a[pc], 1), 1).toByte().toLong()
                0x2d, 0x31 -> stack[sp - 1] = read(address(stack[sp - 1], a[pc], 1), 1)
                0x2e, 0x32 -> stack[sp - 1] = read(address(stack[sp - 1], a[pc], 2), 2).toShort().toLong()
                0x2f, 0x33 -> stack[sp - 1] = read(address(stack[sp - 1], a[pc], 2), 2)
                0x34 -> stack[sp - 1] = read(address(stack[sp - 1], a[pc], 4), 4).toInt().toLong()
                0x35 -> stack[sp - 1] = read(address(stack[sp - 1], a[pc], 4), 4)
                0x36, 0x3e -> {
                    sp -= 2
                    write(address(stack[sp], a[pc], 4), 4, stack[sp + 1])
                }
                0x37 -> {
                    sp -= 2
                    write(address(stack[sp], a[pc], 8), 8, stack[sp + 1])
                }
                0x3a, 0x3c -> {
                    sp -= 2
                    write(address(stack[sp], a[pc], 1), 1, stack[sp + 1])
                }
                0x3b, 0x3d -> {
                    sp -= 2
                    write(address(stack[sp], a[pc], 2), 2, stack[sp + 1])
                }
                0x3f -> stack[sp++] = (memory.size / pageBytes).toLong()
                0x40 -> stack[sp - 1] = grow(stack[sp - 1].toInt()).toLong()
                0x41 -> stack[sp++] = a[pc].toLong()
                0x42 -> stack[sp++] = code.wide[a[pc]]
                0x45 -> stack[sp - 1] = if (stack[sp - 1].toInt() == 0) 1 else 0
                0x50 -> stack[sp - 1] = if (stack[sp - 1] == 0L) 1 else 0
                0x67 -> stack[sp - 1] = stack[sp - 1].toInt().countLeadingZeroBits().toLong()
                0x68 -> stack[sp - 1] = stack[sp - 1].toInt().countTrailingZeroBits().toLong()
                0x69 -> stack[sp - 1] = stack[sp - 1].toInt().countOneBits().toLong()
                0x79 -> stack[sp - 1] = stack[sp - 1].countLeadingZeroBits().toLong()
                0x7a -> stack[sp - 1] = stack[sp - 1].countTrailingZeroBits().toLong()
                0x7b -> stack[sp - 1] = stack[sp - 1].countOneBits().toLong()
                0xa7 -> stack[sp - 1] = stack[sp - 1].toInt().toLong()
                0xac -> {}
                0xad -> stack[sp - 1] = stack[sp - 1] and 0xffffffffL
                0xc0 -> stack[sp - 1] = stack[sp - 1].toByte().toLong()
                0xc1 -> stack[sp - 1] = stack[sp - 1].toShort().toLong()
                0xc2 -> stack[sp - 1] = stack[sp - 1].toByte().toLong()
                0xc3 -> stack[sp - 1] = stack[sp - 1].toShort().toLong()
                0xc4 -> stack[sp - 1] = stack[sp - 1].toInt().toLong()
                in 0x46..0x4f, in 0x6a..0x78 -> {
                    sp--
                    stack[sp - 1] = i32(op, stack[sp - 1].toInt(), stack[sp].toInt()).toLong()
                }
                in 0x51..0x5a -> {
                    sp--
                    stack[sp - 1] = if (compare64(op, stack[sp - 1], stack[sp])) 1 else 0
                }
                in 0x7c..0x8a -> {
                    sp--
                    stack[sp - 1] = i64(op, stack[sp - 1], stack[sp])
                }
                else -> error("instruction 0x${op.toString(16)} passed validation but cannot run")
            }
            pc++
        }
    }
}

private fun Boolean.toInt() = if (this) 1 else 0

private fun i32(
    op: Int,
    x: Int,
    y: Int,
): Int =
    when (op) {
        0x46 -> (x == y).toInt()
        0x47 -> (x != y).toInt()
        0x48 -> (x < y).toInt()
        0x49 -> (x.toUInt() < y.toUInt()).toInt()
        0x4a -> (x > y).toInt()
        0x4b -> (x.toUInt() > y.toUInt()).toInt()
        0x4c -> (x <= y).toInt()
        0x4d -> (x.toUInt() <= y.toUInt()).toInt()
        0x4e -> (x >= y).toInt()
        0x4f -> (x.toUInt() >= y.toUInt()).toInt()
        0x6a -> x + y
        0x6b -> x - y
        0x6c -> x * y
        0x6d ->
            when {
                y == 0 -> trap("integer division by zero")
                x == Int.MIN_VALUE && y == -1 -> trap("integer overflow")
                else -> x / y
            }
        0x6e -> if (y == 0) trap("integer division by zero") else (x.toUInt() / y.toUInt()).toInt()
        0x6f ->
            when {
                y == 0 -> trap("integer division by zero")
                y == -1 -> 0
                else -> x % y
            }
        0x70 -> if (y == 0) trap("integer division by zero") else (x.toUInt() % y.toUInt()).toInt()
        0x71 -> x and y
        0x72 -> x or y
        0x73 -> x xor y
        0x74 -> x shl y
        0x75 -> x shr y
        0x76 -> x ushr y
        0x77 -> x.rotateLeft(y)
        else -> x.rotateRight(y)
    }

private fun compare64(
    op: Int,
    x: Long,
    y: Long,
): Boolean =
    when (op) {
        0x51 -> x == y
        0x52 -> x != y
        0x53 -> x < y
        0x54 -> x.toULong() < y.toULong()
        0x55 -> x > y
        0x56 -> x.toULong() > y.toULong()
        0x57 -> x <= y
        0x58 -> x.toULong() <= y.toULong()
        0x59 -> x >= y
        else -> x.toULong() >= y.toULong()
    }

private fun i64(
    op: Int,
    x: Long,
    y: Long,
): Long =
    when (op) {
        0x7c -> x + y
        0x7d -> x - y
        0x7e -> x * y
        0x7f ->
            when {
                y == 0L -> trap("integer division by zero")
                x == Long.MIN_VALUE && y == -1L -> trap("integer overflow")
                else -> x / y
            }
        0x80 -> if (y == 0L) trap("integer division by zero") else (x.toULong() / y.toULong()).toLong()
        0x81 ->
            when {
                y == 0L -> trap("integer division by zero")
                y == -1L -> 0
                else -> x % y
            }
        0x82 -> if (y == 0L) trap("integer division by zero") else (x.toULong() % y.toULong()).toLong()
        0x83 -> x and y
        0x84 -> x or y
        0x85 -> x xor y
        0x86 -> x shl y.toInt()
        0x87 -> x shr y.toInt()
        0x88 -> x ushr y.toInt()
        0x89 -> x.rotateLeft(y.toInt())
        else -> x.rotateRight(y.toInt())
    }
