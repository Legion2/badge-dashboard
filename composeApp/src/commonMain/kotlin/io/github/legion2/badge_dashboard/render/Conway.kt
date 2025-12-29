package io.github.legion2.badge_dashboard.render

fun Renderer.initGameOfLifeRandom() {
    for (y in 0 until height) {
        for (x in 0 until width) {
            // 50% chance alive
            display[y][x] = (0..1).random() == 1
            // zBuffer can be ignored or set to 0.0 if you want
            zBuffer[y][x] = 0.0
        }
    }
}

fun Renderer.initGameOfLifeGlider() {
    // Clear everything first
    for (y in 0 until height) {
        for (x in 0 until width) {
            display[y][x] = false
        }
    }

    // A small Glider pattern (3x3) near top-left
    //  (x,y)
    //   . X .
    //   . . X
    //   X X X
    if (height > 2 && width > 2) {
        display[0][1] = true
        display[1][2] = true
        display[2][0] = true
        display[2][1] = true
        display[2][2] = true
    }
}

fun Renderer.countNeighbors(x: Int, y: Int): Int {
    var count = 0
    for (dy in -1..1) {
        for (dx in -1..1) {
            // Skip (dx=0, dy=0) because that’s the cell itself
            if (dx == 0 && dy == 0) continue
            val nx = x + dx
            val ny = y + dy
            if (nx in 0 until width && ny in 0 until height) {
                if (display[ny][nx]) {
                    count++
                }
            }
        }
    }
    return count
}

fun Renderer.simulateGameOfLife() {
    // Create a new grid for the next generation
    val next = Array(height) { BooleanArray(width) }

    for (y in 0 until height) {
        for (x in 0 until width) {
            val neighbors = countNeighbors(x, y)
            val isAlive = display[y][x]

            next[y][x] = when {
                // 1. Survive if currently alive and has 2 or 3 neighbors
                isAlive && (neighbors == 2 || neighbors == 3) -> true

                // 2. Birth if currently dead and has exactly 3 neighbors
                !isAlive && neighbors == 3 -> true

                // 3. Otherwise, die (or stay dead)
                else -> false
            }
        }
    }

    // Copy next generation back into display
    for (y in 0 until height) {
        for (x in 0 until width) {
            display[y][x] = next[y][x]
            // Optionally set zBuffer (e.g. all at 0.0)
            if (display[y][x]) {
                zBuffer[y][x] = 0.0
            } else {
                zBuffer[y][x] = Double.NEGATIVE_INFINITY
            }
        }
    }
}
