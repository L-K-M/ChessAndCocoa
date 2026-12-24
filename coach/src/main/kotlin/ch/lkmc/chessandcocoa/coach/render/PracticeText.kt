// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.render

import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.OutcomeReason
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.evidence.Claim
import ch.lkmc.chessandcocoa.coach.evidence.ClaimVerifier
import ch.lkmc.chessandcocoa.coach.evidence.Continuation
import ch.lkmc.chessandcocoa.coach.facts.Facts
import ch.lkmc.chessandcocoa.coach.tactics.Motif
import ch.lkmc.chessandcocoa.coach.tactics.Principle
import ch.lkmc.chessandcocoa.coach.tactics.Principles
import ch.lkmc.chessandcocoa.coach.tactics.Reason
import ch.lkmc.chessandcocoa.coach.tactics.RemedyKind
import ch.lkmc.chessandcocoa.coach.tactics.Replies
import ch.lkmc.chessandcocoa.coach.tactics.Reply
import ch.lkmc.chessandcocoa.coach.tactics.ReplyEffect
import ch.lkmc.chessandcocoa.coach.tactics.ReplyFate
import ch.lkmc.chessandcocoa.coach.tactics.Tactic

/** In practice: "f3 guards your pawn on e4, so dxe4 no longer works." */
internal fun Renderer.improvesOn(claim: Claim.ImprovesOn): String {
    val before = Position.fromFen(claim.continuation.startFen)
    claim.win?.let { return found(replay(before, it.line), it) }
    val san = before.san(claim.move)
    // Whatever was wrong with the earlier move, nothing matters after this one.
    if (before.play(claim.move).isCheckmate()) return "$san is checkmate."
    claim.reason?.takeIf { it.remedy != null }?.let { return remedied(it, before, claim.move) }

    claim.avoided?.let {
        return if (it == OutcomeReason.STALEMATE) "After $san I still have a move, so the game goes on, and you are winning."
        else "After $san the game goes on, and you are winning."
    }
    val met = claim.reply?.takeIf { claim.retry.isEmpty() }?.let { met(it, before, claim.earlier, claim.move, Tense.NOW) }
    if (met != null) return "After $san, $met."

    val wrong = before.play(claim.earlier)
    val cost = claim.reason?.let { Scene(replay(wrong, it.tactic.line), it.tactic, coachStrikes = true).cost() }
        ?: claim.reply?.takeIf { claim.retry.isEmpty() }?.let { cost(it, wrong, claim.earlier) }
    val keeps = if (claim.isExplained) null else Principles.of(before, claim.earlier, claim.move)?.let { kept(it, before, claim.move) }
    if (keeps != null) return "After $san, $keeps."
    return "$san is better than ${before.san(claim.earlier)}${cost?.let { ", which $it" }.orEmpty()}." +
        (tryAgain(claim, before.play(claim.move)) ?: gone(claim, before)
            ?: ClaimVerifier.effect(before, claim.move)
                ?.let { benefit(it, coach = before.sideToMove.opposite, played = ClaimVerifier.effect(before, claim.earlier)) }?.let { "It $it." })
            ?.let { " $it" }.orEmpty()
}

/** Whether something is said about the board as it is, or about a move that was not played. */
internal enum class Tense { NOW, HINDSIGHT }

/** What [better] does about a [reply] that was strong against [played]; null when the board does not show it. */
internal fun Renderer.met(reply: Reply, before: Position, played: Move, better: Move, tense: Tense): String? {
    val strike = reply.line.first()
    val right = before.play(better)
    fun say(now: String, hindsight: String) = if (tense == Tense.NOW) now else hindsight
    return when (Replies.fate(before, played, better, reply)) {
        ReplyFate.IMPOSSIBLE -> before.play(played).san(strike).let { say("I can’t play $it any more", "I couldn’t have played $it") }
        ReplyFate.FALLS -> {
            val back = right.play(strike).san(Replies.capture(right, strike)!!)
            say("you can answer ", "you could have answered ") + "${right.san(strike)} with $back"
        }
        ReplyFate.HARMLESS -> {
            val san = right.san(strike)
            val struck = right.play(strike)
            val target = Replies.target(before, played, better, reply)
            val unit = "your ${name(struck.pieceAt(target)?.type)}" + if (target == better.to) "" else " on $target"
            when (reply.effect) {
                ReplyEffect.THREATENS_MATE -> say("$san no longer threatens checkmate", "$san wouldn’t have threatened checkmate")
                ReplyEffect.GAINS_TIME, ReplyEffect.THREATENS ->
                    if (Facts.effectiveAttackers(struck, target, right.sideToMove).isEmpty()) say("$san no longer attacks $unit", "$san wouldn’t have attacked $unit")
                    else say("$san no longer threatens $unit", "$san wouldn’t have threatened $unit")
                ReplyEffect.PINS -> say("$san no longer pins $unit", "$san wouldn’t have pinned $unit")
                ReplyEffect.DOUBLES_PAWNS -> say("you can recapture without doubling your pawns", "you could have recaptured without doubling your pawns")
                ReplyEffect.STOPS_CASTLING, ReplyEffect.PLAIN, ReplyEffect.TRADES_WHEN_AHEAD ->
                    if (struck.isCheck()) say("you can answer $san without moving your king", "you could have answered $san without moving your king")
                    else say("$san no longer gives check", "$san wouldn’t have given check")
            }
        }
        ReplyFate.MISSES, null -> null
    }
}

