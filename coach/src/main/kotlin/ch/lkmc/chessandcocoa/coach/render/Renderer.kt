// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.render

import ch.lkmc.chessandcocoa.chess.OutcomeReason
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.coach.decide.ConsiderationOutcome
import ch.lkmc.chessandcocoa.coach.decide.DecisionRecord
import ch.lkmc.chessandcocoa.coach.decide.Obligation
import ch.lkmc.chessandcocoa.coach.decide.PlanConsideration
import ch.lkmc.chessandcocoa.coach.decide.SelectionBasis
import ch.lkmc.chessandcocoa.coach.assess.ImpactKind
import ch.lkmc.chessandcocoa.coach.assess.QualityCategory
import ch.lkmc.chessandcocoa.coach.evidence.Claim
import ch.lkmc.chessandcocoa.coach.evidence.ClaimVerifier
import ch.lkmc.chessandcocoa.coach.evidence.Swing
import ch.lkmc.chessandcocoa.coach.plan.PlanFamily
import ch.lkmc.chessandcocoa.coach.plan.PlanInstance
import ch.lkmc.chessandcocoa.coach.plan.Subgoal
import ch.lkmc.chessandcocoa.coach.plan.TransitionReason
import ch.lkmc.chessandcocoa.coach.tactics.Replies
import ch.lkmc.chessandcocoa.coach.tactics.ReplyEffect
import ch.lkmc.chessandcocoa.coach.tactics.ReplyFate

/** Whether numeric detail may appear (Section 4.4: off by default). */
enum class NumberDetail { HIDDEN, SHOWN }

/**
 * Deterministic English templates over typed claims (concept Section 12.2),
 * in the Chess & Cocoa voice (Section 4.6): warm, plain, concrete; ordinary
 * chess words; no praise for routine moves; serious consequences said plainly.
 * Wording never adds a participant, consequence or certainty the claim lacks.
 */
object Renderer {

    /**
     * Present-tense intent from a verified frozen decision, never from later
     * analysis. [turnedDown] is a plan the decision tested and rejected, as
     * `ClaimVerifier.turnedDownPlan` checked it.
     */
    fun intent(decision: DecisionRecord, turnedDown: PlanConsideration? = null): String {
        val plan = decision.plan
        if (plan != null) {
            val target = plan.current.targetSquare
            if (plan.current.action?.subgoal == Subgoal.STRIKE) return strike(plan, decision.planIsReason)
            val goal = when (plan.family) {
                PlanFamily.ATTACK_KING_SQUARE -> "build an attack on $target near your king"
                PlanFamily.WIN_WEAK_UNIT -> "try to win your ${name(plan.target.pieceType)} on $target"
                PlanFamily.PROMOTE_PASSED_PAWN -> "help my passed pawn toward promotion"
                PlanFamily.INVADE_OPEN_FILE -> "bring a rook through an open file toward your pawn on $target"
            }
            return if (decision.planIsReason) "I chose this move to $goal." else "This move also fits my plan to $goal."
        }

        // True of every legal move here, so a deliberate concession in check reads like any other reply.
        if (Obligation.FORCED_MOVE in decision.obligations) return "This was my only legal move."
        if (Obligation.IN_CHECK in decision.obligations) return "I need to get my king out of check."

        val reason = when (decision.selectionBasis) {
            SelectionBasis.IMMEDIATE_OBLIGATION -> "I am responding to a threat before pursuing a longer plan."
            SelectionBasis.TACTICAL_OPPORTUNITY -> "I chose a tactical opportunity rather than a longer plan."
            // Deliberate concessions are disclosed only in review, not disguised as plans: they share these words.
            else -> if (turnedDown != null) "This move is not part of a longer plan."
                else {
                    val change = ClaimVerifier.effect(Position.fromFen(decision.fen), decision.move)
                    val annotation = change?.let { " ${decision.san} ${effect(it, coach = decision.side)}." }.orEmpty()
                    "I didn’t choose a longer plan here.$annotation"
                }
        }
        // ClaimVerifier.turnedDownPlan gives no plan for forced moves or check, so every plan it gives is named here and counts as seen.
        return turnedDown?.let { "${setAside(it, decision)} $reason" } ?: reason
    }

