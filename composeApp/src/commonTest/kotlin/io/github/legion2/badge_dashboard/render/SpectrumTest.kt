package io.github.legion2.badge_dashboard.render

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpectrumTest {
    @Test
    fun testDrawFftBarsZeroInput() {
        val renderer = Renderer(width = 32, height = 16)
        val binAmps = DoubleArray(32) { 0.0 }

        renderer.drawFftBars(binAmps)

        // All display pixels should be false if maxAmp is 1.0 (default for zeros)
        // Actually, if maxAmp is 1.0 and amp is 0.0, barHeight is 0.
        for (y in 0 until renderer.height) {
            for (x in 0 until renderer.width) {
                assertEquals(false, renderer.display[y][x], "Display at ($x, $y) should be false")
            }
        }
    }

    @Test
    fun testDrawFftBarsOneInput() {
        val renderer = Renderer(width = 44, height = 16)
        val binAmps = DoubleArray(16) { 1.0 }

        renderer.drawFftBars(binAmps)

        // All display pixels should be true since all bars are at max height
        for (y in 0 until renderer.height) {
            for (x in 0 until renderer.width) {
                assertEquals(true, renderer.display[y][x], "Display at ($x, $y) should be true")
            }
        }
    }

    @Test
    fun testDrawFftBarsSinglePeak() {
        val renderer = Renderer(width = 32, height = 16)
        val binAmps = DoubleArray(32) { 0.0 }
        binAmps[0] = 10.0 // First bin has peak

        renderer.drawFftBars(binAmps)

        // Check if at least some pixels are set to true
        var pixelsSet = 0
        for (y in 0 until renderer.height) {
            for (x in 0 until renderer.width) {
                if (renderer.display[y][x]) pixelsSet++
            }
        }
        assertTrue(pixelsSet > 0, "Some pixels should be set for a peak")

        // The first bar should be drawn. Due to smoothing:
        // smoothedAmps[0] = binAmps[0] = 10.0
        // smoothedAmps[1] = binAmps[1] * 0.3 + binAmps[0] * 0.7 = 0 * 0.3 + 10 * 0.7 = 7.0
        // maxAmp = 10.0
        // barHeight[0] = (10.0/10.0 * 16).toInt() = 16
        // barHeight[1] = (7.0/10.0 * 16).toInt() = 11

        // Check first column(s) for height 16
        for (y in 0 until 16) {
            assertTrue(renderer.display[y][0], "Pixel at (0, $y) should be set")
        }
    }

    @Test
    fun testDrawFftBarsMultiplePeaks() {
        val renderer = Renderer(width = 32, height = 16)
        val binAmps = DoubleArray(32) { 0.0 }
        binAmps[0] = 10.0
        binAmps[31] = 5.0

        renderer.drawFftBars(binAmps)

        // Find max height bar
        var maxHeight = 0
        for (x in 0 until renderer.width) {
            var height = 0
            for (y in 0 until renderer.height) {
                if (renderer.display[y][x]) height++
            }
            if (height > maxHeight) maxHeight = height
        }
        assertEquals(16, maxHeight, "Max height should be 16")

        // The last bin (31) should also result in some pixels being set
        // xPos for i=31: ln(32)-ln(1) / (ln(33)-ln(1)) * 32 = ln(32)/ln(33) * 32 approx 3.46/3.49 * 32 approx 31.7
        // So x=31 should have some pixels set
        var lastBarHeight = 0
        for (y in 0 until renderer.height) {
            if (renderer.display[y][31]) lastBarHeight++
        }
        assertTrue(lastBarHeight > 0, "Last bar should be drawn")
    }

    @Test
    fun testFftCooleyTukey() {
        val real = doubleArrayOf(1.0, 1.0, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0)
        val imag = DoubleArray(8)

        fftCooleyTukey(real, imag)

        // DC component should be sum of real parts = 4.0
        assertEquals(4.0, real[0], 0.0001)
        assertEquals(0.0, imag[0], 0.0001)
    }

    @Test
    fun testCompute16BinFFT() {
        val audioData = ShortArray(1024) { 100 } // DC offset
        val bins = compute16BinFFT(audioData)

        assertEquals(32, bins.size)
        // First bin should have high value due to DC offset
        assertTrue(bins[0] > 0)
    }
}
