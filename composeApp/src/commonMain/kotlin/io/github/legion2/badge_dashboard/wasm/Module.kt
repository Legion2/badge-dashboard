package io.github.legion2.badge_dashboard.wasm

/** Why a module was refused before it ran. The message is meant for the person who wrote the program. */
internal class Rejected(
    message: String,
    /** The byte of the module the complaint is about, where that is known. */
    val offset: Int? = null,
) : Exception(message)

internal fun reject(message: String): Nothing = throw Rejected(message)

internal const val I32 = 0x7f
internal const val I64 = 0x7e

internal data class FuncType(
    val params: List<Int>,
    val results: List<Int>,
)

internal data class Import(
    val module: String,
    val field: String,
    val type: FuncType,
)

internal data class Global(
    val type: Int,
    val mutable: Boolean,
    val initial: Long,
)

internal data class Body(
    val type: FuncType,
    val locals: List<Int>,
    val start: Int,
    val end: Int,
)

internal data class DataSegment(
    val offset: Int,
    val bytes: ByteArray,
)

internal data class Memory(
    val initialBytes: Int,
    val maximumBytes: Int,
    val pageBytes: Int,
)

internal class Module(
    val bytes: ByteArray,
    val types: List<FuncType>,
    val imports: List<Import>,
    val bodies: List<Body>,
    val memory: Memory?,
    val globals: List<Global>,
    val exports: Map<String, Int>,
    val start: Int?,
    val data: List<DataSegment>,
) {
    /** Imports come first in the function index space. */
    fun typeOf(function: Int): FuncType =
        imports.getOrNull(function)?.type
            ?: bodies.getOrNull(function - imports.size)?.type
            ?: reject("function $function does not exist")
}

internal class Reader(
    val bytes: ByteArray,
    var position: Int = 0,
    val end: Int = bytes.size,
) {
    val isAtEnd get() = position >= end

    fun byte(): Int {
        if (position >= end) reject("module ends unexpectedly")
        return bytes[position++].toInt() and 0xff
    }

    fun u32(): Int {
        var result = 0L
        var shift = 0
        while (true) {
            val b = byte()
            result = result or ((b and 0x7f).toLong() shl shift)
            if (b and 0x80 == 0) break
            shift += 7
            if (shift > 28) reject("number too long")
        }
        if (result > 0xffffffffL) reject("number too large")
        return result.toInt()
    }

    /** A count or size, which must fit the module it describes. */
    fun size(): Int = u32().also { if (it < 0 || it > end - position) reject("size exceeds the module") }

    fun s32(): Int = signed(32).toInt()

    fun s64(): Long = signed(64)

    private fun signed(bits: Int): Long {
        var result = 0L
        var shift = 0
        while (true) {
            val b = byte()
            result = result or ((b and 0x7f).toLong() shl shift)
            shift += 7
            if (b and 0x80 == 0) {
                if (shift < 64 && b and 0x40 != 0) result = result or (-1L shl shift)
                break
            }
            if (shift >= bits + 7) reject("number too long")
        }
        return result
    }

    fun name(): String = size().let { length -> bytes.decodeToString(position, position + length).also { position += length } }

    fun sub(length: Int): Reader = Reader(bytes, position, position + length).also { position += length }

    fun <T> vector(item: Reader.() -> T): List<T> = List(size()) { item() }
}

private const val MAX_MEMORY_BYTES = 1024
private const val DEFAULT_PAGE_BYTES = 65536

private fun Reader.valueType(): Int =
    when (val type = byte()) {
        I32, I64 -> type
        0x7d, 0x7c -> reject("floating point is not supported on the badge")
        else -> reject("unsupported value type 0x${type.toString(16)}")
    }

private fun Reader.funcType(): FuncType {
    if (byte() != 0x60) reject("malformed function type")
    return FuncType(vector { valueType() }, vector { valueType() }).also {
        if (it.results.size > 1) reject("functions with several results are not supported")
    }
}

private fun Reader.constant(type: Int): Long {
    val value =
        when (val opcode = byte()) {
            0x41 -> if (type == I32) s32().toLong() else reject("initial value has the wrong type")
            0x42 -> if (type == I64) s64() else reject("initial value has the wrong type")
            else -> reject("unsupported initial value 0x${opcode.toString(16)}")
        }
    if (byte() != 0x0b) reject("unsupported initial value")
    return value
}

