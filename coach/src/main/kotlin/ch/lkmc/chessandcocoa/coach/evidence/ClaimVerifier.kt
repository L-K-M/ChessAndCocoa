// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.evidence

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.OutcomeReason
import ch.lkmc.chessandcocoa.chess.Piece
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.coach.decide.ConsiderationOutcome
import ch.lkmc.chessandcocoa.coach.decide.DecisionRecord
import ch.lkmc.chessandcocoa.coach.decide.Obligation
import ch.lkmc.chessandcocoa.coach.decide.PlanConsideration
import ch.lkmc.chessandcocoa.coach.decide.SelectionBasis
import ch.lkmc.chessandcocoa.coach.facts.Facts
import ch.lkmc.chessandcocoa.coach.plan.PlanFamily
import ch.lkmc.chessandcocoa.coach.plan.PlanInstance
import ch.lkmc.chessandcocoa.coach.plan.PlanStatus
import ch.lkmc.chessandcocoa.coach.plan.Subgoal
import ch.lkmc.chessandcocoa.coach.tactics.Principles
import ch.lkmc.chessandcocoa.coach.tactics.Reason
import ch.lkmc.chessandcocoa.coach.tactics.Reasons
import ch.lkmc.chessandcocoa.coach.tactics.Replies
import ch.lkmc.chessandcocoa.coach.tactics.Tactic
import ch.lkmc.chessandcocoa.coach.tactics.Tactics

/**
 * Re-derives claims from their own evidence (concept Section 16.4): every
 * continuation must replay legally from the game state it names, and
 * rule-verified claims must hold on the board. A claim that fails is dropped,
 * never shown (R8).
 */
object ClaimVerifier {

    /** Derive move effects only by replaying a legal move from its own position. */
    internal fun effect(before: Position, move: Move): MoveEffect? =
        if (before.isLegal(move)) MoveEffect(before, move) else null

    /** Never show a search variation beyond an automatic draw or a bad move. */
    internal fun example(game: Game, pv: List<String>): Continuation? {
        var cursor = game
        val moves = mutableListOf<Move>()
        val sans = mutableListOf<String>()
        for (uci in pv.take(EXAMPLE_PLIES)) {
            if (cursor.outcome() != null) break
            val move = cursor.current.legalMoves().firstOrNull { it.uci == uci } ?: return null
            moves += move
            sans += cursor.current.san(move)
            cursor = cursor.play(move)
        }
        if (moves.isEmpty()) return null
        return Continuation(game.ply, game.current.fen(), moves, sans)
    }

    /** Check the resulting board, including pins, en passant and automatic draws. */
    internal fun captureReply(game: Game, move: Move): Continuation? {
        val after = game.play(move)
        if (after.outcome() != null) return null
        val position = after.current
        val capture = position.legalMoves().firstOrNull { position.capturedSquare(it) == move.to } ?: return null
        val taken = after.play(capture)
        val recapture = if (taken.outcome() != null) null else taken.current.legalMoves().firstOrNull {
            taken.current.capturedSquare(it) == capture.to
        }
        return example(game, listOfNotNull(move, capture, recapture).map { it.uci })
    }

    private const val EXAMPLE_PLIES = 3

    /** Intent wording must describe the decision that actually produced this position. */
    fun verifyIntent(decision: DecisionRecord, game: Game): Boolean {
        val before = game.positions.getOrNull(decision.ply) ?: return false
        if (game.ply != decision.ply + 1 || game.moves.lastOrNull() != decision.move) return false
        if (before.fen() != decision.fen || before.sideToMove != decision.side) return false
        if (decision.history != game.uciMoves().take(decision.ply)) return false
        if (!before.isLegal(decision.move) || before.san(decision.move) != decision.san) return false
        if (Obligation.FORCED_MOVE in decision.obligations && before.legalMoves().size != 1) return false
        if (Obligation.IN_CHECK in decision.obligations && !before.isCheck()) return false

        val plan = decision.plan ?: return decision.selectionBasis != SelectionBasis.PLAN
        val recorded = decision.selectionBasis == SelectionBasis.PLAN && plan.owner == decision.side &&
            plan.status == PlanStatus.ACTIVE && plan.current.ply == decision.ply &&
            plan.current.action?.move == decision.move && decision.planAssessment?.holds == true
        return recorded && (plan.current.action?.subgoal != Subgoal.STRIKE || strikes(plan, decision.move, before))
    }

    /**
     * The first plan [decision] tested and turned down whose target still
     * stands where the record names it, for "I looked at a plan to …, but …".
     * One whose target has moved since its last revision is skipped. Null
     * when a plan drove the move, or the move was forced or answered check:
     * plans are not tested then, and the position is the whole reason.
     */
    fun turnedDownPlan(decision: DecisionRecord, game: Game): PlanConsideration? {
        if (decision.plan != null) return null
        if (decision.obligations.any { it == Obligation.FORCED_MOVE || it == Obligation.IN_CHECK }) return null
        val before = game.positions.getOrNull(decision.ply) ?: return null
        return decision.considered.firstOrNull { it.outcome in TURNED_DOWN && namesItsTarget(it, decision.side, before) }
    }