private fun Renderer.remedied(reason: Reason, before: Position, move: Move): String {
    val san = before.san(move)
    val wrong = before.play(reason.played)
    val scene = Scene(replay(wrong, reason.tactic.line), reason.tactic, coachStrikes = true)
    val remedy = reason.remedy!!
    val does = when (remedy.kind) {
        RemedyKind.KEEPS_GUARD -> "keeps ${scene.guarded(reason)} guarded"
        RemedyKind.GUARDS -> (remedy.guard?.let { "lets your ${name(it)} guard " } ?: "guards ") + scene.guarded(reason)
        RemedyKind.MOVES_AWAY -> when (escape(before = scene.pieceBefore(remedy.square, reason), reason)) {
            Escape.FROM_THREAT -> "moves your ${scene.unitBefore(remedy.square, reason)} out of danger"
            Escape.IN_ADVANCE -> "keeps your ${scene.unitBefore(remedy.square, reason)} safe"
            Escape.OF_THE_KING -> "keeps your king out of it"
        }
        // The piece still falls, so nothing has stopped working.
        RemedyKind.TRADES -> return "$san at least takes my ${scene.unitBefore(remedy.square, reason)} in return."
        RemedyKind.TAKES_ATTACKER -> "takes my ${scene.unitBefore(remedy.square, reason)} first"
        RemedyKind.BLOCKS -> "blocks the line of my ${scene.unitBefore(remedy.square, reason)}"
        RemedyKind.MAKES_ESCAPE -> "gives your king a way out"
    }
    return "$san $does, so ${undone(reason.tactic, wrong, before.play(move))}."
}

/** What has become of [tactic], which worked in [wrong], now that the board is [right]. */
private fun undone(tactic: Tactic, wrong: Position, right: Position): String {
    val strike = tactic.line.first()
    if (isGone(strike, wrong, right)) return "I can’t play ${wrong.san(strike)} any more"
    val san = right.san(strike)
    if (tactic.isMate) return if (tactic.isDirect) "$san is no longer checkmate" else "$san no longer leads to checkmate"
    val name = when (tactic.motif) {
        Motif.FORK -> "fork"
        Motif.PIN -> "pin"
        Motif.SKEWER -> "skewer"
        Motif.DISCOVERED_ATTACK -> "discovered attack"
        Motif.MATE_THREAT, Motif.CHECK_FIRST -> "double threat"
        else -> return "$san no longer works"
    }
    return "my $name ${if (tactic.key == 0) "with" else "starting with"} $san no longer works"
}

/** [strike] can no longer be played, or no longer takes anything. */
private fun isGone(strike: Move, wrong: Position, right: Position) = !right.isLegal(strike) || wrong.isCapture(strike) && !right.isCapture(strike)

/** The old idea of mine is off the board. While I am in check it is only put off. */
private fun Renderer.gone(claim: Claim.ImprovesOn, before: Position): String? {
    val strike = claim.reason?.tactic?.line?.first() ?: return null
    val wrong = before.play(claim.earlier)
    val right = before.play(claim.move)
    // That the moved piece cannot be taken where it no longer stands goes without saying.
    if (right.isCheck() || strike.to == claim.earlier.to || !isGone(strike, wrong, right)) return null
    return "I can’t play ${wrong.san(strike)} any more."
}