private fun Reader.memory(): Memory {
    val flags = byte()
    if (flags and 0x09.inv() != 0) reject("unsupported memory type")
    val initial = u32().toUInt().toLong()
    val maximum = if (flags and 0x01 != 0) u32().toUInt().toLong() else null
    val pageBytes = if (flags and 0x08 != 0) 1L shl u32().also { if (it !in 0..16) reject("page size too large") } else DEFAULT_PAGE_BYTES.toLong()
    if (initial * pageBytes > MAX_MEMORY_BYTES) {
        reject("memory of ${initial * pageBytes} bytes exceeds the badge limit of $MAX_MEMORY_BYTES")
    }
    val limit = ((maximum ?: Long.MAX_VALUE / pageBytes) * pageBytes).coerceAtMost(MAX_MEMORY_BYTES.toLong())
    return Memory((initial * pageBytes).toInt(), limit.toInt(), pageBytes.toInt())
}

// The data count section (12) sits between element and code
private val SECTION_ORDER = listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 12, 10, 11)

private val HOST_API =
    mapOf(
        "set" to FuncType(listOf(I32, I32, I32), emptyList()),
        "get" to FuncType(listOf(I32, I32), listOf(I32)),
        "rand" to FuncType(emptyList(), listOf(I32)),
    )

internal fun parseModule(bytes: ByteArray): Module {
    val reader = Reader(bytes)
    val header = listOf(0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00)
    if (bytes.size < header.size || header.any { it != reader.byte() }) reject("not a WebAssembly module")

    var types = emptyList<FuncType>()
    var imports = emptyList<Import>()
    var declared = emptyList<FuncType>()
    var memory: Memory? = null
    var globals = emptyList<Global>()
    var exports = emptyMap<String, Int>()
    var start: Int? = null
    var bodies = emptyList<Body>()
    var data = emptyList<DataSegment>()

    fun type(index: Int) = types.getOrNull(index) ?: reject("type $index does not exist")

    var previous = -1
    while (!reader.isAtEnd) {
        val id = reader.byte()
        val section = reader.sub(reader.size())
        if (id == 0) continue
        val rank = SECTION_ORDER.indexOf(id)
        if (rank < 0) reject("unsupported section $id")
        if (rank <= previous) reject("sections are out of order")
        previous = rank
        with(section) {
            when (id) {
                1 -> types = vector { funcType() }
                2 ->
                    imports =
                        vector {
                            val module = name()
                            val field = name()
                            if (byte() != 0x00) reject("only functions can be imported")
                            val signature = type(u32())
                            if (module != "badge" || HOST_API[field] != signature) reject("unknown import $module.$field")
                            Import(module, field, signature)
                        }
                3 -> declared = vector { type(u32()) }
                4, 9 -> reject("tables are not supported")
                5 -> memory = vector { memory() }.also { if (it.size > 1) reject("only one memory is supported") }.firstOrNull()
                6 ->
                    globals =
                        vector {
                            val valueType = valueType()
                            val mutable = byte() == 1
                            Global(valueType, mutable, constant(valueType))
                        }
                7 ->
                    exports =
                        vector {
                            val name = name()
                            val kind = byte()
                            val index = u32()
                            if (kind == 0) name to index else null
                        }.filterNotNull().toMap()
                8 -> start = u32()
                10 ->
                    bodies =
                        vector {
                            val body = sub(size())
                            val locals =
                                body.vector { body.u32() to body.valueType() }.flatMap { (count, valueType) ->
                                    if (count !in 0..MAX_LOCALS) reject("more than $MAX_LOCALS locals")
                                    List(count) { valueType }
                                }
                            body to locals
                        }.also { if (it.size != declared.size) reject("function and code sections disagree") }
                            .mapIndexed { index, (body, locals) -> Body(declared[index], locals, body.position, body.end) }
                11 ->
                    data =
                        vector {
                            if (u32() != 0) reject("unsupported data segment")
                            val offset = constant(I32).toInt()
                            val length = size()
                            DataSegment(offset, bytes.copyOfRange(position, position + length)).also { position += length }
                        }
                12 -> u32()
                else -> reject("unsupported section $id")
            }
            if (!isAtEnd) reject("section $id has trailing bytes")
        }
    }
    if (bodies.size != declared.size) reject("function and code sections disagree")
    return Module(bytes, types, imports, bodies, memory, globals, exports, start, data)
}
