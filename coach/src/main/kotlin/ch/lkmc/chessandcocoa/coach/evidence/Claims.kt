// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.evidence

import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.OutcomeReason
import ch.lkmc.chessandcocoa.chess.Piece
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.assess.ImpactKind
import ch.lkmc.chessandcocoa.coach.assess.QualityCategory
import ch.lkmc.chessandcocoa.coach.plan.PlanFamily
import ch.lkmc.chessandcocoa.coach.plan.Subgoal
import ch.lkmc.chessandcocoa.coach.plan.TransitionReason
import ch.lkmc.chessandcocoa.coach.tactics.Cause
import ch.lkmc.chessandcocoa.coach.tactics.Principle
import ch.lkmc.chessandcocoa.coach.tactics.Reason
import ch.lkmc.chessandcocoa.coach.tactics.Reply
import ch.lkmc.chessandcocoa.coach.tactics.Tactic
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Certainty classes (concept Section 12.1); wording strength must match them. */
@Serializable
enum class Certainty { RULE_VERIFIED, ANALYSIS_SUPPORTED, HEURISTIC, UNKNOWN }

/** When a claim may be shown (Section 4.2). */
@Serializable
enum class Disclosure {
    /** Feedback about a move already played. */
    NOW,

    /** Reveals the opponent's recorded intention; only after the human's choice touched it. */
    AFTER_CHOICE,

    /** Only in the post-game review. */
    REVIEW_ONLY,
}

/**
 * A legal continuation from an exact game state (R11): the game's history up
 * to [fromPly] plus [moves]. Board arrows and "show me why" replay this one
 * object, so text and visuals cannot drift apart (Section 12.1).
 */
@Serializable
data class Continuation(
    val fromPly: Int,
    val startFen: String,
    val moves: List<Move>,
    val sans: List<String>,
)

/** A square's role in a claim, for highlights paired with shapes or labels, never color alone (R14). */
@Serializable
enum class SquareRole { TARGET, ATTACKER, DEFENDER, MOVED, THREAT }

@Serializable
data class MarkedSquare(val square: Square, val role: SquareRole)

/** Who was winning before a move and after it, by the engine's estimate, when that changed. */
@Serializable
enum class Swing { WIN_TO_EVEN, EVEN_TO_LOSS, WIN_TO_LOSS }

/** What was wrong with a move, kept so that a better one can later say what it changes. */
@Serializable
data class Flaw(
    /** What it allowed. */
    val allowed: Reason? = null,
    /** What the best reply to it achieved, short of winning something. */
    val reply: Reply? = null,
    /** The win it missed. */
    val missed: Tactic? = null,
    /** How it ended a won game in a draw. */
    val draw: OutcomeReason? = null,
) {
    companion object {
        /** The flaw that [claims] about one move describe, the most important first. */
        fun of(claims: List<Claim>): Flaw = Flaw(
            allowed = claims.firstNotNullOfOrNull {
                when (it) {
                    is Claim.AllowsTactic -> it.reason
                    is Claim.ExposesPiece -> it.reason
                    is Claim.AllowsMate -> it.reason
                    is Claim.AllowsForcedMate -> it.reason
                    else -> null
                }
            },
            // A reply that comes after a principle was not the point of the note.
            reply = (claims.firstOrNull { it is Claim.StrongReply || it is Claim.PrincipleMissed } as? Claim.StrongReply)?.reply,
            missed = claims.firstNotNullOfOrNull { (it as? Claim.MissedWin)?.tactic },
            draw = claims.firstNotNullOfOrNull { (it as? Claim.GivesDraw)?.reason },
        )
    }
}

/**
 * An evidence-bearing statement, separate from its wording (Section 12.1).
 * Every subtype names its participants; the renderer turns it into text and
 * the board uses [marks] and [continuation] from the same object.
 */
@Serializable
sealed interface Claim {
    companion object {
        /** Checkmate in three, counted in single moves. */
        const val NEAR_MATE_PLIES = 5
    }

