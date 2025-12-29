package io.github.legion2.badge_dashboard.render

import io.github.legion2.badge_dashboard.data.FullScreenBitMap

fun Array<BooleanArray>.renderToBitMap(downsample: Boolean = false): FullScreenBitMap {
    // Create bitmap array (44 columns × 2 bytes = 88 bytes)
    val bitmap = UByteArray(88)

    val content = if (downsample) getDownsampled() else this

    // Process each column (44 columns)
    for (x in 0 until 44) {
        var lowByte = 0
        var highByte = 0

        // Process each row in the column (11 rows)
        for (y in 0 until 11) {
            if (content[y][x]) {
                val bit = 1 shl (y % 8)
                if (y < 8) {
                    lowByte = lowByte or bit
                } else {
                    highByte = highByte or (1 shl (y - 8))
                }
            }
        }

        // Store bytes in column-major format
        bitmap[x * 2] = lowByte.toUByte()
        bitmap[x * 2 + 1] = highByte.toUByte()
    }

    return FullScreenBitMap(bitmap)
}

fun Array<BooleanArray>.renderToMultilineString(downsample: Boolean = false): String {
    val content = if (downsample) getDownsampled() else this
    val sb = StringBuilder()
    for (y in 0 until content.size) {
        for (x in 0 until content[y].size) {
            sb.append(if (content[y][x]) "X" else " ")
        }
        sb.append("\n")
    }
    return sb.toString()
}


fun Array<BooleanArray>.getDownsampled(
    downsampledWidth: Int = 48,
    downsampledHeight: Int = 11
): Array<BooleanArray> {
    val result = Array(downsampledHeight) { BooleanArray(downsampledWidth) }

    val height = size
    val width = getOrNull(0)?.size ?: 0
    
    // Calculate scaling factors for both dimensions
    val scaleX = width.toDouble() / downsampledWidth
    val scaleY = height.toDouble() / downsampledHeight
    
    for (y in 0 until downsampledHeight) {
        for (x in 0 until downsampledWidth) {
            // Calculate the source range for this target pixel
            val sourceStartX = (x * scaleX).toInt()
            val sourceEndX = ((x + 1) * scaleX).toInt()
            val sourceStartY = (y * scaleY).toInt()
            val sourceEndY = ((y + 1) * scaleY).toInt()
            
            // If any pixel in the source range is true, set the downsampled pixel to true
            result[y][x] = (sourceStartY until sourceEndY).any { srcY ->
                (sourceStartX until sourceEndX).any { srcX ->
                    srcX < width && srcY < height && this[srcY][srcX]
                }
            }
        }
    }
    
    return result
}

fun Array<BooleanArray>.inverted(): Array<BooleanArray> {
    return map { row -> row.map { !it }.toBooleanArray() }.toTypedArray()
}

fun scale(x: Double, inMin: Double, inMax: Double, outMin: Double, outMax: Double): Double {
    return (x - inMin) * (outMax - outMin) / (inMax - inMin) + outMin
}
