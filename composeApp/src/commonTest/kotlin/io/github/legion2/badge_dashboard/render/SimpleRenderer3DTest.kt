package io.github.legion2.badge_dashboard.render

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RendererTest {

    @Test
    fun testCubeRendering() {
        val renderer = Renderer()

        // Render a cube at the center with no rotation
        renderer.clear()
        val display = renderer.drawCube(
            center = Point3D(0.0, 0.0, 0.0),
            size = 10.0,
            rotationX = 0.0,
            rotationY = 0.0,
            rotationZ = 0.0
        )

        val bitmap = display.renderToBitMap()

        // Check if bitmap is not empty (should contain some set pixels)
        val hasSetPixels = bitmap.bitmap.any { byte -> byte != 0.toUByte() }
        assertTrue(hasSetPixels, "Rendered cube should have some pixels set")

        // Check bitmap dimensions
        assertEquals(
            66,
            bitmap.bitmap.size,
            "Bitmap should be 66 bytes (11 rows * 6 bytes per row)"
        )
    }

    @Test
    fun testBitmapBoundaries() {
        val renderer = Renderer()

        // Draw a cube that's intentionally large to test boundary handling
        renderer.clear()
        val display = renderer.drawCube(
            center = Point3D(0.0, 0.0, 0.0),
            size = 30.0, // Intentionally large size
            rotationX = 0.0,
            rotationY = 0.0,
            rotationZ = 0.0
        )

        val bitmap = display.renderToBitMap()

        // Verify that the bitmap still has the correct size despite the large cube
        assertEquals(
            66,
            bitmap.bitmap.size,
            "Bitmap size should remain 66 bytes regardless of cube size"
        )
    }

    @Test
    fun testRenderToString() = runTest {
        val renderer = Renderer(
            width = 64,
            height = 32
        )

        // Animate cube rotation
        while (true) {
            for (angle in 0..360 step 1) {
                val angleX = angle.toDouble()
                val angleY = ((angle + 45) % 360).toDouble()
                val angleZ = ((angle + 90) % 360).toDouble()
                val zoom = 0.5 + scale(angle.toDouble(), 0.0, 360.0, -0.25, 0.25)

                renderer.clear()
                // renderer.drawWaterwave(toRadians(angleX), toRadians(angleY), toRadians(angleZ))
                val display = renderer.drawCube(
                    center = Point3D(0.0, 0.0, 0.0),
                    size = 12.0 * 2,
                    rotationX = angleX,
                    rotationY = angleY,
                    rotationZ = angleZ,
                    zoom = zoom
                )

                val bitmap = display.renderToMultilineString(false)

                // Clear console and display new frame
                println("\u001b[H\u001b[2J") // ANSI escape codes to clear screen
                println("Rotation: $angle°")
                println("Zoom: $zoom")
                println(bitmap)

                withContext(Dispatchers.Default) {
                    // Add small delay between frames
                    delay(10)
                }
            }
        }
    }

    @Test
    fun test() = runTest {
        val renderer = MandelbrotRenderer()
        while (true) {
            for (zoomLevel in 0..1000 step 10) {
                val bitmap = renderer.drawMandelbrotSet(
                    maxIterations = 200 + zoomLevel / 100,
                    centerX = -1.401455,
                    centerY = 0.0,
                    zoom = zoomLevel.toDouble()
                )
                println(bitmap.renderToMultilineString())
                withContext(Dispatchers.Default) {
                    // Add small delay between frames
                    delay(10)
                }
            }
        }
    }
}