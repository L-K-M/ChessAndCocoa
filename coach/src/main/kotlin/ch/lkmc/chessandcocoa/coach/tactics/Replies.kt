// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.tactics

import ch.lkmc.chessandcocoa.chess.CastlingRights
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.facts.Facts
import kotlinx.serialization.Serializable

/** What a strong reply achieves when it wins nothing outright. */
@Serializable
enum class ReplyEffect {
    /** Mate on [Reply.square] next. */
    THREATENS_MATE,

    /** The king has to move, and can then no longer castle. */
    STOPS_CASTLING,

    /** The piece on [Reply.square] is attacked and has to spend a move getting away. */
    GAINS_TIME,

    /** The piece on [Reply.square] can be won next. */
    THREATENS,

    /** Pieces of equal value come off while the other side is behind, which helps the side that is ahead. */
    TRADES_WHEN_AHEAD,

    /** Taking back leaves two pawns on the file of [Reply.square]. */
    DOUBLES_PAWNS,

    /** The piece on [Reply.square] is newly pinned. */
    PINS,

    /** Nothing more than the move itself does. */
    PLAIN,
}

/** The reply, and the answer to it where the effect depends on one. */
@Serializable
data class Reply(val effect: ReplyEffect, val line: List<Move>, val square: Square)

/** Reads what the side to move achieves with the first move of a line. Pure, so claims can derive it again. */
object Replies {

    fun read(position: Position, line: List<Move>): Reply? {
        val reply = line.firstOrNull()?.takeIf(position::isLegal) ?: return null
        val owner = position.sideToMove.opposite
        val replied = position.play(reply)
        val mates = replied.passTurn()?.let(Facts::mateInOneMoves).orEmpty()
        mates.firstOrNull()?.let { return Reply(ReplyEffect.THREATENS_MATE, listOf(reply), it.to) }

        val answer = line.getOrNull(1)?.takeIf(replied::isLegal)
        answered(position, replied, reply, answer)?.let { return it }

        // What the reply does only counts while the replying piece stays on the board.
        if (replied.legalMoves().any { replied.capturedSquare(it) == reply.to && replied.see(it) >= 0 }) return Reply(ReplyEffect.PLAIN, listOf(reply), reply.to)
        // Next to what a capture has already taken, only a bigger threat is worth the mention.
        val taken = Facts.pieceValue(position.capturedPiece(reply))
        threatened(position, replied)?.takeIf { Facts.pieceValue(replied.pieceAt(it)) > taken }?.let { return Reply(ReplyEffect.THREATENS, listOf(reply), it) }
        val pinned = replied.pieces(owner).keys.firstOrNull {
            replied.pieceAt(it)?.type !in listOf(PieceType.PAWN, PieceType.KING) &&
                Lines.pinnedTo(replied, it) != null && Lines.pinnedTo(position, it) == null
        }
        if (pinned != null) return Reply(ReplyEffect.PINS, listOf(reply), pinned)
        return Reply(ReplyEffect.PLAIN, listOf(reply), reply.to)
    }

    /** The most valuable piece that could be won after the reply, and could not before it. */
    private fun threatened(position: Position, replied: Position): Square? {
        fun wins(board: Position, target: Square) = board.legalMoves().any { board.capturedSquare(it) == target && board.see(it) > 0 }
        val next = replied.passTurn() ?: return null
        return next.legalMoves().filter { next.isCapture(it) && next.see(it) > 0 }
            .sortedByDescending(next::see).mapNotNull(next::capturedSquare).firstOrNull { !wins(position, it) }
    }

    /** Effects that only show in how the reply is met. */
    private fun answered(position: Position, replied: Position, reply: Move, answer: Move?): Reply? {
        val moved = answer?.let { replied.pieceAt(it.from) } ?: return null
        val owner = replied.sideToMove
        val after = replied.play(answer)
        val line = listOf(reply, answer)

        if (moved.type == PieceType.KING && !replied.isCastling(answer) && position.castling.any(owner) && !after.castling.any(owner)) {
            return Reply(ReplyEffect.STOPS_CASTLING, line, answer.to)
        }

        val before = Facts.effectiveAttackers(position, answer.from, owner.opposite)
        val attacker = Facts.effectiveAttackers(replied, answer.from, owner.opposite)
            .firstOrNull { (if (it == reply.to) reply.from else it) !in before }?.let(replied::pieceAt)
        val worthAttacking = attacker != null && Facts.isMinorOrMore(moved) &&
            (Facts.pieceValue(moved) > Facts.pieceValue(attacker) || Facts.defenders(replied, answer.from).isEmpty())
        if (worthAttacking && !replied.isCheck() && !replied.isCapture(answer)) return Reply(ReplyEffect.GAINS_TIME, line, answer.from)

        val taken = position.capturedPiece(reply)
        val evenTrade = replied.capturedSquare(answer) == reply.to && Facts.isMinorOrMore(taken) &&
            Facts.pieceValue(taken) == Facts.pieceValue(replied.capturedPiece(answer))
        if (!evenTrade) return null

        fun pawnsOnFile(board: Position) = board.squaresOf(owner, PieceType.PAWN).count { it.file == answer.to.file }
        if (moved.type == PieceType.PAWN && pawnsOnFile(after) > maxOf(1, pawnsOnFile(position))) return Reply(ReplyEffect.DOUBLES_PAWNS, line, answer.to)
        val behind = position.material(owner.opposite) - position.material(owner)
        return if (behind >= CLEARLY_BEHIND) Reply(ReplyEffect.TRADES_WHEN_AHEAD, line, reply.to) else null
    }

