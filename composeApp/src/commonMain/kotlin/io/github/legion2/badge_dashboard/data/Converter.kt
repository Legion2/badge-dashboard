package io.github.legion2.badge_dashboard.data

import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlin.experimental.or
import kotlin.time.Clock

data class Message(
    val segments: List<Segment>,
    val flash: Boolean,
    val marquee: Boolean,
    val speed: Speed,
    val mode: Mode,
) {
    sealed interface Segment {
        data class Text(
            val text: String,
        ) : Segment

        /**
         * The bitmap is a 8x11 pixel image represented as a byte array.
         */
        data class BitMap(
            val bitmap: ByteArray,
        ) : Segment {
            init {
                require(bitmap.size == 11) { "Expected 11 bytes, but got ${bitmap.size}" }
            }
        }
    }

    enum class Speed(
        val hexValue: Byte,
    ) {
        ONE(0x00),
        TWO(0x10),
        THREE(0x20),
        FOUR(0x30),
        FIVE(0x40),
        SIX(0x50),
        SEVEN(0x60),
        EIGHT(0x70),
    }

    enum class Mode(
        val hexValue: Byte,
    ) {
        LEFT(0x00),
        RIGHT(0x01),
        UP(0x02),
        DOWN(0x03),
        FIXED(0x04),
        SNOWFLAKE(0x05),
        PICTURE(0x06),
        ANIMATION(0x07),
        LASER(0x08),
    }
}

/**
 * 44 columns times 11 rows bitmap:
 * Encoded in [bitmap] as column major.
 * columns are encoded in 2 bytes
 */
data class FullScreenBitMap(
    val bitmap: UByteArray,
) {
    init {
        require(bitmap.size == 88) { "Bitmap must have 88 bytes" }
    }

    fun bitwiseOr(other: FullScreenBitMap): FullScreenBitMap = FullScreenBitMap(bitmap.zip(other.bitmap) { a, b -> a or b }.toUByteArray())
}

private const val maxMessages = 8

@OptIn(ExperimentalStdlibApi::class)
private val packetStart = "wang\u0000\u0000".encodeToByteArray().toHexString()
private const val packetByteSize = 16

