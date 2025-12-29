package io.github.legion2.badge_dashboard.render

class MandelbrotRenderer(
    private val width: Int = 48,
    private val height: Int = 11,
) {
    fun drawMandelbrotSet(maxIterations: Int = 1000, centerX: Double = -0.5, centerY: Double = 0.0, zoom: Double = 1.0): Array<BooleanArray> {
        val display = Array(height) { BooleanArray(width) }

        val scaleX = 3.5 / (width * zoom)
        val scaleY = 2.0 / (height * zoom)

        for (x in 0 until width) {
            for (y in 0 until height) {
                val cx = centerX + (x - width / 2) * scaleX
                val cy = centerY + (y - height / 2) * scaleY
                var zx = 0.0
                var zy = 0.0
                var iteration = 0

                while (zx * zx + zy * zy < 4.0 && iteration < maxIterations) {
                    val temp = zx * zx - zy * zy + cx
                    zy = 2.0 * zx * zy + cy
                    zx = temp
                    iteration++
                }

                if (iteration < maxIterations) {
                    display[y][x] = true
                }
            }
        }
        return display
    }
}