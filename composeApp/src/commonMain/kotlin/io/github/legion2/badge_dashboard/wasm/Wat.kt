package io.github.legion2.badge_dashboard.wasm

/** A place in the source text, both counted from 1. */
data class SourcePosition(
    val line: Int,
    val column: Int,
)

/** Why a program text could not be compiled, and where. */
class WatError(
    val position: SourcePosition,
    message: String,
) : Exception(message)

/** A compiled program, which remembers where in the source each instruction came from. */
class CompiledProgram internal constructor(
    val wasm: ByteArray,
    private val offsets: IntArray,
    private val positions: List<SourcePosition>,
) {
    /** The source of the instruction at byte [offset] of the module, if that byte is part of one. */
    fun positionOf(offset: Int): SourcePosition? {
        var low = 0
        var high = offsets.size - 1
        while (low < high) {
            val middle = (low + high + 1) / 2
            if (offsets[middle] <= offset) low = middle else high = middle - 1
        }
        return positions.getOrNull(low).takeIf { offsets.isNotEmpty() && offsets[low] <= offset }
    }
}

private fun fail(
    at: SourcePosition,
    message: String,
): Nothing = throw WatError(at, message)

private sealed class Node {
    abstract val at: SourcePosition
}

private class Atom(
    val text: String,
    override val at: SourcePosition,
) : Node()

private class Text(
    val bytes: ByteArray,
    override val at: SourcePosition,
) : Node()

private class Group(
    val items: List<Node>,
    override val at: SourcePosition,
    val end: SourcePosition,
) : Node() {
    val head: String? get() = (items.firstOrNull() as? Atom)?.text
}

/** Splits the text into parentheses, words and strings. Comments are `;; to the end of the line` and `(; nested ;)`. */
private class Parser(
    private val source: String,
) {
    private var index = 0
    private var line = 1
    private var column = 1

    private fun here() = SourcePosition(line, column)

    private fun advance(): Char {
        val c = source[index++]
        if (c == '\n') {
            line++
            column = 1
        } else {
            column++
        }
        return c
    }

    private fun startsWith(text: String) = source.startsWith(text, index)

    private fun skipBlank() {
        while (index < source.length) {
            when {
                source[index].isWhitespace() -> advance()
                startsWith(";;") -> while (index < source.length && source[index] != '\n') advance()
                startsWith("(;") -> {
                    val start = here()
                    var depth = 0
                    do {
                        if (index >= source.length) fail(start, "this comment is never closed")
                        when {
                            startsWith("(;") -> {
                                depth++
                                advance()
                                advance()
                            }
                            startsWith(";)") -> {
                                depth--
                                advance()
                                advance()
                            }
                            else -> advance()
                        }
                    } while (depth > 0)
                }
                else -> return
            }
        }
    }

    private fun string(): Text {
        val start = here()
        val bytes = ArrayList<Byte>()
        advance()
        while (true) {
            if (index >= source.length || source[index] == '\n') fail(start, "this string is never closed")
            val at = here()
            val c = advance()
            when {
                c == '"' -> return Text(bytes.toByteArray(), start)
                c != '\\' -> c.toString().encodeToByteArray().forEach { bytes += it }
                else -> {
                    if (index >= source.length) fail(start, "this string is never closed")
                    when (val escape = advance()) {
                        'n' -> bytes += '\n'.code.toByte()
                        't' -> bytes += '\t'.code.toByte()
                        'r' -> bytes += '\r'.code.toByte()
                        '"', '\'', '\\' -> bytes += escape.code.toByte()
                        'u' -> {
                            val close = source.indexOf('}', index)
                            val code =
                                if (index < source.length && source[index] == '{' && close > index) {
                                    source.substring(index + 1, close).toIntOrNull(16)
                                } else {
                                    null
                                }
                            if (code == null || code !in 0..0x10ffff || code in 0xd800..0xdfff) fail(at, "malformed \\u{...} escape")
                            while (index <= close) advance()
                            val text = if (code < 0x10000) code.toChar().toString() else charArrayOf(Char.MIN_HIGH_SURROGATE + ((code - 0x10000) shr 10), Char.MIN_LOW_SURROGATE + ((code - 0x10000) and 0x3ff)).concatToString()
                            text.encodeToByteArray().forEach { bytes += it }
                        }
                        else -> {
                            val digits = if (index < source.length) "$escape${source[index]}" else ""
                            val value = digits.toIntOrNull(16) ?: fail(at, "unknown escape in a string")
                            advance()
                            bytes += value.toByte()
                        }
                    }
                }
            }
        }
    }

    fun parse(): List<Node> {
        class Open(
            val at: SourcePosition,
            val items: ArrayList<Node> = ArrayList(),
        )

        val stack = arrayListOf(Open(here()))
        while (true) {
            skipBlank()
            if (index >= source.length) break
            val at = here()
            when (source[index]) {
                '(' -> {
                    advance()
                    stack += Open(at)
                }
                ')' -> {
                    if (stack.size == 1) fail(at, "this ) has no matching (")
                    advance()
                    val closed = stack.removeAt(stack.size - 1)
                    stack.last().items += Group(closed.items, closed.at, at)
                }
                '"' -> stack.last().items += string()
                else -> {
                    val start = index
                    while (index < source.length && !source[index].isWhitespace() && source[index] !in "()\"" && !startsWith(";;")) advance()
                    stack.last().items += Atom(source.substring(start, index), at)
                }
            }
        }
        if (stack.size > 1) fail(stack.last().at, "this ( is never closed")
        return stack.single().items
    }
}

