package io.github.legion2.badge_dashboard.render

// Minimal 3x5 patterns for a small set of letters:
private val fontMap: Map<Char, List<String>> =
    mapOf(
        'H' to
            listOf(
                "X X",
                "X X",
                "XXX",
                "X X",
                "X X",
            ),
        'E' to
            listOf(
                "XXX",
                "X  ",
                "XXX",
                "X  ",
                "XXX",
            ),
        'L' to
            listOf(
                "X  ",
                "X  ",
                "X  ",
                "X  ",
                "XXX",
            ),
        'O' to
            listOf(
                "XXX",
                "X X",
                "X X",
                "X X",
                "XXX",
            ),
    )

// Draws a single character from fontMap at top-left corner (originX, originY).
fun Renderer.drawChar(
    ch: Char,
    originX: Int,
    originY: Int,
) {
    val pattern = fontMap[ch] ?: return
    val charHeight = pattern.size
    val charWidth = pattern[0].length

    for (row in 0 until charHeight) {
        for (col in 0 until charWidth) {
            if (pattern[row][col] == 'X') {
                val x = originX + col
                val y = originY + row
                if (x in 0 until width && y in 0 until height) {
                    display[y][x] = true
                    zBuffer[y][x] = 0.0
                }
            }
        }
    }
}

/**
 * Scrolls a given text across the screen from right to left.
 * @param counter A frame counter that increments each update (e.g., 0,1,2,...).
 * @param text The message to display, e.g., "HELLO".
 * @param scrollSpeed How many pixels to move per frame.
 * @param spacing Horizontal spacing between letters.
 */
fun Renderer.drawScrollingMarquee(
    counter: Int,
    text: String = "HELLO",
    scrollSpeed: Int = 1,
    spacing: Int = 1,
) {
    // Each character is 3 pixels wide in this demo font
    val charWidth = 3
    // Vertical position to place the text (roughly centered in 44px height)
    val baseY = (height / 2) - 2 // -2 because charHeight = 5

    // The entire text width in pixels
    val totalTextWidth = text.length * (charWidth + spacing)

    // Where the first character’s left edge starts (off-screen to the right)
    val startX = width

    // Shift based on counter
    val shift = (counter * scrollSpeed) % (width + totalTextWidth)

    // The leftmost pixel for the first letter
    val firstCharX = startX - shift

    // Draw each character
    for ((i, ch) in text.withIndex()) {
        val charX = firstCharX + i * (charWidth + spacing)
        drawChar(ch, charX, baseY)
    }
}

/**
 * Draws a single bouncing ball.
 * @param counter Increments each update. Used to compute positions.
 * @param radius Radius of the ball in pixels (in the 192×44 space).
 * @param xPeriod Number of frames for a full left-right cycle.
 * @param yPeriod Number of frames for a full up-down cycle.
 */
fun Renderer.drawBouncingBall(
    counter: Int,
    radius: Int = 3,
    xPeriod: Int = 120,
    yPeriod: Int = 80,
) {
    // Triangle wave function: goes from 0..1..0
    fun triangleWave(t: Double) = 1.0 - 2.0 * kotlin.math.abs(t - 0.5)

    // Compute normalized time for x and y
    val tx = (counter % xPeriod).toDouble() / xPeriod
    val ty = (counter % yPeriod).toDouble() / yPeriod

    // This maps the triangle wave to the valid range in [0, width] or [0, height]
    val ballX = (width * triangleWave(tx)).toInt()
    val ballY = (height * triangleWave(ty)).toInt()

    // Draw a filled circle at (ballX, ballY) with the given radius
    for (y in (ballY - radius)..(ballY + radius)) {
        for (x in (ballX - radius)..(ballX + radius)) {
            val dx = x - ballX
            val dy = y - ballY
            if (x in 0 until width && y in 0 until height) {
                // If inside the circle
                if (dx * dx + dy * dy <= radius * radius) {
                    display[y][x] = true
                    zBuffer[y][x] = 0.0
                }
            }
        }
    }
}

