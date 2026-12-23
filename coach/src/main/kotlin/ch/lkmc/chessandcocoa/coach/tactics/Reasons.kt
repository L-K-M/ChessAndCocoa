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

    /** [Remedy.square] gets a guard: the moved piece, or the one named in [Remedy.guard]. */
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

/** [guard] is a piece that the move only gives a free line to, or frees from a pin, so that it can guard [square]. */
@Serializable
data class Remedy(val move: Move, val san: String, val kind: RemedyKind, val square: Square, val guard: PieceType? = null)

/**
 * A [tactic] the opponent has after [played], with what allowed it and what
 * would have dealt with it. [taken] is what the move itself had captured.
 * [threat] tells whether the opponent had the same tactic before the move: it
 * is the best line that starts with it when the player passes instead.
 */
@Serializable
data class Reason(
    val played: Move,
    val tactic: Tactic,
    val cause: Cause? = null,
    val remedy: Remedy? = null,
    val taken: PieceType? = null,
    val threat: List<Move> = emptyList(),
)

/**
 * Connects an opponent's [Tactic] to the move before it. Each answer is a
 * relation on the board before and after the move, so it can be derived again
 * from the game and the line in [Reason.threat]. When no relation fits, the
 * answer is null and the coach says nothing about the cause.
 */
object Reasons {

    /** [threat] is the best line that starts with [earlierStrike] after a pass, when there is such a move. */
    fun of(before: Position, played: Move, better: Move?, tactic: Tactic, threat: List<Move> = emptyList()): Reason =
        Reason(
            played, tactic, cause(before, played, tactic, threat),
            better?.takeIf { it != played }?.let { remedy(before, played, it, tactic) },
            before.capturedPiece(played)?.type,
            threat,
        )

    /**
     * The first move of [tactic] as the opponent could have played it before
     * [played], when the tactic has the same shape there. Whether it was a
     * threat by then takes a search: the player may have had an answer that
     * the move gave up. Null when the rules settle it.
     */
    fun earlierStrike(before: Position, played: Move, tactic: Tactic): Move? {
        if (tactic.line.size == 1) return null
        return before.passTurn()?.let { earlier(it, played, tactic) }?.line?.first()
    }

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

    /** [tactic] was found in the position after [played], and [threat] in the one before, as [of] describes. */
    fun cause(before: Position, played: Move, tactic: Tactic, threat: List<Move> = emptyList()): Cause? {
        val after = before.play(played)
        val mover = before.pieceAt(played.from)!!.type
        fun cause(kind: CauseKind, square: Square? = null) = Cause(kind, mover, square)
        val passed = before.passTurn()
        val isHit = hits(tactic, played)
        if (isHit && tactic.isDirect && before.isCapture(played)) return cause(CauseKind.BAD_CAPTURE, played.to)
        if (passed != null) {
            when (stoodBefore(passed, played, tactic, threat)) {
                Answer.YES -> return cause(CauseKind.IGNORED)
                Answer.UNCLEAR -> return null
                Answer.NO -> Unit
            }
        }
        if (isHit) return cause(CauseKind.WALKED_INTO, played.to)
        if (tooLong(tactic)) return null

        val strike = tactic.line.first()
        fun left(square: Square) = square != played.to && guards(before, played.from, square) && !guards(after, played.to, square)
        val mattered = tactic.isMate || passed == null || !passed.isLegal(strike) || passed.see(strike) < after.see(strike)
        if (mattered && left(strike.to)) return cause(CauseKind.LEFT_GUARD, strike.to)

        lines(after, tactic).map { Lines.between(it.from, it.to) to it.to }
            .firstOrNull { (path, _) -> mover != PieceType.KING && played.from in path && played.to !in path }
            ?.let { (_, to) -> return cause(CauseKind.OPENED_LINE, to) }
        val targets = targetsWorthGuarding(after, tactic)
        targets.firstOrNull(::left)?.let { return cause(CauseKind.LEFT_GUARD, it) }
        passed?.let { holdOff(it, tactic, played.from) }?.let { held ->
            if (held.takes && !guards(after, played.to, tactic.attacker)) return cause(CauseKind.LEFT_GUARD, tactic.attacker)
            if (held.closedLineOf != null) return cause(CauseKind.OPENED_LINE, tactic.line.last().to)
        }

        // A piece that guards the square itself takes nothing away from it.
        val others = after.pieces(before.sideToMove).keys.filter { it != played.to && before.pieceAt(it) == after.pieceAt(it) }
        (listOf(strike.to).filter { mattered } + targets).filterNot { guards(after, played.to, it) }
            .firstOrNull { square -> others.any { guards(before, it, square) && played.to in Lines.between(it, square) } }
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
        fun remedy(kind: RemedyKind, square: Square, guard: PieceType? = null) = Remedy(better, before.san(better), kind, square, guard)
        val taken = before.capturedSquare(better)
        if (taken != null && (taken == strike.from || taken == attackerBefore(tactic))) return remedy(RemedyKind.TAKES_ATTACKER, taken)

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
        // The piece that moved away, had it stayed or gone where the better move takes it.
        val keeper = if (better.from == played.from) better.to else played.from
        guarded.firstOrNull { guards(defended, keeper, it) && !guards(after, played.to, it) }?.let {
            return if (guards(before, played.from, it)) remedy(RemedyKind.KEEPS_GUARD, it)
            else remedy(RemedyKind.GUARDS, it, before.pieceAt(played.from)?.type)
        }
        holdOff(defended, tactic, better.to)?.let { held ->
            val guardedBefore = guards(before, better.from, tactic.attacker)
            if (held.takes) return remedy(if (guardedBefore) RemedyKind.KEEPS_GUARD else RemedyKind.GUARDS, tactic.attacker)
            if (held.closedLineOf != null) return remedy(RemedyKind.BLOCKS, held.closedLineOf)
        }
        if (guards(before, keeper, tactic.attacker) && holdOff(defended, tactic, keeper)?.takes == true) return remedy(RemedyKind.KEEPS_GUARD, tactic.attacker)

        val kingStays = before.pieceAt(better.from)?.type != PieceType.KING
        val inPlace = tactic.targets.filter { defended.pieceAt(it) == after.pieceAt(it) } + strike.from
        lines(after, tactic).firstOrNull { kingStays && closes(better.to, it, defended, inPlace) }?.let { return remedy(RemedyKind.BLOCKS, it.owner) }

        if (tactic.isMate && kingStays && freeSquares(defended, before.sideToMove) > freeSquares(before, before.sideToMove)) {
            return remedy(RemedyKind.MAKES_ESCAPE, defended.kingSquare(before.sideToMove))
        }
        return null
    }

