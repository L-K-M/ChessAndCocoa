// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.teach

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.coach.analysis.GameSearch
import ch.lkmc.chessandcocoa.coach.analysis.ScoreMath
import ch.lkmc.chessandcocoa.coach.evidence.ClaimVerifier
import ch.lkmc.chessandcocoa.coach.evidence.Continuation
import ch.lkmc.chessandcocoa.coach.evidence.MarkedSquare
import ch.lkmc.chessandcocoa.coach.evidence.SquareRole
import ch.lkmc.chessandcocoa.coach.facts.Facts
import ch.lkmc.chessandcocoa.coach.plan.PlanInstance
import ch.lkmc.chessandcocoa.coach.plan.PlanTemplate
import ch.lkmc.chessandcocoa.coach.plan.PlanFamily
import ch.lkmc.chessandcocoa.coach.plan.Planner
import ch.lkmc.chessandcocoa.coach.render.Renderer
import ch.lkmc.chessandcocoa.coach.render.effect
import ch.lkmc.chessandcocoa.coach.render.idea
import ch.lkmc.chessandcocoa.coach.render.question
import ch.lkmc.chessandcocoa.engine.ScoreBound
import kotlinx.serialization.Serializable

/** Progressive hint levels (Section 4.2): each reveals more, and any hint marks the move as assisted. */
@Serializable
enum class HintLevel { THREAT, IDEA, MOVE }

@Serializable
data class Hint(
    val level: HintLevel,
    val text: String,
    val marks: List<MarkedSquare>,
    val suggestion: Move? = null,
    val examples: List<HintExample> = emptyList(),
    val includesPlan: Boolean = false,
)

@Serializable
data class HintExample(
    val line: Continuation,
    val annotations: List<String>,
)

/**
 * Voluntary, progressive hints. They read the recorded plan and the
 * analyst's view; they never change opponent strength (Section 4.4).
 */
object Hints {

    /**
     * [game] has the human to move; [plan] is the opponent's open episode,
     * [analysis] the analyst's root search of this position.
     */
    fun hint(game: Game, level: HintLevel, plan: PlanInstance?, analysis: GameSearch): Hint {
        if (level != HintLevel.THREAT) return candidates(game, level, analysis)
        // The opponent's last move may have settled its own plan, e.g. by taking the target:
        // the plan speaks only while it still stands on this board.
        val standing = plan?.takeIf { it.isOpen }?.let { Planner.revalidate(game, it) }?.takeIf { it.isOpen }
        return threat(game, standing)
    }

    private fun threat(game: Game, plan: PlanInstance?): Hint {
        val position = game.current
        val human = position.sideToMove
        val opponent = human.opposite

        if (Facts.mateInOneMoves(position).isNotEmpty()) {
            return Hint(HintLevel.THREAT, "You have mate in one. Which check leaves my king no escape?", emptyList())
        }

        if (position.isCheck()) {
            val checkers = position.attackers(position.kingSquare(human), opponent)
            return Hint(HintLevel.THREAT, Renderer.question(game), checkers.map { MarkedSquare(it, SquareRole.ATTACKER) })
        }
        val planHint = plan?.let { planHint(game, it) }
        val passed = position.passTurn()!!
        Facts.mateInOneMoves(passed).firstOrNull()?.let { mate ->
            val after = passed.play(mate)
            val supporter = after.attackers(mate.to, opponent).firstOrNull { after.pieceAt(it) == position.pieceAt(it) }
            val support = supporter?.let { " My ${Renderer.name(after.pieceAt(it)?.type)} on $it covers ${mate.to}." }.orEmpty()
            val marks = listOf(MarkedSquare(mate.from, SquareRole.ATTACKER), MarkedSquare(mate.to, SquareRole.THREAT)) +
                listOfNotNull(supporter?.let { MarkedSquare(it, SquareRole.ATTACKER) })
            val context = planHint?.let { " ${it.text}" }.orEmpty()
            return Hint(HintLevel.THREAT, "I threaten checkmate with ${passed.san(mate)}.$support$context", marks, includesPlan = planHint != null)
        }
        if (planHint != null) return planHint

        Facts.winningCaptures(position, opponent).firstOrNull()?.let { (capture, _) ->
            val piece = Renderer.name(passed.capturedPiece(capture)?.type)
            return Hint(
                HintLevel.THREAT,
                "My ${Renderer.name(passed.pieceAt(capture.from)?.type)} could take your $piece on ${capture.to} with ${passed.san(capture)}. Can you recapture?",
                listOf(MarkedSquare(capture.to, SquareRole.TARGET), MarkedSquare(capture.from, SquareRole.ATTACKER)),
            )
        }
        position.legalMoves().firstOrNull(position::givesCheck)?.let { check ->
            val piece = Renderer.name(position.pieceAt(check.from)?.type)
            return Hint(HintLevel.THREAT, "You can give check by moving your $piece on ${check.from}. How could I reply?", listOf(MarkedSquare(check.from, SquareRole.MOVED)))
        }
        val center = Facts.center.firstOrNull { target ->
            position.pieceAt(target)?.side == opponent && Facts.defenders(position, target).isEmpty()
        }
        if (center != null) {
            val piece = Renderer.name(position.pieceAt(center)?.type)
            return Hint(HintLevel.THREAT, "My $piece on $center has no defender. How could you attack it?", listOf(MarkedSquare(center, SquareRole.TARGET)))
        }
        return Hint(HintLevel.THREAT, "I see no mate in one for either side. ${Renderer.question(game)}", emptyList())
    }