    private fun namesItsTarget(consideration: PlanConsideration, side: Side, before: Position): Boolean {
        val piece = before.pieceAt(consideration.target)
        return when (consideration.family) {
            PlanFamily.WIN_WEAK_UNIT -> piece != null && piece.side == side.opposite && piece.type != PieceType.KING
            PlanFamily.INVADE_OPEN_FILE -> piece == Piece(side.opposite, PieceType.PAWN)
            PlanFamily.PROMOTE_PASSED_PAWN -> piece == Piece(side, PieceType.PAWN)
            PlanFamily.ATTACK_KING_SQUARE -> consideration.target in Facts.kingZone(before, side.opposite)
        }
    }

    /** A strike is worded as done (Renderer.intent), so the board must show it: the target taken, the square struck, the pawn promoted. */
    private fun strikes(plan: PlanInstance, move: Move, before: Position): Boolean {
        val target = plan.current.targetSquare
        return when (plan.family) {
            PlanFamily.WIN_WEAK_UNIT, PlanFamily.INVADE_OPEN_FILE ->
                before.isCapture(move) && before.capturedSquare(move) == target &&
                    (plan.target.pieceType == null || before.capturedPiece(move)?.type == plan.target.pieceType)
            PlanFamily.ATTACK_KING_SQUARE -> move.to == target
            PlanFamily.PROMOTE_PASSED_PAWN -> move.from == target && move.promotion != null
        }
    }

    /** [game] is the live game the claims describe; continuations must start inside its history. */
    fun verified(claims: List<Claim>, game: Game): List<Claim> = claims.filter { verify(it, game) }

    fun verify(claim: Claim, game: Game): Boolean {
        val replay = claim.continuation?.let { replay(it, game) ?: return false }
        return when (claim) {
            is Claim.AllowsMate -> replay?.last()?.isCheckmate() == true && claim.continuation.sans.single() == claim.mateSan &&
                holds(claim.reason, claim.continuation, game)
            is Claim.AllowsForcedMate -> replay?.last()?.isCheckmate() == true && holds(claim.reason, claim.continuation, game)
            is Claim.AllowsTactic -> claim.continuation.moves == claim.reason.tactic.line && holds(claim.reason, claim.continuation, game)
            is Claim.PlaysTactic -> holds(claim.tactic, claim.continuation, game) && claim.continuation.moves == claim.tactic.line
            is Claim.ExposesPiece -> {
                val start = replay?.first() ?: return false
                val capture = claim.continuation.moves.singleOrNull() ?: return false
                val captures = start.isCapture(capture) && start.capturedSquare(capture) == claim.square && start.capturedPiece(capture)?.type == claim.piece
                captures && start.see(capture) > 0 &&
                    (!claim.alreadyExposed || couldCaptureBefore(game, claim.continuation.fromPly, capture, start)) &&
                    (claim.defense == null || recaptureDefense(claim.defense, claim.continuation, start, capture, game)) &&
                    holds(claim.reason, claim.continuation, game)
            }
            is Claim.MissedWin -> (!claim.mate || replay?.last()?.isCheckmate() == true) && holds(claim.tactic, claim.continuation, game) &&
                (!claim.takesBack || takesBack(claim.continuation, game))
            is Claim.StrongReply -> claim.continuation.moves == claim.reply.line &&
                Replies.read(game.positions[claim.continuation.fromPly], claim.reply.line) == claim.reply &&
                claim.cause == Reasons.cause(game.positions[claim.continuation.fromPly - 1], game.moves[claim.continuation.fromPly - 1], claim.reply) &&
                claim.takesBack == takesBack(claim.continuation, game)
            is Claim.ImprovesOn -> improves(claim, game)
            is Claim.MoveQuality -> answersReply(claim, game)
            is Claim.PrincipleMissed -> game.moves.lastOrNull()?.let { played ->
                val before = game.positions[game.ply - 1]
                Principles.of(before, played, claim.better) == claim.principle &&
                    claim.pieces == Principles.pieces(claim.principle, before, played).map { it to game.current.pieceAt(it)?.type }
            } == true
            is Claim.GameOver -> game.outcome()?.reason == claim.reason || claim.reason == OutcomeReason.RESIGNATION
            is Claim.GivesDraw -> givesDraw(claim, game)
            else -> true
        }
    }

    /** A tactic must be found again on its own line; the name and the pieces in it are not taken on trust. */
    private fun holds(tactic: Tactic?, start: Continuation, game: Game): Boolean =
        tactic == null || Tactics.find(game.positions[start.fromPly], tactic.line, tactic.owed) == tactic

