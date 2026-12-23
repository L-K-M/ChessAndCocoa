// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.evidence

import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.facts.Facts

/** A replayed move. Relations refer to this exact ply, including in hypothetical lines. */
internal class MoveEffect(val before: Position, val move: Move) {
    val after = before.play(move)
    val side = before.sideToMove
    val piece = after.pieceAt(move.to)!!.type
    val captured = before.capturedPiece(move)?.type
    val checkers = if (after.isCheck()) after.attackers(after.kingSquare(side.opposite), side) else emptyList()
    /** Where the next move would be checkmate, if nothing is done about it. */
    val mateThreat by lazy { after.passTurn()?.let(Facts::mateInOneMoves)?.firstOrNull()?.to }
    val newPin by lazy {
        val old = before.pinnedPieces(side.opposite)
        after.pinnedPieces(side.opposite).entries.firstOrNull { (target, pinner) -> old[target] != pinner }
    }

    /** A piece of the mover's side that was pinned to its king, and may move again. */
    val unpinned by lazy {
        val still = after.pinnedPieces(side)
        before.pinnedPieces(side).keys.firstOrNull { it != move.from && it !in still && after.pieceAt(it) == before.pieceAt(it) }
    }

    /** Compare the same piece before and after. A discovered attack can come from a stationary piece. */
    private fun newSources(target: Square): List<Square> {
        val previous = Facts.effectiveAttackers(before, target, side)
        return Facts.effectiveAttackers(after, target, side).filter { from ->
            (if (from == move.to) move.from else from) !in previous
        }
    }

    val attacks by lazy {
        after.pieces(side.opposite).entries.filter { it.value.type != PieceType.KING }
            .sortedByDescending { it.value.type.value }
            .mapNotNull { (target, _) -> newSources(target).firstOrNull()?.let { it to target } }
    }

    /** The [attacks] that could win something: on a piece worth more than the attacker, or on one that nothing guards. */
    val threats by lazy {
        attacks.filter { (from, target) ->
            Facts.pieceValue(after.pieceAt(target)) > Facts.pieceValue(after.pieceAt(from)) || Facts.defenders(after, target).isEmpty()
        }
    }

    /** Attacked pieces that the moved piece has come to guard. */
    val guards by lazy {
        after.pieces(side).entries.filter { it.key != move.to && it.value.type != PieceType.KING }
            .sortedByDescending { it.value.type.value }.map { it.key }
            .filter { Facts.effectiveAttackers(after, it, side.opposite).isNotEmpty() && move.to in newSources(it) }
    }

    /** A bishop that sees more of the board, not one that gets a way back while its way forward is shut. */
    val freedBishop by lazy {
        before.squaresOf(side, PieceType.BISHOP).firstOrNull { bishop ->
            val seen = before.attackedSquares(bishop)
            val now = after.attackedSquares(bishop)
            bishop != move.from && after.pieceAt(bishop) == before.pieceAt(bishop) && now.size > seen.size &&
                now.any { square -> square !in seen && after.pieceAt(square)?.side != side }
        }
    }

    val center by lazy { Facts.center.filter { move.to in newSources(it) } }

    /** A knight or bishop leaves its own back rank. */
    val develops: Boolean
        get() = piece in listOf(PieceType.KNIGHT, PieceType.BISHOP) && (if (side == Side.WHITE) 0 else 7).let { move.from.rank == it && move.to.rank != it }

    /** Goes to where a guarded piece of its own kind can be exchanged. */
    val offersTrade: Boolean
        get() = piece != PieceType.PAWN && attacks.firstOrNull()?.let { (from, target) ->
            from == move.to && after.pieceAt(target)?.type == piece && Facts.defenders(after, target).isNotEmpty()
        } == true

    val attacksPiece: Boolean get() = attacks.firstOrNull()?.let { Facts.isMinorOrMore(after.pieceAt(it.second)) } == true

    val pushesPassedPawn: Boolean
        get() = piece == PieceType.PAWN && Facts.isPassedPawn(after, move.to, side) &&
            (if (side == Side.WHITE) move.to.rank else 7 - move.to.rank) >= PASSED_PAWN_RANK

    /** A rook stands on a file without pawns. */
    val opensFile: Boolean
        get() = piece == PieceType.ROOK && after.pieces().none { (square, unit) -> square.file == move.to.file && unit.type == PieceType.PAWN }

    /** A guarded pawn now stands in the way of an enemy bishop. */
    val closedBishop by lazy {
        if (piece != PieceType.PAWN || captured != null || Facts.defenders(after, move.to).isEmpty()) null
        else before.squaresOf(side.opposite, PieceType.BISHOP).firstOrNull { bishop ->
            move.to in before.attackedSquares(bishop) && (before.attackedSquares(bishop) - after.attackedSquares(bishop).toSet()).size >= 2
        }
    }

    /** The moved piece is still there after the best answer, so what it does there counts. */
    val stays by lazy { Facts.staysOn(after, move.to) }

    /** Something changes for other pieces, beyond what the move captures and where it lands. */
    val changesMore: Boolean
        get() = checkers.isNotEmpty() || newPin != null || attacks.isNotEmpty() || guards.isNotEmpty() || unpinned != null || freedBishop != null ||
            closedBishop != null || center.isNotEmpty() || develops || pushesPassedPawn

    private companion object {
        /** Past the middle, counted from the pawn's own side. */
        const val PASSED_PAWN_RANK = 4
    }
}
