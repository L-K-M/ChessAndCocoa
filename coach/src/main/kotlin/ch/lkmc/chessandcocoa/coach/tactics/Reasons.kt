// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.tactics

import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.facts.Facts
import kotlinx.serialization.Serializable

/** What a move did that let the opponent's tactic work. */
@Serializable
enum class CauseKind {
    /** The threat was there before the move, which did nothing about it. */
    IGNORED,

    /** The moved piece captured something that was guarded. */
    BAD_CAPTURE,

    /** The moved piece is hit on its new square. */
    WALKED_INTO,

    /** The moved piece was guarding [Cause.square]. */
    LEFT_GUARD,

    /** The moved piece stood in the way of an attack on [Cause.square]. */
    OPENED_LINE,

    /** The moved piece now stands between a guard and [Cause.square]. */
    BLOCKED_GUARD,

    /** The moved piece took the square [Cause.square] that the lost piece or the king needed. */
    BLOCKED_ESCAPE,
}

/** [mover] is the piece that made the move. */
@Serializable
data class Cause(val kind: CauseKind, val mover: PieceType, val square: Square? = null)

/** How a better move deals with the same tactic. */
@Serializable
enum class RemedyKind {
    /** The piece that guards [Remedy.square] stays where it is. */
    KEEPS_GUARD,

    /** The moved piece now guards [Remedy.square]. */
    GUARDS,

    /** The threatened piece leaves. */
    MOVES_AWAY,

    /** The threatened piece at least captures something, on [Remedy.square]. */
    TRADES,
    TAKES_ATTACKER,

    /** The line of the opponent's piece on [Remedy.square] is closed. */
    BLOCKS,

    /** The king gets a square to escape to. */
    MAKES_ESCAPE,
}

@Serializable
data class Remedy(val move: Move, val san: String, val kind: RemedyKind, val square: Square)

/**
 * A [tactic] the opponent has after [played], with what allowed it and what
 * would have dealt with it. [taken] is what the move itself had captured.
 */
@Serializable
data class Reason(
    val played: Move,
    val tactic: Tactic,
    val cause: Cause? = null,
    val remedy: Remedy? = null,
    val taken: PieceType? = null,
)

/**
 * Connects an opponent's [Tactic] to the move before it. Each answer is a
 * relation on the board before and after the move, so it can be derived again
 * from the game alone. When no relation fits, the answer is null and the
 * coach says nothing about the cause.
 */
object Reasons {

    fun of(before: Position, played: Move, better: Move?, tactic: Tactic): Reason =
        Reason(
            played, tactic, cause(before, played, tactic),
            better?.takeIf { it != played }?.let { remedy(before, played, it, tactic) },
            before.capturedPiece(played)?.type,
        )

    /**
     * What the played move did for [reply]: put a piece where the reply hits it,
     * or stop guarding the threatened piece or the square the reply lands on.
     */
    fun cause(before: Position, played: Move, reply: Reply): Cause? {
        val after = before.play(played)
        val mover = before.pieceAt(played.from)!!.type
        val hits = reply.effect == ReplyEffect.THREATENS || reply.effect == ReplyEffect.GAINS_TIME
        if (hits && reply.square == played.to) return Cause(CauseKind.WALKED_INTO, mover, reply.square)

        fun left(square: Square) = guards(before, played.from, square) && !guards(after, played.to, square)
        if (reply.effect == ReplyEffect.THREATENS && left(reply.square)) return Cause(CauseKind.LEFT_GUARD, mover, reply.square)

        // The guard mattered when the same reply would have lost something before.
        val landing = reply.line.first()
        val passed = before.passTurn() ?: return null
        val keptOut = passed.isLegal(landing) && passed.see(landing) < after.see(landing)
        return if (keptOut && landing.to != played.to && left(landing.to)) Cause(CauseKind.LEFT_GUARD, mover, landing.to) else null
    }

    /** [tactic] was found in the position after [played]. */
    fun cause(before: Position, played: Move, tactic: Tactic): Cause? {
        val after = before.play(played)
        val mover = before.pieceAt(played.from)!!.type
        fun cause(kind: CauseKind, square: Square? = null) = Cause(kind, mover, square)
        if (played.to in tactic.targets && !tactic.isMate) {
            return cause(if (before.isCapture(played) && tactic.isDirect) CauseKind.BAD_CAPTURE else CauseKind.WALKED_INTO, played.to)
        }
        val passed = before.passTurn()
        if (passed != null && Tactics.find(passed, tactic.line)?.let { it.motif == tactic.motif && it.targets == tactic.targets } == true) {
            return cause(CauseKind.IGNORED)
        }
        if (tooLong(tactic)) return null

        val strike = tactic.line.first()
        fun left(square: Square) = square != played.to && guards(before, played.from, square) && !guards(after, played.to, square)
        val mattered = tactic.isMate || passed == null || !passed.isLegal(strike) || passed.see(strike) < after.see(strike)
        if (mattered && left(strike.to)) return cause(CauseKind.LEFT_GUARD, strike.to)

        if (tactic.key == 0 || tactic.isMate) {
            lines(after, tactic).firstOrNull { (from, to) -> played.from in Lines.between(from, to) && played.to !in Lines.between(from, to) }
                ?.let { (_, to) -> return cause(CauseKind.OPENED_LINE, to) }
        }
        val targets = targetsWorthGuarding(after, tactic)
        targets.firstOrNull(::left)?.let { return cause(CauseKind.LEFT_GUARD, it) }

        val others = after.pieces(before.sideToMove).keys.filter { it != played.to && before.pieceAt(it) == after.pieceAt(it) }
        (listOf(strike.to) + targets).firstOrNull { square -> others.any { guards(before, it, square) && played.to in Lines.between(it, square) } }
            ?.let { return cause(CauseKind.BLOCKED_GUARD, it) }

        return if (blockedEscape(before, after, played, tactic)) cause(CauseKind.BLOCKED_ESCAPE, played.to) else null
    }

