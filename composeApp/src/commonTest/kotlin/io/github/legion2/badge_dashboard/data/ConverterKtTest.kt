package io.github.legion2.badge_dashboard.data

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Instant

class FixedClock(
    private val fixedInstant: Instant,
) : Clock {
    override fun now(): Instant = fixedInstant
}

class ConverterKtTest {
    @Test
    fun testEmpty() {
        val data = convert(emptyList(), FixedClock(Instant.fromEpochSeconds(1000000)))
        assertEquals(4, data.size)
        data.forEach {
            assertEquals(16, it.size)
        }
        assertContentEquals(
            byteArrayOf(
                0x77,
                0x61,
                0x6E,
                0x67,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
            ),
            data[0],
        )
        assertContentEquals(
            byteArrayOf(
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
            ),
            data[1],
        )
    }

    @Test
    fun testSingleMessage() {
        val data =
            convert(
                listOf(
                    Message(
                        segments = listOf(Message.Segment.Text("0")),
                        flash = false,
                        marquee = false,
                        speed = Message.Speed.ONE,
                        mode = Message.Mode.FIXED,
                    ),
                ),
            )
        assertEquals(5, data.size)
        data.forEach {
            assertEquals(16, it.size)
        }
        assertContentEquals(
            byteArrayOf(
                0x77,
                0x61,
                0x6E,
                0x67,
                0x00,
                0x00,
                0x00,
                0x00,
                0x04,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
                0x00,
            ),
            data[0],
        )
    }

    @OptIn(ExperimentalStdlibApi::class)
    @Test
    fun testTranspose() {
        val data = charCodes.getValue('A').hexToByteArray()
        val transposed = data.transpose11x8to8x16()
        assertEquals(16, transposed.size)
        assertContentEquals(
            ubyteArrayOf(
                0x1Fu,
                0xC0u,
                0x3Fu,
                0xC0u,
                0x64u,
                0x00u,
                0x44u,
                0x00u,
                0x64u,
                0x00u,
                0x3Fu,
                0xC0u,
                0x1Fu,
                0xC0u,
                0x00u,
                0x00u,
            ),
            transposed,
        )
    }
}
