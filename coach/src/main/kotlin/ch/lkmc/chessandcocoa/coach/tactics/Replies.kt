// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.tactics

import ch.lkmc.chessandcocoa.chess.CastlingRights
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.endings.KingAndPawn
import ch.lkmc.chessandcocoa.coach.facts.Facts
import kotlinx.serialization.Serializable
import kotlin.math.abs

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

/** What a better move does to a [Reply] that was strong against another one. */
enum class ReplyFate {
    /** It can no longer be played, or no longer takes what it took. */
    IMPOSSIBLE,

    /** The piece that plays it would be lost. */
    FALLS,

    /** It can be played, but no longer does what made it strong. */
    HARMLESS,

    /** The piece it hit is only there after the other move. */
    MISSES,
}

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

    /**
     * What has become of [reply], read after [played], now that [better] is
     * played instead. Null when it still works, or the board does not tell.
     */
    fun fate(before: Position, played: Move, better: Move, reply: Reply): ReplyFate? {
        if (!before.isLegal(better)) return null
        val strike = reply.line.first()
        val wrong = before.play(played)
        val right = before.play(better)
        // A check only puts the reply off.
        if (right.isCheck()) return null

        val target = target(before, played, better, reply)
        val takesMoved = strike.to == played.to
        if (takesMoved || reply.effect in AIMED && reply.square == played.to && target == played.from) {
            val recaptures = takesMoved && before.isCapture(played)
            val hitsAtHome = !takesMoved && right.isLegal(strike) && works(right.play(strike), reply.effect, target)
            return if (recaptures || hitsAtHome) null else ReplyFate.MISSES
        }

        val taken = wrong.capturedPiece(strike)
        val takes = if (right.isLegal(strike)) right.capturedPiece(strike) else null
        if (!right.isLegal(strike) || taken != null && takes == null) return ReplyFate.IMPOSSIBLE
        if (takes != taken) return null
        if (right.see(strike) < 0 && wrong.see(strike) >= 0) return if (capture(right, strike) != null) ReplyFate.FALLS else null
        val lost = works(wrong.play(strike), reply.effect, reply.square) && !works(right.play(strike), reply.effect, target)
        return if (lost) ReplyFate.HARMLESS else null
    }

    /** Whether [better] does something about [reply], more than leaving out the piece that it hit. */
    fun isMet(before: Position, played: Move, better: Move, reply: Reply): Boolean =
        fate(before, played, better, reply).let { it != null && it != ReplyFate.MISSES }

    /** The best way to take the piece that plays [strike], when there is one that wins something and keeps it. */
    fun capture(position: Position, strike: Move): Move? {
        val struck = position.play(strike)
        val given = Facts.pieceValue(position.capturedPiece(strike))
        return struck.legalMoves()
            .filter { struck.capturedSquare(it) == strike.to && keeps(struck, it, struck.see(it) - given) }
            .maxByOrNull(struck::see)
    }

    /** After [back] has won [gain], the other side neither mates at once nor gets as much somewhere else. */
    private fun keeps(struck: Position, back: Move, gain: Int): Boolean {
        val next = struck.play(back)
        return gain > 0 && Facts.mateInOneMoves(next).isEmpty() &&
            next.legalMoves().none { next.capturedSquare(it) != back.to && next.see(it) >= gain }
    }

    /** Where the piece that [reply] is aimed at after [played] stands after [better]; just [Reply.square] when it is aimed at none. */
    fun target(before: Position, played: Move, better: Move, reply: Reply): Square {
        if (reply.effect !in AIMED) return reply.square
        fun moved(move: Move, from: Square): Square = when {
            from == move.from -> move.to
            // The rook goes along to the king's other side.
            before.isCastling(move) && from == rookHome(move) -> Square.of((move.from.file + move.to.file) / 2, from.rank)
            else -> from
        }
        val stood = before.pieces(before.sideToMove).keys.firstOrNull { moved(played, it) == reply.square } ?: reply.square
        return moved(better, stood)
    }

    private fun rookHome(castling: Move) = Square.of(if (castling.to.file > castling.from.file) 7 else 0, castling.from.rank)

    /** Whether the reply that led to [struck] has this [effect] on [square]. A check leaves the threats behind it open. */
    private fun works(struck: Position, effect: ReplyEffect, square: Square): Boolean = when (effect) {
        ReplyEffect.THREATENS_MATE -> struck.passTurn()?.let(Facts::mateInOneMoves)?.isEmpty() != true
        ReplyEffect.GAINS_TIME, ReplyEffect.THREATENS -> struck.passTurn()?.let { wins(it, square) } != false
        ReplyEffect.PINS -> Lines.pinnedTo(struck, square) != null
        ReplyEffect.DOUBLES_PAWNS -> struck.legalMoves().none { struck.capturedSquare(it) == square && struck.see(it) >= 0 && !doublesPawns(struck, it) }
        ReplyEffect.STOPS_CASTLING -> struck.isCheck() && struck.legalMoves().all { struck.pieceAt(it.from)?.type == PieceType.KING }
        ReplyEffect.PLAIN -> struck.isCheck()
        ReplyEffect.TRADES_WHEN_AHEAD -> true
    }

    private fun wins(board: Position, target: Square) = board.legalMoves().any { board.capturedSquare(it) == target && gain(board, it) > 0 }

    /** What [capture] wins at least, whether or not pinned pieces can take part. */
    private fun gain(board: Position, capture: Move): Int = minOf(board.see(capture), Facts.exchange(board, capture))

    /** The most valuable piece that could be won after the reply, and could not before it. */
    private fun threatened(position: Position, replied: Position): Square? {
        val next = replied.passTurn() ?: return null
        return next.legalMoves().filter { next.isCapture(it) && gain(next, it) > 0 }
            .sortedByDescending { gain(next, it) }.mapNotNull(next::capturedSquare).firstOrNull { !wins(position, it) }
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
        // A king cannot take a guarded piece.
        val cheaper = attacker?.type != PieceType.KING && Facts.pieceValue(moved) > Facts.pieceValue(attacker)
        val worthAttacking = attacker != null && Facts.isMinorOrMore(moved) && (cheaper || Facts.defenders(replied, answer.from).isEmpty())
        if (worthAttacking && !replied.isCheck() && !replied.isCapture(answer)) return Reply(ReplyEffect.GAINS_TIME, line, answer.from)

        val taken = position.capturedPiece(reply)
        val evenTrade = replied.capturedSquare(answer) == reply.to && Facts.isMinorOrMore(taken) &&
            Facts.pieceValue(taken) == Facts.pieceValue(replied.capturedPiece(answer))
        if (!evenTrade) return null

        if (doublesPawns(replied, answer)) return Reply(ReplyEffect.DOUBLES_PAWNS, line, answer.to)
        val behind = position.material(owner.opposite) - position.material(owner)
        return if (behind >= CLEARLY_BEHIND) Reply(ReplyEffect.TRADES_WHEN_AHEAD, line, reply.to) else null
    }

    /** [move] brings a pawn onto a file that already has one of its own. */
    internal fun doublesPawns(position: Position, move: Move): Boolean {
        if (position.pieceAt(move.from)?.type != PieceType.PAWN || move.promotion != null) return false
        fun onFile(board: Position) = board.squaresOf(position.sideToMove, PieceType.PAWN).count { it.file == move.to.file }
        return onFile(position.play(move)) > maxOf(1, onFile(position))
    }

    /** Effects on the piece that stands on [Reply.square], wherever it goes. */
    private val AIMED = setOf(ReplyEffect.GAINS_TIME, ReplyEffect.THREATENS, ReplyEffect.PINS)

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

    /** King and pawn against king: the pawn went ahead of its king, and the win is gone. */
    PUSHES_PAWN_TOO_SOON,

    /** King and pawn against king: the pawn could have outrun the lone king, and the win is gone. */
    MISSES_THE_RACE,

    /** King and pawn against king: the win is gone for another reason. */
    LETS_PAWN_BE_STOPPED,

    /** King against king and pawn: the draw is gone. */
    LETS_PAWN_THROUGH,
}

