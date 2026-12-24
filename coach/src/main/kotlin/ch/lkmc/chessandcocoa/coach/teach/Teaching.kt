// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.teach

import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.coach.assess.ImpactKind
import ch.lkmc.chessandcocoa.coach.assess.QualityCategory
import ch.lkmc.chessandcocoa.coach.evidence.Claim
import ch.lkmc.chessandcocoa.coach.evidence.Continuation
import ch.lkmc.chessandcocoa.coach.evidence.Disclosure
import ch.lkmc.chessandcocoa.coach.evidence.MarkedSquare
import ch.lkmc.chessandcocoa.coach.render.NumberDetail
import ch.lkmc.chessandcocoa.coach.render.Renderer
import ch.lkmc.chessandcocoa.coach.render.advice
import ch.lkmc.chessandcocoa.coach.render.idea
import ch.lkmc.chessandcocoa.coach.tactics.ReplyEffect
import kotlinx.serialization.Serializable

/** How much the coach says (Section 4.3). Never changes the analysis behind it. */
@Serializable
enum class CommentaryLevel { QUIET, NORMAL, DETAILED }

/** Which physical side the board sits on where it lays out beside the coaching. */
@Serializable
enum class BoardSide { LEFT, RIGHT }

/** When the opponent's intentions are revealed (Section 4.2). */
@Serializable
enum class DisclosureSetting {
    /** Default: reveal the part of the intention the player's move touched, after the move. */
    AFTER_CHOICE,

    /** Never reveal intentions during play; only in the review. */
    REVIEW_ONLY,

    /** Opt-in help: show the recorded aim with the opponent's move, before the reply. */
    WITH_MOVE,
}

/**
 * Experience preferences (Section 11.1), deliberately separate from opponent
 * difficulty and analyst configuration: changing them can never weaken play
 * or checking.
 */
@Serializable
data class ExperiencePreferences(
    val commentary: CommentaryLevel = CommentaryLevel.NORMAL,
    val disclosure: DisclosureSetting = DisclosureSetting.AFTER_CHOICE,
    val showNumbers: Boolean = false,
    val showCoordinates: Boolean = true,
    /** A plainer, higher-contrast board for readability (Section 4.5). */
    val highContrastBoard: Boolean = false,
    /** Where the board sits beside the coaching, in landscape and wide windows. */
    val boardSide: BoardSide = BoardSide.LEFT,
    /** Keep positions where the player went wrong, to be tried again on a later day (concept Section 15.3). */
    val keepPractice: Boolean = true,
    val schemaVersion: Int = SCHEMA_VERSION,
) {
    companion object {
        const val SCHEMA_VERSION = 1
    }
}

/** An idea with a usual [name]. The [meaning] is for a player who asks what the word stands for (concept Section 4.6). */
@Serializable
data class Idea(val name: String, val meaning: String?)

@Serializable
enum class Tone { CALM, SERIOUS, ENCOURAGING }

/** One rendered teaching moment, tied to the game revision it describes (R11). */
@Serializable
data class TeachingEvent(
    val id: String,
    /** Game ply after the move this event explains. */
    val ply: Int,
    val revision: Int,
    val tone: Tone,
    /** The move the event is about, e.g. "3. Qf3" or "3... Nf6". */
    val moveLabel: String,
    val brief: String,
    val expanded: List<String>,
    val marks: List<MarkedSquare>,
    /** Evidence to replay in "Show me why"; starts at its own game state. */
    val evidence: Continuation?,
    val claims: List<Claim>,
    /** A verified counterfactual to compare with the consequence of the played move. */
    val alternative: Continuation? = null,
    /** What to do differently next time, when the move was a mistake with a cure. */
    val habit: Habit? = null,
) {
    /** The idea behind the main point, such as a fork. */
    val idea: Idea? get() = claims.firstOrNull()?.let(Renderer::idea)

    val nextTime: String? get() = habit?.let(Renderer::advice)
}

/** The latest opponent move's verified, recorded purpose, kept readable during the reply. */
data class OpponentIntent(val decisionId: String, val moveLabel: String, val text: String)

/**
 * Picks at most one primary teaching point per event (Section 4.3): serious
 * consequences first; plan impact is the main teaching moment otherwise and
 * becomes the expansion when there is a material loss.
 */
object TeachingPolicy {

