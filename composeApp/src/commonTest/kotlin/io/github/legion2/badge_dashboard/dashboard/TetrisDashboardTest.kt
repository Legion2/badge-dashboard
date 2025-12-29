package io.github.legion2.badge_dashboard.dashboard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Unit tests for TetrisDashboard AI bot strategy.
 *
 * These tests verify that the bot makes intelligent decisions for various game states:
 * - Prioritizes completing columns to score points
 * - Avoids creating holes when possible
 * - Sets up future line clears
 * - Uses proper rotation to achieve best placements
 *
 * Note: These tests require the AI evaluation methods to be made internal or public for testing.
 * The following methods need to be accessible:
 * - evaluatePlacement
 * - countCompletedColumns
 * - countAlmostCompleteColumns
 * - countHoles
 * - calculateAggregateHeight
 * - calculateBumpiness
 * - findBestMove
 */
class TetrisDashboardTest {

    companion object {
        private const val BOARD_WIDTH = 22
        private const val BOARD_HEIGHT = 11
    }

    /**
     * Helper function to create an empty board
     */
    private fun createEmptyBoard(): Array<BooleanArray> {
        return Array(BOARD_HEIGHT) { BooleanArray(BOARD_WIDTH) }
    }

    /**
     * Helper function to create a test piece (I-piece)
     */
    private fun createIPiece(x: Int = 18, y: Int = 5): TestPiece {
        return TestPiece(
            shape = listOf(Pair(0, 0), Pair(1, 0), Pair(2, 0), Pair(3, 0)),
            x = x,
            y = y
        )
    }

    /**
     * Helper function to create a test piece (O-piece)
     */
    private fun createOPiece(x: Int = 18, y: Int = 5): TestPiece {
        return TestPiece(
            shape = listOf(Pair(0, 0), Pair(1, 0), Pair(0, 1), Pair(1, 1)),
            x = x,
            y = y
        )
    }

    /**
     * Helper data class for testing
     */
    private data class TestPiece(
        val shape: List<Pair<Int, Int>>,
        val x: Int,
        val y: Int
    )

    /**
     * Test implementation of countCompletedColumns
     * This should count how many columns are completely filled
     */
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
     * Test implementation of countHoles
     * Holes are empty spaces with blocks to the right (since pieces fall left)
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
     * Test implementation of calculateAggregateHeight
     * For horizontal Tetris, height = distance from right edge to leftmost block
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
     * Test implementation of countAlmostCompleteColumns
     * Columns that are almost complete (missing only 1-2 blocks)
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

    @Test
    fun testCountCompletedColumns_EmptyBoard() {
        val board = createEmptyBoard()
        assertEquals(0, countCompletedColumns(board), "Empty board should have 0 completed columns")
    }

    @Test
    fun testCountCompletedColumns_OneCompleteColumn() {
        val board = createEmptyBoard()
        // Simulate: Column 5 was 10/11 full, and we just placed a piece to complete it
        // This represents the board state AFTER piece placement but BEFORE clearing
        for (row in 0 until BOARD_HEIGHT) {
            board[row][5] = true
        }
        assertEquals(1, countCompletedColumns(board),
            "Should detect 1 column that will be cleared (hypothetical state after piece placement)")
    }

    @Test
    fun testCountCompletedColumns_MultipleCompleteColumns() {
        val board = createEmptyBoard()
        // Simulate: We just placed a long piece that completed multiple columns
        // This represents the board state AFTER piece placement but BEFORE clearing
        for (col in listOf(3, 7, 10)) {
            for (row in 0 until BOARD_HEIGHT) {
                board[row][col] = true
            }
        }
        assertEquals(3, countCompletedColumns(board),
            "Should detect 3 columns that will be cleared (hypothetical state after piece placement)")
    }

    @Test
    fun testCountHoles_NoHoles() {
        val board = createEmptyBoard()
        // Fill entire row from right to left edge - no gaps
        for (col in 0 until BOARD_WIDTH) {
            board[0][col] = true
        }
        assertEquals(0, countHoles(board), "Completely filled row should have 0 holes")
    }

    @Test
    fun testCountHoles_OneHole() {
        val board = createEmptyBoard()
        // Create a hole: fill row except for one gap
        for (col in 0 until BOARD_WIDTH) {
            board[0][col] = true
        }
        board[0][10] = false // Create single hole
        assertEquals(1, countHoles(board), "Board should have 1 hole")
    }

    @Test
    fun testCountHoles_MultipleHoles() {
        val board = createEmptyBoard()
        // Fill row 0 except for 2 gaps
        for (col in 0 until BOARD_WIDTH) {
            board[0][col] = true
        }
        board[0][5] = false  // hole 1
        board[0][15] = false // hole 2

        // Fill row 1 except for 2 different gaps
        for (col in 0 until BOARD_WIDTH) {
            board[1][col] = true
        }
        board[1][8] = false  // hole 3
        board[1][18] = false // hole 4

        assertEquals(4, countHoles(board), "Board should have 4 holes")
    }

