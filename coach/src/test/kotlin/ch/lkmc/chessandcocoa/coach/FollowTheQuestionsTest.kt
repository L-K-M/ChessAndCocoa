// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.analysis.Searcher
import ch.lkmc.chessandcocoa.coach.endings.LoneKing
import ch.lkmc.chessandcocoa.coach.facts.Facts
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Do the questions against a lone king lead to checkmate? A simulated player
 * knows nothing but the last question and answers it with a move of the kind
 * it asks for. Stockfish has the lone king. This checks the method, not
 * whether people understand the wording.
 */
class FollowTheQuestionsTest {

    /** How the player chooses among the moves that answer the question. */
    private enum class Choice { LEAST_ROOM, ANY }

    @Test
    fun followingTheQuestionsWins() = runBlocking {
        val searcher = TestEngine.searcher()
        for (pieces in listOf("Q", "R", "RR", "QR", "QQ", "RB")) for (choice in Choice.entries) {
            val random = Random(7)
            val games = List(GAMES) { play(start(pieces, random), choice, random, searcher) }
            val won = games.filter { it.outcome()?.winner == Side.WHITE }
            val lengths = won.map { (it.ply + 1) / 2 }.sorted()
            val draws = (games - won.toSet()).groupingBy { it.outcome()!!.reason }.eachCount()
            println("$pieces $choice: ${won.size} of $GAMES won, median ${lengths[lengths.size / 2]} moves, longest ${lengths.last()}, draws $draws")
            assertTrue(won.size >= GAMES * 8 / 10, "$pieces $choice: ${won.size} of $GAMES")
        }
    }

    private suspend fun play(start: Game, choice: Choice, random: Random, searcher: Searcher): Game {
        var game = start
        while (game.outcome() == null) {
            val move = if (game.current.sideToMove == Side.WHITE) answer(game, choice, random)
            else Move.parseUci(searcher.search(game, DEFENDER_NODES).result.bestMove!!)
            game = game.play(move)
        }
        return game
    }

    private fun answer(game: Game, choice: Choice, random: Random): Move {
        val position = game.current
        Facts.mateInOneMoves(position).firstOrNull()?.let { return it }
        // Moves that draw or give a piece away are left out, as the coach warns of both.
        val sound = position.legalMoves().filter { move ->
            val next = position.play(move)
            game.play(move).outcome() == null && next.legalMoves().none(next::isCapture)
        }
        val now = LoneKing.of(position)!!
        val step = now.step()
        val fitting = sound.map { Try(position, now, it) }.filter { it.answers(step) }.ifEmpty { sound.map { Try(position, now, it) } }
        // Out of the king's reach means as far as the board allows.
        val farAway = setOf(LoneKing.Step.WAIT, LoneKing.Step.SAVE)
        return when {
            fitting.isEmpty() -> position.legalMoves().random(random)
            step in farAway -> {
                val farthest = fitting.maxOf { it.gap }
                fitting.filter { it.gap >= farthest - (if (choice == Choice.ANY) 1 else 0) }.random(random).move
            }
            choice == Choice.ANY -> fitting.random(random).move
            else -> fitting.minWith(compareBy({ it.after.room.size }, { it.after.kingsApart }, { random.nextInt() })).move
        }
    }

    /** One move the player considers, and whether it does what a question asks for. */
    private class Try(private val before: Position, private val now: LoneKing, val move: Move) {
        private val next = before.play(move)
        val after = LoneKing.of(next)!!

        /** King's moves from the lone king to the nearest queen or rook. */
        val gap = after.majors.minOf { LoneKing.distance(it, after.square) }

        private val byKing = move.from == before.kingSquare(before.sideToMove)
        private val isCheck = before.givesCheck(move)
        private val room = after.room.size - now.room.size
        private val isOutOfReach = after.majors.none {
            next.pieceAt(it)?.type == PieceType.ROOK && LoneKing.distance(it, after.square) <= 2 && !next.isAttacked(it, after.hunter)
        }

        fun answers(step: LoneKing.Step): Boolean = when (step) {
            LoneKing.Step.SAVE -> move.from == now.loosePiece && isOutOfReach
            LoneKing.Step.FENCE -> !byKing && !isCheck && isOutOfReach && if (now.majors.size > 1) isBeside(move.to) else room < 0
            LoneKing.Step.APPROACH -> byKing && after.kingsApart < now.kingsApart && room <= 0
            LoneKing.Step.DRIVE -> !byKing && isCheck && if (now.majors.size > 1) isRung() else isOutOfReach && room < 0
            LoneKing.Step.REGROUP -> !byKing && !isCheck && isOutOfReach && keepsLine() && preparesRung()
            LoneKing.Step.CLEAR -> byKing && ladder.line.of(move.to) != ladder.line.of(now.square) && room <= 0
            LoneKing.Step.WAIT -> !byKing && !isCheck && isOutOfReach && room <= 0
            LoneKing.Step.SQUEEZE -> room < 0 || byKing && room == 0
        }

        private val ladder get() = now.ladder!!

        private fun isBeside(square: Square) = LoneKing.Line.entries.any { abs(it.of(square) - it.of(now.square)) == 1 }

        private fun isRung(): Boolean {
            val isSafe = before.pieceAt(move.from)?.type == PieceType.QUEEN || LoneKing.distance(move.to, now.square) > 2 ||
                LoneKing.distance(move.to, before.kingSquare(before.sideToMove)) == 1
            return move.from != ladder.holder && ladder.line.of(move.to) == ladder.line.of(now.square) && isSafe
        }

        private fun keepsLine() = move.from != ladder.holder || ladder.line.of(move.to) == ladder.line.of(move.from)

        private fun preparesRung() = next.passTurn()?.let(LoneKing::of)?.step() == LoneKing.Step.DRIVE
    }

    private fun start(pieces: String, random: Random): Game {
        while (true) {
            val squares = (0..63).shuffled(random)
            val board = CharArray(64) { '1' }
            ("Kk$pieces").forEachIndexed { index, piece -> board[squares[index]] = piece }
            val fen = (7 downTo 0).joinToString("/") { board.concatToString(it * 8, it * 8 + 8) } + " w - - 0 1"
            runCatching { Game.new(fen) }.getOrNull()?.takeIf { it.outcome() == null }?.let { return it }
        }
    }

    private companion object {
        const val GAMES = 40
        const val DEFENDER_NODES = 400L
    }
}