/** Walks the items of one parenthesis. */
private class Cursor(
    private val items: List<Node>,
    private var index: Int,
    /** Where to point when something is missing at the end. */
    val end: SourcePosition,
) {
    constructor(group: Group, skip: Int = 1) : this(group.items, skip, group.end)

    val isAtEnd get() = index >= items.size

    fun peek(): Node? = items.getOrNull(index)

    fun next(what: String): Node = items.getOrNull(index++) ?: fail(end, "$what is missing here")

    fun atom(what: String): Atom = next(what).let { it as? Atom ?: fail(it.at, "expected $what") }

    fun text(what: String): Text = next(what).let { it as? Text ?: fail(it.at, "expected $what in double quotes") }

    /** The next item if it is a parenthesis starting with [head]. */
    fun group(head: String): Group? = (peek() as? Group)?.takeIf { it.head == head }?.also { index++ }

    /** The next item if it is a name like `$x`. */
    fun name(): Atom? = (peek() as? Atom)?.takeIf { it.text.startsWith("$") }?.also { index++ }

    fun finish() {
        peek()?.let { fail(it.at, "unexpected ${describe(it)}") }
    }
}

private fun describe(node: Node) =
    when (node) {
        is Atom -> "\"${node.text}\""
        is Text -> "string"
        is Group -> node.head?.let { "($it ...)" } ?: "parenthesis"
    }

private class Bytes {
    private var data = ByteArray(64)
    var size = 0
        private set

    fun byte(value: Int) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value.toByte()
    }

    fun bytes(values: ByteArray) = values.forEach { byte(it.toInt()) }

    fun u32(value: Int) {
        var rest = value.toLong() and 0xffffffffL
        do {
            val low = (rest and 0x7f).toInt()
            rest = rest ushr 7
            byte(if (rest != 0L) low or 0x80 else low)
        } while (rest != 0L)
    }

    fun signed(value: Long) {
        var rest = value
        while (true) {
            val low = (rest and 0x7f).toInt()
            rest = rest shr 7
            val done = (rest == 0L && low and 0x40 == 0) || (rest == -1L && low and 0x40 != 0)
            byte(if (done) low else low or 0x80)
            if (done) return
        }
    }

    fun name(text: ByteArray) {
        u32(text.size)
        bytes(text)
    }

    fun toByteArray(): ByteArray = data.copyOf(size)
}

private val VALUE_TYPES = mapOf("i32" to I32, "i64" to I64)

private fun valueType(atom: Atom): Int =
    VALUE_TYPES[atom.text]
        ?: if (atom.text == "f32" || atom.text == "f64") {
            fail(atom.at, "floating point is not supported on the badge, use i32")
        } else {
            fail(atom.at, "expected a type, i32 or i64")
        }

private fun isNumber(text: String) = text.isNotEmpty() && (text[0].isDigit() || ((text[0] == '-' || text[0] == '+') && text.length > 1 && text[1].isDigit()))

/** An integer as WebAssembly text writes it: decimal or 0x hex, with optional sign and underscores. */
private fun integer(
    atom: Atom,
    bits: Int,
): Long {
    var text = atom.text
    val negative = text.startsWith("-")
    if (negative || text.startsWith("+")) text = text.substring(1)
    val hex = text.startsWith("0x") || text.startsWith("0X")
    val digits = (if (hex) text.substring(2) else text).replace("_", "")
    val magnitude =
        digits.takeIf { it.isNotEmpty() && text.first() != '_' }?.toULongOrNull(if (hex) 16 else 10)
            ?: fail(atom.at, "expected a whole number")
    val limit = if (bits == 32) 0xffffffffuL else ULong.MAX_VALUE
    val lowest = if (bits == 32) 0x80000000uL else 0x8000000000000000uL
    if (if (negative) magnitude > lowest else magnitude > limit) fail(atom.at, "this number does not fit in $bits bits")
    val value = if (negative) -magnitude.toLong() else magnitude.toLong()
    return if (bits == 32) value.toInt().toLong() else value
}

private fun unsigned(atom: Atom): Int {
    if (atom.text.startsWith("-") || atom.text.startsWith("+")) fail(atom.at, "expected a number that is not negative")
    return integer(atom, 32).toInt()
}

private class MemoryOp(
    val opcode: Int,
    val alignment: Int,
)

