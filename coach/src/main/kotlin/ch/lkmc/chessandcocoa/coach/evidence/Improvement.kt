// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.evidence

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.OutcomeReason
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.tactics.Reason
import ch.lkmc.chessandcocoa.coach.tactics.Reasons
import ch.lkmc.chessandcocoa.coach.tactics.Replies
import ch.lkmc.chessandcocoa.coach.tactics.Reply
import ch.lkmc.chessandcocoa.coach.tactics.ReplyFate
import ch.lkmc.chessandcocoa.coach.tactics.Tactic
import ch.lkmc.chessandcocoa.coach.tactics.Tactics

/**
 * In practice: what the better [move] does about the [Flaw] of the [earlier]
 * one, in the position at the end of [parent]. The flaw was saved with the
 * game, maybe by an older version, so only what holds on the board counts.
 */
internal class Improvement(private val parent: Game, private val move: Move, private val earlier: Move, flaw: Flaw) {
    private val before = parent.current
    private val wrong = before.play(earlier)
    private val right = before.play(move)

    private val reason = flaw.allowed?.takeIf { Tactics.find(wrong, it.tactic.line, it.tactic.owed) == it.tactic }
        ?.let { Reasons.of(before, earlier, move, it.tactic, it.threat) }
    private val reply = flaw.reply?.takeIf { reason == null && Replies.read(wrong, it.line) == it }
    private val fate = reply?.let { Replies.fate(before, earlier, move, it) }

    /** A win counts more than what the earlier move allowed when at least as much is at stake. Only taking back is no win, unless it gives checkmate. */
    private val win = flaw.missed?.takeIf { it.line.first() == move && Tactics.find(before, it.line, it.owed) == it }
        ?.takeIf { (reason == null || stakes(it) >= stakes(reason.tactic)) && (it.isMate || !it.isDirect || !ClaimBuilder.takesBack(parent, move)) }

    /** The game goes on, or ends in checkmate, where the earlier move drew it at once. */
    private val avoided = flaw.draw?.takeIf { parent.play(earlier).outcome()?.reason == it && !isDraw(move) }

    /**
     * What worked for the opponent after the earlier move and can still be
     * tried, when the board alone does not show what stops it. Null otherwise.
     */
    val toRetry: Move? = run {
        val isOpen = win == null && !right.isCheck() && if (reason != null) reason.remedy == null else fate == null
        val strike = (reason?.tactic?.line ?: reply?.line)?.first()
        // Taking the moved piece where it no longer stands would be another idea.
        strike?.takeIf { isOpen && right.isLegal(it) && it.to != earlier.to }
    }

    /** [retry] is the best line after the better move when the opponent begins with [toRetry]; empty when nobody searched for it. */
    fun claim(retry: List<Move> = emptyList()): Claim.ImprovesOn {
        val tried = retry.takeIf { it.firstOrNull() == toRetry && isPlayable(it) }.orEmpty()
        val answered = tried.takeIf(::hasNewAnswer).orEmpty()
        val shown = listOf(move) + answered.take(2)
        return when {
            // Beside a draw that was avoided, a checkmate many moves away is not the news.
            avoided != null && (win == null || win.line.size > Claim.NEAR_MATE_PLIES) ->
                claim(listOf(move), listOf(MarkedSquare(move.to, SquareRole.MOVED)), avoided = avoided)
            win != null -> claim(win.line, ClaimBuilder.tacticMarks(win), win = win)

            reason != null && !stillWins(reason.tactic, tried) -> {
                val guard = Reasons.guard(before, reason)
                val fails = answered.takeIf { Tactics.find(right, it) == null }.orEmpty()
                claim(
                    if (fails.isEmpty()) Reasons.proof(before, reason) else shown,
                    if (guard == null) emptyList() else guarding(reason.remedy!!.square, guard),
                    reason = reason, retry = fails,
                )
            }

            reply != null && fate == ReplyFate.FALLS -> {
                val strike = reply.line.first()
                val back = Replies.capture(right, strike)!!
                claim(listOf(move, strike, back), guarding(strike.to, back.from), reply = reply)
            }
            reply != null && fate == ReplyFate.HARMLESS -> claim(listOf(move, reply.line.first()), reply = reply)
            reply != null && fate != null -> claim(listOf(earlier) + reply.line, reply = reply)
            reply != null && answered.isNotEmpty() -> claim(shown, reply = reply, retry = answered)

            else -> claim(listOf(move), listOf(MarkedSquare(move.to, SquareRole.MOVED)))
        }
    }

    private fun claim(
        line: List<Move>,
        marks: List<MarkedSquare> = emptyList(),
        reason: Reason? = null,
        reply: Reply? = null,
        win: Tactic? = null,
        avoided: OutcomeReason? = null,
        retry: List<Move> = emptyList(),
    ) = Claim.ImprovesOn(move, earlier, marks, ClaimBuilder.continuation(parent, line), reason, reply, win, avoided, retry)

    private fun isDraw(move: Move): Boolean = parent.play(move).outcome().let { it != null && it.winner == null }

    private fun guarding(square: Square, guard: Square) = listOf(MarkedSquare(square, SquareRole.THREAT), MarkedSquare(guard, SquareRole.DEFENDER))

    private fun stakes(tactic: Tactic): Int = if (tactic.isMate) Int.MAX_VALUE else tactic.gain

    private fun isPlayable(line: List<Move>): Boolean {
        var position = right
        return line.all { move -> position.isLegal(move).also { if (it) position = position.play(move) } }
    }

    /** The answer to the first move of [line] was not there after the earlier move. */
    private fun hasNewAnswer(line: List<Move>): Boolean {
        val answer = line.getOrNull(1) ?: return false
        fun answering(board: Position) = board.takeIf { it.isLegal(line.first()) }?.play(line.first())
            ?.takeIf { it.isLegal(answer) }?.pieceAt(answer.from)
        return answering(right) != answering(wrong)
    }

    /** Along [line] the opponent gets about as much as [tactic] won after the earlier move. */
    private fun stillWins(tactic: Tactic, line: List<Move>): Boolean {
        val again = Tactics.find(right, line) ?: return false
        return again.isMate || !tactic.isMate && again.gain * 2 > tactic.gain
    }
}
