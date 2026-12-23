// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.teach

import ch.lkmc.chessandcocoa.chess.GameOutcome
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.assess.MoveAssessment
import ch.lkmc.chessandcocoa.coach.evidence.Claim
import ch.lkmc.chessandcocoa.coach.evidence.ClaimBuilder
import ch.lkmc.chessandcocoa.coach.evidence.ClaimVerifier
import ch.lkmc.chessandcocoa.coach.game.GameRecord
import ch.lkmc.chessandcocoa.coach.plan.PlanFamily
import ch.lkmc.chessandcocoa.coach.plan.PlanInstance
import ch.lkmc.chessandcocoa.coach.plan.PlanStatus
import ch.lkmc.chessandcocoa.coach.plan.TransitionReason
import ch.lkmc.chessandcocoa.coach.render.Renderer
import ch.lkmc.chessandcocoa.coach.render.advice
import ch.lkmc.chessandcocoa.coach.render.cameUpIn
import kotlinx.serialization.Serializable

@Serializable
data class EpisodeSummary(
    val episodeId: String,
    val family: PlanFamily,
    val target: Square,
    val status: PlanStatus,
    val steps: List<String>,
)

@Serializable
data class ReviewMoment(
    val ply: Int,
    val san: String,
    val text: String,
    val tone: Tone,
    val label: String,
    val title: String? = null,
    /** A clear mistake with something to find, so the position is worth another try. */
    val canTryAgain: Boolean = false,
)

/** The [habit] that would have helped most in one game: [advice] for every turn, and the moves it came up in. */
@Serializable
data class Lesson(val habit: Habit, val advice: String, val evidence: String)

/** The short post-game review (Section 4.1): the lesson, a few plan episodes and key moments, spoilers allowed. */
@Serializable
data class GameReview(
    val outcome: GameOutcome?,
    val episodes: List<EpisodeSummary>,
    val moments: List<ReviewMoment>,
    val concessions: List<String>,
    val humanMoves: Int,
    val assistedMoves: Int,
    val lesson: Lesson? = null,
)

object Reviews {

    private const val MAX_MOMENTS = 5
    private const val MAX_EPISODES = 4

    private val PREFERENCES = ExperiencePreferences(commentary = CommentaryLevel.DETAILED, disclosure = DisclosureSetting.AFTER_CHOICE)

    /** Builds the review with full disclosure (Section 4.2 "Review"). */
    fun review(record: GameRecord): GameReview {
        val explained = record.assessments.mapNotNull { assessment -> explain(record, assessment)?.let { assessment to it } }

        // Key moments: the human moves whose primary point is serious or about a plan.
        val moments = explained.mapNotNull { (assessment, event) ->
            if (TeachingPolicy.priority(event.claims.first()) < MOMENT_PRIORITY) return@mapNotNull null
            assessment.ply to ReviewMoment(
                assessment.ply, assessment.san, event.brief, event.tone, event.moveLabel, event.title,
                canTryAgain = Practice.isWorthAnotherTry(assessment, event),
            )
        }
            .sortedByDescending { (_, moment) -> if (moment.tone == Tone.SERIOUS) 1 else 0 }
            .take(MAX_MOMENTS)
            .sortedBy { it.first }
            .map { it.second }

        val episodes = record.episodes
            .filter { it.actionsTaken > 0 }
            .takeLast(MAX_EPISODES)
            .map { summarize(record, it) }

        val concessions = ClaimBuilder.concessions(record.game, record.decisions).map { Renderer.render(it) }
        val humanMoves = record.assessments.size

        return GameReview(
            outcome = record.outcome,
            episodes = episodes,
            moments = moments,
            concessions = concessions,
            humanMoves = humanMoves,
            assistedMoves = record.assessments.count { it.assisted },
            lesson = lesson(explained.map { it.second }),
        )
    }

    /** What there is to say about one of the player's moves, with full disclosure; null when that is nothing. */
    internal fun explain(record: GameRecord, assessment: MoveAssessment): TeachingEvent? {
        val parent = record.game.truncate(assessment.ply)
        val prior = record.decisions.lastOrNull { it.ply == assessment.ply - 1 }
        // Saved assessments need the same evidence checks as live feedback.
        val claims = ClaimVerifier.verified(
            ClaimBuilder.forHumanMove(parent, assessment, prior, prior?.plan, emptyList()),
            parent.play(assessment.move),
        )
        val position = parent.current
        val label = Renderer.moveLabel(position.fullmoveNumber, position.sideToMove == Side.WHITE, assessment.san)
        return TeachingPolicy.select(claims, PREFERENCES, "review-${assessment.ply}", assessment.ply + 1, record.revision, label)
    }

    /** One clear mistake is enough for a lesson and so are two smaller ones with the same cure; a single small one is not. */
    private fun lesson(events: List<TeachingEvent>): Lesson? {
        fun weight(event: TeachingEvent) = if (event.tone == Tone.SERIOUS) LESSON_WEIGHT else 1
        val byHabit = events.filter { it.habit != null }.groupBy { it.habit!! }
        val (habit, same) = byHabit.maxByOrNull { (_, same) -> same.sumOf(::weight) } ?: return null
        if (same.sumOf(::weight) < LESSON_WEIGHT) return null
        return Lesson(habit, Renderer.advice(habit), Renderer.cameUpIn(same.map { it.moveLabel }))
    }

    private fun summarize(record: GameRecord, episode: PlanInstance): EpisodeSummary {
        val positions = record.game.positions
        val target = episode.current.targetSquare
        val steps = episode.revisions.mapNotNull { revision ->
            val position = positions.getOrNull(revision.ply) ?: return@mapNotNull null
            val move = "move ${position.fullmoveNumber}"
            val san = revision.action?.let { action -> position.takeIf { it.isLegal(action.move) }?.san(action.move) }
            when (revision.reason) {
                TransitionReason.PROPOSED -> null
                TransitionReason.ADOPTED -> "On $move I started a plan against $target" + (san?.let { " with $it." } ?: ".")
                TransitionReason.CONTINUED -> san?.let { "On $move I continued it with $it." }
                TransitionReason.ROUTE_CHANGED -> san?.let { "On $move I changed route: $it." }
                TransitionReason.RESUMED -> san?.let { "On $move I picked it up again with $it." }
                else -> Renderer.render(Claim.PlanTransitionClaim(episode.family, target, revision.reason)).let { "On $move: $it" }
            }
        }
        return EpisodeSummary(episode.episodeId, episode.family, target, episode.status, steps)
    }

    private const val MOMENT_PRIORITY = 40
    private const val LESSON_WEIGHT = 2
}
