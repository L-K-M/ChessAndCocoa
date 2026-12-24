// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.teach

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.coach.assess.Confidence
import ch.lkmc.chessandcocoa.coach.assess.MoveAssessment
import ch.lkmc.chessandcocoa.coach.assess.QualityCategory
import ch.lkmc.chessandcocoa.coach.evidence.Claim
import ch.lkmc.chessandcocoa.coach.evidence.Flaw
import ch.lkmc.chessandcocoa.coach.game.GameRecord
import ch.lkmc.chessandcocoa.coach.render.Renderer
import ch.lkmc.chessandcocoa.coach.render.advice
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray

/**
 * A mistake to improve on: from one of the player's own games, kept to be
 * tried again on a later day, or one of the [NewPositions]. It holds the game
 * up to that decision, so castling rights, repeated positions and my last
 * move are what they were.
 */
@Serializable
data class PracticeCard(
    val gameId: String,
    val initialFen: String,
    val moves: List<Move>,
    val side: Side,
    /** The move to improve on. */
    val played: Move,
    val category: QualityCategory,
    val habit: Habit,
    /** What was wrong with [played], so that a better move can say what it does about it. */
    val flaw: Flaw = Flaw(),
    /** Solved this many times in a row, at the first try, without help and on a day it was due. */
    val solved: Int = 0,
    val dueAtMillis: Long,
    /** The player made this mistake; otherwise somebody else did. */
    val isOwn: Boolean = true,
) {
    val advice: String get() = Renderer.advice(habit)

    /** The same position of the same game, whatever has happened to the card since. */
    fun isSamePosition(other: PracticeCard) = gameId == other.gameId && moves == other.moves
}

/** How another try went. */
enum class PracticeResult {
    /** As good as the best move, or nearly. */
    SOLVED,

    /** Better than the move in the game, but there is a stronger one. */
    BETTER,

    /** The move from the game again. */
    REPEATED,
    MISSED,
}

/**
 * Which mistakes to keep, when each comes up again, and how a new try is
 * judged. Trying a position again after a day, and then after longer and
 * longer pauses, is what makes it stick. Only a first try without help on a
 * day the position was due counts as solved (concept Section 15.3).
 */
object Practice {

    /**
     * The mistakes in [record] most worth another try: the worst first, and
     * different habits before the same one twice. A move that was taken back
     * was a mistake all the same.
     */
    fun cards(record: GameRecord, nowMillis: Long): List<PracticeCard> {
        val ranked = lines(record)
            .flatMap { line -> line.assessments.map { line to it } }
            .sortedWith(
                compareByDescending<Pair<GameRecord, MoveAssessment>> { (_, assessment) -> assessment.quality.category }
                    .thenByDescending { (_, assessment) -> assessment.quality.lossCp ?: Int.MAX_VALUE },
            )
            .mapNotNull { (line, assessment) -> card(line, assessment, nowMillis) }
            .distinctBy { it.moves }
        return (ranked.distinctBy { it.habit } + ranked).distinct().take(CARDS_PER_GAME)
    }

    /** A card for the decision at [ply], or null when the move there was no clear mistake. */
    fun card(record: GameRecord, ply: Int, nowMillis: Long): PracticeCard? =
        record.assessments.firstOrNull { it.ply == ply }?.let { card(record, it, nowMillis) }

    /**
     * The live line, then every one given up by a takeback, each as a record
     * of its own. A takeback leaves the moves before it as they were, so the
     * lines can be put together again from the last one back to the first.
     */
    private fun lines(record: GameRecord): List<GameRecord> =
        record.abandoned.asReversed().runningFold(record) { later, branch ->
            later.copy(
                moves = later.moves.take(branch.fromPly) + branch.moves,
                decisions = branch.decisions,
                assessments = branch.assessments,
            )
        }

    private fun card(record: GameRecord, assessment: MoveAssessment, nowMillis: Long): PracticeCard? {
        if (!isClearMistake(assessment)) return null
        val event = Reviews.explain(record, assessment)?.takeIf { isWorthAnotherTry(assessment, it) } ?: return null
        return PracticeCard(
            gameId = record.gameId,
            initialFen = record.initialFen,
            moves = record.moves.take(assessment.ply),
            side = assessment.side,
            played = assessment.move,
            category = assessment.quality.category,
            habit = event.habit!!,
            flaw = Flaw.of(event.claims),
            dueAtMillis = nowMillis + pause(0),
        )
    }