/** Instructions without anything after the opcode. Also used to turn a module back into text. */
internal val PLAIN_INSTRUCTIONS: Map<String, Int> =
    buildMap {
        put("unreachable", 0x00)
        put("nop", 0x01)
        put("return", 0x0f)
        put("drop", 0x1a)
        put("select", 0x1b)
        val compare = listOf("eq", "ne", "lt_s", "lt_u", "gt_s", "gt_u", "le_s", "le_u", "ge_s", "ge_u")
        val arithmetic =
            listOf("clz", "ctz", "popcnt", "add", "sub", "mul", "div_s", "div_u", "rem_s", "rem_u", "and", "or", "xor", "shl", "shr_s", "shr_u", "rotl", "rotr")
        put("i32.eqz", 0x45)
        compare.forEachIndexed { index, name -> put("i32.$name", 0x46 + index) }
        put("i64.eqz", 0x50)
        compare.forEachIndexed { index, name -> put("i64.$name", 0x51 + index) }
        arithmetic.forEachIndexed { index, name -> put("i32.$name", 0x67 + index) }
        arithmetic.forEachIndexed { index, name -> put("i64.$name", 0x79 + index) }
        put("i32.wrap_i64", 0xa7)
        put("i64.extend_i32_s", 0xac)
        put("i64.extend_i32_u", 0xad)
        put("i32.extend8_s", 0xc0)
        put("i32.extend16_s", 0xc1)
        put("i64.extend8_s", 0xc2)
        put("i64.extend16_s", 0xc3)
        put("i64.extend32_s", 0xc4)
    }

/** Loads and stores, with the alignment they have when none is written, as a power of two. */
internal val MEMORY_INSTRUCTIONS: Map<String, Pair<Int, Int>> =
    mapOf(
        "i32.load" to (0x28 to 2),
        "i64.load" to (0x29 to 3),
        "i32.load8_s" to (0x2c to 0),
        "i32.load8_u" to (0x2d to 0),
        "i32.load16_s" to (0x2e to 1),
        "i32.load16_u" to (0x2f to 1),
        "i64.load8_s" to (0x30 to 0),
        "i64.load8_u" to (0x31 to 0),
        "i64.load16_s" to (0x32 to 1),
        "i64.load16_u" to (0x33 to 1),
        "i64.load32_s" to (0x34 to 2),
        "i64.load32_u" to (0x35 to 2),
        "i32.store" to (0x36 to 2),
        "i64.store" to (0x37 to 3),
        "i32.store8" to (0x3a to 0),
        "i32.store16" to (0x3b to 1),
        "i64.store8" to (0x3c to 0),
        "i64.store16" to (0x3d to 1),
        "i64.store32" to (0x3e to 2),
    )

private val UNSUPPORTED =
    mapOf(
        "call_indirect" to "indirect calls are not supported on the badge",
        "return_call" to "tail calls are not supported on the badge",
        "memory.copy" to "memory.copy is not supported on the badge, use a loop",
        "memory.fill" to "memory.fill is not supported on the badge, use a loop",
        "memory.init" to "memory.init is not supported on the badge",
        "data.drop" to "data.drop is not supported on the badge",
    )

private class Function(
    val type: Int,
    val paramNames: List<Atom?>,
    val rest: Cursor,
    val at: SourcePosition,
)

private class Export(
    val name: Text,
    val kind: Int,
    /** Either a reference still to be resolved, or the index itself. */
    val reference: Atom?,
    val index: Int,
)

private class Assembler {
    private val types = ArrayList<FuncType>()
    private val typeNames = HashMap<String, Int>()
    private val imports = ArrayList<Triple<Text, Text, Int>>()
    private val functions = ArrayList<Function>()
    private val functionNames = HashMap<String, Int>()
    private val globalNames = HashMap<String, Int>()
    private val globals = ArrayList<ByteArray>()
    private var memory: ByteArray? = null
    private var memoryName: String? = null
    private val exports = ArrayList<Export>()
    private var start: Atom? = null
    private val data = ArrayList<ByteArray>()

    private val offsets = ArrayList<Int>()
    private val positions = ArrayList<SourcePosition>()

    private fun <T> declare(
        names: HashMap<String, T>,
        name: Atom?,
        value: T,
        what: String,
    ) {
        if (name == null) return
        if (name.text in names) fail(name.at, "there already is a $what named ${name.text}")
        names[name.text] = value
    }

    private fun resolve(
        names: Map<String, Int>,
        count: Int,
        reference: Atom,
        what: String,
    ): Int {
        if (reference.text.startsWith("$")) return names[reference.text] ?: fail(reference.at, "there is no $what named ${reference.text}")
        if (!isNumber(reference.text)) fail(reference.at, "expected the name or number of a $what")
        return unsigned(reference).also { if (it !in 0 until count) fail(reference.at, "$what $it does not exist") }
    }

    private fun functionIndex(reference: Atom) = resolve(functionNames, imports.size + functions.size, reference, "function")

