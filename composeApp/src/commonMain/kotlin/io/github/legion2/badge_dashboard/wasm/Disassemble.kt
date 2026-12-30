package io.github.legion2.badge_dashboard.wasm

private fun typeName(type: Int) = if (type == I64) "i64" else "i32"

private fun signature(type: FuncType): String =
    listOfNotNull(
        type.params.takeIf { it.isNotEmpty() }?.joinToString(" ", " (param ", ")") { typeName(it) },
        type.results.takeIf { it.isNotEmpty() }?.joinToString(" ", " (result ", ")") { typeName(it) },
    ).joinToString("")

private fun quoted(bytes: ByteArray): String =
    bytes.joinToString("", "\"", "\"") { byte ->
        val code = byte.toInt() and 0xff
        if (code in 0x20..0x7e && code != '"'.code && code != '\\'.code) code.toChar().toString() else "\\" + code.toString(16).padStart(2, '0')
    }

private val PLAIN_NAMES = PLAIN_INSTRUCTIONS.entries.associate { (name, opcode) -> opcode to name }
private val MEMORY_NAMES = MEMORY_INSTRUCTIONS.entries.associate { (name, op) -> op.first to (name to op.second) }

/**
 * Writes a module the badge accepts as program text, one instruction per line, so that a program
 * that only exists compiled can be read and changed. Compiling the text gives an equivalent module.
 *
 * @throws IllegalArgumentException if the badge would not accept the module
 */
fun wasmToWat(wasm: ByteArray): String {
    val module =
        try {
            parseModule(wasm)
        } catch (rejected: Rejected) {
            throw IllegalArgumentException(rejected.message)
        }
    val exportNames = module.exports.entries.associate { (name, index) -> index to name }
    val used = HashSet<String>()

    fun identifier(wanted: String): String {
        val clean = wanted.filter { it.isLetterOrDigit() || it == '_' }.ifEmpty { "f" }
        var name = clean
        var suffix = 2
        while (!used.add(name)) name = "$clean${suffix++}"
        return "$$name"
    }

    val functionNames =
        module.imports.map { identifier(it.field) } +
            module.bodies.indices.map { index -> identifier(exportNames[module.imports.size + index] ?: "f$index") }

    val lines = ArrayList<String>()
    lines += "(module"
    module.imports.forEachIndexed { index, import ->
        lines += "  (import \"${import.module}\" \"${import.field}\" (func ${functionNames[index]}${signature(import.type)}))"
    }
    module.memory?.let { memory ->
        lines +=
            if (memory.pageBytes == 65536) {
                "  (memory ${memory.initialBytes / 65536})"
            } else {
                "  (memory ${memory.initialBytes / memory.pageBytes} ${memory.maximumBytes / memory.pageBytes} (pagesize ${memory.pageBytes}))"
            }
    }
    module.globals.forEachIndexed { index, global ->
        val type = typeName(global.type)
        lines += "  (global \$g$index ${if (global.mutable) "(mut $type)" else type} ($type.const ${global.initial}))"
    }
    module.bodies.forEachIndexed { index, body ->
        val number = module.imports.size + index
        val export = exportNames[number]?.let { " (export \"$it\")" }.orEmpty()
        lines += "  (func ${functionNames[number]}$export${signature(body.type)}"
        if (body.locals.isNotEmpty()) lines += body.locals.joinToString(" ", "    (local ", ")") { typeName(it) }
        val reader = Reader(module.bytes, body.start, body.end)
        var depth = 0

        fun line(
            text: String,
            at: Int = depth,
        ) {
            lines += "    " + "  ".repeat(at.coerceAtLeast(0)) + text
        }

        fun blockType() =
            when (val type = reader.byte()) {
                0x40 -> ""
                else -> " (result ${typeName(type)})"
            }
        while (!reader.isAtEnd) {
            val opcode = reader.byte()
            val memoryOp = MEMORY_NAMES[opcode]
            when {
                opcode == 0x02 -> line("block" + blockType()).also { depth++ }
                opcode == 0x03 -> line("loop" + blockType()).also { depth++ }
                opcode == OP_IF -> line("if" + blockType()).also { depth++ }
                opcode == 0x05 -> line("else", depth - 1)
                opcode == 0x0b -> if (--depth >= 0) line("end")
                opcode == OP_BR -> line("br ${reader.u32()}")
                opcode == OP_BR_IF -> line("br_if ${reader.u32()}")
                opcode == OP_BR_TABLE -> line("br_table " + (reader.vector { u32() } + reader.u32()).joinToString(" "))
                opcode == OP_CALL -> line("call " + reader.u32().let { functionNames.getOrNull(it) ?: it.toString() })
                opcode in 0x20..0x22 -> line(listOf("local.get", "local.set", "local.tee")[opcode - 0x20] + " ${reader.u32()}")
                opcode == 0x23 -> line("global.get \$g${reader.u32()}")
                opcode == 0x24 -> line("global.set \$g${reader.u32()}")
                memoryOp != null -> {
                    val alignment = reader.u32()
                    val offset = reader.u32()
                    line(
                        memoryOp.first +
                            (if (offset != 0) " offset=${offset.toUInt()}" else "") +
                            (if (alignment != memoryOp.second) " align=${1 shl alignment}" else ""),
                    )
                }
                opcode == 0x3f || opcode == 0x40 -> {
                    reader.byte()
                    line(if (opcode == 0x3f) "memory.size" else "memory.grow")
                }
                opcode == 0x41 -> line("i32.const ${reader.s32()}")
                opcode == 0x42 -> line("i64.const ${reader.s64()}")
                else -> line(PLAIN_NAMES[opcode] ?: throw IllegalArgumentException("unsupported instruction 0x${opcode.toString(16)}"))
            }
        }
        lines += "  )"
    }
    module.start?.let { lines += "  (start ${functionNames.getOrNull(it) ?: it})" }
    module.data.forEach { segment -> lines += "  (data (i32.const ${segment.offset}) ${quoted(segment.bytes)})" }
    lines += ")"
    return lines.joinToString("\n", postfix = "\n")
}