    private fun planHint(game: Game, plan: PlanInstance): Hint {
        val position = game.current
        val opponent = position.sideToMove.opposite
        val target = PlanTemplate.of(plan.family).locate(game, plan) ?: plan.current.targetSquare
        val attackers = Facts.effectiveAttackers(position, target, opponent)
        val marks = listOf(MarkedSquare(target, SquareRole.TARGET)) + attackers.map { MarkedSquare(it, SquareRole.ATTACKER) }
        val text = when (plan.family) {
            PlanFamily.ATTACK_KING_SQUARE -> "Keep an eye on $target, next to your king: my pieces are aiming at it."
            PlanFamily.WIN_WEAK_UNIT -> "Keep an eye on your ${Renderer.name(position.pieceAt(target)?.type)} on $target: I am putting pressure on it."
            PlanFamily.PROMOTE_PASSED_PAWN -> "Watch my passed pawn on $target: none of your pawns can stop it, and it wants to promote."
            PlanFamily.INVADE_OPEN_FILE -> "Watch the open files: I am trying to bring a rook in to attack your pawn on $target."
        }
        return Hint(HintLevel.THREAT, text, marks, includesPlan = true)
    }

    private fun candidates(game: Game, level: HintLevel, analysis: GameSearch): Hint {
        fun unavailable() = Hint(level, "I don’t have a verified line here. ${Renderer.question(game)}", emptyList())
        if (analysis.game != game || !analysis.result.complete) return unavailable()
        // At the node limit Stockfish may report a bound for its final bestmove.
        // We can illustrate that legal line, but never promise equivalent scores.
        val best = analysis.result.best?.takeIf { it.move == analysis.result.bestMove } ?: return unavailable()
        val choices = analysis.result.lines.filter { line ->
            line.pv.firstOrNull() == line.move && (line == best ||
                line.bound == ScoreBound.EXACT && ScoreMath.withinWindow(line.score, best.score, COMPARISON_WINDOW_CP))
        }.distinctBy { it.move }.take(2)
        val examples = choices.mapNotNull { candidate ->
            val line = ClaimVerifier.example(game, candidate.pv) ?: return@mapNotNull null
            var position = game.current
            val notes = line.moves.mapIndexed { index, move ->
                val effect = ClaimVerifier.effect(position, move) ?: return@mapNotNull null
                position = effect.after
                val defense = if (index == 0 && Facts.threatenedMates(effect.before, effect.side.opposite).isNotEmpty() &&
                    Facts.mateInOneMoves(effect.after).isEmpty() && !effect.after.isCheckmate()
                ) " That stops the immediate mate." else ""
                "${line.sans[index]} ${Renderer.effect(effect)}.$defense"
            }
            HintExample(line, notes)
        }
        val example = examples.firstOrNull()?.takeIf { it.line.moves.first().uci == best.move } ?: return unavailable()
        val move = example.line.moves.first()
        val origin = MarkedSquare(move.from, SquareRole.MOVED)
        if (level == HintLevel.IDEA) {
            val change = ClaimVerifier.effect(game.current, move) ?: return unavailable()
            return Hint(level, Renderer.idea(change), listOf(origin))
        }
        return Hint(level, example.annotations.first(), listOf(origin, MarkedSquare(move.to, SquareRole.MOVED)), move, examples)
    }

    private const val COMPARISON_WINDOW_CP = 50
}