    private fun typeIndex(type: FuncType): Int = types.indexOf(type).takeIf { it >= 0 } ?: types.size.also { types += type }

    /** `(param ...)` and `(result ...)` in that order, with the names of the parameters. */
    private fun signature(cursor: Cursor): Pair<FuncType, List<Atom?>> {
        val params = ArrayList<Int>()
        val names = ArrayList<Atom?>()
        val results = ArrayList<Int>()
        while (true) {
            val group = cursor.group("param") ?: break
            val items = Cursor(group)
            val name = items.name()
            if (name != null) {
                params += valueType(items.atom("the type of the parameter"))
                names += name
                items.finish()
            } else {
                while (!items.isAtEnd) {
                    params += valueType(items.atom("a type"))
                    names += null
                }
            }
        }
        while (true) {
            val group = cursor.group("result") ?: break
            val items = Cursor(group)
            while (!items.isAtEnd) results += valueType(items.atom("a type"))
            if (results.size > 1) fail(group.at, "functions with several results are not supported on the badge")
        }
        (cursor.peek() as? Group)?.takeIf { it.head == "param" }?.let { fail(it.at, "parameters have to come before the result") }
        return FuncType(params, results) to names
    }

    private fun typeUse(cursor: Cursor): Pair<Int, List<Atom?>> {
        val explicit = cursor.group("type")
        val (inline, names) = signature(cursor)
        if (explicit == null) return typeIndex(inline) to names
        val items = Cursor(explicit)
        val reference = items.atom("the name or number of a type")
        items.finish()
        val index = resolve(typeNames, types.size, reference, "type")
        val declared = types[index]
        if ((inline.params.isNotEmpty() || inline.results.isNotEmpty()) && inline != declared) {
            fail(explicit.at, "the parameters and result differ from type ${reference.text}")
        }
        return index to names.ifEmpty { List(declared.params.size) { null } }
    }

    private fun inlineExports(
        cursor: Cursor,
        kind: Int,
        index: Int,
    ) {
        while (true) {
            val group = cursor.group("export") ?: break
            val items = Cursor(group)
            exports += Export(items.text("the name of the export"), kind, null, index)
            items.finish()
        }
    }

    private fun declareType(field: Group) {
        val cursor = Cursor(field)
        val name = cursor.name()
        val function = cursor.group("func") ?: fail(cursor.peek()?.at ?: field.end, "expected (func ...) in a type")
        cursor.finish()
        val items = Cursor(function)
        val (type, _) = signature(items)
        items.finish()
        declare(typeNames, name, types.size, "type")
        types += type
    }

    private fun declareImport(
        module: Text,
        fieldName: Text,
        name: Atom?,
        cursor: Cursor,
        at: SourcePosition,
    ) {
        if (functions.isNotEmpty()) fail(at, "imports have to come before the functions of the module")
        declare(functionNames, name, imports.size, "function")
        val (type, _) = typeUse(cursor)
        cursor.finish()
        imports += Triple(module, fieldName, type)
    }

    private fun declareFunction(field: Group) {
        val cursor = Cursor(field)
        val name = cursor.name()
        val index = imports.size + functions.size
        val exportsBefore = exports.size
        inlineExports(cursor, 0, index)
        val import = cursor.group("import")
        if (import != null) {
            val items = Cursor(import)
            val module = items.text("the module name")
            val fieldName = items.text("the function name")
            items.finish()
            // The index was taken as if this were a function defined here
            val imported = imports.size
            for (i in exportsBefore until exports.size) exports[i] = exports[i].let { Export(it.name, it.kind, null, imported) }
            declareImport(module, fieldName, name, cursor, field.at)
            return
        }
        declare(functionNames, name, index, "function")
        val (type, names) = typeUse(cursor)
        functions += Function(type, names, cursor, field.at)
    }

    private fun constant(
        cursor: Cursor,
        type: Int?,
        at: SourcePosition,
    ): ByteArray {
        // Either (i32.const 1) or the same without parentheses
        val group = cursor.peek() as? Group
        val items = if (group != null) Cursor(group, 0).also { cursor.next("a constant") } else cursor
        val instruction = items.atom("a constant like (i32.const 0)")
        val bits =
            when (instruction.text) {
                "i32.const" -> 32
                "i64.const" -> 64
                else -> fail(instruction.at, "only i32.const and i64.const can be used here")
            }
        if (type != null && type != (if (bits == 32) I32 else I64)) fail(instruction.at, "the constant has another type than the global")
        val value = integer(items.atom("a number"), bits)
        if (group != null) items.finish()
        return Bytes()
            .apply {
                byte(if (bits == 32) 0x41 else 0x42)
                signed(value)
                byte(0x0b)
            }.toByteArray()
            .also { if (it.isEmpty()) fail(at, "a constant is missing") }
    }