object Principles {

    fun of(before: Position, played: Move, better: Move): Principle? {
        if (!before.isLegal(played) || !before.isLegal(better) || played == better) return null
        val side = before.sideToMove
        if (KingAndPawn.pawnSide(before) != null) return ofPawnEnding(before, played, better)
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
        Principle.PUSHES_PAWN_TOO_SOON, Principle.MISSES_THE_RACE, Principle.LETS_PAWN_BE_STOPPED, Principle.LETS_PAWN_THROUGH ->
            before.play(played).let { after -> Side.entries.flatMap { after.squaresOf(it, PieceType.PAWN) } }
        Principle.GIVES_UP_CASTLING, Principle.LOOSENS_KING -> emptyList()
    }

    /** Only a move that changes the result is a mistake here, and the result is known for certain. */
    private fun ofPawnEnding(before: Position, played: Move, better: Move): Principle? {
        val side = KingAndPawn.pawnSide(before)
        val isWon = KingAndPawn.isWon(before.play(played)) ?: return null
        val wouldBeWon = KingAndPawn.isWon(before.play(better)) ?: (side == before.sideToMove)
        return when {
            isWon == wouldBeWon -> null
            isWon -> Principle.LETS_PAWN_THROUGH.takeIf { side != before.sideToMove }
            side != before.sideToMove -> null
            outruns(before, better) -> Principle.MISSES_THE_RACE
            leavesKingBehind(before, played) -> Principle.PUSHES_PAWN_TOO_SOON
            else -> Principle.LETS_PAWN_BE_STOPPED
        }
    }

    /** A pawn move after which the pawn promotes without its king, because the lone king comes too late even for the new queen. */
    private fun outruns(before: Position, move: Move): Boolean {
        if (before.pieceAt(move.from)?.type != PieceType.PAWN || move.promotion != null) return false
        val lastRank = if (before.sideToMove == Side.WHITE) 7 else 0
        val steps = abs(lastRank - move.to.rank)
        val own = before.kingSquare(before.sideToMove)
        val isBlocked = own.file == move.to.file && abs(lastRank - own.rank) < steps
        val other = before.kingSquare(before.sideToMove.opposite)
        // The lone king moves first and takes the queen on the move after the promotion.
        return !isBlocked && maxOf(abs(other.file - move.to.file), abs(other.rank - lastRank)) > steps + 1
    }

    /** A pawn move after which the king is further back than the pawn. */
    private fun leavesKingBehind(before: Position, move: Move): Boolean {
        if (before.pieceAt(move.from)?.type != PieceType.PAWN) return false
        val king = before.kingSquare(before.sideToMove)
        return if (before.sideToMove == Side.WHITE) king.rank < move.to.rank else king.rank > move.to.rank
    }

    private fun doublesPawns(before: Position, move: Move): Boolean =
        Replies.doublesPawns(before, move) && Facts.staysOn(before.play(move), move.to)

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
