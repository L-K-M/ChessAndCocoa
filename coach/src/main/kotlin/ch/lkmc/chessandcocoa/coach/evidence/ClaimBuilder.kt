// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.evidence

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.OutcomeReason
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.analysis.ScoreMath
import ch.lkmc.chessandcocoa.coach.assess.ImpactKind
import ch.lkmc.chessandcocoa.coach.assess.MoveAssessment
import ch.lkmc.chessandcocoa.coach.assess.QualityAssessment
import ch.lkmc.chessandcocoa.coach.assess.QualityCategory
import ch.lkmc.chessandcocoa.coach.assess.TacticalFinding
import ch.lkmc.chessandcocoa.coach.decide.DecisionRecord
import ch.lkmc.chessandcocoa.coach.decide.SelectionBasis
import ch.lkmc.chessandcocoa.coach.facts.Facts
import ch.lkmc.chessandcocoa.coach.plan.PlanInstance
import ch.lkmc.chessandcocoa.coach.plan.PlanStatus
import ch.lkmc.chessandcocoa.coach.tactics.Principle
import ch.lkmc.chessandcocoa.coach.tactics.Principles
import ch.lkmc.chessandcocoa.coach.tactics.Reasons
import ch.lkmc.chessandcocoa.coach.tactics.Replies
import ch.lkmc.chessandcocoa.coach.tactics.Reply
import ch.lkmc.chessandcocoa.coach.tactics.ReplyEffect
import ch.lkmc.chessandcocoa.coach.tactics.Tactic

/**
 * Turns assessments and frozen decision records into evidence-bearing
 * claims (concept Section 12.1). Continuations always start from the exact
 * game state they describe; a claim whose evidence cannot be built is left
 * out rather than filled with speculation (R8).
 */
object ClaimBuilder {

    /** Claims about a human move: [parent] is the game before it, [assessment] its two-axis result. */
    fun forHumanMove(
        parent: Game,
        assessment: MoveAssessment,
        prior: DecisionRecord?,
        priorPlan: PlanInstance?,
        closedEpisodes: List<PlanInstance>,
    ): List<Claim> {
        val after = parent.play(assessment.move)
        val claims = mutableListOf<Claim>()
        val moved = listOf(MarkedSquare(assessment.move.from, SquareRole.MOVED), MarkedSquare(assessment.move.to, SquareRole.MOVED))

        after.outcome()?.let { outcome ->
            claims += givesDraw(parent, assessment.move, assessment.quality.bestMove, wasWinning(assessment.quality))
                ?: Claim.GameOver(outcome.winner, outcome.reason, assessment.side, moved)
        }

        assessment.tactics.forEach { finding -> tacticClaim(parent, after, assessment, finding)?.let { claims += it } }

        val strongReply = assessment.reply?.let { strongReply(parent, after, it) }
        claims += Claim.MoveQuality(
            category = assessment.quality.category,
            bestSan = assessment.quality.bestSan,
            playedWasBest = assessment.quality.bestMove == assessment.move,
            lossCp = assessment.quality.lossCp,
            marks = listOf(MarkedSquare(assessment.quality.bestMove.from, SquareRole.MOVED), MarkedSquare(assessment.quality.bestMove.to, SquareRole.MOVED)),
            continuation = continuation(parent, listOf(assessment.quality.bestMove)),
            decided = assessment.quality.isDecided,
            played = assessment.move,
            reply = strongReply?.reply?.takeIf { Replies.isMet(parent.current, assessment.move, assessment.quality.bestMove, it) },
            // In a king and pawn ending the principle says for certain what the move did to the result.
            swing = if (assessment.principle in RESULTS || after.outcome() != null) null else swing(assessment.quality),
        )
        strongReply?.let { claims += it }
        assessment.principle?.let { principle ->
            val pieces = after.current
            val squares = Principles.pieces(principle, parent.current, assessment.move)
            claims += Claim.PrincipleMissed(
                principle, assessment.quality.bestMove, squares.map { it to pieces.pieceAt(it)!!.type },
                marks = squares.map { MarkedSquare(it, SquareRole.TARGET) },
            )
        }

        planClaims(parent, after, assessment, prior, priorPlan)?.let { claims += it }

        assessment.betterDefense?.let { defense ->
            claims += Claim.BetterDefense(defense.san, listOf(MarkedSquare(defense.move.from, SquareRole.MOVED), MarkedSquare(defense.move.to, SquareRole.MOVED)))
        }

        // Revealed plans that ended because of this move are narrated as transitions (R7).
        closedEpisodes.filter { it.episodeId == priorPlan?.episodeId }.forEach { episode ->
            claims += Claim.PlanTransitionClaim(episode.family, episode.current.targetSquare, episode.current.reason)
        }
        return claims
    }