    /** There must be something to find, and something to learn from it: [event] explains [assessment]. */
    internal fun isWorthAnotherTry(assessment: MoveAssessment, event: TeachingEvent): Boolean =
        isClearMistake(assessment) && event.tone == Tone.SERIOUS && event.habit != null

    /** A search that contradicts itself is no ground to stand on, and a decided game teaches little. */
    private fun isClearMistake(assessment: MoveAssessment): Boolean = with(assessment.quality) {
        category >= QualityCategory.MISTAKE && confidence == Confidence.FULL && !isDecided
    }

    /** What is due at [nowMillis], longest overdue first, in a helping that does not feel like homework. */
    fun due(cards: List<PracticeCard>, nowMillis: Long): List<PracticeCard> =
        cards.filter { it.dueAtMillis <= nowMillis }.sortedBy { it.dueAtMillis }.take(CARDS_PER_SITTING)

    /** [cards] with the mistakes of [record] that are not among them yet; the oldest make room when there are too many. */
    fun keep(cards: List<PracticeCard>, record: GameRecord, nowMillis: Long): List<PracticeCard> {
        val known = cards.filter { it.gameId == record.gameId }
        val fresh = cards(record, nowMillis).filter { new -> known.none(new::isSamePosition) }
        return (cards + fresh.take((CARDS_PER_GAME - known.size).coerceAtLeast(0))).takeLast(MAX_CARDS)
    }

    /**
     * [cards] after the first try at [card]. Trying it before it is due is
     * welcome but proves nothing about remembering, so nothing changes. A
     * card solved after the longest pause is done.
     */
    fun answered(cards: List<PracticeCard>, card: PracticeCard, solvedAlone: Boolean, nowMillis: Long): List<PracticeCard> = cards.mapNotNull {
        if (!it.isSamePosition(card) || it.dueAtMillis > nowMillis) return@mapNotNull it
        val solved = if (solvedAlone) it.solved + 1 else 0
        if (solved >= PAUSE_DAYS.size) null else it.copy(solved = solved, dueAtMillis = nowMillis + pause(solved))
    }

    fun encode(cards: List<PracticeCard>): String = JSON.encodeToString(ListSerializer(PracticeCard.serializer()), cards)

    /** Reads what [encode] wrote, one card at a time: a damaged one is left out and the others stay. */
    fun decode(text: String): List<PracticeCard> = runCatching { JSON.parseToJsonElement(text).jsonArray }.getOrDefault(emptyList())
        .mapNotNull { element -> runCatching { JSON.decodeFromJsonElement(PracticeCard.serializer(), element) }.getOrNull() }
        .filter(::isPlayable)

    private fun isPlayable(card: PracticeCard): Boolean = runCatching {
        val game = Game.fromMoves(card.initialFen, card.moves)
        card.solved in PAUSE_DAYS.indices && game.outcome() == null &&
            game.current.sideToMove == card.side && game.current.isLegal(card.played)
    }.getOrDefault(false)

    internal fun result(card: PracticeCard, assessment: MoveAssessment): PracticeResult = when {
        assessment.quality.category <= QualityCategory.GOOD -> PracticeResult.SOLVED
        assessment.move == card.played -> PracticeResult.REPEATED
        assessment.quality.category < card.category -> PracticeResult.BETTER
        else -> PracticeResult.MISSED
    }

    /** [claim] without the stronger move, which the player is still looking for; null when that was all it said. */
    internal fun withoutAnswer(claim: Claim): Claim? = when (claim) {
        is Claim.MoveQuality, is Claim.MissedWin, is Claim.BetterDefense -> null
        is Claim.ExposesPiece -> claim.copy(defense = null, reason = claim.reason?.copy(remedy = null))
        is Claim.AllowsTactic -> claim.copy(reason = claim.reason.copy(remedy = null))
        is Claim.AllowsMate -> claim.copy(reason = claim.reason?.copy(remedy = null))
        is Claim.AllowsForcedMate -> claim.copy(reason = claim.reason?.copy(remedy = null))
        is Claim.GivesDraw -> claim.copy(better = null)
        else -> claim
    }

    /** A little less than whole days, so that practising at the same hour every day works. */
    private fun pause(solved: Int): Long = PAUSE_DAYS[solved] * DAY_MILLIS - SLACK_MILLIS

    private val JSON = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val PAUSE_DAYS = listOf(1L, 3L, 7L, 21L)
    private const val DAY_MILLIS = 24 * 60 * 60 * 1000L
    private const val SLACK_MILLIS = 6 * 60 * 60 * 1000L
    private const val CARDS_PER_GAME = 3
    private const val CARDS_PER_SITTING = 5
    private const val MAX_CARDS = 60
}