    /** About a minor piece for a pawn. */
    private const val CLEARLY_BEHIND = 200
}

/** A plain fact about development or king safety that separates a move from a better one. */
@Serializable
enum class Principle {
    /** The king or rook moved, so castling is gone. */
    GIVES_UP_CASTLING,

    /** Early in the game, with knights and bishops still at home, the move brings nothing out. */
    LEAVES_PIECES_HOME,

    /** A pawn in front of the castled king moved. */
    LOOSENS_KING,

    /** A pawn captured onto a file that already had one of its own. */
    DOUBLES_OWN_PAWNS,
}

object Principles {

    fun of(before: Position, played: Move, better: Move): Principle? {
        if (!before.isLegal(played) || !before.isLegal(better) || played == better) return null
        val side = before.sideToMove
        val queensOn = Side.entries.all { before.squaresOf(it, PieceType.QUEEN).isNotEmpty() }
        fun canStillCastle(move: Move) = before.isCastling(move) || before.play(move).castling.any(side)

        if (queensOn && before.castling.any(side) && !canStillCastle(played) && canStillCastle(better)) return Principle.GIVES_UP_CASTLING
        if (leavesPiecesHome(before, played) && bringsOut(before, better)) return Principle.LEAVES_PIECES_HOME
        if (queensOn && loosensKing(before, played) && !loosensKing(before, better)) return Principle.LOOSENS_KING
        if (doublesPawns(before, played) && !doublesPawns(before, better)) return Principle.DOUBLES_OWN_PAWNS
        return null
    }

    /** The pieces that show [principle] on the board after [played]. */
    fun pieces(principle: Principle, before: Position, played: Move): List<Square> = when (principle) {
        Principle.LEAVES_PIECES_HOME -> piecesAtHome(before.play(played), before.sideToMove)
        Principle.DOUBLES_OWN_PAWNS -> before.play(played).squaresOf(before.sideToMove, PieceType.PAWN).filter { it.file == played.to.file }
        Principle.GIVES_UP_CASTLING, Principle.LOOSENS_KING -> emptyList()
    }

    private fun doublesPawns(before: Position, move: Move): Boolean {
        fun onFile(position: Position) = position.squaresOf(before.sideToMove, PieceType.PAWN).count { it.file == move.to.file }
        if (before.pieceAt(move.from)?.type != PieceType.PAWN || move.promotion != null) return false
        val after = before.play(move)
        return onFile(after) > maxOf(1, onFile(before)) && Facts.staysOn(after, move.to)
    }

    /** Knights and bishops that have not left the back rank. */
    fun piecesAtHome(position: Position, side: Side): List<Square> =
        listOf(PieceType.KNIGHT, PieceType.BISHOP).flatMap { position.squaresOf(side, it) }.filter { it.rank == homeRank(side) }

    private fun leavesPiecesHome(before: Position, move: Move): Boolean {
        val side = before.sideToMove
        if (before.fullmoveNumber > OPENING_MOVES || piecesAtHome(before, side).size < 2) return false
        if (before.isCheck() || before.isCapture(move) || before.givesCheck(move) || bringsOut(before, move)) return false
        // A center pawn opens lines for the pieces behind it, and a piece under attack has a reason to move.
        if (before.pieceAt(move.from)?.type == PieceType.PAWN && move.from.file in CENTER_FILES) return false
        return Facts.winningCaptures(before, side.opposite).none { (capture, _) -> capture.to == move.from }
    }

    private fun bringsOut(position: Position, move: Move): Boolean =
        position.isCastling(move) || (move.from in piecesAtHome(position, position.sideToMove) && move.to.rank != homeRank(position.sideToMove))

    private fun loosensKing(before: Position, move: Move): Boolean {
        val side = before.sideToMove
        val king = before.kingSquare(side)
        val castled = king.rank == homeRank(side) && king.file !in CENTER_FILES && king.file != BISHOP_FILE
        val pawnRank = if (side == Side.WHITE) 1 else 6
        return castled && before.pieceAt(move.from)?.type == PieceType.PAWN && move.from.rank == pawnRank &&
            move.from.file - king.file in -1..1
    }

    private fun homeRank(side: Side) = if (side == Side.WHITE) 0 else 7

    private val CENTER_FILES = 3..4
    private const val BISHOP_FILE = 5
    private const val OPENING_MOVES = 12
}

private fun CastlingRights.any(side: Side): Boolean =
    if (side == Side.WHITE) whiteKingSide || whiteQueenSide else blackKingSide || blackQueenSide