    /** A move that should have won and drew at once. The engine sees the draw, so its score for the move is zero. */
    private fun wasWinning(quality: QualityAssessment): Boolean =
        quality.category >= QualityCategory.MISTAKE && ScoreMath.clampedCp(quality.bestScore) >= WINNING_CP

    /**
     * What a drawing [move] did: threw a win away, or saved a game in which
     * the player was a piece or more behind. Null when the draw is nothing
     * special, or no draw at all.
     */
    internal fun givesDraw(parent: Game, move: Move, better: Move, wasWinning: Boolean): Claim.GivesDraw? {
        val before = parent.current
        val side = before.sideToMove
        val after = parent.play(move)
        val outcome = after.outcome()?.takeIf { it.winner == null } ?: return null
        val isBehind = after.current.material(side.opposite) - after.current.material(side) >= PieceType.KNIGHT.value
        if (!wasWinning && !isBehind) return null

        val king = after.current.kingSquare(side.opposite)
        val isStalemate = outcome.reason == OutcomeReason.STALEMATE
        // Whatever could move before and cannot now was stopped by this move.
        val last = if (isStalemate) before.passTurn()?.legalMoves().orEmpty() else emptyList()
        val squares = last.map { it.to }.takeIf { last.all { move -> move.from == king } }.orEmpty()
        val alternative = parent.play(better)
        return Claim.GivesDraw(
            reason = outcome.reason,
            wasWinning = wasWinning,
            lastSquares = squares,
            better = before.san(better).takeIf { wasWinning && better != move && alternative.outcome() == null },
            marks = listOf(MarkedSquare(move.to, SquareRole.MOVED)) +
                if (isStalemate) listOf(MarkedSquare(king, SquareRole.TARGET)) + squares.map { MarkedSquare(it, SquareRole.THREAT) } else emptyList(),
            continuation = continuation(parent, listOf(move)),
        )
    }

    /** Clear cases only: the bands between a won game and an even one stay unnamed. */
    private fun swing(quality: QualityAssessment): Swing? {
        val best = ScoreMath.clampedCp(quality.bestScore)
        val played = ScoreMath.clampedCp(quality.playedScore)
        return when {
            best >= WINNING_CP && played <= -WINNING_CP -> Swing.WIN_TO_LOSS
            best >= WINNING_CP && played in -EVEN_CP..EVEN_CP -> Swing.WIN_TO_EVEN
            best in -EVEN_CP..EVEN_CP && played <= -WINNING_CP -> Swing.EVEN_TO_LOSS
            else -> null
        }
    }

    /** Principles that already say what became of the result. */
    private val RESULTS = setOf(Principle.PUSHES_PAWN_TOO_SOON, Principle.MISSES_THE_RACE, Principle.LETS_PAWN_BE_STOPPED, Principle.LETS_PAWN_THROUGH)
    private const val WINNING_CP = 300
    private const val EVEN_CP = 60

    /** The [reply] to the last move of [after], or null when it does nothing worth telling. */
    private fun strongReply(parent: Game, after: Game, reply: Reply): Claim.StrongReply? {
        val move = after.moves.last()
        val strike = reply.line.first()
        val takesBack = recaptures(parent, move, strike)
        val cause = Reasons.cause(parent.current, move, reply)
        if (reply.effect == ReplyEffect.PLAIN && cause == null && !isTelling(MoveEffect(after.current, strike), takesBack)) return null
        return Claim.StrongReply(
            reply = reply,
            marks = listOf(MarkedSquare(strike.from, SquareRole.ATTACKER), MarkedSquare(strike.to, SquareRole.THREAT)) +
                listOf(reply.square).filter { it != strike.to }.map { MarkedSquare(it, SquareRole.TARGET) },
            continuation = continuation(after, reply.line),
            cause = cause,
            takesBack = takesBack,
        )
    }