    private fun declareMemory(field: Group) {
        if (memory != null) fail(field.at, "only one memory is supported")
        val cursor = Cursor(field)
        memoryName = cursor.name()?.text
        inlineExports(cursor, 2, 0)
        cursor.group("import")?.let { fail(it.at, "only functions can be imported") }
        val initial = unsigned(cursor.atom("the size of the memory"))
        val maximum = (cursor.peek() as? Atom)?.let { unsigned(cursor.atom("the largest size")) }
        val pageSize =
            cursor.group("pagesize")?.let { group ->
                val items = Cursor(group)
                val size = items.atom("the page size in bytes")
                items.finish()
                val bytes = unsigned(size)
                if (bytes <= 0 || bytes and (bytes - 1) != 0) fail(size.at, "the page size has to be 1 or 65536")
                bytes.countTrailingZeroBits()
            }
        cursor.finish()
        if (maximum != null && maximum.toUInt() < initial.toUInt()) fail(field.at, "the largest size is below the initial size")
        memory =
            Bytes()
                .apply {
                    byte((if (maximum != null) 0x01 else 0) or (if (pageSize != null) 0x08 else 0))
                    u32(initial)
                    maximum?.let { u32(it) }
                    pageSize?.let { u32(it) }
                }.toByteArray()
    }

    private fun declareGlobal(field: Group) {
        val cursor = Cursor(field)
        declare(globalNames, cursor.name(), globals.size, "global")
        inlineExports(cursor, 3, globals.size)
        cursor.group("import")?.let { fail(it.at, "only functions can be imported") }
        val mutable = cursor.group("mut")
        val type =
            if (mutable != null) {
                Cursor(mutable).let { items -> valueType(items.atom("a type")).also { items.finish() } }
            } else {
                valueType(cursor.atom("the type of the global, like (mut i32)"))
            }
        val initial = constant(cursor, type, field.end)
        cursor.finish()
        globals +=
            Bytes()
                .apply {
                    byte(type)
                    byte(if (mutable != null) 1 else 0)
                    bytes(initial)
                }.toByteArray()
    }

    private fun declareData(field: Group) {
        val cursor = Cursor(field)
        cursor.name()
        cursor.group("memory")
        val offset = cursor.group("offset")
        val position =
            when {
                offset != null -> Cursor(offset).let { items -> constant(items, I32, offset.end).also { items.finish() } }
                cursor.peek() is Group -> constant(cursor, I32, field.end)
                else -> fail(cursor.peek()?.at ?: field.end, "expected where the data goes, like (i32.const 0)")
            }
        val content = Bytes()
        while (!cursor.isAtEnd) content.bytes(cursor.text("the data").bytes)
        data +=
            Bytes()
                .apply {
                    u32(0)
                    bytes(position)
                    name(content.toByteArray())
                }.toByteArray()
        if (memory == null) fail(field.at, "data needs a (memory ...) declared before it")
    }

    private fun declareExport(field: Group) {
        val cursor = Cursor(field)
        val name = cursor.text("the name of the export")
        val target = cursor.next("what to export, like (func \$frame)") as? Group
        val kind =
            when (target?.head) {
                "func" -> 0
                "memory" -> 2
                "global" -> 3
                else -> fail(target?.at ?: field.at, "expected (func ...), (memory ...) or (global ...)")
            }
        val items = Cursor(target)
        val reference = items.atom("a name or number")
        items.finish()
        cursor.finish()
        exports += Export(name, kind, reference, 0)
    }

    private fun declareFields(fields: List<Node>) {
        val groups = fields.map { it as? Group ?: fail(it.at, "expected a parenthesis like (func ...)") }
        groups.filter { it.head == "type" }.forEach { declareType(it) }
        for (field in groups) {
            when (field.head) {
                "type" -> Unit
                "import" -> {
                    val cursor = Cursor(field)
                    val module = cursor.text("the module name")
                    val name = cursor.text("the function name")
                    val function = cursor.next("what to import, like (func \$set (param i32 i32 i32))") as? Group
                    if (function?.head != "func") fail(function?.at ?: field.at, "only functions can be imported")
                    cursor.finish()
                    val items = Cursor(function)
                    declareImport(module, name, items.name(), items, field.at)
                }
                "func" -> declareFunction(field)
                "memory" -> declareMemory(field)
                "global" -> declareGlobal(field)
                "data" -> declareData(field)
                "export" -> declareExport(field)
                "start" -> {
                    if (start != null) fail(field.at, "there already is a start function")
                    val cursor = Cursor(field)
                    start = cursor.atom("the name or number of a function")
                    cursor.finish()
                }
                "table", "elem" -> fail(field.at, "tables are not supported on the badge")
                null -> fail(field.at, "expected a word like func after the (")
                else -> fail(field.at, "(${field.head} ...) is not supported on the badge")
            }
        }
    }