    /** Where the piece stands whose guarding deals with the tactic, when that is what the better move does. */
    fun guard(before: Position, reason: Reason): Square? {
        val remedy = reason.remedy?.takeIf { it.kind == RemedyKind.GUARDS || it.kind == RemedyKind.KEEPS_GUARD } ?: return null
        val defended = before.play(remedy.move)
        return listOfNotNull(remedy.move.to.takeIf { remedy.guard == null }, reason.played.from).firstOrNull { guards(defended, it, remedy.square) }
    }

    /**
     * The line that shows what the better move changes: a guard proves itself
     * by taking back when the same strike is tried. Anything else shows best
     * in what the played move allowed.
     */
    fun proof(before: Position, reason: Reason): List<Move> {
        val allowed = listOf(reason.played) + reason.tactic.line
        val guard = guard(before, reason) ?: return allowed
        val better = reason.remedy!!.move
        val strike = reason.tactic.line.first()
        val struck = before.play(better).takeIf { it.isLegal(strike) }?.play(strike) ?: return allowed
        val back = struck.legalMoves().firstOrNull { it.from == guard && struck.capturedSquare(it) == strike.to } ?: return allowed
        return listOf(better, strike, back)
    }

    /** Past a few moves of mating attack, no single relation on the first board is the reason. */
    private fun tooLong(tactic: Tactic) = tactic.isMate && tactic.line.size > MAX_MATE_PLIES

    /** A line the tactic needs open. The piece that uses it stands on [owner] before the tactic starts. */
    private data class Aim(val owner: Square, val from: Square, val to: Square)

    /**
     * The striker's path to its square, what its side aims at from the next
     * position on, and the cover that a mating piece needs. Lines that only
     * come up later say little about the board the player saw.
     */
    private fun lines(after: Position, tactic: Tactic): List<Aim> {
        val strike = tactic.line.first()
        val struck = after.play(strike)
        fun aim(from: Square, to: Square) = Aim(if (from == strike.to) strike.from else from, from, to)
        val aims = when {
            tactic.isDirect && !tactic.isMate -> emptyList()
            tactic.key == 0 -> when (tactic.motif) {
                Motif.FORK -> tactic.targets
                Motif.PIN, Motif.SKEWER -> tactic.targets.takeLast(1)
                else -> tactic.targets.take(1)
            }.map { aim(tactic.attacker, it) }
            struck.isCheck() -> struck.kingSquare(struck.sideToMove).let { king -> struck.attackers(king, after.sideToMove).map { aim(it, king) } }
            else -> emptyList()
        }
        val cover = if (tactic.isMate && tactic.isDirect) {
            after.attackers(strike.to, after.sideToMove).filter { it != strike.from }.map { Aim(it, it, strike.to) }
        } else {
            emptyList()
        }
        return listOf(Aim(strike.from, strike.from, strike.to)) + aims + cover
    }

    /** The piece on [blocker] is all that closes [line], leaving aside the pieces that are [part] of the tactic. */
    private fun closes(blocker: Square, line: Aim, defended: Position, part: List<Square>): Boolean {
        val path = Lines.between(line.from, line.to)
        return blocker in path && path.all { it == blocker || it in part || defended.pieceAt(it) == null }
    }

    /** Where the attacker of [tactic] stands before the first move. */
    private fun attackerBefore(tactic: Tactic): Square {
        // The attacker is named after the key move, or before it when that move collects.
        val plies = if (tactic.key == tactic.payoff && !tactic.isMate) tactic.key else tactic.key + 1
        return standingBefore(tactic.line.take(plies), tactic.attacker)
    }