    /** Review-only claims: every deliberate concession, disclosed after the game (Section 9.3). */
    fun concessions(game: Game, decisions: List<DecisionRecord>): List<Claim> = decisions
        .filter { it.selectionBasis == SelectionBasis.DIFFICULTY_CONCESSION }
        .mapNotNull { decision ->
            val position = game.positions.getOrNull(decision.ply) ?: return@mapNotNull null
            Claim.Concession(decision.ply, position.fullmoveNumber, decision.san, decision.candidates.firstOrNull()?.san ?: decision.san)
        }

    private fun tacticClaim(parent: Game, after: Game, assessment: MoveAssessment, finding: TacticalFinding): Claim? = when (finding) {
        is TacticalFinding.AllowsMateInOne -> Claim.AllowsMate(
            mateSan = finding.mateSan,
            matingPiece = finding.matingPiece,
            supporters = finding.supporters.mapNotNull { square -> after.current.pieceAt(square)?.let { square to it.type } },
            marks = listOf(MarkedSquare(finding.mateMove.from, SquareRole.ATTACKER), MarkedSquare(finding.mateMove.to, SquareRole.TARGET)) +
                finding.supporters.map { MarkedSquare(it, SquareRole.ATTACKER) },
            continuation = continuation(after, listOf(finding.mateMove)),
            reason = finding.reason,
            unavoidable = finding.unavoidable,
        )

        is TacticalFinding.AllowsForcedMate -> finding.line.drop(1).takeIf { it.isNotEmpty() }?.let { reply ->
            Claim.AllowsForcedMate(
                mateIn = finding.mateIn,
                marks = listOf(MarkedSquare(reply.first().from, SquareRole.ATTACKER), MarkedSquare(reply.first().to, SquareRole.TARGET)),
                continuation = continuation(after, reply),
                reason = finding.reason,
            )
        }

        is TacticalFinding.AllowsTactic -> Claim.AllowsTactic(
            reason = finding.reason,
            marks = tacticMarks(finding.reason.tactic),
            continuation = continuation(after, finding.reason.tactic.line),
        )

        is TacticalFinding.PlaysTactic -> Claim.PlaysTactic(
            tactic = finding.tactic,
            marks = tacticMarks(finding.tactic),
            continuation = continuation(parent, finding.tactic.line),
        )

        is TacticalFinding.LeavesPieceExposed -> Claim.ExposesPiece(
            piece = finding.piece.type,
            square = finding.square,
            undefended = finding.undefended,
            captureSan = finding.captureSan,
            marks = listOf(MarkedSquare(finding.square, SquareRole.TARGET), MarkedSquare(finding.capture.from, SquareRole.ATTACKER)),
            continuation = continuation(after, listOf(finding.capture)),
            alreadyExposed = finding.alreadyExposed,
            defense = finding.recaptureLine.takeIf { it.isNotEmpty() }?.let { continuation(parent, it) },
            reason = finding.reason,
        )

        is TacticalFinding.MissedWin -> Claim.MissedWin(
            san = finding.san,
            mate = finding.mate,
            captured = finding.captured?.type,
            marks = listOf(MarkedSquare(finding.move.from, SquareRole.MOVED), MarkedSquare(finding.move.to, SquareRole.TARGET)),
            continuation = continuation(parent, finding.line.ifEmpty { listOf(finding.move) }),
            tactic = finding.tactic,
            takesBack = takesBack(parent, finding.move),
        )

        is TacticalFinding.WinsMaterial -> Claim.WinsMaterial(finding.captured.type, finding.square, listOf(MarkedSquare(finding.square, SquareRole.TARGET)))

        is TacticalFinding.StopsMateThreat -> Claim.StopsMateThreat(
            threatSan = finding.threatSan,
            marks = listOf(MarkedSquare(finding.threat.to, SquareRole.THREAT), MarkedSquare(assessment.move.to, SquareRole.DEFENDER)),
        )

        is TacticalFinding.OpponentOversight -> Claim.OpponentOversight(listOf(MarkedSquare(assessment.move.to, SquareRole.MOVED)))

        is TacticalFinding.DeliversMate -> null // covered by GameOver
    }

