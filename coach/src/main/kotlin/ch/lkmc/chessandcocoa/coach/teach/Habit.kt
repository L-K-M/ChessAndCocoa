// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.teach

import ch.lkmc.chessandcocoa.chess.OutcomeReason
import ch.lkmc.chessandcocoa.coach.evidence.Claim
import ch.lkmc.chessandcocoa.coach.tactics.CauseKind
import ch.lkmc.chessandcocoa.coach.tactics.Motif
import ch.lkmc.chessandcocoa.coach.tactics.Principle
import ch.lkmc.chessandcocoa.coach.tactics.Reason
import ch.lkmc.chessandcocoa.coach.tactics.ReplyEffect
import kotlinx.serialization.Serializable

/**
 * Something to do on every turn that would have prevented a kind of mistake:
 * the transferable idea of concept Section 12.2. Named by what the player does,
 * so that different mistakes with one cure count as the same lesson.
 */
@Serializable
enum class Habit {
    ASK_WHAT_IT_GUARDS,
    READ_THE_THREAT,
    COUNT_THE_TRADE,
    CHECK_THE_SQUARE,
    WATCH_THE_LINES,
    KEEP_GUARDS_CONNECTED,
    KEEP_AN_ESCAPE,
    EXPECT_THE_REPLY,
    FIND_LOOSE_PIECES,
    LOOK_AT_FORCING_MOVES,
    FOLLOW_THE_KING,
    BRING_PIECES_OUT,
    SETTLE_THE_KING,
    KEEP_THE_KING_COVERED,
    KEEP_PAWNS_TOGETHER,
    KEEP_PIECES_WHEN_BEHIND,
    LEAVE_A_MOVE,
    MAKE_PROGRESS,
    LEAD_WITH_THE_KING,
    COUNT_THE_RACE,
    STAY_BEFORE_THE_PAWN;

    companion object {
        /** The habit that answers [claim], or null when it describes no mistake. */
        fun of(claim: Claim): Habit? = when (claim) {
            is Claim.ExposesPiece -> of(claim.reason) ?: if (claim.alreadyExposed) READ_THE_THREAT else CHECK_THE_SQUARE
            is Claim.AllowsTactic -> of(claim.reason) ?: EXPECT_THE_REPLY
            is Claim.AllowsMate -> if (claim.unavoidable) null else of(claim.reason) ?: EXPECT_THE_REPLY
            is Claim.AllowsForcedMate -> of(claim.reason) ?: EXPECT_THE_REPLY
            is Claim.GivesDraw -> when {
                !claim.wasWinning -> null
                claim.reason == OutcomeReason.STALEMATE -> LEAVE_A_MOVE
                claim.reason == OutcomeReason.INSUFFICIENT_MATERIAL -> null
                else -> MAKE_PROGRESS
            }
            is Claim.MissedWin -> when {
                claim.mate -> if (claim.isNear) FOLLOW_THE_KING else LOOK_AT_FORCING_MOVES.takeIf { claim.san.last() == '+' || 'x' in claim.san }
                claim.takesBack -> LOOK_AT_FORCING_MOVES
                claim.tactic?.motif == Motif.HANGING -> FIND_LOOSE_PIECES
                else -> LOOK_AT_FORCING_MOVES
            }
            is Claim.StrongReply -> when (claim.cause?.kind) {
                CauseKind.WALKED_INTO -> CHECK_THE_SQUARE
                CauseKind.LEFT_GUARD -> ASK_WHAT_IT_GUARDS
                else -> of(claim.reply.effect) ?: EXPECT_THE_REPLY.takeIf { claim.continuation.sans.first().endsWith("+") }
            }
            is Claim.PrincipleMissed -> when (claim.principle) {
                Principle.LEAVES_PIECES_HOME -> BRING_PIECES_OUT
                Principle.GIVES_UP_CASTLING -> SETTLE_THE_KING
                Principle.LOOSENS_KING -> KEEP_THE_KING_COVERED
                Principle.DOUBLES_OWN_PAWNS -> KEEP_PAWNS_TOGETHER
                Principle.PUSHES_PAWN_TOO_SOON, Principle.LETS_PAWN_BE_STOPPED -> LEAD_WITH_THE_KING
                Principle.MISSES_THE_RACE -> COUNT_THE_RACE
                Principle.LETS_PAWN_THROUGH -> STAY_BEFORE_THE_PAWN
            }
            else -> null
        }

        private fun of(effect: ReplyEffect): Habit? = when (effect) {
            ReplyEffect.THREATENS, ReplyEffect.GAINS_TIME, ReplyEffect.THREATENS_MATE, ReplyEffect.DOUBLES_PAWNS, ReplyEffect.PINS -> EXPECT_THE_REPLY
            ReplyEffect.STOPS_CASTLING -> SETTLE_THE_KING
            ReplyEffect.TRADES_WHEN_AHEAD -> KEEP_PIECES_WHEN_BEHIND
            ReplyEffect.PLAIN -> null
        }

        private fun of(reason: Reason?): Habit? = when (reason?.cause?.kind) {
            CauseKind.IGNORED -> READ_THE_THREAT
            CauseKind.BAD_CAPTURE -> COUNT_THE_TRADE
            CauseKind.WALKED_INTO -> if (reason.tactic.isDirect) CHECK_THE_SQUARE else EXPECT_THE_REPLY
            CauseKind.LEFT_GUARD -> ASK_WHAT_IT_GUARDS
            CauseKind.OPENED_LINE -> WATCH_THE_LINES
            CauseKind.BLOCKED_GUARD -> KEEP_GUARDS_CONNECTED
            CauseKind.BLOCKED_ESCAPE -> KEEP_AN_ESCAPE
            null -> if (reason?.tactic?.motif == Motif.BACK_RANK_MATE) KEEP_AN_ESCAPE else null
        }
    }
}