    fun select(
        claims: List<Claim>,
        preferences: ExperiencePreferences,
        id: String,
        ply: Int,
        revision: Int,
        moveLabel: String = "",
    ): TeachingEvent? {
        val visible = claims.filter { visible(it, preferences) }
        val primary = visible.maxByOrNull { priority(it) } ?: return null
        if (!worthSaying(primary, visible, preferences.commentary)) return null

        val revealed = visible.filterIsInstance<Claim.PlanRevealed>().firstOrNull()

        // A plan impact is introduced by the recorded intention it refers to, a weaker move by what it allows.
        val lead = when (primary) {
            is Claim.PlanImpact -> revealed
            is Claim.MoveQuality -> visible.filter { shortcoming(it) > 0 }.maxByOrNull(::shortcoming)
            else -> null
        }

        // The better move only answers a reply that the note has brought up, and who is winning matters most when nothing fell.
        val numbers = if (preferences.showNumbers) NumberDetail.SHOWN else NumberDetail.HIDDEN
        fun text(claim: Claim) = Renderer.render(
            if (claim !is Claim.MoveQuality) claim
            else claim.copy(reply = claim.reply.takeIf { lead is Claim.StrongReply }, swing = claim.swing.takeIf { claim === primary }),
            numbers,
        )
        val brief = listOfNotNull(lead, primary).joinToString(" ", transform = ::text)

        val secondary = visible
            .filter { it !== primary && it !== lead }
            .filter { includeInExpansion(it, primary, visible, preferences) }
            .sortedByDescending { priority(it) }

        return TeachingEvent(
            id = id,
            ply = ply,
            revision = revision,
            tone = tone(primary),
            moveLabel = moveLabel,
            brief = brief,
            expanded = secondary.map(::text),
            marks = (if (primary is Claim.MoveQuality && lead != null) lead.marks else primary.marks + lead?.marks.orEmpty()).distinct(),
            evidence = (if (primary is Claim.MoveQuality) lead?.continuation else null)
                ?: primary.continuation ?: secondary.firstNotNullOfOrNull { it.continuation },
            claims = listOfNotNull(primary, lead.takeIf { primary is Claim.MoveQuality }) + secondary,
            alternative = (primary as? Claim.ExposesPiece)?.defense,
            habit = Habit.of(primary) ?: lead?.let { Habit.of(it) },
        )
    }

    /** Which fact best explains a weaker move that lost nothing at once. */
    private fun shortcoming(claim: Claim): Int = when (claim) {
        is Claim.StrongReply -> if (claim.reply.effect == ReplyEffect.PLAIN && claim.cause == null) 1 else 3
        is Claim.PrincipleMissed -> 2
        else -> 0
    }

    private fun visible(claim: Claim, preferences: ExperiencePreferences): Boolean = when (claim.disclosure) {
        Disclosure.NOW -> true
        Disclosure.AFTER_CHOICE -> preferences.disclosure != DisclosureSetting.REVIEW_ONLY
        Disclosure.REVIEW_ONLY -> false
    }

    /** Higher is more important. */
    fun priority(claim: Claim): Int = when (claim) {
        is Claim.GameOver, is Claim.GivesDraw -> 100
        is Claim.AllowsMate -> 90
        is Claim.AllowsForcedMate -> 85
        // A concrete loss or chance always comes before the note that a move was weaker.
        is Claim.AllowsTactic -> stakes(claim.reason.tactic.gain)
        is Claim.ExposesPiece -> stakes(claim.piece.value)
        // A checkmate many moves away comes after a piece that was just lost.
        is Claim.MissedWin -> if (!claim.mate) stakes(gain(claim)) else if (claim.isNear) 84 else 79
        // What it does about the old mistake comes first, but a win of its own beats a plain comparison.
        is Claim.ImprovesOn -> if (claim.reason?.remedy != null) 59 else if (claim.win != null) 57 else 41
        is Claim.PlaysTactic -> 58
        is Claim.PlanImpact -> 60
        is Claim.OpponentOversight -> 55
        is Claim.StopsMateThreat -> 50
        is Claim.WinsMaterial -> 45
        is Claim.MoveQuality -> when (claim.category) {
            QualityCategory.BLUNDER -> 75
            QualityCategory.MISTAKE -> 65
            // In a decided game this only leads when the player asked for every detail.
            QualityCategory.INACCURACY -> if (claim.decided) 38 else 40
            QualityCategory.GOOD -> 15
            QualityCategory.BEST -> 10
        }
        is Claim.PrincipleMissed -> 36
        is Claim.StrongReply -> 35
        is Claim.PlanTransitionClaim -> 30
        is Claim.BetterDefense -> 20
        is Claim.PlanRevealed -> 5
        is Claim.Concession -> 0
    }