    val certainty: Certainty
    val disclosure: Disclosure
    val marks: List<MarkedSquare>
    val continuation: Continuation?

    @Serializable
    @SerialName("game_over")
    data class GameOver(
        val winner: Side?,
        val reason: OutcomeReason,
        val humanSide: Side,
        override val marks: List<MarkedSquare> = emptyList(),
    ) : Claim {
        override val certainty get() = Certainty.RULE_VERIFIED
        override val disclosure get() = Disclosure.NOW
        override val continuation: Continuation? get() = null
    }

    /**
     * The human's move ended the game in a draw that mattered: a win is gone,
     * or a loss was avoided. Takes the place of [GameOver].
     */
    @Serializable
    @SerialName("gives_draw")
    data class GivesDraw(
        val reason: OutcomeReason,
        /** The human was winning before it; otherwise they were clearly behind in material. */
        val wasWinning: Boolean,
        /** For a stalemate: where the king could still have gone before the move, when only king moves were left. */
        val lastSquares: List<Square> = emptyList(),
        /** The stronger move, when the game goes on after it. */
        val better: String? = null,
        override val marks: List<MarkedSquare>,
        override val continuation: Continuation,
    ) : Claim {
        override val certainty get() = if (wasWinning) Certainty.ANALYSIS_SUPPORTED else Certainty.RULE_VERIFIED
        override val disclosure get() = Disclosure.NOW
    }

    @Serializable
    @SerialName("allows_mate")
    data class AllowsMate(
        val mateSan: String,
        val matingPiece: Piece,
        val supporters: List<Pair<Square, PieceType>>,
        override val marks: List<MarkedSquare>,
        override val continuation: Continuation,
        val reason: Reason? = null,
        /** Analysis: no move would have prevented it. */
        val unavoidable: Boolean = false,
    ) : Claim {
        override val certainty get() = if (unavoidable) Certainty.ANALYSIS_SUPPORTED else Certainty.RULE_VERIFIED
        override val disclosure get() = Disclosure.NOW
    }

    @Serializable
    @SerialName("allows_forced_mate")
    data class AllowsForcedMate(
        val mateIn: Int,
        override val marks: List<MarkedSquare>,
        override val continuation: Continuation,
        val reason: Reason? = null,
    ) : Claim {
        override val certainty get() = Certainty.ANALYSIS_SUPPORTED
        override val disclosure get() = Disclosure.NOW
    }

    @Serializable
    @SerialName("exposes_piece")
    data class ExposesPiece(
        val piece: PieceType,
        val square: Square,
        val undefended: Boolean,
        val captureSan: String,
        override val marks: List<MarkedSquare>,
        override val continuation: Continuation,
        /** Rule-checked: the capture was already possible before the move. */
        val alreadyExposed: Boolean = false,
        /** An alternative that permits a sound recapture if the opponent tries the same capture. */
        val defense: Continuation? = null,
        val reason: Reason? = null,
    ) : Claim {
        override val certainty get() = Certainty.ANALYSIS_SUPPORTED
        override val disclosure get() = Disclosure.NOW
    }

    /** The opponent's best reply makes a threat that wins material. [continuation] plays it out. */
    @Serializable
    @SerialName("allows_tactic")
    data class AllowsTactic(
        val reason: Reason,
        override val marks: List<MarkedSquare>,
        override val continuation: Continuation,
    ) : Claim {
        override val certainty get() = Certainty.ANALYSIS_SUPPORTED
        override val disclosure get() = Disclosure.NOW
    }

    /** The human's move makes a threat that wins material. */
    @Serializable
    @SerialName("plays_tactic")
    data class PlaysTactic(
        val tactic: Tactic,
        override val marks: List<MarkedSquare>,
        override val continuation: Continuation,
    ) : Claim {
        override val certainty get() = Certainty.ANALYSIS_SUPPORTED
        override val disclosure get() = Disclosure.NOW
    }