private val starPositions =
    listOf(
        10 to 5, // (x, y)
        30 to 3,
        50 to 10,
        80 to 20,
        120 to 15,
        150 to 8,
        170 to 2,
    )

/**
 * Twinkling stars: some fraction of the time they are ON; otherwise OFF.
 * @param counter Frame counter.
 * @param twinklePeriod Number of frames in one full on/off cycle.
 */
fun Renderer.drawTwinklingStars(
    counter: Int,
    twinklePeriod: Int = 60,
) {
    for ((x, y) in starPositions) {
        if (x in 0 until width && y in 0 until height) {
            // Example flicker logic: star is ON for half the cycle, OFF for half
            val phase = (counter % twinklePeriod)
            val onTime = twinklePeriod / 2
            val isOn = phase < onTime

            if (isOn) {
                display[y][x] = true
                zBuffer[y][x] = 0.0
            }
        }
    }
}

/**
 * Draws an expanding/contracting circle in the middle of the screen.
 * @param counter Frame counter.
 * @param maxRadius Maximum radius for the circle.
 * @param cycleFrames Total frames in one expand-then-contract cycle.
 */
fun Renderer.drawExpandingCircle(
    counter: Int,
    maxRadius: Int = 80,
    cycleFrames: Int = 200,
) {
    // t cycles from 0..cycleFrames-1
    val t = counter % cycleFrames
    // radius goes 0 -> maxRadius -> 0 over cycleFrames
    val goingUp = (t < cycleFrames / 2)
    val radius =
        if (goingUp) {
            (maxRadius * (t / (cycleFrames / 2.0))).toInt()
        } else {
            val downT = t - (cycleFrames / 2)
            maxRadius - (maxRadius * (downT / (cycleFrames / 2.0))).toInt()
        }

    val centerX = width / 2
    val centerY = height / 2

    for (y in 0 until height) {
        for (x in 0 until width) {
            val dx = x - centerX
            val dy = y - centerY
            if (dx * dx + dy * dy <= radius * radius) {
                display[y][x] = true
                zBuffer[y][x] = 0.0
            }
        }
    }
}

/**
 * Draws a single sine wave horizontally across the display.
 * @param counter Frame counter used to animate the wave’s phase.
 * @param amplitude Peak displacement of the wave.
 * @param frequency Horizontal frequency factor.
 * @param speed Phase shift speed (radians per frame).
 */
fun Renderer.drawSineWave(
    counter: Int,
    amplitude: Double = height / 4.0,
    frequency: Double = 2.0,
    speed: Double = 0.1,
) {
    val centerY = height / 2
    val phase = counter * speed

    for (x in 0 until width) {
        val yDouble = centerY + amplitude * kotlin.math.sin(frequency * x / width + phase)
        val y = yDouble.toInt()
        if (y in 0 until height) {
            // Light just the wave pixel
            display[y][x] = true
            zBuffer[y][x] = 0.0

            // For a thicker wave, uncomment and adjust:
            // if (y+1 < height) display[y+1][x] = true
            // if (y-1 >= 0) display[y-1][x] = true
        }
    }
}

//
// 1. Data Classes: Alien, Bullet
//

data class Alien(
    var x: Int,
    var y: Int,
    var isAlive: Boolean = true,
)

data class Bullet(
    var x: Int,
    var y: Int,
    var isActive: Boolean = false,
)

//
// 2. Sprites (ASCII Patterns)
//

// Two-phase alien animation
private val alienPattern =
    listOf(
        "  X  ",
        " XXXX",
        "XXXXX",
        "XXXXX",
        " X X ",
    )

private val alienPatternAlt =
    listOf(
        "  X  ",
        "XXXX ",
        "XXXXX",
        "XXXXX",
        " X X ",
    )

// Player ship
private val playerPattern =
    listOf(
        "  X  ",
        " XXX ",
        "XXXXX",
    )

//
// 3. Globals or Companion Object Storage
//
// You can store them in a companion object or wherever you keep state.
// Example: as file-level variables:
//
private val aliens = mutableListOf<Alien>()
private val bullet = Bullet(x = 0, y = 0, isActive = false)
private var playerX = 0 // Player’s horizontal position