    /**
     * The opponent's recorded intention and the move's effect on it. The
     * intention comes only from the frozen decision record, never from the
     * current board, so it cannot be invented after the fact (Section 10.5).
     */
    private fun planClaims(
        parent: Game,
        after: Game,
        assessment: MoveAssessment,
        prior: DecisionRecord?,
        priorPlan: PlanInstance?,
    ): List<Claim>? {
        val impact = assessment.planImpact ?: return null
        val decision = prior ?: return null
        val plan = priorPlan ?: return null
        if (plan.status != PlanStatus.ACTIVE) return null

        // Nothing to say about a plan the move did not touch in a supported way.
        val material = impact.impacts.any { it != ImpactKind.NO_SUPPORTED_MATERIAL_EFFECT && it != ImpactKind.UNKNOWN }
        if (!material) return null

        val target = impact.targetSquare
        val action = plan.current.action
        val revealed = Claim.PlanRevealed(
            family = plan.family,
            target = target,
            targetPiece = plan.target.pieceType,
            episodeId = plan.episodeId,
            decisionId = decision.id,
            intendedSan = impact.threatSan,
            intendedSubgoal = impact.threat?.subgoal,
            planWasReason = decision.planIsReason,
            recordedAtPly = decision.ply,
            marks = listOfNotNull(
                MarkedSquare(target, SquareRole.TARGET),
                action?.let { MarkedSquare(it.move.to, SquareRole.ATTACKER) },
            ) + attackersOf(parent, target, decision.side),
        )

        val followUp = impact.played.action
        val effect = Claim.PlanImpact(
            family = plan.family,
            target = target,
            impacts = impact.impacts,
            threatSan = impact.threatSan,
            followUpSan = impact.played.actionSan,
            followUpSubgoal = followUp?.subgoal,
            anticipated = impact.anticipated,
            marks = listOfNotNull(
                MarkedSquare(target, SquareRole.TARGET),
                MarkedSquare(assessment.move.to, SquareRole.MOVED),
                followUp?.let { MarkedSquare(it.move.to, SquareRole.THREAT) },
            ),
            continuation = followUp?.let { continuation(after, listOf(it.move)) },
        )
        return listOf(revealed, effect)
    }

    /** A plain recapture was to be expected, and a reply that changes nothing says nothing about the move. */
    private fun isTelling(reply: MoveEffect, takesBack: Boolean): Boolean = when {
        takesBack -> reply.changesMore && reply.stays
        else -> reply.changesMore || reply.captured != null || reply.move.promotion != null || reply.before.isCastling(reply.move)
    }

    /** [move] takes what has just captured something. */
    internal fun takesBack(game: Game, move: Move): Boolean =
        game.moves.lastOrNull()?.let { it.to == move.to && game.positions[game.ply - 1].isCapture(it) } == true

    private fun recaptures(before: Game, move: Move, reply: Move) = before.current.isCapture(move) && reply.to == move.to

    /** The first move of the tactic and what it is after. */
    internal fun tacticMarks(tactic: Tactic): List<MarkedSquare> {
        val strike = tactic.line.first()
        return listOf(MarkedSquare(strike.from, SquareRole.ATTACKER), MarkedSquare(strike.to, SquareRole.THREAT)) +
            tactic.targets.filter { it != strike.to }.map { MarkedSquare(it, SquareRole.TARGET) }
    }

    private fun attackersOf(game: Game, target: Square, side: Side): List<MarkedSquare> =
        Facts.effectiveAttackers(game.current, target, side).map { MarkedSquare(it, SquareRole.ATTACKER) }

    /** A continuation from the end of [game], with SAN computed by replaying it. */
    fun continuation(game: Game, moves: List<Move>): Continuation {
        var position = game.current
        val sans = moves.map { move ->
            val san = position.san(move)
            position = position.play(move)
            san
        }
        return Continuation(game.ply, game.current.fen(), moves, sans)
    }

    /** Claims considered serious enough to state first and plainly (Section 4.3). */
    fun isSerious(claim: Claim): Boolean = when (claim) {
        is Claim.AllowsMate, is Claim.AllowsForcedMate, is Claim.ExposesPiece, is Claim.AllowsTactic -> true
        is Claim.GivesDraw -> claim.wasWinning
        is Claim.MoveQuality -> claim.category >= QualityCategory.MISTAKE
        is Claim.MissedWin -> true
        else -> false
    }
}