    /** Turns the body of one function into bytes. */
    private inner class Body(
        function: Function,
    ) {
        val out = Bytes()
        val marks = ArrayList<Pair<Int, SourcePosition>>()
        private val localNames = HashMap<String, Int>()
        private val localTypes = ArrayList<Int>()
        private val labels = ArrayList<String?>()
        private var localTotal = 0

        init {
            val type = types[function.type]
            function.paramNames.forEachIndexed { index, name -> declare(localNames, name, index, "parameter or local") }
            val cursor = function.rest
            var localCount = type.params.size
            while (true) {
                val group = cursor.group("local") ?: break
                val items = Cursor(group)
                val name = items.name()
                if (name != null) {
                    declare(localNames, name, localCount++, "parameter or local")
                    localTypes += valueType(items.atom("the type of the local"))
                    items.finish()
                } else {
                    while (!items.isAtEnd) {
                        localTypes += valueType(items.atom("a type"))
                        localCount++
                    }
                }
            }
            // Locals of the same type in a row share one entry
            val runs = ArrayList<Pair<Int, Int>>()
            for (local in localTypes) {
                if (runs.lastOrNull()?.second == local) runs[runs.size - 1] = runs.last().first + 1 to local else runs += 1 to local
            }
            out.u32(runs.size)
            runs.forEach { (count, local) ->
                out.u32(count)
                out.byte(local)
            }
            localTotal = localCount
            sequence(cursor)
            (cursor.peek() as? Group)?.takeIf { it.head == "local" }?.let { fail(it.at, "locals have to come before the instructions") }
            out.byte(0x0b)
        }

        private fun label(reference: Atom): Int {
            if (reference.text.startsWith("$")) {
                val index = labels.lastIndexOf(reference.text)
                if (index < 0) fail(reference.at, "no block around this is named ${reference.text}")
                return labels.size - 1 - index
            }
            if (!isNumber(reference.text)) fail(reference.at, "expected the name or number of a block")
            return unsigned(reference).also { if (it > labels.size) fail(reference.at, "there are not that many blocks around this") }
        }

        private fun blockType(cursor: Cursor): Int {
            cursor.group("type")?.let { fail(it.at, "blocks with a type are not supported on the badge") }
            cursor.group("param")?.let { fail(it.at, "blocks with parameters are not supported on the badge") }
            val group = cursor.group("result") ?: return 0x40
            val items = Cursor(group)
            val type = valueType(items.atom("a type"))
            if (!items.isAtEnd) fail(group.at, "blocks with several results are not supported on the badge")
            cursor.group("result")?.let { fail(it.at, "blocks with several results are not supported on the badge") }
            return type
        }

        /** One instruction with what follows its name, read from [cursor]. */
        private fun encode(
            name: Atom,
            cursor: Cursor,
        ): ByteArray {
            val bytes = Bytes()
            val text = name.text
            val plain = PLAIN_INSTRUCTIONS[text]
            val memoryOp = MEMORY_INSTRUCTIONS[text]
            when {
                plain != null -> bytes.byte(plain)
                memoryOp != null -> {
                    if (memory == null) fail(name.at, "this needs a memory: add (memory 64 64 (pagesize 1)) to the module")
                    var offset = 0
                    var alignment = memoryOp.second
                    while (true) {
                        val option = (cursor.peek() as? Atom)?.takeIf { it.text.startsWith("offset=") || it.text.startsWith("align=") } ?: break
                        cursor.next("an option")
                        val value = unsigned(Atom(option.text.substringAfter('='), option.at))
                        if (option.text.startsWith("offset=")) {
                            offset = value
                        } else {
                            if (value <= 0 || value and (value - 1) != 0 || value.countTrailingZeroBits() > memoryOp.second) {
                                fail(option.at, "the alignment has to be a power of two up to ${1 shl memoryOp.second}")
                            }
                            alignment = value.countTrailingZeroBits()
                        }
                    }
                    bytes.byte(memoryOp.first)
                    bytes.u32(alignment)
                    bytes.u32(offset)
                }
                text == "br" || text == "br_if" -> {
                    bytes.byte(if (text == "br") OP_BR else OP_BR_IF)
                    bytes.u32(label(cursor.atom("the block to branch to")))
                }
                text == "br_table" -> {
                    val targets = ArrayList<Int>()
                    while (true) {
                        val target = (cursor.peek() as? Atom)?.takeIf { it.text.startsWith("$") || isNumber(it.text) } ?: break
                        cursor.next("a block")
                        targets += label(target)
                    }
                    if (targets.isEmpty()) fail(name.at, "br_table needs at least one block to branch to")
                    bytes.byte(OP_BR_TABLE)
                    bytes.u32(targets.size - 1)
                    targets.forEach { bytes.u32(it) }
                }
                text == "call" -> {
                    bytes.byte(OP_CALL)
                    bytes.u32(functionIndex(cursor.atom("the function to call")))
                }
                text == "local.get" || text == "local.set" || text == "local.tee" -> {
                    bytes.byte(0x20 + listOf("local.get", "local.set", "local.tee").indexOf(text))
                    bytes.u32(resolve(localNames, localTotal, cursor.atom("a parameter or local"), "parameter or local"))
                }
                text == "global.get" || text == "global.set" -> {
                    bytes.byte(if (text == "global.get") 0x23 else 0x24)
                    bytes.u32(resolve(globalNames, globals.size, cursor.atom("a global"), "global"))
                }
                text == "memory.size" || text == "memory.grow" -> {
                    if (memory == null) fail(name.at, "this needs a memory: add (memory 64 64 (pagesize 1)) to the module")
                    bytes.byte(if (text == "memory.size") 0x3f else 0x40)
                    bytes.byte(0)
                }
                text == "i32.const" || text == "i64.const" -> {
                    bytes.byte(if (text == "i32.const") 0x41 else 0x42)
                    bytes.signed(integer(cursor.atom("a number"), if (text == "i32.const") 32 else 64))
                }
                text.startsWith("f32.") || text.startsWith("f64.") || text.contains("_f32") || text.contains("_f64") ->
                    fail(name.at, "floating point is not supported on the badge, use i32 arithmetic")
                text in UNSUPPORTED -> fail(name.at, UNSUPPORTED.getValue(text))
                text == "get_local" || text == "set_local" || text == "tee_local" || text == "get_global" || text == "set_global" ->
                    fail(name.at, "$text is the old spelling, write ${text.substringAfter('_')}.${text.substringBefore('_')}")
                text == "end" || text == "else" || text == "then" -> fail(name.at, "$text without a block or if before it")
                text.startsWith("$") || isNumber(text) -> fail(name.at, "expected an instruction, not $text")
                else -> fail(name.at, "unknown instruction $text")
            }
            return bytes.toByteArray()
        }

        private fun emit(
            at: SourcePosition,
            bytes: ByteArray,
        ) {
            marks += out.size to at
            out.bytes(bytes)
        }

        private fun open(
            opcode: Int,
            at: SourcePosition,
            cursor: Cursor,
            label: Atom?,
        ) {
            val type = blockType(cursor)
            emit(at, byteArrayOf(opcode.toByte(), type.toByte()))
            labels += label?.text
        }

        private fun close(at: SourcePosition) {
            emit(at, byteArrayOf(0x0b))
            labels.removeAt(labels.size - 1)
        }

        /** After `end` or `else` the label of the block may be repeated. */
        private fun repeatedLabel(cursor: Cursor) {
            val name = cursor.name() ?: return
            if (name.text != labels.last()) fail(name.at, "this block is not named ${name.text}")
        }

        /** An instruction written without parentheses, with its blocks ended by `end`. */
        private fun flat(
            name: Atom,
            cursor: Cursor,
        ) {
            val opcode = mapOf("block" to 0x02, "loop" to 0x03, "if" to OP_IF)[name.text]
            if (opcode == null) {
                emit(name.at, encode(name, cursor))
                return
            }
            open(opcode, name.at, cursor, cursor.name())
            var hasElse = false
            while (true) {
                val next = cursor.peek() ?: fail(name.at, "this ${name.text} is missing its end")
                if (next is Atom && next.text == "end") {
                    cursor.next("end")
                    repeatedLabel(cursor)
                    close(next.at)
                    return
                }
                if (next is Atom && next.text == "else") {
                    if (opcode != OP_IF || hasElse) fail(next.at, "else without an if before it")
                    cursor.next("else")
                    repeatedLabel(cursor)
                    emit(next.at, byteArrayOf(0x05))
                    hasElse = true
                    continue
                }
                one(cursor)
            }
        }

        /** An instruction in parentheses, with the instructions that compute its operands inside. */
        private fun folded(group: Group) {
            val name = group.items.firstOrNull() as? Atom ?: fail(group.at, "expected an instruction after the (")
            val cursor = Cursor(group)
            when (name.text) {
                "block", "loop" -> {
                    open(if (name.text == "block") 0x02 else 0x03, name.at, cursor, cursor.name())
                    sequence(cursor)
                    cursor.finish()
                    close(group.end)
                }
                "if" -> {
                    val label = cursor.name()
                    val type = blockType(cursor)
                    while (true) {
                        val condition = (cursor.peek() as? Group)?.takeIf { it.head != "then" && it.head != "else" } ?: break
                        cursor.next("a condition")
                        folded(condition)
                    }
                    val then = cursor.group("then") ?: fail(cursor.peek()?.at ?: group.end, "expected (then ...) in this if")
                    emit(name.at, byteArrayOf(OP_IF.toByte(), type.toByte()))
                    labels += label?.text
                    Cursor(then).let {
                        sequence(it)
                        it.finish()
                    }
                    // As wabt does, an empty (else) leaves no instruction behind
                    cursor.group("else")?.takeIf { it.items.size > 1 }?.let { otherwise ->
                        emit(otherwise.at, byteArrayOf(0x05))
                        Cursor(otherwise).let {
                            sequence(it)
                            it.finish()
                        }
                    }
                    cursor.finish()
                    close(group.end)
                }
                "then", "else" -> fail(group.at, "(${name.text} ...) belongs inside an (if ...)")
                "local", "param", "result" -> fail(group.at, "(${name.text} ...) has to come before the instructions of the function")
                else -> {
                    val bytes = encode(name, cursor)
                    while (!cursor.isAtEnd) {
                        val operand = cursor.next("an operand")
                        folded(operand as? Group ?: fail(operand.at, "unexpected ${describe(operand)}, operands are written in parentheses"))
                    }
                    emit(name.at, bytes)
                }
            }
        }

        private fun one(cursor: Cursor) {
            when (val node = cursor.next("an instruction")) {
                is Group -> folded(node)
                is Atom -> flat(node, cursor)
                is Text -> fail(node.at, "unexpected string")
            }
        }

        private fun sequence(cursor: Cursor) {
            while (true) {
                val next = cursor.peek() ?: return
                if (next is Group && next.head == "local") return
                one(cursor)
            }
        }
    }