    /** What [better] does about [tactic], or null when it wins by other means or the tactic still works. */
    fun remedy(before: Position, played: Move, better: Move, tactic: Tactic): Remedy? {
        if (!before.isLegal(better) || tooLong(tactic)) return null
        val after = before.play(played)
        val defended = before.play(better)
        if (Tactics.find(defended, tactic.line) != null) return null

        val strike = tactic.line.first()
        fun remedy(kind: RemedyKind, square: Square) = Remedy(better, before.san(better), kind, square)
        val taken = before.capturedSquare(better)
        if (taken != null && (taken == strike.from || taken == tactic.attacker)) return remedy(RemedyKind.TAKES_ATTACKER, taken)

        // The targets as they stood before the played move. One that moves itself is not guarded or shielded by doing so.
        if (better.from in tactic.targets.map { if (it == played.to) played.from else it }) {
            val safe = defended.legalMoves().none { defended.capturedSquare(it) == better.to && defended.see(it) > 0 }
            if (safe) return remedy(RemedyKind.MOVES_AWAY, better.from)
            return if (taken != null) remedy(RemedyKind.TRADES, taken) else null
        }

        val holds = tactic.isMate || !defended.isLegal(strike) || defended.see(strike) < after.see(strike)
        val guarded = listOf(strike.to).filter { holds && defended.pieceAt(it) == after.pieceAt(it) } +
            targetsWorthGuarding(after, tactic).filter { it != strike.to && defended.pieceAt(it) == after.pieceAt(it) }
        guarded.firstOrNull { it != better.to && guards(defended, better.to, it) && !guards(before, better.from, it) }
            ?.let { return remedy(RemedyKind.GUARDS, it) }
        if (better.from != played.from) {
            guarded.firstOrNull { guards(defended, played.from, it) && !guards(after, played.to, it) }
                ?.let { return remedy(RemedyKind.KEEPS_GUARD, it) }
        }
        lines(after, tactic).firstOrNull { (from, to) -> better.to in Lines.between(from, to) }
            ?.let { (from, _) -> return remedy(RemedyKind.BLOCKS, if (from == strike.to) strike.from else from) }

        val kingStays = before.pieceAt(better.from)?.type != PieceType.KING
        if (tactic.isMate && kingStays && freeSquares(defended, before.sideToMove) > freeSquares(before, before.sideToMove)) {
            return remedy(RemedyKind.MAKES_ESCAPE, defended.kingSquare(before.sideToMove))
        }
        return null
    }

    /** Past a few moves of mating attack, no single relation on the first board is the reason. */
    private fun tooLong(tactic: Tactic) = tactic.isMate && tactic.line.size > MAX_MATE_PLIES

    /** The striker's path to its square, from there to each target, and the cover that a mating piece needs. */
    private fun lines(after: Position, tactic: Tactic): List<Pair<Square, Square>> {
        val strike = tactic.line.first()
        val cover = if (tactic.isMate && tactic.isDirect) {
            after.attackers(strike.to, after.sideToMove).filter { it != strike.from }.map { it to strike.to }
        } else {
            emptyList()
        }
        return listOf(strike.from to strike.to) + tactic.targets.map { tactic.attacker to it } + cover
    }

    /** Targets that stay in place until they are lost, and that the attacker could not take at a profit if they were guarded. */
    private fun targetsWorthGuarding(after: Position, tactic: Tactic): List<Square> {
        if (tactic.isMate) return emptyList()
        val attacked = tactic.line.take(minOf(tactic.payoff, tactic.key + 1)).fold(after) { position, move -> position.play(move) }
        val attacker = attacked.pieceAt(tactic.attacker)
        return tactic.targets.filter { target ->
            val piece = attacked.pieceAt(target)
            piece != null && piece.type != PieceType.KING && piece == after.pieceAt(target) &&
                (attacker?.type == PieceType.KING || Facts.pieceValue(piece) <= Facts.pieceValue(attacker))
        }
    }

    private fun guards(position: Position, from: Square, target: Square): Boolean {
        val owner = position.pieceAt(from)?.side ?: return false
        return from != target && from in Facts.effectiveAttackers(position, target, owner)
    }

    /** The played move took a square that the trapped piece, or the mated king, could otherwise have used. */
    private fun blockedEscape(before: Position, after: Position, played: Move, tactic: Tactic): Boolean {
        if (!tactic.isMate && tactic.motif != Motif.TRAPPED_PIECE) return false
        val end = tactic.line.fold(after) { position, move -> position.play(move) }
        return before.legalMovesFrom(tactic.targets.first()).any { it.to == played.to } &&
            end.pieceAt(played.to)?.side == before.sideToMove && !end.isAttacked(played.to, before.sideToMove.opposite)
    }

    /** Squares next to [side]'s king that it could step to. */
    private fun freeSquares(position: Position, side: Side): Int = Facts.kingZone(position, side).count {
        position.pieceAt(it)?.side != side && !position.isAttacked(it, side.opposite)
    }

    private const val MAX_MATE_PLIES = 5
}