// width: 8, height: 11
internal val charCodes =
    mapOf(
        '0' to "007CC6CEDEF6E6C6C67C00",
        '1' to "0018387818181818187E00",
        '2' to "007CC6060C183060C6FE00",
        '3' to "007CC606063C0606C67C00",
        '4' to "000C1C3C6CCCFE0C0C1E00",
        '5' to "00FEC0C0FC060606C67C00",
        '6' to "007CC6C0C0FCC6C6C67C00",
        '7' to "00FEC6060C183030303000",
        '8' to "007CC6C6C67CC6C6C67C00",
        '9' to "007CC6C6C67E0606C67C00",
        '#' to "006C6CFE6C6CFE6C6C0000",
        '&' to "00386C6C3876DCCCCC7600",
        '_' to "00000000000000000000FF",
        '-' to "0000000000FE0000000000",
        '?' to "007CC6C60C181800181800",
        '@' to "00003C429DA5ADB6403C00",
        '(' to "000C183030303030180C00",
        ')' to "0030180C0C0C0C0C183000",
        '=' to "0000007E00007E00000000",
        '+' to "00000018187E1818000000",
        '!' to "00183C3C3C181800181800",
        '\'' to "1818081000000000000000",
        ':' to "0000001818000018180000",
        '%' to "006092966C106CD2920C00",
        '/' to "000002060C183060C08000",
        '"' to "6666222200000000000000",
        '[' to "003C303030303030303C00",
        ']' to "003C0C0C0C0C0C0C0C3C00",
        ' ' to "0000000000000000000000",
        '*' to "000000663CFF3C66000000",
        ',' to "0000000000000030301020",
        '.' to "0000000000000000303000",
        '\$' to "107CD6D6701CD6D67C1010",
        '~' to "0076DC0000000000000000",
        '{' to "000E181818701818180E00",
        '}' to "00701818180E1818187000",
        '<' to "00060C18306030180C0600",
        '>' to "006030180C060C18306000",
        '^' to "386CC60000000000000000",
        '`' to "1818100800000000000000",
        ';' to "0000001818000018180810",
        '\\' to "0080C06030180C06020000",
        '|' to "0018181818001818181800",
        'a' to "00000000780C7CCCCC7600",
        'b' to "00E060607C666666667C00",
        'c' to "000000007CC6C0C0C67C00",
        'd' to "001C0C0C7CCCCCCCCC7600",
        'e' to "000000007CC6FEC0C67C00",
        'f' to "001C363078303030307800",
        'g' to "00000076CCCCCC7C0CCC78",
        'h' to "00E060606C76666666E600",
        'i' to "0018180038181818183C00",
        'j' to "0C0C001C0C0C0C0CCCCC78",
        'k' to "00E06060666C78786CE600",
        'l' to "0038181818181818183C00",
        'm' to "00000000ECFED6D6D6C600",
        'n' to "00000000DC666666666600",
        'o' to "000000007CC6C6C6C67C00",
        'p' to "000000DC6666667C6060F0",
        'q' to "0000007CCCCCCC7C0C0C1E",
        'r' to "00000000DE76606060F000",
        's' to "000000007CC6701CC67C00",
        't' to "00103030FC303030341800",
        'u' to "00000000CCCCCCCCCC7600",
        'v' to "00000000C6C6C66C381000",
        'w' to "00000000C6D6D6D6FE6C00",
        'x' to "00000000C66C38386CC600",
        'y' to "000000C6C6C6C67E060CF8",
        'z' to "00000000FE8C183062FE00",
        'A' to "00386CC6C6FEC6C6C6C600",
        'B' to "00FC6666667C666666FC00",
        'C' to "007CC6C6C0C0C0C6C67C00",
        'D' to "00FC66666666666666FC00",
        'E' to "00FE66626878686266FE00",
        'F' to "00FE66626878686060F000",
        'G' to "007CC6C6C0C0CEC6C67E00",
        'H' to "00C6C6C6C6FEC6C6C6C600",
        'I' to "003C181818181818183C00",
        'J' to "001E0C0C0C0C0CCCCC7800",
        'K' to "00E6666C6C786C6C66E600",
        'L' to "00F060606060606266FE00",
        'M' to "0082C6EEFED6C6C6C6C600",
        'N' to "0086C6E6F6DECEC6C6C600",
        'O' to "007CC6C6C6C6C6C6C67C00",
        'P' to "00FC6666667C606060F000",
        'Q' to "007CC6C6C6C6C6D6DE7C06",
        'R' to "00FC6666667C6C6666E600",
        'S' to "007CC6C660380CC6C67C00",
        'T' to "007E7E5A18181818183C00",
        'U' to "00C6C6C6C6C6C6C6C67C00",
        'V' to "00C6C6C6C6C6C66C381000",
        'W' to "00C6C6C6C6D6FEEEC68200",
        'X' to "00C6C66C7C387C6CC6C600",
        'Y' to "00666666663C1818183C00",
        'Z' to "00FEC6860C183062C6FE00",
    )

@OptIn(ExperimentalStdlibApi::class)
fun convert(
    messages: List<Message>,
    clock: Clock = Clock.System,
): List<ByteArray> {
    require(messages.size <= maxMessages) { "Max messages=$maxMessages" }

    val message =
        buildString {
            append(
                packetStart.also {
                    check(it.length == 12) { "Expected 6 characters, but got ${it.length}" }
                },
            )
            append(
                getFlash(messages).also {
                    check(it.length == 2) { "Expected 2 characters, but got ${it.length}" }
                },
            )
            append(
                getMarquee(messages).also {
                    check(it.length == 2) { "Expected 2 characters, but got ${it.length}" }
                },
            )
            append(
                getOptions(messages).also {
                    check(it.length == 16) { "Expected 16 characters, but got ${it.length}" }
                },
            )
            append(
                getSizes(messages).also {
                    check(it.length == 32) { "Expected 32 characters, but got ${it.length}" }
                },
            )
            append("00".repeat(6)) // padding
            append(
                getTime(clock).also {
                    check(it.length == 12) { "Expected 12 characters, but got ${it.length}" }
                },
            )
            append("00".repeat(4)) // padding
            append("00".repeat(16)) // separator

            append(getMessage(messages))
        }

    val chunks = message.chunked(packetByteSize * 2)
    val lastChunk = chunks.last().padEnd(packetByteSize * 2, '0')
    val paddedChunks = chunks.dropLast(1) + lastChunk

    return paddedChunks.map { it.hexToByteArray() }
}