    /** Where the piece that ends on [square] stood before [moves]. */
    private fun standingBefore(moves: List<Move>, square: Square): Square =
        moves.foldRight(square) { move, at -> if (move.to == at) move.from else at }

    /** A piece holds off the last move of a mate: it [takes] the piece that gives it, or closes the line of the one that starts on [closedLineOf]. */
    private data class HeldOff(val takes: Boolean, val closedLineOf: Square?)

    /** What the piece on [post] in [position] does about the last move of a longer mate, once the moves before it are played. */
    private fun holdOff(position: Position, tactic: Tactic, post: Square): HeldOff? {
        if (!tactic.isMate || tactic.isDirect) return null
        val last = tactic.line.last()
        val leading = tactic.line.dropLast(1)
        val board = leading.fold(position) { board, move -> if (board.isLegal(move)) board.play(move) else return null }
        val piece = board.pieceAt(post)?.takeIf { it == position.pieceAt(post) } ?: return null
        val isShield = piece.type != PieceType.KING

        if (!board.isLegal(last)) {
            return if (isShield && post in Lines.between(last.from, last.to)) HeldOff(takes = false, standingBefore(leading, last.from)) else null
        }
        val end = board.play(last)
        val takes = guards(position, post, tactic.attacker) && end.legalMoves().any { it.from == post && end.capturedSquare(it) == tactic.attacker }
        val shields = isShield && post in Lines.between(tactic.attacker, tactic.targets.first())
        return HeldOff(takes, standingBefore(tactic.line, tactic.attacker).takeIf { shields })
    }

    /** The moved piece is one of those that [tactic] is aimed at. */
    private fun hits(tactic: Tactic, played: Move) = played.to in tactic.targets && !tactic.isMate

    private enum class Answer { YES, NO, UNCLEAR }

    /** Whether the opponent had [tactic] before the move as well, and it won about as much. */
    private fun stoodBefore(passed: Position, played: Move, tactic: Tactic, threat: List<Move>): Answer {
        val earlier = earlier(passed, played, tactic) ?: return Answer.NO
        // A single capture is settled by the exchanges on its square.
        if (tactic.line.size > 1 && threat.firstOrNull() != earlier.line.first()) return Answer.UNCLEAR
        val shown = if (tactic.line.size > 1) Tactics.find(passed, threat) else earlier

        return when {
            shown == null || tactic.isMate && !shown.isMate -> Answer.NO
            shown.isMate -> Answer.YES
            shown.gain * 2 <= tactic.gain || shown.gain + PieceType.PAWN.value < tactic.gain -> Answer.NO
            shown.motif == tactic.motif -> Answer.YES
            // The same first move wins as much in some other way.
            else -> Answer.UNCLEAR
        }
    }

    /**
     * The same moves with the same shape before the move, when the moved piece
     * was still on its old square. The replies are taken over from [tactic],
     * so this alone does not show that the player had nothing better.
     */
    private fun earlier(passed: Position, played: Move, tactic: Tactic): Tactic? {
        val isHit = hits(tactic, played)
        val next = if (isHit) tactic.line.indexOfFirst { it.from == played.to || it.to == played.to } else -1
        val line = tactic.line.mapIndexed { ply, move ->
            when {
                ply != next -> move
                move.from == played.to -> move.copy(from = played.from)
                else -> move.copy(to = played.from)
            }
        }
        // What the piece does once it has been hit says nothing about how that came about.
        val lines = listOfNotNull(line, line.take(next.coerceAtLeast(0)).takeIf { next > tactic.key })
        val targets = tactic.targets.map { if (isHit && it == played.to) played.from else it }.toSet()
        return lines.firstNotNullOfOrNull { moves ->
            Tactics.find(passed, moves)?.takeIf { it.motif == tactic.motif && it.targets.toSet() == targets }
        }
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
        val striker = after.sideToMove
        val end = tactic.line.fold(after) { position, move -> position.play(move) }
        if (end.pieceAt(played.to) != after.pieceAt(played.to) || end.isAttacked(played.to, striker)) return false
        if (tactic.motif == Motif.TRAPPED_PIECE) {
            val stood = standingBefore(tactic.line.take(tactic.key + 1), tactic.targets.first())
            return before.legalMovesFrom(stood).any { it.to == played.to }
        }
        val king = tactic.targets.first()
        // Behind the king a check goes on along the same line.
        return tactic.isMate && played.to != king && played.to in Facts.kingZone(end, before.sideToMove) &&
            end.attackers(king, striker).none { king in Lines.between(it, played.to) && end.pieceAt(it)?.type != PieceType.PAWN }
    }

    /** Squares next to [side]'s king that it could step to. */
    private fun freeSquares(position: Position, side: Side): Int = Facts.kingZone(position, side).count {
        position.pieceAt(it)?.side != side && !position.isAttacked(it, side.opposite)
    }

    private const val MAX_MATE_PLIES = 5
}
