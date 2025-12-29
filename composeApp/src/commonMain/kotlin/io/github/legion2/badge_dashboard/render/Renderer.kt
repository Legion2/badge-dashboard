package io.github.legion2.badge_dashboard.render

import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import kotlin.math.abs
import kotlin.math.sqrt

class Renderer(
    val width: Int = 44 * 4,
    val height: Int = 11 * 4,
    val focalLength: Double = 200.0
) {
    val display = Array(height) { BooleanArray(width) }
    val zBuffer = Array(height) { DoubleArray(width) { Double.NEGATIVE_INFINITY } }

    fun clear() {
        for (y in 0 until height) {
            for (x in 0 until width) {
                display[y][x] = false
                zBuffer[y][x] = Double.NEGATIVE_INFINITY
            }
        }
    }

    fun project(point: Point3D): Triple<Int, Int, Double>? {
        // Basic perspective projection: treat camera at (0,0,-focalLength).
        if (point.z >= -focalLength) {
            val factor = focalLength / (focalLength + point.z)
            val x = (point.x * factor + width / 2)
            val y = (point.y * factor + height / 2)
            
            // Return the raw projected coordinates even if they're out of bounds
            // This allows the line drawing function to handle clipping
            return Triple(x.toInt(), y.toInt(), point.z)
        }
        return null
    }

    fun drawLine(start: Point3D, end: Point3D) {
        val p1 = project(start) ?: return
        val p2 = project(end) ?: return

        var (x0, y0, z0) = p1
        var (x1, y1, z1) = p2

        // Cohen-Sutherland line clipping
        val INSIDE = 0
        val LEFT = 1
        val RIGHT = 2
        val BOTTOM = 4
        val TOP = 8

        fun computeOutCode(x: Int, y: Int): Int {
            var code = INSIDE
            if (x < 0) code = code or LEFT
            else if (x >= width) code = code or RIGHT
            if (y < 0) code = code or BOTTOM
            else if (y >= height) code = code or TOP
            return code
        }

        fun interpolateZ(x: Int, y: Int): Double {
            // Calculate the relative position of the point on the line
            val dx = x1 - x0
            val dy = y1 - y0
            val t = if (abs(dx) > abs(dy)) {
                (x - x0).toDouble() / dx
            } else {
                (y - y0).toDouble() / dy
            }
            // Interpolate z value
            return z0 + (z1 - z0) * t
        }

        var outcode0 = computeOutCode(x0, y0)
        var outcode1 = computeOutCode(x1, y1)

        while (true) {
            if ((outcode0 or outcode1) == 0) {
                break
            } else if ((outcode0 and outcode1) != 0) {
                return
            } else {
                val outcodeOut = if (outcode0 != 0) outcode0 else outcode1
                val x = when {
                    (outcodeOut and LEFT) != 0 -> 0
                    (outcodeOut and RIGHT) != 0 -> width - 1
                    else -> x0
                }
                val y = when {
                    (outcodeOut and BOTTOM) != 0 -> 0
                    (outcodeOut and TOP) != 0 -> height - 1
                    else -> y0
                }

                if (outcodeOut == outcode0) {
                    x0 = x
                    y0 = y
                    z0 = interpolateZ(x, y)
                    outcode0 = computeOutCode(x0, y0)
                } else {
                    x1 = x
                    y1 = y
                    z1 = interpolateZ(x, y)
                    outcode1 = computeOutCode(x1, y1)
                }
            }
        }

        // Now draw the clipped line using the original algorithm
        val dx = abs(x1 - x0)
        val dy = -abs(y1 - y0)
        val sx = if (x0 < x1) 1 else -1
        val sy = if (y0 < y1) 1 else -1
        var err = dx + dy

        // Z interpolation
        val lineLength = sqrt(dx * dx + dy * dy.toDouble())
        val zStep = if (lineLength > 0) (z1 - z0) / lineLength else 0.0
        var currentZ = z0

        var currentX = x0
        var currentY = y0

        while (true) {
            if (currentX in 0 until width && currentY in 0 until height) {
                if (currentZ > zBuffer[currentY][currentX]) {
                    zBuffer[currentY][currentX] = currentZ
                    display[currentY][currentX] = true
                }
            }
            if (currentX == x1 && currentY == y1) break

            val e2 = 2 * err
            if (e2 >= dy) {
                err += dy
                currentX += sx
                currentZ += zStep * abs(sx)
            }
            if (e2 <= dx) {
                err += dx
                currentY += sy
                currentZ += zStep * abs(sy)
            }
        }
    }

    fun drawCube(
        center: Point3D,
        size: Double,
        rotationX: Double,
        rotationY: Double,
        rotationZ: Double,
        zoom: Double = 1.0
    ): Array<BooleanArray> {
        val halfSize = size / 2

        // Define 8 cube vertices
        val vertices = listOf(
            Point3D(center.x - halfSize, center.y - halfSize, center.z - halfSize), // 0
            Point3D(center.x + halfSize, center.y - halfSize, center.z - halfSize), // 1
            Point3D(center.x + halfSize, center.y + halfSize, center.z - halfSize), // 2
            Point3D(center.x - halfSize, center.y + halfSize, center.z - halfSize), // 3
            Point3D(center.x - halfSize, center.y - halfSize, center.z + halfSize), // 4
            Point3D(center.x + halfSize, center.y - halfSize, center.z + halfSize), // 5
            Point3D(center.x + halfSize, center.y + halfSize, center.z + halfSize), // 6
            Point3D(center.x - halfSize, center.y + halfSize, center.z + halfSize)  // 7
        ).map { p ->
            // Apply zoom by scaling the points relative to the center
            val scaledPoint = Point3D(
                (p.x - center.x) * zoom + center.x,
                (p.y - center.y) * zoom + center.y,
                (p.z - center.z) * zoom + center.z
            )
            scaledPoint.rotateX(rotationX)
                .rotateY(rotationY)
                .rotateZ(rotationZ)
        }

        // Each face can be defined by three of its four corners (for the normal)
        val faces = listOf(
            Triple(0, 1, 2), // Front
            Triple(4, 5, 6), // Back
            Triple(0, 4, 7), // Left
            Triple(1, 5, 6), // Right
            Triple(2, 3, 7), // Top
            Triple(0, 1, 5)  // Bottom
        )

        // Optional: actual camera pos for culling
        val cameraPos = Point3D(0.0, 0.0, -focalLength)

        faces.forEachIndexed { index, (a, b, c) ->
            val v1 = vertices[b].subtract(vertices[a])
            val v2 = vertices[c].subtract(vertices[b])
            val normal = v1.crossProduct(v2)

            // Vector from camera to face
            val viewVector = vertices[a].subtract(cameraPos)

            // if (normal.dotProduct(viewVector) < 0) {
                // Draw the edges for this face
                when (index) {
                    0 -> { // Front
                        drawLine(vertices[0], vertices[1])
                        drawLine(vertices[1], vertices[2])
                        drawLine(vertices[2], vertices[3])
                        drawLine(vertices[3], vertices[0])
                    }

                    1 -> { // Back
                        drawLine(vertices[4], vertices[5])
                        drawLine(vertices[5], vertices[6])
                        drawLine(vertices[6], vertices[7])
                        drawLine(vertices[7], vertices[4])
                    }

                    2 -> { // Left
                        drawLine(vertices[0], vertices[4])
                        drawLine(vertices[4], vertices[7])
                        drawLine(vertices[7], vertices[3])
                        drawLine(vertices[3], vertices[0])
                    }

                    3 -> { // Right
                        drawLine(vertices[1], vertices[5])
                        drawLine(vertices[5], vertices[6])
                        drawLine(vertices[6], vertices[2])
                        drawLine(vertices[2], vertices[1])
                    }

                    4 -> { // Top
                        drawLine(vertices[2], vertices[3])
                        drawLine(vertices[3], vertices[7])
                        drawLine(vertices[7], vertices[6])
                        drawLine(vertices[6], vertices[2])
                    }

                    5 -> { // Bottom
                        drawLine(vertices[0], vertices[1])
                        drawLine(vertices[1], vertices[5])
                        drawLine(vertices[5], vertices[4])
                        drawLine(vertices[4], vertices[0])
                    }
                // }
            }
        }
        return display
    }

    fun drawWaterwave(angle1: Double, angle2: Double, angle3: Double): Array<BooleanArray> {
        val amplitude1 = height / 4.0  // Primary wave height
        val amplitude2 = height / 6.0  // Secondary wave height
        val amplitude3 = height / 8.0  // Tertiary wave height

        val frequency1 = 2.0  // Primary frequency
        val frequency2 = 3.0  // Higher frequency for second wave
        val frequency3 = 1.5  // Lower frequency for third wave

        for (x in 0 until width) {
            // Combine three waves with different frequencies and amplitudes
            val wave1 = amplitude1 * kotlin.math.sin(frequency1 * x / width + angle1)
            val wave2 = amplitude2 * kotlin.math.sin(frequency2 * x / width + angle2)
            val wave3 = amplitude3 * kotlin.math.sin(frequency3 * x / width + angle3)

            // Combine waves and convert to integer position
            val waveHeight = (wave1 + wave2 + wave3).toInt()
            val centerY = height / 2

            // Draw vertical line from center to wave height
            val y = centerY + waveHeight
            if (y in 0 until height) {
                // Fill everything below the wave
                for (fillY in y until height) {
                    display[fillY][x] = true
                    zBuffer[fillY][x] = 0.0
                }
            }
        }
        return display
    }

    fun drawSnowflakes(counter: Int) {
        // Define fixed snowflake positions (x coordinates and phase patterns)
        val snowflakes = listOf(
            Triple(5, 0, 3),    // (x, offset, speed)
            Triple(12, 2, 4),
            Triple(19, 4, 3),
            Triple(26, 1, 5),
            Triple(33, 3, 4),
            Triple(40, 5, 3)
        )

        for ((baseX, offset, speed) in snowflakes) {
            // Calculate y position based on counter
            val y = ((counter * speed + offset) % (height * 2)) - 1

            // Add gentle swaying motion using sine wave
            val sway = (kotlin.math.sin(counter * 0.2 + baseX * 0.5) * 2).toInt()
            val x = baseX + sway

            // Draw snowflake if it's in visible range
            if (y in 0 until height && x in 0 until width) {
                // Draw a simple + pattern
                display[y][x] = true
                if (x - 1 >= 0) display[y][x - 1] = true
                if (x + 1 < width) display[y][x + 1] = true
                if (y - 1 >= 0) display[y - 1][x] = true
                if (y + 1 < height) display[y + 1][x] = true
            }
        }
    }

    fun drawLineChart(dataPoints: List<Pair<Double, Double>>) {
        if (dataPoints.isEmpty()) return

        // Find min and max values for scaling
        val minY = dataPoints.minOfOrNull { it.second } ?: 0.0
        val maxY = dataPoints.maxOfOrNull { it.second } ?: 1.0

        // Create padding for better visualization
        val yRange = maxY - minY
        val paddedMinY = minY - yRange * 0.1
        val paddedMaxY = maxY + yRange * 0.1

        // Draw data points as a line
        for (i in 0 until dataPoints.size - 1) {
            val (x1, y1) = dataPoints[i]
            val (x2, y2) = dataPoints[i + 1]

            // Scale x to width
            val scaledX1 = ((i.toDouble() / (dataPoints.size - 1)) * (width - 1)).toInt()
            val scaledX2 = (((i + 1).toDouble() / (dataPoints.size - 1)) * (width - 1)).toInt()

            // Scale y to height (inverted because display[0] is top)
            val scaledY1 = height - 1 - ((y1 - paddedMinY) / (paddedMaxY - paddedMinY) * (height - 1)).toInt()
            val scaledY2 = height - 1 - ((y2 - paddedMinY) / (paddedMaxY - paddedMinY) * (height - 1)).toInt()

            // Draw line segment
            drawLineSegment(scaledX1, scaledY1, scaledX2, scaledY2)
        }
    }

    private fun drawLineSegment(x0: Int, y0: Int, x1: Int, y1: Int) {
        val dx = abs(x1 - x0)
        val dy = -abs(y1 - y0)
        val sx = if (x0 < x1) 1 else -1
        val sy = if (y0 < y1) 1 else -1
        var err = dx + dy

        var currentX = x0
        var currentY = y0

        while (true) {
            if (currentX in 0 until width && currentY in 0 until height) {
                display[currentY][currentX] = true
            }
            if (currentX == x1 && currentY == y1) break

            val e2 = 2 * err
            if (e2 >= dy) {
                err += dy
                currentX += sx
            }
            if (e2 <= dx) {
                err += dx
                currentY += sy
            }
        }
    }

    fun renderToBitMap(downsample: Boolean = false): FullScreenBitMap {
        return display.renderToBitMap(downsample)
    }
}
