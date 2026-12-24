// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.endings

import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Square
import kotlin.math.abs

/**
 * King and queen, or king and rook, against a lone king: how many moves
 * checkmate takes when both sides play their best, for every position. Built
 * once, on first use, by working backward from the checkmates.
 *
 * The board has no direction in these endings, so turning and mirroring it
 * brings the lone king into the triangle a1-d1-d4.
 */
internal class MateTable private constructor(private val piece: PieceType) {

    /** Moves to checkmate by index; [NONE] while unknown, and in the end for draws and impossible positions. */
    private val moves = ByteArray(2 * CORNER.size * SQUARES * SQUARES) { NONE }

    init {
        val hunting = ArrayList<Int>()
        val fleeing = ArrayList<Int>()
        for (corner in CORNER.indices) for (king in 0 until SQUARES) for (major in 0 until SQUARES) {
            val lone = CORNER[corner]
            if (near(king, lone) || major == king || major == lone) continue
            fleeing += index(false, corner, king, major)
            if (!attacks(major, lone, king)) hunting += index(true, corner, king, major)
        }
        var openFleeing: List<Int> = fleeing
        var openHunting: List<Int> = hunting
        var depth = 0
        do {
            val before = openFleeing.size + openHunting.size
            openFleeing = openFleeing.filterNot { at -> isLost(at, depth).also { if (it) moves[at] = depth.toByte() } }
            depth++
            openHunting = openHunting.filterNot { at -> isWon(at, depth - 1).also { if (it) moves[at] = depth.toByte() } }
        } while (openFleeing.size + openHunting.size < before)
    }

    /** Moves until checkmate, or null when the lone king holds a draw. */
    private fun distance(hunterMoves: Boolean, king: Int, major: Int, lone: Int): Int? {
        val turn = TURNS.first { lone.turned(it) in CORNER_INDEX }
        return moves[index(hunterMoves, CORNER_INDEX.getValue(lone.turned(turn)), king.turned(turn), major.turned(turn))].takeIf { it != NONE }?.toInt()
    }

    /** Every move of the lone king runs into a checkmate that takes at most [depth] moves. */
    private fun isLost(at: Int, depth: Int): Boolean {
        val lone = CORNER[at / SQUARES / SQUARES % CORNER.size]
        val king = at / SQUARES % SQUARES
        val major = at % SQUARES
        if (near(lone, major) && !near(king, major)) return false
        var canMove = false
        for (to in STEPS[lone]) {
            if (near(to, king) || to == major || attacks(major, to, king, behind = lone)) continue
            canMove = true
            if ((distance(true, king, major, to) ?: return false) > depth) return false
        }
        // Without a move and without a check it is stalemate.
        return canMove || depth == 0 && attacks(major, lone, king)
    }

    private fun isWon(at: Int, depth: Int): Boolean {
        val corner = at / SQUARES / SQUARES % CORNER.size
        val lone = CORNER[corner]
        val king = at / SQUARES % SQUARES
        val major = at % SQUARES
        fun isMateAfter(king: Int, major: Int) = moves[index(false, corner, king, major)].let { it != NONE && it <= depth }
        if (STEPS[king].any { it != major && !near(it, lone) && isMateAfter(it, major) }) return true
        return directions().any { (file, rank) ->
            var at = step(major, file, rank)
            while (at != OFF && at != king && at != lone) {
                if (isMateAfter(king, at)) return true
                at = step(at, file, rank)
            }
            false
        }
    }

    /** The piece on [from] reaches [to] past the king on [king]. A line goes on through [behind], where the lone king has just left. */
    private fun attacks(from: Int, to: Int, king: Int, behind: Int = OFF): Boolean {
        if (from == to) return false
        val file = to % 8 - from % 8
        val rank = to / 8 - from / 8
        val isStraight = file == 0 || rank == 0
        if (!isStraight && (piece == PieceType.ROOK || abs(file) != abs(rank))) return false
        var at = step(from, file.coerceIn(-1, 1), rank.coerceIn(-1, 1))
        while (at != to) {
            if (at == king && at != behind) return false
            at = step(at, file.coerceIn(-1, 1), rank.coerceIn(-1, 1))
        }
        return true
    }

    private fun directions() = if (piece == PieceType.ROOK) STRAIGHT else STRAIGHT + DIAGONAL

    private fun index(hunterMoves: Boolean, corner: Int, king: Int, major: Int): Int =
        (((if (hunterMoves) 1 else 0) * CORNER.size + corner) * SQUARES + king) * SQUARES + major

    companion object {
        private val tables = listOf(PieceType.QUEEN, PieceType.ROOK).associateWith { lazy { MateTable(it) } }

        /** Builds the tables ahead of their first use, which takes a moment on a phone. */
        fun prepare() = tables.values.forEach { it.value }

        /** Moves until checkmate with the best play of both sides; null in a draw and in every other ending. */
        fun distance(position: Position): Int? =
            LoneKing.of(position)?.takeIf { position.pieces(it.hunter).size == 2 }?.let(::distanceWithMajorOnly)

        /** The same as if [hunting] had only its king and its one queen or rook; null with several of them, and when that would be a draw. */
        fun distanceWithMajorOnly(hunting: LoneKing): Int? {
            val position = hunting.position
            val side = hunting.hunter
            val major = hunting.majors.singleOrNull() ?: return null
            val table = tables.getValue(position.pieceAt(major)!!.type).value
            return table.distance(position.sideToMove == side, position.kingSquare(side).index, major.index, hunting.square.index)
        }

        private const val SQUARES = 64
        private const val OFF = -1
        private const val NONE: Byte = -1
        private val STRAIGHT = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
        private val DIAGONAL = listOf(1 to 1, 1 to -1, -1 to 1, -1 to -1)

        private val CORNER = (0..3).flatMap { file -> (0..file).map { rank -> Square.of(file, rank).index } }.toIntArray()
        private val CORNER_INDEX = CORNER.withIndex().associate { (index, square) -> square to index }

        /** The eight ways to turn and mirror the board. */
        private val TURNS = 0 until 8

        private fun Int.turned(turn: Int): Int {
            val file = if (turn and 1 == 0) this % 8 else 7 - this % 8
            val rank = if (turn and 2 == 0) this / 8 else 7 - this / 8
            return if (turn and 4 == 0) rank * 8 + file else file * 8 + rank
        }

        private fun near(a: Int, b: Int) = abs(a / 8 - b / 8) <= 1 && abs(a % 8 - b % 8) <= 1

        private val STEPS = Array(SQUARES) { from -> (0 until SQUARES).filter { it != from && near(it, from) }.toIntArray() }

        private fun step(from: Int, file: Int, rank: Int): Int =
            if (from % 8 + file in 0..7 && from / 8 + rank in 0..7) from + rank * 8 + file else OFF
    }
}
