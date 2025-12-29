package io.github.legion2.badge_dashboard.render

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UtilTest {
    @Test
    fun testRenderToBitMapBasic() {
        // Create an 11x44 boolean array
        val rows = 11
        val cols = 44
        val display = Array(rows) { BooleanArray(cols) }

        // Set some bits
        // Column 0, Row 0 (Bit 0 of Low Byte)
        display[0][0] = true
        // Column 0, Row 7 (Bit 7 of Low Byte)
        display[7][0] = true
        // Column 0, Row 8 (Bit 0 of High Byte)
        display[8][0] = true
        // Column 0, Row 10 (Bit 2 of High Byte)
        display[10][0] = true

        // Column 43, Row 0
        display[0][43] = true
        // Column 43, Row 10
        display[10][43] = true

        val bitMap = display.renderToBitMap(downsample = false)
        val data = bitMap.bitmap

        assertEquals(88, data.size)

        // Column 0: bits 0, 7 are set in low byte, bits 0, 2 in high byte
        // lowByte = (1 << 0) | (1 << 7) = 1 | 128 = 129 (0x81)
        // highByte = (1 << (8-8)) | (1 << (10-8)) = (1 << 0) | (1 << 2) = 1 | 4 = 5 (0x05)
        assertEquals(0x81.toUByte(), data[0])
        assertEquals(0x05.toUByte(), data[1])

        // Column 43: bit 0 in low byte, bit 2 in high byte
        // lowByte = (1 << 0) = 1
        // highByte = (1 << (10-8)) = 4
        assertEquals(0x01.toUByte(), data[43 * 2])
        assertEquals(0x04.toUByte(), data[43 * 2 + 1])

        // Other columns should be 0
        for (x in 1 until 43) {
            assertEquals(0x00.toUByte(), data[x * 2], "Column $x low byte should be 0")
            assertEquals(0x00.toUByte(), data[x * 2 + 1], "Column $x high byte should be 0")
        }
    }

    @Test
    fun testGetDownsampled() {
        // Create a 22x88 array (twice the target size)
        val sourceHeight = 22
        val sourceWidth = 88
        val display = Array(sourceHeight) { BooleanArray(sourceWidth) }

        // Set one pixel in the source that should map to target (0,0)
        display[0][0] = true

        // Set one pixel in the source that should map to target (10, 43)
        // target width is 44 here
        display[21][87] = true

        val downsampled = display.getDownsampled(downsampledWidth = 44, downsampledHeight = 11)

        assertEquals(11, downsampled.size)
        assertEquals(44, downsampled[0].size)

        assertTrue(downsampled[0][0])
        assertTrue(downsampled[10][43])

        // Check some middle one
        display[10][20] = true
        // 10 / (22/11) = 5
        // 20 / (88/44) = 10
        val downsampled2 = display.getDownsampled(downsampledWidth = 44, downsampledHeight = 11)
        assertTrue(downsampled2[5][10])
    }

    @Test
    fun testGetDownsampledNonIntegerScale() {
        // 10x10 -> 3x3
        // scaleX = 10/3 = 3.333
        // target 0: [0, 3.33) -> indices 0, 1, 2, 3
        // target 1: [3.33, 6.66) -> indices 3, 4, 5, 6
        // target 2: [6.66, 10) -> indices 6, 7, 8, 9
        val display = Array(10) { BooleanArray(10) }

        display[3][3] = true
        val downsampled = display.getDownsampled(3, 3)

        // (3,3) should be in target (0,0) and (1,1) if the ranges overlap or touch correctly
        // sourceStartX = (0 * 3.33).toInt() = 0
        // sourceEndX = (1 * 3.33).toInt() = 3
        // 0..2 includes 0, 1, 2. Index 3 is NOT included.

        // sourceStartX = (1 * 3.33).toInt() = 3
        // sourceEndX = (2 * 3.33).toInt() = 6
        // 3..5 includes 3, 4, 5. Index 3 IS included.

        assertTrue(downsampled[1][1], "Pixel at (3,3) should map to target (1,1)")
        assertEquals(false, downsampled[0][0])
    }

    @Test
    fun testGetDownsampledUpsampling() {
        // 2x2 -> 4x4
        // scale = 0.5
        val display = Array(2) { BooleanArray(2) }
        display[0][0] = true
        display[1][1] = true

        val upsampled = display.getDownsampled(4, 4)

        // x=0, scaleX=0.5 -> start=0, end=0. Range 0 until 0 is empty. -> false
        // x=1, scaleX=0.5 -> start=0, end=1. Range 0 until 1 includes 0. -> true (from display[0][0])
        // x=2, scaleX=0.5 -> start=1, end=1. Range 1 until 1 is empty. -> false
        // x=3, scaleX=0.5 -> start=1, end=2. Range 1 until 2 includes 1. -> true (from display[1][1])

        assertEquals(false, upsampled[0][0])
        assertTrue(upsampled[1][1], "Pixel at (0,0) should map to target (1,1) with scale 0.5")
        assertEquals(false, upsampled[2][2])
        assertTrue(upsampled[3][3], "Pixel at (1,1) should map to target (3,3) with scale 0.5")
    }

    @Test
    fun testGetDownsampledEmpty() {
        val display = emptyArray<BooleanArray>()
        val result = display.getDownsampled(44, 11)
        assertEquals(11, result.size)
        assertEquals(44, result[0].size)
        for (row in result) {
            for (pixel in row) {
                assertEquals(false, pixel)
            }
        }
    }

    @Test
    fun testGetDownsampledAllTrue() {
        // Create a 22x88 array with all pixels set to true
        val sourceHeight = 22
        val sourceWidth = 88
        val display = Array(sourceHeight) { BooleanArray(sourceWidth) { true } }

        val downsampled = display.getDownsampled(downsampledWidth = 44, downsampledHeight = 11)

        assertEquals(11, downsampled.size)
        assertEquals(44, downsampled[0].size)

        for (y in 0 until 11) {
            for (x in 0 until 44) {
                assertTrue(downsampled[y][x], "Pixel at ($x, $y) should be true")
            }
        }
    }

    @Test
    fun testGetDownsampledSameDimensions() {
        // Create a 11x48 array
        val height = 11
        val width = 48
        val display = Array(height) { BooleanArray(width) { true } }

        val result = display.getDownsampled(downsampledWidth = 48, downsampledHeight = 11)

        assertEquals(height, result.size)
        assertEquals(width, result[0].size)

        for (y in 0 until height) {
            for (x in 0 until width) {
                assertTrue(result[y][x], "Pixel at ($x, $y) should be true")
            }
        }
    }

    @Test
    fun testRenderToBitMapWithDownsample() {
        // When downsample is true, it calls getDownsampled(48, 11) but then renderToBitMap only uses 44 columns.
        // Wait, let's look at the code of renderToBitMap again.
        /*
        val content = if (downsample) getDownsampled() else this
        for (x in 0 until 44) { ... }
         */
        // getDownsampled() defaults to 48x11.

        val display = Array(22) { BooleanArray(88) }
        display[0][0] = true

        val bitMap = display.renderToBitMap(downsample = true)
        val data = bitMap.bitmap

        // (0,0) in 22x88 should map to (0,0) in 11x48 downsampled.
        // and (0,0) is within the 44 columns used by renderToBitMap.
        assertEquals(0x01.toUByte(), data[0])
    }
}