    /** "I looked at a plan to win your pawn on e5, but you would have had a good answer to it." */
    private fun setAside(turnedDown: PlanConsideration, decision: DecisionRecord): String {
        val target = turnedDown.target
        val aim = when (turnedDown.family) {
            PlanFamily.ATTACK_KING_SQUARE -> "build an attack on $target near your king"
            PlanFamily.WIN_WEAK_UNIT -> "win your ${name(Position.fromFen(decision.fen).pieceAt(target)?.type)} on $target"
            PlanFamily.PROMOTE_PASSED_PAWN -> "help my passed pawn on $target toward promotion"
            PlanFamily.INVADE_OPEN_FILE -> "bring a rook through an open file toward your pawn on $target"
        }
        val reason = when (turnedDown.outcome) {
            ConsiderationOutcome.TOO_COSTLY -> "it would have cost too much here"
            ConsiderationOutcome.REFUTED -> "you would have had a good answer to it"
            else -> "I found no safe next step for it"
        }
        return "I looked at a plan to $aim, but $reason."
    }

    /**
     * A move that carries out the plan's last step says what it does, not
     * what it is still aiming for: "I chose this move to take your pawn on g3,
     * as my plan intended." `ClaimVerifier.verifyIntent` checks the capture,
     * strike or promotion on the board.
     */
    private fun strike(plan: PlanInstance, planIsReason: Boolean): String {
        val target = plan.current.targetSquare
        val (aim, does) = when (plan.family) {
            PlanFamily.WIN_WEAK_UNIT -> "take your ${name(plan.target.pieceType)} on $target" to "takes your ${name(plan.target.pieceType)} on $target"
            PlanFamily.INVADE_OPEN_FILE -> "take your pawn on $target" to "takes your pawn on $target"
            PlanFamily.ATTACK_KING_SQUARE -> "strike on $target, next to your king" to "strikes on $target, next to your king"
            PlanFamily.PROMOTE_PASSED_PAWN -> "promote my passed pawn" to "promotes my passed pawn"
        }
        return if (planIsReason) "I chose this move to $aim, as my plan intended." else "This move $does, which also fits my plan."
    }

    fun render(claim: Claim, numbers: NumberDetail = NumberDetail.HIDDEN): String = when (claim) {
        is Claim.GameOver -> gameOver(claim)
        is Claim.GivesDraw -> givesDraw(claim)
        is Claim.AllowsMate -> allowsMate(claim) + background(claim.reason, claim.continuation)
        is Claim.AllowsForcedMate -> forcedMate(claim) + background(claim.reason, claim.continuation)
        is Claim.AllowsTactic -> allowsTactic(claim)
        is Claim.PlaysTactic -> playsTactic(claim)
        is Claim.ExposesPiece -> exposes(claim)
        is Claim.MissedWin -> missedWin(claim)
        is Claim.StrongReply -> strongReply(claim)
        is Claim.PrincipleMissed -> principle(claim)
        is Claim.ImprovesOn -> improvesOn(claim)
        is Claim.WinsMaterial -> "You win my ${name(claim.captured)} on ${claim.square}."
        is Claim.StopsMateThreat -> "Your move stops ${claim.threatSan}, which would have been checkmate."
        is Claim.MoveQuality -> quality(claim, numbers)
        is Claim.PlanRevealed -> revealed(claim)
        is Claim.PlanImpact -> impact(claim)
        is Claim.BetterDefense -> "${claim.san} would also have dealt with my plan, without that cost."
        is Claim.OpponentOversight -> "I did not see that coming."
        is Claim.PlanTransitionClaim -> transition(claim)
        is Claim.Concession ->
            "On move ${claim.fullmoveNumber} I played ${claim.san} on purpose instead of the stronger ${claim.bestSan}, to keep the game gentle."
    }

    private fun gameOver(claim: Claim.GameOver): String = when (claim.reason) {
        OutcomeReason.CHECKMATE ->
            if (claim.winner == claim.humanSide) "Checkmate. You win this game."
            else "Checkmate. I win this game. You can look back over it, or take back moves and try another defense."
        OutcomeReason.RESIGNATION ->
            if (claim.winner == claim.humanSide) "I resign. You win this game." else "You resigned. I win this game."
        else -> outcome(claim.reason)
    }