    /** 80 for a pawn up to 83 for a queen: the bigger of two losses is the point to make. */
    private fun stakes(gain: Int): Int = 80 + (gain / PieceType.KNIGHT.value).coerceIn(0, 3)

    private fun gain(claim: Claim.MissedWin): Int = claim.tactic?.gain ?: claim.captured?.value ?: 0

    /** Selective feedback: routine moves get no comment unless the player asked for detail. */
    private fun worthSaying(primary: Claim, all: List<Claim>, level: CommentaryLevel): Boolean {
        val score = priority(primary)
        return when (level) {
            CommentaryLevel.QUIET -> score >= QUIET_THRESHOLD
            CommentaryLevel.NORMAL -> score >= NORMAL_THRESHOLD
            CommentaryLevel.DETAILED -> score >= DETAILED_THRESHOLD || all.any { it is Claim.PlanTransitionClaim }
        }
    }

    private fun includeInExpansion(claim: Claim, primary: Claim, all: List<Claim>, preferences: ExperiencePreferences): Boolean = when (claim) {
        // A routine quality note adds nothing under a more specific point, nor does naming the stronger move twice.
        is Claim.MoveQuality -> (claim.category >= QualityCategory.INACCURACY || primary is Claim.PlanImpact) &&
            all.none { it is Claim.MissedWin } && (preferences.showNumbers || !namesBetterMove(primary))
        // Next to a checkmate, a pawn is not worth the reader's attention, and neither is a distant mate next to a draw.
        is Claim.MissedWin -> when (primary) {
            is Claim.AllowsMate, is Claim.AllowsForcedMate -> gain(claim) >= PieceType.KNIGHT.value
            is Claim.GivesDraw -> claim.isNear
            else -> !claim.mate || claim.continuation.moves.size <= SECOND_LINE_MATE_PLIES
        }
        is Claim.PlanImpact -> claim.impacts.any { it != ImpactKind.NO_SUPPORTED_MATERIAL_EFFECT }
        // The tactic already says what it wins.
        is Claim.WinsMaterial -> primary !is Claim.PlaysTactic && (primary as? Claim.ImprovesOn)?.win == null
        // That a move is better is only news when nothing else is said about it, and a win needs to be told once.
        is Claim.ImprovesOn -> claim.isExplained && claim.win == null
        // The loss or chance already says what the reply does.
        is Claim.StrongReply, is Claim.PrincipleMissed -> primary is Claim.MoveQuality
        else -> true
    }

    /** The point already ends with what the stronger move would have done about it. */
    private fun namesBetterMove(claim: Claim): Boolean = when (claim) {
        is Claim.GivesDraw -> claim.better != null
        is Claim.ExposesPiece -> claim.defense != null || claim.reason?.remedy != null
        is Claim.AllowsTactic -> claim.reason.remedy != null
        is Claim.AllowsMate -> claim.reason?.remedy != null
        is Claim.AllowsForcedMate -> claim.reason?.remedy != null
        else -> false
    }

    private fun tone(primary: Claim): Tone = when (primary) {
        is Claim.AllowsMate, is Claim.AllowsForcedMate, is Claim.ExposesPiece, is Claim.AllowsTactic, is Claim.MissedWin -> Tone.SERIOUS
        is Claim.MoveQuality -> if (primary.category >= QualityCategory.MISTAKE) Tone.SERIOUS else Tone.CALM
        is Claim.WinsMaterial, is Claim.PlaysTactic, is Claim.StopsMateThreat, is Claim.OpponentOversight, is Claim.ImprovesOn -> Tone.ENCOURAGING
        is Claim.GivesDraw -> if (primary.wasWinning) Tone.SERIOUS else Tone.ENCOURAGING
        else -> Tone.CALM
    }

    /** Checkmate in five. Beyond that, "you had checkmate" is news about the engine. */
    private const val SECOND_LINE_MATE_PLIES = 9

    private const val QUIET_THRESHOLD = 75
    private const val NORMAL_THRESHOLD = 40
    private const val DETAILED_THRESHOLD = 10
}