//
// 4. Helper to draw ASCII sprites
//
fun Renderer.drawSprite(
    pattern: List<String>,
    originX: Int,
    originY: Int,
) {
    val rows = pattern.size
    val cols = pattern[0].length

    for (y in 0 until rows) {
        for (x in 0 until cols) {
            if (pattern[y][x] == 'X') {
                val drawX = originX + x
                val drawY = originY + y
                if (drawX in 0 until width && drawY in 0 until height) {
                    display[drawY][drawX] = true
                    zBuffer[drawY][drawX] = 0.0
                }
            }
        }
    }
}

//
// 5. Initialization Function
//
// Call this once to populate a wave of aliens and reset bullet/player states.
//
fun initSpaceInvaders(renderer: Renderer) {
    aliens.clear()
    bullet.isActive = false

    // Center the player in the bottom
    playerX = renderer.width / 2

    // Create a 3-row × 6-column grid of aliens
    val startY = 5
    val rowSpacing = 10
    val colSpacing = 10
    for (row in 0 until 3) {
        for (col in 0 until 6) {
            val xPos = 20 + col * colSpacing
            val yPos = startY + row * rowSpacing
            aliens.add(Alien(xPos, yPos, true))
        }
    }
}

//
// 6. Frame-by-Frame Logic
//
// Move/animate aliens in a zigzag, drop them occasionally, auto-fire bullet, check collisions,
// and draw everything (aliens, bullet, player).
//
fun Renderer.drawSpaceInvadersFrame(counter: Int) {
    val waveSpeedX = 1 // horizontal speed for aliens
    val descendEvery = 60 // descend the aliens every N frames
    val bulletSpeed = 2 // speed that bullet moves up
    val autoFirePeriod = 100 // auto-fire bullet every N frames

    // 1. Move aliens (zigzag + descend every 'descendEvery' frames)
    val direction = if ((counter / 30) % 2 == 0) waveSpeedX else -waveSpeedX
    for (alien in aliens) {
        if (!alien.isAlive) continue
        alien.x += direction

        // Descend
        if (counter % descendEvery == 0) {
            alien.y += 2
        }
    }

    // 2. Auto-fire bullet if inactive
    if (!bullet.isActive && (counter % autoFirePeriod == 0)) {
        bullet.x = playerX + 2 // roughly the center of the ship
        bullet.y = height - 5 // just above the ship’s top
        bullet.isActive = true
    }

    // 3. Move bullet upward
    if (bullet.isActive) {
        bullet.y -= bulletSpeed
        if (bullet.y < 0) {
            bullet.isActive = false
        }
    }

    // 4. Check collisions (very simplistic bounding-box check)
    if (bullet.isActive) {
        for (alien in aliens) {
            if (alien.isAlive) {
                // If bullet is inside the alien’s rough 5×5 bounding box
                if (bullet.x in alien.x..(alien.x + 4) &&
                    bullet.y in alien.y..(alien.y + 4)
                ) {
                    alien.isAlive = false
                    bullet.isActive = false
                    break
                }
            }
        }
    }

    // 5. Move the player automatically (for demo).
    //    In a real game, you'd control playerX via user input.
    playerX = (width / 2) + (width / 4) * kotlin.math.sin(counter * 0.03).toInt()

    // ====== DRAW SECTION ======

    // (a) Draw aliens, using one of the two patterns for animation
    val useAlt = ((counter / 15) % 2 == 1)
    for (alien in aliens) {
        if (alien.isAlive) {
            if (useAlt) {
                drawSprite(alienPatternAlt, alien.x, alien.y)
            } else {
                drawSprite(alienPattern, alien.x, alien.y)
            }
        }
    }

    // (b) Draw bullet (just a single pixel)
    if (bullet.isActive) {
        if (bullet.x in 0 until width && bullet.y in 0 until height) {
            display[bullet.y][bullet.x] = true
            zBuffer[bullet.y][bullet.x] = 0.0
        }
    }

    // (c) Draw player at bottom
    val playerY = height - 5
    drawSprite(playerPattern, playerX, playerY)
}
