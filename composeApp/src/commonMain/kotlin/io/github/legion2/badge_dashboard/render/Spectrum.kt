package io.github.legion2.badge_dashboard.render

import kotlin.math.PI

/**
 * In-place FFT using Cooley–Tukey algorithm.
 * @param real Real part of the signal (length must be a power of 2)
 * @param imag Imag part of the signal (same length, typically all zeros for real input).
 * @param invert If false, performs the forward FFT. If true, inverse FFT.
 */
fun fftCooleyTukey(real: DoubleArray, imag: DoubleArray, invert: Boolean = false) {
    val n = real.size
    require(n == imag.size) { "Real and Imag arrays must be the same length." }
    require((n and (n - 1)) == 0) { "Array length must be a power of 2." }

    // 1. Bit-reversed addressing
    var j = 0
    for (i in 1 until n) {
        var bit = n shr 1
        while ((j and bit) != 0) {
            j = j xor bit
            bit = bit shr 1
        }
        j = j xor bit
        if (i < j) {
            // swap real[i] and real[j]
            val tempR = real[i]
            real[i] = real[j]
            real[j] = tempR
            // swap imag[i] and imag[j]
            val tempI = imag[i]
            imag[i] = imag[j]
            imag[j] = tempI
        }
    }

    // 2. FFT
    var length = 2
    while (length <= n) {
        val halfLen = length shr 1
        val theta = 2.0 * PI / length * if (invert) -1 else 1
        val wcos = kotlin.math.cos(theta)
        val wsin = kotlin.math.sin(theta)

        var wpr = 1.0
        var wpi = 0.0

        for (m in 0 until halfLen) {
            var i = m
            while (i < n) {
                val j2 = i + halfLen
                val tempr = wpr * real[j2] - wpi * imag[j2]
                val tempi = wpr * imag[j2] + wpi * real[j2]
                real[j2] = real[i] - tempr
                imag[j2] = imag[i] - tempi
                real[i] += tempr
                imag[i] += tempi
                i += length
            }

            val wprNext = wpr * wcos - wpi * wsin
            val wpiNext = wpr * wsin + wpi * wcos
            wpr = wprNext
            wpi = wpiNext
        }
        length = length shl 1
    }

    // 3. If inverse, divide by n
    if (invert) {
        for (i in 0 until n) {
            real[i] = real[i] / n
            imag[i] = imag[i] / n
        }
    }
}

/**
 * Perform an FFT on a buffer of raw audio samples and produce 32 amplitude bins.
 * @param audioData A buffer of PCM samples (16-bit). Length must be a power of 2 (e.g., 1024).
 * @param sampleRate e.g., 44100 Hz
 */
fun compute16BinFFT(audioData: ShortArray, sampleRate: Int = 44100): DoubleArray {
    val n = audioData.size
    require((n and (n - 1)) == 0) { "audioData length must be a power of 2." }

    // 1. Convert to DoubleArray
    val real = DoubleArray(n)
    val imag = DoubleArray(n)
    for (i in audioData.indices) {
        real[i] = audioData[i].toDouble()
        imag[i] = 0.0
    }

    // 2. Perform forward FFT
    fftCooleyTukey(real, imag, invert = false)

    // 3. Convert to magnitude
    val magnitude = DoubleArray(n / 2)
    for (i in 0 until n/2) {
        val r = real[i]
        val im = imag[i]
        magnitude[i] = kotlin.math.sqrt(r * r + im * im)
    }

    // 4. Divide frequency range into 32 bins
    //    The max freq = sampleRate/2 => bin i covers [i*(n/2)/32 .. (i+1)*(n/2)/32]
    val bins = 32
    val binSize = (n / 2) / bins
    val binAmps = DoubleArray(bins)

    for (binIndex in 0 until bins) {
        val start = binIndex * binSize
        val end = if (binIndex == bins - 1) (n / 2) else (start + binSize)
        
        var sum = 0.0
        for (j in start until end) {
            sum += magnitude[j] / 3.0  // Divide magnitude by 3
        }
        val avg = sum / (end - start)
        binAmps[binIndex] = avg
    }

    return binAmps
}

/**
 * Draws 32 vertical bars for the given FFT amplitudes.
 * Each bar is spaced evenly across the 'width' of the renderer,
 * and the height is proportional to the amplitude.
 */
fun Renderer.drawFftBars(binAmps: DoubleArray) {
    val bars = binAmps.size

    // Apply smoothing to prevent sudden jumps
    val smoothingFactor = 0.3
    val smoothedAmps = DoubleArray(bars) { i ->
        if (i > 0) {
            binAmps[i] * smoothingFactor + binAmps[i-1] * (1 - smoothingFactor)
        } else {
            binAmps[i]
        }
    }

    val maxAmp = smoothedAmps.maxOrNull()?.takeIf { it != 0.0 } ?: 1.0

    // Calculate logarithmic spacing for bar positions
    val logStart = kotlin.math.ln(1.0)
    val logEnd = kotlin.math.ln(bars + 1.0)  //  + 1 to make sure we use full width
    
    for (i in smoothedAmps.indices) {
        val amp = smoothedAmps[i]
        val barHeight = ((amp / maxAmp) * height).toInt()

        // Calculate x position using logarithmic spacing
        val logPos = kotlin.math.ln(i + 1.0)
        val xPos = ((logPos - logStart) / (logEnd - logStart) * width).toInt()
        val nextLogPos = kotlin.math.ln(i + 2.0)
        val nextXPos = ((nextLogPos - logStart) / (logEnd - logStart) * width).toInt()
        
        val barWidth = (nextXPos - xPos).coerceAtLeast(1)

        // Draw the bar
        for (x in xPos until (xPos + barWidth).coerceAtMost(width)) {
            for (y in (height - 1) downTo (height - barHeight).coerceAtLeast(0)) {
                display[y][x] = true
                zBuffer[y][x] = 0.0
            }
        }
    }
}