    /** Everything but who was winning can be read off the board again. */
    private fun givesDraw(claim: Claim.GivesDraw, game: Game): Boolean {
        val parent = if (game.ply > 0) game.undo() else return false
        val move = game.moves.last()
        val better = claim.better?.let { san -> parent.current.legalMoves().firstOrNull { parent.current.san(it) == san } ?: return false } ?: move
        return claim == ClaimBuilder.givesDraw(parent, move, better, claim.wasWinning)
    }

    /** What it says about the earlier move and about [game]'s move has to follow from the same evidence again. */
    private fun improves(claim: Claim.ImprovesOn, game: Game): Boolean {
        val ply = claim.continuation.fromPly
        if (game.moves.getOrNull(ply) != claim.move || claim.move == claim.earlier || !game.positions[ply].isLegal(claim.earlier)) return false
        val flaw = Flaw(claim.reason, claim.reply, claim.win, claim.avoided)
        return claim == Improvement(game.truncate(ply), claim.move, claim.earlier, flaw).claim(claim.retry)
    }

    /** The better move really does something about the reply that was strong against [game]'s last move. */
    private fun answersReply(claim: Claim.MoveQuality, game: Game): Boolean {
        val reply = claim.reply ?: return true
        val before = game.positions.getOrNull(game.ply - 1) ?: return false
        val better = claim.continuation?.moves?.singleOrNull() ?: return false
        if (claim.played != game.moves.last() || Replies.read(game.current, reply.line) != reply) return false
        return Replies.isMet(before, claim.played, better, reply)
    }

    /** The first move recaptures what the move before it took. */
    private fun takesBack(line: Continuation, game: Game): Boolean {
        val last = game.moves.getOrNull(line.fromPly - 1) ?: return false
        return game.positions[line.fromPly - 1].isCapture(last) && line.moves.first().to == last.to
    }

    /** Its cause and remedy are relations between the board before the played move and the board after it. */
    private fun holds(reason: Reason?, start: Continuation, game: Game): Boolean {
        if (reason == null) return true
        val before = game.positions.getOrNull(start.fromPly - 1) ?: return false
        val owed = reason.tactic.owed
        return holds(reason.tactic, start, game) && reason.played == game.moves[start.fromPly - 1] &&
            (owed == null || owed == reason.taken) &&
            reason == Reasons.of(before, reason.played, reason.remedy?.move, reason.tactic, reason.threat)
    }

    /** Both branches must concern the same victim; legal moves exclude pinned, impossible recaptures. */
    private fun recaptureDefense(defense: Continuation, played: Continuation, exposed: Position, capture: Move, game: Game): Boolean {
        if (defense.fromPly != played.fromPly - 1 || defense.moves.size != RECAPTURE_LINE_LENGTH) return false
        val positions = replay(defense, game) ?: return false
        if (defense.moves[1] != capture) return false

        val defended = positions[1]
        val reply = positions[2]
        val recapture = defense.moves.last()
        return defended.capturedSquare(capture) == exposed.capturedSquare(capture) &&
            defended.capturedPiece(capture) == exposed.capturedPiece(capture) && defended.see(capture) <= 0 &&
            reply.capturedSquare(recapture) == capture.to && reply.see(recapture) >= 0
    }

    /** [capture] was already legal, with the turn passed, before the move that led to [ply]. */
    private fun couldCaptureBefore(game: Game, ply: Int, capture: Move, exposed: Position): Boolean {
        val before = game.positions.getOrNull(ply - 1)?.passTurn() ?: return false
        return before.isLegal(capture) && before.isCapture(capture) &&
            before.capturedSquare(capture) == exposed.capturedSquare(capture) &&
            before.capturedPiece(capture) == exposed.capturedPiece(capture) && before.see(capture) > 0
    }

    /** Positions along [continuation], or null when it does not start in [game]'s history or a move is illegal. */
    private fun replay(continuation: Continuation, game: Game): List<Position>? {
        if (continuation.moves.size != continuation.sans.size) return null
        val start = game.positions.getOrNull(continuation.fromPly) ?: return null
        if (start.fen() != continuation.startFen) return null

        val positions = mutableListOf(start)
        continuation.moves.zip(continuation.sans).forEach { (move, san) ->
            val current = positions.last()
            if (!current.isLegal(move) || current.san(move) != san) return null
            positions += current.play(move)
        }
        return positions
    }

    private const val RECAPTURE_LINE_LENGTH = 3

    /** Considerations that tested a plan and found it wanting, as opposed to skipping or choosing it. */
    private val TURNED_DOWN = setOf(ConsiderationOutcome.TOO_COSTLY, ConsiderationOutcome.REFUTED, ConsiderationOutcome.NO_ROUTE)
}
