package io.github.legion2.badge_dashboard.data

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The receiving side as src/program.c of the firmware implements it, without the flash: packets in,
 * report out. [stageWhenStored] stands for what the player makes of a program that arrived intact.
 */
internal class FakeBadge(
    var stageWhenStored: Int = 3,
) : ProgramLink {
    var supportsPrograms = true
    var answers = true

    /** Packets that get lost on the way, by their position in everything written. */
    val lose = HashSet<Int>()
    var written = 0
    var corrupt = false

    private var size = 0
    private var received = 0
    private var announced = 0u
    private var failed = false
    private val flash = ByteArray(PROGRAM_MAX_BYTES + 16)
    var stored: ByteArray? = null

    override suspend fun write(packet: ByteArray) {
        assertEquals(17, packet.size)
        if (written++ in lose) return
        val op = packet[0].toInt() and 0xff
        when {
            op >= 0xE0 -> {
                if (op and 0x1F != (received / 16 and 0x1F) || received >= size) return
                packet.copyInto(flash, received, 1, 17)
                if (corrupt) flash[received] = (flash[received] + 1).toByte()
                received += 16
                if (received >= size) {
                    val content = flash.copyOf(size)
                    failed = crc32(content) != announced
                    if (!failed) stored = content
                    size = 0
                }
            }
            op == 0xD0 -> {
                stored = null
                failed = false
                received = 0
                size = (0 until 4).sumOf { (packet[1 + it].toInt() and 0xff) shl (8 * it) }
                announced = (0 until 4).fold(0u) { value, it -> value or ((packet[5 + it].toUInt() and 0xffu) shl (8 * it)) }
            }
        }
    }

    override suspend fun readReport(): String? {
        if (!answers) return null
        if (!supportsPrograms) return "N/A"
        val stage =
            when {
                size != 0 -> 1
                failed -> 7
                stored != null -> stageWhenStored
                else -> 0
            }
        val crc = stored?.let { crc32(it) } ?: announced
        return "P1$stage" + received.toString(16).uppercase().padStart(4, '0') + crc.toString(16).uppercase().padStart(8, '0')
    }
}

class ProgramUploadTest {
    private val program = ByteArray(300) { (it * 7 + 3).toByte() }

    private fun failure(result: UploadResult) = assertIs<UploadResult.Failed>(result).message

    @Test
    fun checksumIsTheOneOfZlib() {
        assertEquals(0xCBF43926u, crc32("123456789".encodeToByteArray()))
    }

    @Test
    fun packetsAreAsTheFirmwareReadsThem() {
        val begin = beginPacket(program)
        assertEquals(17, begin.size)
        assertContentEquals(byteArrayOf(0xD0.toByte(), 0x2C, 0x01, 0, 0), begin.copyOf(5))
        val last = dataPacket(program, 288)
        assertEquals((0xE0 or 18).toByte(), last[0])
        assertContentEquals(program.copyOfRange(288, 300) + ByteArray(4), last.copyOfRange(1, 17))
        // The sequence number wraps after 32 chunks
        assertEquals(0xE0.toByte(), dataPacket(ByteArray(600), 512)[0])
    }

    @Test
    fun aProgramArrivesAndRuns() =
        runTest {
            val badge = FakeBadge()
            val progress = ArrayList<Float>()
            assertEquals(UploadResult.Running, uploadProgram(program, badge) { progress += it })
            assertContentEquals(program, badge.stored)
            assertEquals(1f, progress.last())
            assertTrue(progress.zipWithNext().all { (a, b) -> a <= b })
        }

    @Test
    fun lostPacketsAreSentAgain() =
        runTest {
            val badge = FakeBadge().apply { lose += listOf(3, 4, 9, 22) }
            assertEquals(UploadResult.Running, uploadProgram(program, badge))
            assertContentEquals(program, badge.stored)
        }

    @Test
    fun aBadgeThatLosesEverythingIsGivenUpOn() =
        runTest {
            val badge = FakeBadge().apply { lose += 1..10_000 }
            assertTrue("did not arrive completely" in failure(uploadProgram(program, badge)))
        }

    @Test
    fun olderFirmwareIsToldApartBeforeAnythingIsWritten() =
        runTest {
            val badge = FakeBadge().apply { supportsPrograms = false }
            assertTrue("Update its firmware" in failure(uploadProgram(program, badge)))
            assertEquals(0, badge.written)
        }

    @Test
    fun aBadgeWhoseReportCannotBeReadIsTreatedAsOlderFirmware() =
        runTest {
            val badge = FakeBadge().apply { answers = false }
            assertTrue("Update its firmware" in failure(uploadProgram(program, badge)))
            assertEquals(0, badge.written)
        }

    @Test
    fun aDamagedProgramIsReported() =
        runTest {
            val badge = FakeBadge().apply { corrupt = true }
            assertTrue("arrived damaged" in failure(uploadProgram(program, badge)))
        }

    @Test
    fun whatTheBadgeMakesOfTheProgramIsReported() =
        runTest {
            assertTrue("rejected" in failure(uploadProgram(program, FakeBadge(stageWhenStored = 4))))
            assertTrue("failed on the badge" in failure(uploadProgram(program, FakeBadge(stageWhenStored = 5))))
            assertTrue("out of fuel" in failure(uploadProgram(program, FakeBadge(stageWhenStored = 6))))
        }

    @Test
    fun aBadgeThatNeverStartsTheProgramDoesNotHangTheApp() =
        runTest {
            assertTrue("did not start it" in failure(uploadProgram(program, FakeBadge(stageWhenStored = 2))))
        }

    @Test
    fun programsThatCannotBeStoredAreNotSent() =
        runTest {
            val badge = FakeBadge()
            assertTrue("larger than" in failure(uploadProgram(ByteArray(PROGRAM_MAX_BYTES + 1), badge)))
            assertTrue("no program" in failure(uploadProgram(ByteArray(0), badge)))
            assertEquals(0, badge.written)
            assertEquals(UploadResult.Running, uploadProgram(ByteArray(PROGRAM_MAX_BYTES) { it.toByte() }, badge))
        }

    @Test
    fun reportsAreParsedStrictly() {
        assertEquals(ProgramReportLine(3, 0x12C, 0xDEADBEEFu), parseProgramReport("P13012CDEADBEEF"))
        listOf(null, "", "N/A", "P2300000000000", "P13012CDEADBEE", "P1X012CDEADBEEF", "P13012GDEADBEEF").forEach {
            assertEquals(null, parseProgramReport(it), it)
        }
    }
}