@OptIn(ExperimentalStdlibApi::class)
private fun getFlash(messages: List<Message>): String {
    val flashByte =
        messages.fold(0.toByte()) { acc, message ->
            acc or (if (message.flash) 1 else 0).toByte()
        }
    return flashByte.toHexString()
}

@OptIn(ExperimentalStdlibApi::class)
private fun getMarquee(messages: List<Message>): String {
    val marqueeBytes =
        messages.fold(0.toByte()) { acc, message ->
            acc or (if (message.marquee) 1 else 0).toByte()
        }
    return marqueeBytes.toHexString()
}

@OptIn(ExperimentalStdlibApi::class)
private fun getOptions(messages: List<Message>): String {
    val nbMessages = messages.size
    return messages
        .map { message ->
            (message.speed.hexValue or message.mode.hexValue).toHexString()
        }.joinToString("") { it } + "00".repeat(maxMessages - nbMessages)
}

/**
 * Size in big endian
 */
@OptIn(ExperimentalStdlibApi::class)
private fun getSizes(messages: List<Message>): String {
    val nbMessages = messages.size
    return messages.joinToString("") { message ->
        val length =
            message.segments.sumOf {
                when (it) {
                    is Message.Segment.Text -> it.text.length
                    is Message.Segment.BitMap -> 1
                }
            }
        listOf(
            ((length shr 8) and 0xFF).toByte().toHexString(),
            (length and 0xFF).toByte().toHexString(),
        ).joinToString("")
    } + "0".repeat((maxMessages - nbMessages) * 4)
}

@OptIn(ExperimentalStdlibApi::class)
fun getTime(
    clock: Clock,
    timeZone: TimeZone = TimeZoneContext.System.currentTimeZone(),
): String {
    val now = clock.now().toLocalDateTime(timeZone)
    return listOf(
        now.year.toByte().toHexString(),
        now.month.number.toByte().toHexString(),
        now.day.toByte().toHexString(),
        now.hour.toByte().toHexString(),
        now.minute.toByte().toHexString(),
        now.second.toByte().toHexString(),
    ).joinToString("")
}

@OptIn(ExperimentalStdlibApi::class)
private fun getMessage(messages: List<Message>): String =
    messages.joinToString("") { message ->
        message.segments
            .map {
                when (it) {
                    is Message.Segment.Text -> it.text.map { charCodes.getValue(it) }.joinToString("")
                    is Message.Segment.BitMap -> it.bitmap.toHexString()
                }
            }.joinToString("")
    }

@OptIn(ExperimentalStdlibApi::class)
fun List<Message.Segment>.renderToFullScreenBitMap(): FullScreenBitMap {
    val bitmap =
        mapIndexed { index, segment ->
            val segmentBitMaps =
                when (segment) {
                    is Message.Segment.Text -> segment.text.map { charCodes.getValue(it).hexToByteArray() }
                    is Message.Segment.BitMap -> listOf(segment.bitmap)
                }
            segmentBitMaps.map {
                it.transpose11x8to8x16()
            }
        }.flatten().fold(ubyteArrayOf()) { acc, byteArray ->
            acc + byteArray
        }
    val window =
        if (bitmap.size < 88) {
            bitmap + UByteArray(88 - bitmap.size)
        } else if (bitmap.size > 88) {
            bitmap.sliceArray(0 until 88)
        } else {
            bitmap
        }
    return FullScreenBitMap(window)
}

@OptIn(ExperimentalUnsignedTypes::class)
fun ByteArray.transpose11x8to8x16() =
    UByteArray(16) { index ->
        val column = index / 2
        val rowByte = index % 2
        var byte = 0x00u.toUByte()
        for (i in 0 until 8) {
            val row = rowByte * 8 + i
            if (row >= 11) {
                break
            }
            val bit = (this[row].toInt() shr (7 - column)) and 1
            byte = byte or (bit shl i).toUByte()
        }
        byte
    }
