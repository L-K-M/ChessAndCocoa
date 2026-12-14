// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.evidence

import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.facts.Facts

/** A replayed move. Relations refer to this exact ply, including in hypothetical lines. */
internal class MoveEffect(val before: Position, val move: Move) {
    val after = before.play(move)
    val side = before.sideToMove
    val piece = after.pieceAt(move.to)!!.type
    val captured = before.capturedPiece(move)?.type
    val checkers = if (after.isCheck()) after.attackers(after.kingSquare(side.opposite), side) else emptyList()
    val newPin by lazy {
        val old = before.pinnedPieces(side.opposite)
        after.pinnedPieces(side.opposite).entries.firstOrNull { (target, pinner) -> old[target] != pinner }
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

    val guards by lazy {
        after.pieces(side).entries.filter { it.key != move.to && it.value.type != PieceType.KING }
            .sortedByDescending { it.value.type.value }
            .firstOrNull { (target, _) ->
                Facts.effectiveAttackers(after, target, side.opposite).isNotEmpty() && move.to in newSources(target)
            }?.key
    }

    val freedBishop by lazy {
        before.squaresOf(side, PieceType.BISHOP).firstOrNull { bishop ->
            bishop != move.from && after.pieceAt(bishop) == before.pieceAt(bishop) &&
                after.attackedSquares(bishop).any { square ->
                    square !in before.attackedSquares(bishop) && after.pieceAt(square)?.side != side
                }
        }
    }

    val center by lazy { Facts.center.filter { move.to in newSources(it) } }
}