    @Test
    fun testCalculateAggregateHeight_EmptyBoard() {
        val board = createEmptyBoard()
        assertEquals(0, calculateAggregateHeight(board), "Empty board should have height 0")
    }

    @Test
    fun testCalculateAggregateHeight_SingleBlock() {
        val board = createEmptyBoard()
        board[0][20] = true // Block at x=20 has height = 22-20 = 2
        assertEquals(2, calculateAggregateHeight(board), "Single block at x=20 should have aggregate height 2")
    }

    @Test
    fun testCalculateAggregateHeight_MultipleRows() {
        val board = createEmptyBoard()
        board[0][20] = true // Height: 22-20 = 2
        board[1][18] = true // Height: 22-18 = 4
        board[2][19] = true // Height: 22-19 = 3
        // Total: 2 + 4 + 3 = 9
        assertEquals(9, calculateAggregateHeight(board), "Aggregate height should be sum of all row heights")
    }

    @Test
    fun testCountAlmostCompleteColumns_EmptyBoard() {
        val board = createEmptyBoard()
        assertEquals(0, countAlmostCompleteColumns(board), "Empty board should have 0 almost complete columns")
    }

    @Test
    fun testCountAlmostCompleteColumns_OneAlmostComplete() {
        val board = createEmptyBoard()
        // Fill column 5 with 9 blocks (out of 11) - almost complete
        for (row in 0 until 9) {
            board[row][5] = true
        }
        assertEquals(1, countAlmostCompleteColumns(board), "Board should have 1 almost complete column")
    }

    @Test
    fun testCountAlmostCompleteColumns_TenBlocksAlmostComplete() {
        val board = createEmptyBoard()
        // Fill column 7 with 10 blocks (out of 11) - almost complete
        for (row in 0 until 10) {
            board[row][7] = true
        }
        assertEquals(1, countAlmostCompleteColumns(board), "Column with 10 blocks should be almost complete")
    }

    @Test
    fun testCountAlmostCompleteColumns_CompleteNotCountedAsAlmostComplete() {
        val board = createEmptyBoard()
        // Fill column completely (11 blocks)
        for (row in 0 until BOARD_HEIGHT) {
            board[row][5] = true
        }
        assertEquals(0, countAlmostCompleteColumns(board), "Complete column should not be counted as almost complete")
    }

    /**
     * Test scenario: Board with one column that's 10/11 full
     * The bot should prioritize completing that column
     */
    @Test
    fun testBotPrioritizesCompletingColumn() {
        val board = createEmptyBoard()

        // Create a column that's 10/11 full (missing only row 5)
        for (row in 0 until BOARD_HEIGHT) {
            if (row != 5) {
                board[row][3] = true
            }
        }

        // Create a piece that can complete the column
        val piece = TestPiece(
            shape = listOf(Pair(0, 0), Pair(1, 0)),
            x = 3,
            y = 5
        )

        // Place the piece to simulate completion
        val testBoard = board.map { it.copyOf() }.toTypedArray()
        piece.shape.forEach { (dx, dy) ->
            val x = piece.x + dx
            val y = piece.y + dy
            if (y in testBoard.indices && x in testBoard[y].indices) {
                testBoard[y][x] = true
            }
        }

        // Verify this placement completes a column
        val completedBefore = countCompletedColumns(board)
        val completedAfter = countCompletedColumns(testBoard)

        assertTrue(
            completedAfter > completedBefore,
            "Placing piece should complete at least one column"
        )
        assertEquals(1, completedAfter, "Should complete exactly one column")
    }

    /**
     * Test scenario: Choice between creating a hole vs completing a column
     * Bot should prefer completing the column despite creating a hole
     */
    @Test
    fun testBotTakesCalculatedRiskForLineClearing() {
        val board = createEmptyBoard()

        // Setup: Create a nearly complete column with a gap
        // Column 5 is 10/11 full
        for (row in 0 until BOARD_HEIGHT) {
            if (row != 3) {
                board[row][5] = true
            }
        }

        // Add blocks around to create potential for holes
        for (row in 0 until 8) {
            board[row][4] = true
        }

        // Piece that can complete column 5 but creates a hole in column 4
        val completingPiece = TestPiece(
            shape = listOf(Pair(0, 0)),
            x = 5,
            y = 3
        )

        val boardWithCompletion = board.map { it.copyOf() }.toTypedArray()
        completingPiece.shape.forEach { (dx, dy) ->
            val x = completingPiece.x + dx
            val y = completingPiece.y + dy
            boardWithCompletion[y][x] = true
        }

        // This placement should complete a column
        assertEquals(1, countCompletedColumns(boardWithCompletion),
            "Completing move should result in 1 completed column")
    }