    @Serializable
    @SerialName("missed_win")
    data class MissedWin(
        val san: String,
        val mate: Boolean,
        val captured: PieceType?,
        override val marks: List<MarkedSquare>,
        override val continuation: Continuation,
        val tactic: Tactic? = null,
        /** The move would only have recaptured. */
        val takesBack: Boolean = false,
    ) : Claim {
        override val certainty get() = Certainty.ANALYSIS_SUPPORTED
        override val disclosure get() = Disclosure.NOW

        /** Short enough to find on the board. A mate further off is no use to somebody who has just lost a piece. */
        val isNear: Boolean get() = !mate || continuation.moves.size <= NEAR_MATE_PLIES
    }

    @Serializable
    @SerialName("wins_material")
    data class WinsMaterial(
        val captured: PieceType,
        val square: Square,
        override val marks: List<MarkedSquare>,
    ) : Claim {
        override val certainty get() = Certainty.ANALYSIS_SUPPORTED
        override val disclosure get() = Disclosure.NOW
        override val continuation: Continuation? get() = null
    }

    @Serializable
    @SerialName("stops_mate_threat")
    data class StopsMateThreat(
        val threatSan: String,
        override val marks: List<MarkedSquare>,
    ) : Claim {
        override val certainty get() = Certainty.RULE_VERIFIED
        override val disclosure get() = Disclosure.NOW
        override val continuation: Continuation? get() = null
    }

    @Serializable
    @SerialName("move_quality")
    data class MoveQuality(
        val category: QualityCategory,
        val bestSan: String,
        val playedWasBest: Boolean,
        /** Only shown when the player opted into numbers (Section 4.4). */
        val lossCp: Int?,
        override val marks: List<MarkedSquare>,
        override val continuation: Continuation?,
        /** The game was won, or lost, either way. */
        val decided: Boolean = false,
        /** To say only what the better move does and this one does not; older saves did not record it. */
        val played: Move? = null,
        /** The strong reply to [played], when the better move does something about it. */
        val reply: Reply? = null,
        /** How the move changed who is winning, when it did. */
        val swing: Swing? = null,
    ) : Claim {
        override val certainty get() = Certainty.ANALYSIS_SUPPORTED
        override val disclosure get() = Disclosure.NOW
    }

    /** What the opponent's best reply to a weaker move achieves, short of winning something. */
    @Serializable
    @SerialName("strong_reply")
    data class StrongReply(
        val reply: Reply,
        override val marks: List<MarkedSquare>,
        override val continuation: Continuation,
        /** What the played move did for the piece the reply attacks, or for the square it lands on. */
        val cause: Cause? = null,
        /** The reply recaptures what the played move captured with. */
        val takesBack: Boolean = false,
    ) : Claim {
        override val certainty get() = Certainty.ANALYSIS_SUPPORTED
        override val disclosure get() = Disclosure.NOW
    }

    /**
     * In practice: [move] is better than the [earlier] one from the game. At
     * most one of [win], [reason] and [reply] tells why, taken from the [Flaw]
     * of the earlier move, and [continuation] shows it.
     */
    @Serializable
    @SerialName("improves_on")
    data class ImprovesOn(
        val move: Move,
        val earlier: Move,
        override val marks: List<MarkedSquare>,
        override val continuation: Continuation,
        /** What the earlier move allowed, with what [move] does about it. */
        val reason: Reason? = null,
        /** What was strong against the earlier move. */
        val reply: Reply? = null,
        /** What the earlier move missed and [move] starts. */
        val win: Tactic? = null,
        /** The draw that ended the game after the earlier move, and does not come about now. */
        val avoided: OutcomeReason? = null,
        /** The best line when the opponent still begins the same way. Empty when that can be ruled out on the board, or was not searched. */
        val retry: List<Move> = emptyList(),
    ) : Claim {
        override val certainty get() = Certainty.ANALYSIS_SUPPORTED
        override val disclosure get() = Disclosure.NOW

        /** It says more than that [move] is better. */
        val isExplained: Boolean get() = reason != null || reply != null || win != null || avoided != null
    }

