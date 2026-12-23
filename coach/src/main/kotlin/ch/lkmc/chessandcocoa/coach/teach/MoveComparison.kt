// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.teach

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.coach.assess.Confidence
import ch.lkmc.chessandcocoa.coach.assess.MoveAssessor
import ch.lkmc.chessandcocoa.coach.assess.TacticalFinding
import ch.lkmc.chessandcocoa.coach.evidence.ClaimVerifier
import ch.lkmc.chessandcocoa.coach.evidence.Continuation
import ch.lkmc.chessandcocoa.coach.game.GameRecord
import ch.lkmc.chessandcocoa.coach.render.Renderer
import ch.lkmc.chessandcocoa.coach.render.annotate
import kotlinx.serialization.Serializable

@Serializable
data class MoveExample(val line: Continuation, val annotations: List<String>)

/** The actual exchange comes first. A matching choice needs no hypothetical branch. */
data class MoveComparison(
    val played: MoveExample,
    val alternative: MoveExample?,
    val similarScores: Boolean = false,
) {
    val lines get() = listOfNotNull(played, alternative)
    val choice: Move get() = (alternative ?: played).line.moves.first()
    val playedSan get() = played.line.sans.first()
    val choiceSan get() = (alternative ?: played).line.sans.first()

    /** A note on the same, weaker move already names both moves, so it can offer the comparison itself. */
    fun belongsTo(event: TeachingEvent): Boolean =
        alternative != null && !similarScores && event.ply == played.line.fromPly + 1
}

/** [game] has the player to move. */
internal fun example(game: Game, moves: List<String>): MoveExample? {
    val line = ClaimVerifier.example(game, moves) ?: return null
    var position = game.current
    val notes = line.moves.mapIndexed { index, move ->
        val change = ClaimVerifier.effect(position, move) ?: return null
        position = change.after
        Renderer.annotate(change, line.sans[index], coach = game.current.sideToMove.opposite)
    }
    return MoveExample(line, notes)
}

internal fun lastComparison(record: GameRecord): MoveComparison? {
    val assessment = record.assessments.lastOrNull() ?: return null
    val ply = assessment.ply
    if (ply < 0 || record.ply - ply !in 1..2 || record.moves[ply] != assessment.move) return null
    val before = record.game.truncate(ply)
    if (before.current.sideToMove != record.humanSide || assessment.side != record.humanSide) return null
    val best = assessment.quality.bestMove
    if (assessment.quality.confidence != Confidence.FULL || assessment.coachLine.firstOrNull() != best.uci) return null

    val played = example(before, record.moves.drop(ply).map { it.uci }) ?: return null
    if (assessment.move == best) return MoveComparison(played, null)

    // Prefer the concrete answer to the same capture over an unrelated engine reply.
    val defense = assessment.tactics.filterIsInstance<TacticalFinding.LeavesPieceExposed>()
        .firstOrNull { it.recaptureLine.firstOrNull() == best }?.recaptureLine
    val alternative = example(before, defense?.map { it.uci } ?: assessment.coachLine) ?: return null
    val close = assessment.quality.lossCp?.let { it in 0..MoveAssessor.GOOD_CP } == true
    return MoveComparison(played, alternative, similarScores = close)
}