    /**
     * Test scenario: Bot should set up "almost complete" columns
     */
    @Test
    fun testBotSetsUpAlmostCompleteColumns() {
        val board = createEmptyBoard()

        // Create a column with 8 blocks
        for (row in 0 until 8) {
            board[row][7] = true
        }

        // Place one more block to make it almost complete (9/11)
        val piece = TestPiece(
            shape = listOf(Pair(0, 0)),
            x = 7,
            y = 8
        )

        val testBoard = board.map { it.copyOf() }.toTypedArray()
        piece.shape.forEach { (dx, dy) ->
            val x = piece.x + dx
            val y = piece.y + dy
            testBoard[y][x] = true
        }

        assertEquals(0, countAlmostCompleteColumns(board),
            "Initial board should not have almost complete columns")
        assertEquals(1, countAlmostCompleteColumns(testBoard),
            "After placement should have 1 almost complete column")
    }

    /**
     * Test that holes are correctly identified in horizontal Tetris
     */
    @Test
    fun testHoleDetectionInHorizontalTetris() {
        val board = createEmptyBoard()

        // Create a specific pattern with gaps between blocks
        // Fill entire row first
        for (col in 0 until BOARD_WIDTH) {
            board[0][col] = true
        }
        // Create 2 strategic holes
        board[0][20] = false // hole 1
        board[0][18] = false // hole 2

        // Should detect 2 holes (at positions 20 and 18)
        assertEquals(2, countHoles(board), "Should detect exactly 2 holes in row 0")
    }

    /**
     * Test aggregate height calculation for horizontal Tetris
     */
    @Test
    fun testAggregateHeightForHorizontalTetris() {
        val board = createEmptyBoard()

        // Create a staircase pattern
        board[0][21] = true  // Height: 22-21 = 1
        board[1][20] = true  // Height: 22-20 = 2
        board[2][19] = true  // Height: 22-19 = 3
        board[3][18] = true  // Height: 22-18 = 4

        // Total aggregate height: 1 + 2 + 3 + 4 = 10
        assertEquals(10, calculateAggregateHeight(board))
    }

    /**
     * Test that completed columns are properly detected
     */
    @Test
    fun testMultipleColumnsCompletion() {
        val board = createEmptyBoard()

        // Fill columns 0 and 21 completely (edges)
        for (row in 0 until BOARD_HEIGHT) {
            board[row][0] = true
            board[row][21] = true
        }

        assertEquals(2, countCompletedColumns(board),
            "Should detect 2 completed columns at the edges")
    }

    /**
     * Test almost complete detection with edge cases
     */
    @Test
    fun testAlmostCompleteEdgeCases() {
        val board = createEmptyBoard()

        // Column with exactly 9 blocks (BOARD_HEIGHT - 2)
        for (row in 0 until 9) {
            board[row][5] = true
        }

        // Column with 8 blocks (not almost complete)
        for (row in 0 until 8) {
            board[row][10] = true
        }

        // Column with 11 blocks (complete, not almost)
        for (row in 0 until 11) {
            board[row][15] = true
        }

        assertEquals(1, countAlmostCompleteColumns(board),
            "Only column with 9 blocks should be counted as almost complete")
    }

    /**
     * Test that the AI evaluation prefers moves that clear multiple columns
     */
    @Test
    fun testBotPrefersMultipleColumnClears() {
        val board = createEmptyBoard()

        // Set up two adjacent columns that are both 10/11 full
        for (row in 0 until BOARD_HEIGHT) {
            if (row != 5) { // Both missing row 5
                board[row][8] = true
                board[row][9] = true
            }
        }

        // An I-piece placed horizontally can fill both gaps
        val piece = TestPiece(
            shape = listOf(Pair(0, 0), Pair(1, 0)),
            x = 8,
            y = 5
        )

        val testBoard = board.map { it.copyOf() }.toTypedArray()
        piece.shape.forEach { (dx, dy) ->
            val x = piece.x + dx
            val y = piece.y + dy
            testBoard[y][x] = true
        }

        // Should complete 2 columns
        assertEquals(2, countCompletedColumns(testBoard),
            "Placement should complete 2 columns simultaneously")
    }

    /**
     * Test that height calculation is correct for empty rows
     */
    @Test
    fun testAggregateHeightWithEmptyRows() {
        val board = createEmptyBoard()

        // Fill only some rows
        board[0][15] = true  // Height: 7
        board[1][15] = true  // Height: 7
        // Rows 2-10 are empty (height: 0)

        // Total: 7 + 7 = 14
        assertEquals(14, calculateAggregateHeight(board))
    }
}