    /** A board fact that separates the played move from [better]; not claimed to be the whole difference. */
    @Serializable
    @SerialName("principle_missed")
    data class PrincipleMissed(
        val principle: Principle,
        val better: Move,
        /** The pieces that show it: knights and bishops still at home, or the doubled pawns. */
        val pieces: List<Pair<Square, PieceType>> = emptyList(),
        override val marks: List<MarkedSquare> = emptyList(),
    ) : Claim {
        override val certainty get() = Certainty.HEURISTIC
        override val disclosure get() = Disclosure.NOW
        override val continuation: Continuation? get() = null
    }

    /** The opponent's intention as recorded before the human moved (R2). */
    @Serializable
    @SerialName("plan_revealed")
    data class PlanRevealed(
        val family: PlanFamily,
        val target: Square,
        val targetPiece: PieceType?,
        val episodeId: String,
        val decisionId: String,
        val intendedSan: String?,
        val intendedSubgoal: Subgoal?,
        /** Whether the plan may be called the reason for the opponent's last move (Section 9.1). */
        val planWasReason: Boolean,
        val recordedAtPly: Int,
        override val marks: List<MarkedSquare>,
    ) : Claim {
        override val certainty get() = Certainty.RULE_VERIFIED
        override val disclosure get() = Disclosure.AFTER_CHOICE
        override val continuation: Continuation? get() = null
    }

    @Serializable
    @SerialName("plan_impact")
    data class PlanImpact(
        val family: PlanFamily,
        val target: Square,
        val impacts: List<ImpactKind>,
        val threatSan: String?,
        val followUpSan: String?,
        val followUpSubgoal: Subgoal?,
        val anticipated: Boolean,
        override val marks: List<MarkedSquare>,
        override val continuation: Continuation?,
    ) : Claim {
        override val certainty get() = Certainty.ANALYSIS_SUPPORTED
        override val disclosure get() = Disclosure.AFTER_CHOICE
    }

    @Serializable
    @SerialName("better_defense")
    data class BetterDefense(
        val san: String,
        override val marks: List<MarkedSquare>,
    ) : Claim {
        override val certainty get() = Certainty.ANALYSIS_SUPPORTED
        override val disclosure get() = Disclosure.NOW
        override val continuation: Continuation? get() = null
    }

    @Serializable
    @SerialName("opponent_oversight")
    data class OpponentOversight(
        override val marks: List<MarkedSquare> = emptyList(),
    ) : Claim {
        override val certainty get() = Certainty.ANALYSIS_SUPPORTED
        override val disclosure get() = Disclosure.NOW
        override val continuation: Continuation? get() = null
    }

    /** A recorded plan ended or changed after the human's move. */
    @Serializable
    @SerialName("plan_transition")
    data class PlanTransitionClaim(
        val family: PlanFamily,
        val target: Square,
        val reason: TransitionReason,
        override val marks: List<MarkedSquare> = emptyList(),
    ) : Claim {
        override val certainty get() = Certainty.RULE_VERIFIED
        override val disclosure get() = Disclosure.AFTER_CHOICE
        override val continuation: Continuation? get() = null
    }

    /** A deliberately weaker opponent move, disclosed in the review (Section 9.3). */
    @Serializable
    @SerialName("concession")
    data class Concession(
        val ply: Int,
        /** The game's own move number, which need not start at 1. */
        val fullmoveNumber: Int,
        val san: String,
        val bestSan: String,
        override val marks: List<MarkedSquare> = emptyList(),
    ) : Claim {
        override val certainty get() = Certainty.RULE_VERIFIED
        override val disclosure get() = Disclosure.REVIEW_ONLY
        override val continuation: Continuation? get() = null
    }
}