    fun assemble(fields: List<Node>): CompiledProgram {
        declareFields(fields)
        val bodies = functions.map { function -> Body(function).also { function.rest.finish() } }

        val module = Bytes()
        module.bytes(byteArrayOf(0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00))

        /** Returns where the content of the section starts in the module. */
        fun section(
            id: Int,
            content: Bytes,
        ): Int {
            module.byte(id)
            module.u32(content.size)
            return module.size.also { module.bytes(content.toByteArray()) }
        }

        fun <T> vector(
            items: List<T>,
            write: Bytes.(T) -> Unit,
        ) = Bytes().apply {
            u32(items.size)
            items.forEach { write(it) }
        }

        if (types.isNotEmpty()) {
            section(
                1,
                vector(types) { type ->
                    byte(0x60)
                    u32(type.params.size)
                    type.params.forEach { byte(it) }
                    u32(type.results.size)
                    type.results.forEach { byte(it) }
                },
            )
        }
        if (imports.isNotEmpty()) {
            section(
                2,
                vector(imports) { (moduleName, fieldName, type) ->
                    name(moduleName.bytes)
                    name(fieldName.bytes)
                    byte(0)
                    u32(type)
                },
            )
        }
        if (functions.isNotEmpty()) section(3, vector(functions) { u32(it.type) })
        memory?.let { section(5, vector(listOf(it)) { bytes(it) }) }
        if (globals.isNotEmpty()) section(6, vector(globals) { bytes(it) })
        if (exports.isNotEmpty()) {
            val seen = HashSet<String>()
            section(
                7,
                vector(exports) { export ->
                    if (!seen.add(export.name.bytes.decodeToString())) fail(export.name.at, "there already is an export with this name")
                    name(export.name.bytes)
                    byte(export.kind)
                    u32(
                        when {
                            export.reference == null -> export.index
                            export.kind == 0 -> functionIndex(export.reference)
                            export.kind == 3 -> resolve(globalNames, globals.size, export.reference, "global")
                            else -> {
                                if (memory == null) fail(export.reference.at, "the module has no memory")
                                if (export.reference.text != "0" && export.reference.text != memoryName) fail(export.reference.at, "there is no such memory")
                                0
                            }
                        },
                    )
                },
            )
        }
        start?.let { section(8, Bytes().apply { u32(functionIndex(it)) }) }
        if (bodies.isNotEmpty()) {
            val content = Bytes()
            val starts = ArrayList<Int>()
            content.u32(bodies.size)
            bodies.forEach { body ->
                content.u32(body.out.size)
                starts += content.size
                content.bytes(body.out.toByteArray())
            }
            val base = section(10, content)
            bodies.forEachIndexed { index, body ->
                body.marks.forEach { (offset, position) ->
                    offsets += base + starts[index] + offset
                    positions += position
                }
            }
        }
        if (data.isNotEmpty()) section(11, vector(data) { bytes(it) })
        return CompiledProgram(module.toByteArray(), offsets.toIntArray(), positions)
    }
}

/**
 * Compiles a program written as WebAssembly text, in the integer subset the badge runs, into a module.
 * Instructions may be written with their operands in parentheses, `(i32.add (local.get $x) (i32.const 1))`,
 * or one after the other.
 *
 * @throws WatError where the text is not a program
 */
fun compileWat(source: String): CompiledProgram {
    val top = Parser(source).parse()
    val module = top.singleOrNull() as? Group
    val fields =
        when {
            top.isEmpty() -> fail(SourcePosition(1, 1), "the program is empty, it starts with (module")
            module?.head == "module" -> module.items.drop(if ((module.items.getOrNull(1) as? Atom)?.text?.startsWith("$") == true) 2 else 1)
            top.any { it is Group && it.head == "module" } -> fail(top[1].at, "only one (module ...) is allowed")
            else -> top
        }
    return Assembler().assemble(fields)
}
