package io.github.legion2.badge_dashboard.dashboard

import io.github.legion2.badge_dashboard.data.FullScreenBitMap
import io.github.legion2.badge_dashboard.render.Renderer
import io.github.legion2.badge_dashboard.sensors.OrientationSensor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.time.Clock

/**
 * Tetris game dashboard controlled by phone gyroscope or AI bot
 * - Horizontal layout to maximize screen space
 * - Manual mode: Tilt left/right to move piece, tilt forward to drop faster, flick to rotate
 * - Auto mode: AI bot plays automatically
 */
class TetrisDashboard(
    private val orientationSensor: OrientationSensor,
    private val autoMode: Boolean = true, // Enable AI bot by default
) : Dashboard {
    override val name: String = "dashboardTetris"
    override val displayName: String = "Tetris"

    // Game constants - horizontal board (wider than tall)
    private val tickInterval = 500L // Base game tick (piece moves down every 500ms)

    companion object {
        private const val BOARD_WIDTH = 22 // Horizontal board (44 pixels ÷ 2 pixels per block)
        private const val BOARD_HEIGHT = 11 // Match display height (11 pixels ÷ 1 pixel per block)
    }

    override val content: Flow<FullScreenBitMap> =
        flow {
            var gameState = GameState()
            var lastDropTime = Clock.System.now().toEpochMilliseconds()
            var lastMoveTime = 0L
            var lastRotateTime = 0L
            var previousPitch = 0f

            // AI state
            var aiTargetY: Int? = null
            var aiTargetRotation = 0
            var aiCurrentRotation = 0
            var aiFastDrop = false
            var gameOverTime: Long? = null

            orientationSensor.orientationFlow.collect { (azimuth, pitch, roll) ->
                val currentTime = Clock.System.now().toEpochMilliseconds()

                if (gameState.gameOver) {
                    // Track when game over was first detected
                    if (gameOverTime == null) {
                        gameOverTime = currentTime
                    }

                    // Show game over screen for 2 seconds, then restart
                    if (currentTime - gameOverTime!! >= 2000L) {
                        gameState = GameState() // Reset game
                        gameOverTime = null
                        aiTargetY = null
                        aiTargetRotation = 0
                        aiCurrentRotation = 0
                        aiFastDrop = false
                    }

                    emit(renderGame(gameState))
                    return@collect
                }

                // Spawn piece if needed
                val previousPiece = gameState.currentPiece
                gameState = spawnPiece(gameState)
                val piece =
                    gameState.currentPiece ?: run {
                        emit(renderGame(gameState))
                        return@collect
                    }

                // Calculate AI target when new piece spawns
                if (autoMode && previousPiece != piece) {
                    val bestMove = findBestMove(piece, gameState.board)
                    aiTargetY = bestMove.targetY
                    aiTargetRotation = bestMove.rotations
                    aiCurrentRotation = 0
                    aiFastDrop = bestMove.useFastDrop // AI decides whether to use fast drop
                }

                if (autoMode) {
                    // AI controls
                    // First, rotate to target rotation
                    if (aiCurrentRotation < aiTargetRotation && currentTime - lastRotateTime >= 100L) {
                        val rotatedPiece = rotatePiece(piece)
                        if (isValidPosition(rotatedPiece, gameState.board)) {
                            gameState = gameState.copy(currentPiece = rotatedPiece)
                            aiCurrentRotation++
                            lastRotateTime = currentTime
                        }
                    }

                    // Then, move to target Y position
                    if (currentTime - lastMoveTime >= 100L) {
                        val targetY = aiTargetY ?: piece.y
                        val newPiece = when {
                            piece.y < targetY -> piece.copy(y = piece.y + 1)
                            piece.y > targetY -> piece.copy(y = piece.y - 1)
                            else -> null
                        }

                        if (newPiece != null && isValidPosition(newPiece, gameState.board)) {
                            gameState = gameState.copy(currentPiece = newPiece)
                            lastMoveTime = currentTime
                        }
                    }
                } else {
                    // Manual controls
                    // Handle up/down movement (vertical control since pieces fall horizontally)
                    if (currentTime - lastMoveTime >= 150L) {
                        val newPiece =
                            when {
                                roll < -15f -> piece.copy(y = piece.y - 1) // Tilt left = move up
                                roll > 15f -> piece.copy(y = piece.y + 1) // Tilt right = move down
                                else -> null
                            }

                        if (newPiece != null && isValidPosition(newPiece, gameState.board)) {
                            gameState = gameState.copy(currentPiece = newPiece)
                            lastMoveTime = currentTime
                        }
                    }

                    // Handle rotation with acceleration detection
                    val pitchDelta = pitch - previousPitch
                    val rotationCooldown = 250L

                    // Detect quick tilt in either direction (flick gesture)
                    if (kotlin.math.abs(pitchDelta) > 6f && currentTime - lastRotateTime >= rotationCooldown) {
                        val rotatedPiece = rotatePiece(gameState.currentPiece ?: piece)
                        if (isValidPosition(rotatedPiece, gameState.board)) {
                            gameState = gameState.copy(currentPiece = rotatedPiece)
                            lastRotateTime = currentTime
                        }
                    }
                }

                previousPitch = pitch

                // Handle automatic horizontal dropping (pieces fall left)
                val shouldDropFast =
                    if (autoMode) {
                        // In auto mode, use AI's decision whether to fast drop
                        // Only activate when piece is at target position and rotation
                        aiFastDrop && aiCurrentRotation >= aiTargetRotation && piece.y == (aiTargetY ?: piece.y)
                    } else {
                        // In manual mode, drop fast when tilting forward
                        pitch > 20f
                    }
                val dropInterval = if (shouldDropFast) tickInterval / 3 else tickInterval
                if (currentTime - lastDropTime >= dropInterval) {
                    gameState = dropPieceHorizontally(gameState)
                    lastDropTime = currentTime
                }

                emit(renderGame(gameState))
            }
        }

    private data class Piece(
        val shape: List<Pair<Int, Int>>, // Relative positions of blocks
        val x: Int, // Board x position
        val y: Int, // Board y position
        val type: TetrominoType,
    )

    private enum class TetrominoType {
        I,
        O,
        T,
        S,
        Z,
        J,
        L,
    }

    private data class GameState(
        val board: Array<BooleanArray> = Array(BOARD_HEIGHT) { BooleanArray(BOARD_WIDTH) },
        val currentPiece: Piece? = null,
        val nextPieceType: TetrominoType = TetrominoType.entries.random(),
        val score: Int = 0,
        val gameOver: Boolean = false,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other == null || this::class != other::class) return false
            other as GameState
            return board.contentDeepEquals(other.board) &&
                currentPiece == other.currentPiece &&
                nextPieceType == other.nextPieceType &&
                score == other.score &&
                gameOver == other.gameOver
        }

        override fun hashCode(): Int {
            var result = board.contentDeepHashCode()
            result = 31 * result + (currentPiece?.hashCode() ?: 0)
            result = 31 * result + nextPieceType.hashCode()
            result = 31 * result + score
            result = 31 * result + gameOver.hashCode()
            return result
        }
    }

    private fun createTetromino(type: TetrominoType): List<Pair<Int, Int>> =
        when (type) {
            TetrominoType.I -> listOf(Pair(0, 0), Pair(1, 0), Pair(2, 0), Pair(3, 0))
            TetrominoType.O -> listOf(Pair(0, 0), Pair(1, 0), Pair(0, 1), Pair(1, 1))
            TetrominoType.T -> listOf(Pair(0, 0), Pair(1, 0), Pair(2, 0), Pair(1, 1))
            TetrominoType.S -> listOf(Pair(1, 0), Pair(2, 0), Pair(0, 1), Pair(1, 1))
            TetrominoType.Z -> listOf(Pair(0, 0), Pair(1, 0), Pair(1, 1), Pair(2, 1))
            TetrominoType.J -> listOf(Pair(0, 0), Pair(0, 1), Pair(1, 1), Pair(2, 1))
            TetrominoType.L -> listOf(Pair(2, 0), Pair(0, 1), Pair(1, 1), Pair(2, 1))
        }

    private fun spawnPiece(state: GameState): GameState {
        if (state.currentPiece != null) return state

        val shape = createTetromino(state.nextPieceType)
        val startX = BOARD_WIDTH - 4 // Spawn on the right side
        val startY = BOARD_HEIGHT / 2 - 1 // Center vertically
        val piece = Piece(shape, startX, startY, state.nextPieceType)

        // Check if spawn position is valid
        if (isValidPosition(piece, state.board)) {
            return state.copy(
                currentPiece = piece,
                nextPieceType = TetrominoType.entries.random(),
            )
        } else {
            return state.copy(gameOver = true)
        }
    }

    private fun isValidPosition(
        piece: Piece,
        board: Array<BooleanArray>,
    ): Boolean =
        piece.shape.all { (dx, dy) ->
            val x = piece.x + dx
            val y = piece.y + dy
            x in 0 until BOARD_WIDTH &&
                y in 0 until BOARD_HEIGHT &&
                !board.getOrNull(y)?.getOrNull(x).let { it == true }
        }

    private fun rotatePiece(piece: Piece): Piece {
        // Rotate 90 degrees clockwise: (x, y) -> (y, -x)
        val rotatedShape =
            piece.shape.map { (dx, dy) ->
                Pair(dy, -dx)
            }

        // Normalize: shift all blocks so minimum coordinates are (0, 0)
        val minX = rotatedShape.minOf { it.first }
        val minY = rotatedShape.minOf { it.second }
        val normalizedShape =
            rotatedShape.map { (x, y) ->
                Pair(x - minX, y - minY)
            }

        return piece.copy(shape = normalizedShape)
    }

    private fun dropPieceHorizontally(state: GameState): GameState {
        val piece = state.currentPiece ?: return state

        // Move piece left (decrease x)
        val newPiece = piece.copy(x = piece.x - 1)

        return if (isValidPosition(newPiece, state.board)) {
            state.copy(currentPiece = newPiece)
        } else {
            // Lock piece to board
            lockPiece(state)
        }
    }

    private fun lockPiece(state: GameState): GameState {
        val piece = state.currentPiece ?: return state

        // Copy board and add piece
        val newBoard = state.board.map { it.copyOf() }.toTypedArray()
        piece.shape.forEach { (dx, dy) ->
            val x = piece.x + dx
            val y = piece.y + dy
            if (y in newBoard.indices && x in newBoard[y].indices) {
                newBoard[y][x] = true
            }
        }

        // Check for completed lines
        val (clearedBoard, linesCleared) = clearLines(newBoard)

        return state.copy(
            board = clearedBoard,
            currentPiece = null,
            score = state.score + linesCleared * 100,
        )
    }

    private fun clearLines(board: Array<BooleanArray>): Pair<Array<BooleanArray>, Int> {
        // For horizontal falling, clear vertical columns instead of horizontal rows
        val newBoard = Array(BOARD_HEIGHT) { BooleanArray(BOARD_WIDTH) }
        var columnsCleared = 0
        var targetColumn = 0

        // Check each column from left to right
        for (col in 0 until BOARD_WIDTH) {
            val columnFull = (0 until BOARD_HEIGHT).all { row -> board[row][col] }

            if (!columnFull) {
                // Copy this column to target position
                for (row in 0 until BOARD_HEIGHT) {
                    newBoard[row][targetColumn] = board[row][col]
                }
                targetColumn++
            } else {
                columnsCleared++
            }
        }

        return Pair(newBoard, columnsCleared)
    }

    private fun renderGame(state: GameState): FullScreenBitMap {
        val renderer =
            Renderer(
                width = 44,
                height = 11,
            )
        renderer.clear()

        // Render board
        for (y in state.board.indices) {
            for (x in state.board[y].indices) {
                if (state.board[y][x]) {
                    drawBlock(renderer, x, y)
                }
            }
        }

        // Render current piece
        state.currentPiece?.let { piece ->
            piece.shape.forEach { (dx, dy) ->
                val x = piece.x + dx
                val y = piece.y + dy
                if (y >= 0) {
                    drawBlock(renderer, x, y)
                }
            }
        }

        // Render border
        drawBorder(renderer)

        // Game over indicator - flash the screen
        if (state.gameOver) {
            // Draw pattern across middle
            for (x in 0 until renderer.display[0].size step 4) {
                val y = renderer.display.size / 2
                if (y in renderer.display.indices && x in renderer.display[y].indices) {
                    renderer.display[y][x] = true
                }
            }
        }

        return renderer.renderToBitMap(downsample = false)
    }

    private fun drawBlock(
        renderer: Renderer,
        x: Int,
        y: Int,
    ) {
        // Each block is 2x1 pixels to fit the 44×11 display
        // Board is 22 blocks wide, 11 tall: 22×2=44 pixels wide, 11×1=11 pixels tall
        val blockWidth = 2
        val blockHeight = 1

        for (dy in 0 until blockHeight) {
            for (dx in 0 until blockWidth) {
                val px = x * blockWidth + dx
                val py = y * blockHeight + dy
                if (py in renderer.display.indices && px in renderer.display[py].indices) {
                    renderer.display[py][px] = true
                }
            }
        }
    }

    private fun drawBorder(renderer: Renderer) {
        // No borders - use full screen space
        // Optional: Could add a thin bottom border
    }

    // AI helper classes and functions
    private data class AIMove(
        val targetY: Int,
        val rotations: Int,
        val score: Double,
        val useFastDrop: Boolean,
    )

    /**
     * Find the best move for the current piece using a simple heuristic AI.
     * Evaluates all possible rotations and Y positions.
     */
    private fun findBestMove(
        piece: Piece,
        board: Array<BooleanArray>,
    ): AIMove {
        var bestMove = AIMove(piece.y, 0, Double.NEGATIVE_INFINITY, useFastDrop = true)

        // Try all 4 rotations
        var testPiece = piece
        for (rotation in 0..3) {
            // Try all Y positions
            for (y in 0 until BOARD_HEIGHT) {
                val placedPiece = testPiece.copy(y = y)
                if (isValidPosition(placedPiece, board)) {
                    // Simulate dropping this piece to the left
                    val landedPiece = simulateDrop(placedPiece, board)
                    // Evaluate the resulting board
                    val score = evaluatePlacement(landedPiece, board)

                    if (score > bestMove.score) {
                        // AI decides to use fast drop for optimal play
                        bestMove = AIMove(y, rotation, score, useFastDrop = true)
                    }
                }
            }

            // Rotate for next iteration
            testPiece = rotatePiece(testPiece)
        }

        return bestMove
    }

    /**
     * Simulate dropping a piece horizontally until it locks
     */
    private fun simulateDrop(
        piece: Piece,
        board: Array<BooleanArray>,
    ): Piece {
        var current = piece
        while (true) {
            val next = current.copy(x = current.x - 1)
            if (!isValidPosition(next, board)) {
                return current
            }
            current = next
        }
    }

    /**
     * Evaluate a piece placement using research-based heuristics.
     * Adjusted weights to prioritize completing columns (the goal of Tetris).
     * Higher score = better placement.
     */
    private fun evaluatePlacement(
        piece: Piece,
        board: Array<BooleanArray>,
    ): Double {
        // Create temporary board with piece placed
        val testBoard = board.map { it.copyOf() }.toTypedArray()
        piece.shape.forEach { (dx, dy) ->
            val x = piece.x + dx
            val y = piece.y + dy
            if (y in testBoard.indices && x in testBoard[y].indices) {
                testBoard[y][x] = true
            }
        }

        // Calculate heuristics (for horizontal Tetris: columns act like rows)
        val linesCleared = countCompletedColumns(testBoard)
        val holes = countHoles(testBoard)
        val aggregateHeight = calculateAggregateHeight(testBoard)
        val bumpiness = calculateBumpiness(testBoard)
        val almostComplete = countAlmostCompleteColumns(testBoard)

        // Adjusted weights to prioritize line clearing (the main objective)
        // MASSIVE reward for clearing lines, encourage filling columns
        return (aggregateHeight * -0.3) +     // Slightly reduce height concern
            (linesCleared * 25.0) +           // MASSIVE reward for clearing columns
            (almostComplete * 5.0) +          // Strong bonus for setting up clears
            (holes * -3.0) +                  // Moderate penalty (don't avoid risk)
            (bumpiness * -0.2)
    }

    private fun countCompletedColumns(board: Array<BooleanArray>): Int {
        var count = 0
        for (col in 0 until BOARD_WIDTH) {
            if ((0 until BOARD_HEIGHT).all { row -> board[row][col] }) {
                count++
            }
        }
        return count
    }

    /**
     * Count columns that are almost complete (missing only 1-2 blocks).
     * This encourages the bot to set up future line clears.
     */
    private fun countAlmostCompleteColumns(board: Array<BooleanArray>): Int {
        var count = 0
        for (col in 0 until BOARD_WIDTH) {
            val filledCount = (0 until BOARD_HEIGHT).count { row -> board[row][col] }
            // Column is almost complete if it has 9+ blocks (out of 11)
            if (filledCount >= BOARD_HEIGHT - 2 && filledCount < BOARD_HEIGHT) {
                count++
            }
        }
        return count
    }

    /**
     * Count holes: empty spaces with at least one filled block above in same column.
     * For horizontal Tetris, scan from right to left (pieces fall left).
     */
    private fun countHoles(board: Array<BooleanArray>): Int {
        var holes = 0
        for (row in 0 until BOARD_HEIGHT) {
            var foundBlock = false
            // Scan from right to left (since pieces fall left in horizontal Tetris)
            for (col in BOARD_WIDTH - 1 downTo 0) {
                if (board[row][col]) {
                    foundBlock = true
                } else if (foundBlock) {
                    // Empty space with a block to the right = hole
                    holes++
                }
            }
        }
        return holes
    }

    /**
     * Calculate aggregate height: sum of heights of all columns.
     * For horizontal Tetris, height = distance from right edge to leftmost block.
     */
    private fun calculateAggregateHeight(board: Array<BooleanArray>): Int {
        var totalHeight = 0
        for (row in 0 until BOARD_HEIGHT) {
            // Find leftmost (highest) block in this row
            for (col in BOARD_WIDTH - 1 downTo 0) {
                if (board[row][col]) {
                    totalHeight += (BOARD_WIDTH - col)
                    break
                }
            }
        }
        return totalHeight
    }

    /**
     * Calculate bumpiness: sum of absolute height differences between adjacent rows.
     * For horizontal Tetris, each row acts like a column in traditional Tetris.
     */
    private fun calculateBumpiness(board: Array<BooleanArray>): Int {
        val heights = IntArray(BOARD_HEIGHT)
        for (row in 0 until BOARD_HEIGHT) {
            // Find leftmost (highest) block in this row
            for (col in BOARD_WIDTH - 1 downTo 0) {
                if (board[row][col]) {
                    heights[row] = BOARD_WIDTH - col
                    break
                }
            }
        }

        var bumpiness = 0
        for (i in 0 until BOARD_HEIGHT - 1) {
            bumpiness += kotlin.math.abs(heights[i] - heights[i + 1])
        }
        return bumpiness
    }
}