/** The same idea again, and the answer that the better move has made possible. */
private fun Renderer.tryAgain(claim: Claim.ImprovesOn, right: Position): String? {
    val (strike, answer) = claim.retry.takeIf { it.size > 1 } ?: return null
    val struck = right.play(strike)
    val san = struck.san(answer)
    val change = ClaimVerifier.effect(struck, answer) ?: return null
    val has = when {
        change.after.isCheckmate() -> "$san is checkmate"
        change.captured != null -> "you can take my ${name(change.captured)} with $san"
        struck.isCheck() && change.piece != PieceType.KING -> "you can block the check with $san"
        change.threats.isEmpty() && getsAway(struck, answer) -> "you can bring your ${name(change.piece)} to safety with $san"
        else -> "you have $san" + benefit(change, coach = right.sideToMove, played = null)?.let { ", which $it" }.orEmpty()
    }
    return "If I try ${right.san(strike)} now, $has."
}

/** [move] takes a piece from where it would be lost to where it is safe. */
private fun getsAway(position: Position, move: Move): Boolean {
    val next = position.passTurn() ?: return false
    return next.legalMoves().any { next.capturedSquare(it) == move.from && next.see(it) > 0 } && Facts.staysOn(position.play(move), move.to)
}

/** What the reply got out of the piece that [played] put in its way, as the end of "a move which …". */
private fun Renderer.cost(reply: Reply, wrong: Position, played: Move): String {
    val strike = reply.line.first()
    val san = wrong.san(strike)
    fun unit(square: Square) = "your ${name(wrong.pieceAt(square)?.type)}" + if (square == played.to) "" else " on $square"
    if (reply.effect == ReplyEffect.DOUBLES_PAWNS) return "let me double your pawns with $san"
    val further = when (reply.effect) {
        ReplyEffect.GAINS_TIME, ReplyEffect.THREATENS -> "attack ${unit(reply.square)}"
        ReplyEffect.PINS -> "pin ${unit(reply.square)}"
        ReplyEffect.THREATENS_MATE -> "threaten checkmate"
        ReplyEffect.STOPS_CASTLING -> "stop you from castling"
        else -> null
    }
    return "let me " + if (strike.to != played.to) "$further with $san" else listOfNotNull(capture(wrong, strike), further).joinToString(" and ")
}

/** What stays as it should be; null when the move is better described by what it does. */
private fun kept(principle: Principle, before: Position, move: Move): String? = when (principle) {
    Principle.GIVES_UP_CASTLING -> "your king can still castle".takeUnless { before.isCastling(move) }
    Principle.LOOSENS_KING -> "the pawns in front of your king stay where they are"
    Principle.DOUBLES_OWN_PAWNS -> "your pawns are not doubled"
    Principle.PUSHES_PAWN_TOO_SOON, Principle.LETS_PAWN_BE_STOPPED -> "your pawn gets through, however well I defend"
    Principle.MISSES_THE_RACE -> "my king is too far away to catch your pawn"
    Principle.LETS_PAWN_THROUGH -> "I can’t get my pawn through any more, however well I play"
    Principle.LEAVES_PIECES_HOME -> null
}

/** The win that the earlier move missed. */
private fun Renderer.found(line: Continuation, win: Tactic): String {
    val sans = line.sans
    if (win.isMate) return "You found checkmate" + if (sans.size > READABLE_PLIES) " in ${(sans.size + 1) / 2}." else checkmateIn(sans)
    val scene = Scene(line, win, coachStrikes = false)
    return when {
        win.motif == Motif.COMBINATION -> "This wins ${scene.haul()}${scene.unnamed()}"
        win.isDirect && win.motif != Motif.PROMOTION -> "${sans.first()} wins ${scene.haul()}: ${scene.whyItFalls()}."
        scene.runner != null -> "Your pawn on ${scene.runner} can now promote${scene.run()}"
        win.key == 0 -> "${scene.mechanism().replaceFirstChar(Char::uppercase)}.${scene.outcome()}"
        else -> "After ${sans.take(win.key).joinToString(" ")} comes ${sans[win.key]}: ${scene.mechanism()}.${scene.outcome()}"
    }
}

private fun replay(start: Position, moves: List<Move>): Continuation {
    var position = start
    return Continuation(fromPly = 0, start.fen(), moves, moves.map { move -> position.san(move).also { position = position.play(move) } })
}