    /** How a game was drawn. */
    internal fun outcome(draw: OutcomeReason): String = when (draw) {
        OutcomeReason.STALEMATE -> "Stalemate: the side to move has no legal move and is not in check, so the game is a draw."
        OutcomeReason.INSUFFICIENT_MATERIAL -> "Neither side has enough pieces left to checkmate, so the game is a draw."
        OutcomeReason.THREEFOLD_REPETITION -> "The same position has come up three times, so the game is a draw."
        OutcomeReason.FIFTY_MOVE_RULE -> "Fifty moves passed without a capture or a pawn move, so the game is a draw."
        OutcomeReason.CHECKMATE, OutcomeReason.RESIGNATION -> "The game is over."
    }

    private fun allowsMate(claim: Claim.AllowsMate): String {
        if (claim.unavoidable) return "I have checkmate next with ${claim.mateSan}. No move here would have prevented a checkmate."
        val base = "That ${still(claim.reason)}allows checkmate: ${claim.mateSan}."
        val support = claim.supporters.firstOrNull() ?: return base
        return "$base My ${name(claim.matingPiece.type)} would be protected by my ${name(support.second)} on ${support.first}."
    }

    /** A long line is there to play through, not to read. */
    private fun forcedMate(claim: Claim.AllowsForcedMate): String {
        val sans = claim.continuation.sans
        val line = if (sans.size <= READABLE_PLIES) ": ${sans.joinToString(" ")}" else ", starting with ${sans.first()}"
        return "That ${still(claim.reason)}allows a forced checkmate in ${claim.mateIn}$line."
    }

    private fun exposes(claim: Claim.ExposesPiece): String {
        val piece = "${name(claim.piece)} on ${claim.square}"
        val capture = "I can ${if (claim.undefended) "take" else "win"} it ${taking(claim.continuation)}."
        val consequence = claim.reason?.let { exposed(claim, it) } ?: when {
            claim.alreadyExposed -> "Your $piece was already in danger, and this move didn’t save it. $capture"
            claim.undefended -> "That move left your $piece undefended. $capture"
            else -> "That move left your $piece without enough defenders. $capture"
        }
        val defense = claim.defense?.sans
            ?: return listOfNotNull(consequence, claim.reason?.let { remedy(it, claim.continuation) }).joinToString(" ")
        return "$consequence ${defense[0]} would let you recapture: if I play ${defense[1]}, you could play ${defense[2]}."
    }

    private fun quality(claim: Claim.MoveQuality, numbers: NumberDetail): String {
        val detail = if (numbers == NumberDetail.SHOWN && claim.lossCp != null && claim.lossCp > 0) {
            " (about ${pawns(claim.lossCp)} by the engine's estimate)"
        } else {
            ""
        }
        val comparison = claim.continuation?.takeIf { claim.category != QualityCategory.BEST }?.let { line ->
            val move = line.moves.singleOrNull() ?: return@let null
            val before = Position.fromFen(line.startFen)
            val change = ClaimVerifier.effect(before, move)?.takeIf { before.san(move) == claim.bestSan } ?: return@let null
            val benefit = benefit(change, coach = before.sideToMove.opposite, claim.played?.let { ClaimVerifier.effect(before, it) })?.let { " It $it." }
            val met = claim.reply?.let { met(it, before, claim.played!!, move, Tense.HINDSIGHT) }?.let { " After it, $it." }
            // The note is about the reply, so what becomes of it comes first. A move that forces matters speaks for itself, and a check that is gone says least.
            val isForcing = change.captured != null || change.checkers.isNotEmpty() || change.mateThreat != null
            val isPlainCheck = claim.reply?.let { it.effect == ReplyEffect.PLAIN && Replies.fate(before, claim.played!!, move, it) == ReplyFate.HARMLESS } == true
            if (isForcing || isPlainCheck) benefit ?: met else met ?: benefit
        }.orEmpty()
        return when (claim.category) {
            QualityCategory.BEST -> if (claim.playedWasBest) "That is the move I would have chosen too." else "That is as strong as any move here."
            QualityCategory.GOOD -> "A sound move. ${claim.bestSan} was a little more precise$detail."
            QualityCategory.INACCURACY -> "${claim.bestSan} was stronger$detail."
            QualityCategory.MISTAKE -> "${claim.bestSan} was clearly stronger$detail."
            QualityCategory.BLUNDER -> "${claim.bestSan} was much stronger$detail."
        } + comparison + swing(claim)
    }

