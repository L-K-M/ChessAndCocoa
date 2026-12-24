// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.endings

import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import kotlin.math.abs

/**
 * King and pawn against king, solved for every position by working backward
 * from the pawn that promotes or falls. What it says holds against any
 * defense, so a note may say "draw" or "win" here without "probably".
 *
 * The table has the pawn's side as White and the pawn on files a to d; other
 * positions are mirrored into it. It is built once, on first use.
 */
internal object KingAndPawn {

    /** Whether the side with the pawn wins with best play; null when this is another ending. */
    fun isWon(position: Position): Boolean? {
        val pawnSide = pawnSide(position) ?: return null
        val pawn = position.squaresOf(pawnSide, PieceType.PAWN).single()
        fun place(square: Square): Int {
            val rank = if (pawnSide == Side.WHITE) square.rank else 7 - square.rank
            val file = if (pawn.file > 3) 7 - square.file else square.file
            return rank * 8 + file
        }
        val king = place(position.kingSquare(pawnSide))
        val other = place(position.kingSquare(pawnSide.opposite))
        return table[index(position.sideToMove == pawnSide, king, other, place(pawn))] == WIN
    }

    /** The side that has the only pawn while neither side has another piece; null when this is another ending. */
    fun pawnSide(position: Position): Side? =
        position.pieces().values.filter { it.type != PieceType.KING }.singleOrNull()?.takeIf { it.type == PieceType.PAWN }?.side

    private val table: ByteArray by lazy(::solve)

    /** Builds the table ahead of its first use, which takes a moment on a phone. */
    fun prepare() {
        table
    }

    private fun solve(): ByteArray {
        val result = ByteArray(2 * SQUARES * SQUARES * PAWNS)
        val open = ArrayList<Int>(result.size)
        forEachPosition { strongMoves, king, other, pawn ->
            val at = index(strongMoves, king, other, pawn)
            result[at] = known(strongMoves, king, other, pawn)
            if (result[at] == UNKNOWN) open += at
        }
        var unsolved: List<Int> = open
        do {
            val left = unsolved.filter { at ->
                result[at] = fromReplies(result, at)
                result[at] == UNKNOWN
            }
            val progress = left.size < unsolved.size
            unsolved = left
        } while (progress)
        // Whoever defends can go on for ever in the positions that are left.
        return result
    }

    /** What needs no looking ahead. */
    private fun known(strongMoves: Boolean, king: Int, other: Int, pawn: Int): Byte {
        if (near(king, other) || king == pawn || other == pawn) return IMPOSSIBLE
        val queening = pawn + 8
        if (strongMoves) {
            if (guards(pawn, other)) return IMPOSSIBLE
            val promotes = pawn / 8 == 6 && queening != king && queening != other && (!near(other, queening) || near(king, queening))
            return if (promotes) WIN else UNKNOWN
        }
        if (near(other, pawn) && !near(king, pawn)) return DRAW
        return if (steps(other).none { isFree(it, king, pawn) }) DRAW else UNKNOWN
    }

    private fun fromReplies(result: ByteArray, at: Int): Byte {
        val pawn = at % PAWNS / 4 * 8 + 8 + at % PAWNS % 4
        val other = at / PAWNS % SQUARES
        val king = at / PAWNS / SQUARES % SQUARES
        val strongMoves = at >= PAWNS * SQUARES * SQUARES
        var isOpen = false
        fun reach(next: Byte, wanted: Byte): Boolean {
            if (next == UNKNOWN) isOpen = true
            return next == wanted
        }
        if (!strongMoves) {
            for (to in steps(other)) if (isFree(to, king, pawn) && reach(result[index(true, king, to, pawn)], DRAW)) return DRAW
            return if (isOpen) UNKNOWN else WIN
        }
        for (to in steps(king)) if (to != pawn && !near(to, other) && reach(result[index(false, to, other, pawn)], WIN)) return WIN
        val ahead = pawn + 8
        if (pawn / 8 < 6 && ahead != king && ahead != other) {
            if (reach(result[index(false, king, other, ahead)], WIN)) return WIN
            val twoAhead = ahead + 8
            if (pawn / 8 == 1 && twoAhead != king && twoAhead != other && reach(result[index(false, king, other, twoAhead)], WIN)) return WIN
        }
        return if (isOpen) UNKNOWN else DRAW
    }

    /** The lone king may go to [square]. Taking the pawn is settled in [known]. */
    private fun isFree(square: Int, king: Int, pawn: Int) = !near(square, king) && !guards(pawn, square) && square != pawn

    private fun guards(pawn: Int, square: Int) = square / 8 == pawn / 8 + 1 && abs(square % 8 - pawn % 8) == 1

    /** On the same square or next to it. */
    private fun near(a: Int, b: Int) = abs(a / 8 - b / 8) <= 1 && abs(a % 8 - b % 8) <= 1

    private val steps: Array<IntArray> = Array(SQUARES) { from -> (0 until SQUARES).filter { it != from && near(it, from) }.toIntArray() }

    private fun steps(from: Int): IntArray = steps[from]

    private inline fun forEachPosition(visit: (Boolean, Int, Int, Int) -> Unit) {
        for (strongMoves in listOf(false, true)) for (king in 0 until SQUARES) for (other in 0 until SQUARES)
            for (rank in 1..6) for (file in 0..3) visit(strongMoves, king, other, rank * 8 + file)
    }

    private fun index(strongMoves: Boolean, king: Int, other: Int, pawn: Int): Int =
        (((if (strongMoves) 1 else 0) * SQUARES + king) * SQUARES + other) * PAWNS + (pawn / 8 - 1) * 4 + pawn % 8

    private const val SQUARES = 64
    private const val PAWNS = 24

    private const val UNKNOWN: Byte = 0
    private const val DRAW: Byte = 1
    private const val WIN: Byte = 2
    private const val IMPOSSIBLE: Byte = 3
}