    /** "Much stronger" says nothing about what was at stake. */
    private fun swing(claim: Claim.MoveQuality): String = when (claim.swing.takeIf { claim.category >= QualityCategory.MISTAKE }) {
        Swing.WIN_TO_EVEN -> " You were winning, and now the game is about even."
        Swing.WIN_TO_LOSS -> " You were winning, and now I am."
        Swing.EVEN_TO_LOSS -> " The game was about even, and now I am winning."
        null -> ""
    }

    private fun revealed(claim: Claim.PlanRevealed): String {
        val aim = when (claim.family) {
            PlanFamily.ATTACK_KING_SQUARE -> "I was building an attack on ${claim.target}, a square only your king defended"
            PlanFamily.WIN_WEAK_UNIT -> "I was trying to win your ${name(claim.targetPiece)} on ${claim.target}"
            PlanFamily.PROMOTE_PASSED_PAWN -> "I was escorting my passed pawn on ${claim.target} toward promotion"
            PlanFamily.INVADE_OPEN_FILE -> "I was bringing a rook through an open file to win your pawn on ${claim.target}"
        }
        val step = claim.intendedSan?.let { " and was preparing $it" } ?: ""
        val role = if (claim.planWasReason) " That is why I played my last move." else " My last move also fit that idea."
        return "$aim$step.$role"
    }

    private fun impact(claim: Claim.PlanImpact): String {
        val parts = mutableListOf<String>()
        if (claim.anticipated) parts += "I had considered this reply."

        val impacts = claim.impacts.toSet()
        when {
            ImpactKind.ALLOWS in impacts ->
                parts += "Your move doesn't stop my plan against ${claim.target}." +
                    (claim.followUpSan?.let { " $it is now possible for me." } ?: "")
            ImpactKind.PREVENTS in impacts ->
                parts += "Your move stops my plan against ${claim.target}: I no longer have a good way to continue it."
            ImpactKind.DELAYS in impacts ->
                parts += (claim.threatSan?.let { "Your move stops $it for now." } ?: "Your move slows my plan down.") +
                    " I can still aim at ${claim.target}, but it takes more preparation" +
                    (claim.followUpSan?.let { ", for example with $it." } ?: ".")
            ImpactKind.ENABLES_OR_ACCELERATES in impacts ->
                parts += "Your move makes my plan easier" + (claim.followUpSan?.let { ": $it is now possible." } ?: ".")
        }
        if (ImpactKind.FORCES_ADAPTATION in impacts && ImpactKind.PREVENTS !in impacts) {
            parts += "I will need a different route toward ${claim.target}."
        }
        if (ImpactKind.REDUCES_BENEFIT in impacts) parts += "My plan still works, but it gains less now."
        if (ImpactKind.CREATES_URGENCY in impacts) parts += "You have also created a threat I need to deal with first."
        return parts.joinToString(" ")
    }

    private fun transition(claim: Claim.PlanTransitionClaim): String = when (claim.reason) {
        TransitionReason.GOAL_REACHED -> "My plan against ${claim.target} has worked."
        TransitionReason.TARGET_LOST, TransitionReason.DEPENDENCY_BROKEN ->
            "My plan against ${claim.target} no longer works, so I am dropping it."
        TransitionReason.STALLED -> "My plan against ${claim.target} is not getting anywhere, so I am letting it go."
        TransitionReason.OBLIGATION_TOOK_PRIORITY -> "I have something more urgent to handle before my plan against ${claim.target}."
        TransitionReason.BETTER_PLAN -> "I am switching to a more promising plan."
        else -> "I can't continue my plan against ${claim.target} without a cost, so I am setting it aside."
    }

    fun name(type: PieceType?): String = when (type) {
        PieceType.PAWN -> "pawn"
        PieceType.KNIGHT -> "knight"
        PieceType.BISHOP -> "bishop"
        PieceType.ROOK -> "rook"
        PieceType.QUEEN -> "queen"
        PieceType.KING -> "king"
        null -> "piece"
    }

    /** "12. Nf3" for White's move, "12... Nf6" for Black's, using the game's own move numbers. */
    fun moveLabel(fullmoveNumber: Int, whiteMoved: Boolean, san: String): String =
        if (whiteMoved) "$fullmoveNumber. $san" else "$fullmoveNumber... $san"

    internal const val READABLE_PLIES = 5

    private fun pawns(cp: Int): String {
        val tenths = (cp + 5) / 10
        val whole = tenths / 10
        val fraction = tenths % 10
        val unit = if (tenths == 10) "pawn" else "pawns"
        return "$whole.$fraction $unit"
    }
}
