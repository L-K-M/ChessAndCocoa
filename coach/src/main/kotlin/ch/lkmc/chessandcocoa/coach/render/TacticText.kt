// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.render

import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.evidence.Claim
import ch.lkmc.chessandcocoa.coach.evidence.ClaimVerifier
import ch.lkmc.chessandcocoa.coach.evidence.Continuation
import ch.lkmc.chessandcocoa.coach.facts.Facts
import ch.lkmc.chessandcocoa.coach.tactics.CauseKind
import ch.lkmc.chessandcocoa.coach.tactics.Lines
import ch.lkmc.chessandcocoa.coach.tactics.Motif
import ch.lkmc.chessandcocoa.coach.tactics.Principle
import ch.lkmc.chessandcocoa.coach.tactics.Reason
import ch.lkmc.chessandcocoa.coach.tactics.RemedyKind
import ch.lkmc.chessandcocoa.coach.tactics.ReplyEffect
import ch.lkmc.chessandcocoa.coach.tactics.Tactic
import ch.lkmc.chessandcocoa.coach.teach.Habit

/** The usual name of the idea behind [claim], so a player can recognise it next time; null when it has none. */
internal fun Renderer.title(claim: Claim): String? = when {
    // Taking back is routine. The name belongs to what follows it, if anything does.
    claim is Claim.MissedWin && claim.takesBack && claim.tactic?.isDirect == true -> null
    claim is Claim.ExposesPiece && claim.reason?.cause?.kind == CauseKind.BAD_CAPTURE -> title(Motif.CHEAPER_ATTACKER)
    else -> motif(claim)?.let(::title)
}

internal fun Renderer.motif(claim: Claim): Motif? = when (claim) {
    is Claim.AllowsTactic -> claim.reason.tactic.motif
    is Claim.PlaysTactic -> claim.tactic.motif
    is Claim.MissedWin -> claim.tactic?.motif
    is Claim.ExposesPiece -> claim.reason?.tactic?.motif
    is Claim.AllowsMate -> claim.reason?.tactic?.motif
    is Claim.AllowsForcedMate -> claim.reason?.tactic?.motif
    else -> null
}

private fun title(motif: Motif): String? = when (motif) {
    Motif.MATE -> "Checkmate"
    Motif.BACK_RANK_MATE -> "Back-rank mate"
    Motif.SMOTHERED_MATE -> "Smothered mate"
    Motif.HANGING -> "Unguarded piece"
    Motif.CHEAPER_ATTACKER -> "Bad trade"
    Motif.OUTNUMBERED -> "Not enough guards"
    Motif.PINNED_GUARD, Motif.PIN -> "Pin"
    Motif.FORK -> "Fork"
    Motif.MATE_THREAT, Motif.CHECK_FIRST -> "Double threat"
    Motif.SKEWER -> "Skewer"
    Motif.DISCOVERED_ATTACK -> "Discovered attack"
    Motif.REMOVED_GUARD -> "Removing the guard"
    Motif.OVERLOADED_GUARD -> "Overloaded guard"
    Motif.DEFLECTION -> "Deflection"
    Motif.TRAPPED_PIECE -> "Trapped piece"
    Motif.PROMOTION -> "Promotion"
    Motif.COMBINATION -> null
}

/** One thing to do differently, worded for the player's own turn. */
internal fun Renderer.advice(habit: Habit): String = when (habit) {
    Habit.ASK_WHAT_IT_GUARDS -> "Before you move a piece, ask what it has been guarding."
    Habit.READ_THE_THREAT -> "After each move of mine, look first at what it attacks."
    Habit.COUNT_THE_TRADE -> "Before you capture, look at what guards the piece and what you would give up for it."
    Habit.CHECK_THE_SQUARE -> "Before you move a piece, look for every piece of mine that could attack it on its new square."
    Habit.WATCH_THE_LINES -> "Before a piece leaves a line, see what that line would open up."
    Habit.KEEP_GUARDS_CONNECTED -> "Before you place a piece, check whether it gets between another piece and what that piece guards."
    Habit.KEEP_AN_ESCAPE -> "Keep a free square for your king, and for any piece that is under attack."
    Habit.EXPECT_THE_REPLY -> "Before you settle on a move, look at every check, capture and threat I could answer with."
    Habit.FIND_LOOSE_PIECES -> "Each turn, look for pieces of mine that nothing guards."
    Habit.LOOK_AT_FORCING_MOVES -> "Look at each of your checks and captures before you choose a quieter move."
    Habit.FOLLOW_THE_KING -> "When my king has few squares left, look for a move that takes away the last ones."
    Habit.BRING_PIECES_OUT -> "In the opening, use each move to bring out another piece or to castle."
    Habit.SETTLE_THE_KING -> "Keep castling possible until your king is safe."
    Habit.KEEP_PAWNS_TOGETHER -> "Before you capture with a pawn, see which file it lands on. Pawns side by side can guard each other."
    Habit.KEEP_PIECES_WHEN_BEHIND -> "When you are behind, avoid trades and keep the game complicated."
    Habit.KEEP_THE_KING_COVERED -> "Leave the pawns in front of your castled king where they are, unless you have a clear reason to move one."
}

/** What a strong reply does, for a mistake that loses nothing at once. */
internal fun Renderer.strongReply(claim: Claim.StrongReply): String {
    val line = claim.continuation
    val before = Position.fromFen(line.startFen)
    val square = claim.reply.square
    val san = line.sans.first()
    val captured = before.capturedPiece(line.moves.first())
    val capturer = before.pieceAt(line.moves.first().from)
    val lead = when {
        claim.takesBack -> "I could recapture with $san"
        captured == null -> "I could answer $san"
        before.see(line.moves.first()) != 0 || captured.type.value != capturer?.type?.value -> "I could take your ${name(captured.type)} with $san"
        captured.type == capturer.type -> "I could trade ${name(captured.type)}s with $san"
        else -> "I could trade my ${name(capturer.type)} for your ${name(captured.type)} with $san"
    }
    val justMoved = claim.cause?.kind == CauseKind.WALKED_INTO
    val left = claim.cause?.takeIf { it.kind == CauseKind.LEFT_GUARD }?.let { cause ->
        val guarded = when {
            claim.reply.effect == ReplyEffect.THREATENS && cause.square == square -> "it"
            captured != null -> "your ${name(captured.type)} on ${cause.square}"
            else -> "${cause.square}"
        }
        " Your ${name(cause.mover)} was guarding $guarded until it moved."
    }.orEmpty()
    return replyEffect(claim, lead, justMoved) + left
}

/** [lead] with what the reply achieves. */
private fun Renderer.replyEffect(claim: Claim.StrongReply, lead: String, justMoved: Boolean): String {
    val line = claim.continuation
    val before = Position.fromFen(line.startFen)
    val replied = before.play(line.moves.first())
    val captured = before.capturedPiece(line.moves.first())
    val square = claim.reply.square
    fun yours(square: Square) = "your ${name(replied.pieceAt(square)?.type)} on $square"
    return when (claim.reply.effect) {
        ReplyEffect.THREATENS_MATE -> "$lead, which threatens checkmate on $square."
        ReplyEffect.STOPS_CASTLING -> "$lead. After ${line.sans[1]} your king can no longer castle."
        ReplyEffect.GAINS_TIME ->
            if (justMoved) "$lead. That attacks the ${name(claim.cause?.mover)} you just moved, so you have to spend another move on it."
            else "$lead. That ${if (captured != null) "also " else ""}attacks ${yours(square)}, so you have to spend your next move on it."
        ReplyEffect.THREATENS -> "$lead, which threatens to win " + when {
            justMoved -> "the ${name(claim.cause?.mover)} you just moved."
            else -> "${yours(square)}."
        }
        ReplyEffect.TRADES_WHEN_AHEAD -> "$lead. I am ahead in material, so every trade helps me."
        ReplyEffect.DOUBLES_PAWNS -> "$lead. After ${line.sans[1]} you have doubled pawns on the ${square.name.first()}-file, which can’t guard each other."
        ReplyEffect.PINS -> {
            val (pinner, behind) = Lines.pinnedTo(replied, square) ?: return "$lead."
            "$lead. My ${name(replied.pieceAt(pinner)?.type)} then pins ${yours(square)} to your ${name(replied.pieceAt(behind)?.type)}."
        }
        ReplyEffect.PLAIN -> {
            val change = ClaimVerifier.effect(before, line.moves.first()) ?: return "$lead."
            val coach = before.sideToMove
            if (captured == null && change.checkers.isNotEmpty()) return "$lead, and you would have to deal with the check first."
            if (captured == null) return "$lead. It ${effect(change, coach)}."
            val further = furtherEffect(change, coach)?.takeIf { change.changesMore && change.stays }
            if (further != null) "$lead, which $further." else "$lead."
        }
    }
}

internal fun Renderer.principle(claim: Claim.PrincipleMissed): String = when (claim.principle) {
    Principle.GIVES_UP_CASTLING -> "Your king can no longer castle."
    Principle.LEAVES_PIECES_HOME -> {
        val pieces = if (claim.pieces.size >= ALL_MINOR_PIECES) "Both your knights and both your bishops"
            else "Your " + claim.pieces.joinWithAnd { (square, type) -> "${name(type)} on $square" }
        "$pieces are still at home, and this move doesn’t bring one out."
    }
    Principle.LOOSENS_KING -> "This opens up the pawns in front of your king."
    Principle.DOUBLES_OWN_PAWNS -> "This leaves you with doubled pawns on the ${claim.pieces.first().first.name.first()}-file, which can’t guard each other."
}

/** "That lets me play …" with the mechanism, what allowed it and what would have dealt with it. */
/** For what the opponent could do before the move as well. */
internal fun still(reason: Reason?): String = if (reason?.cause?.kind == CauseKind.IGNORED) "still " else ""

internal fun Renderer.allowsTactic(claim: Claim.AllowsTactic): String {
    val scene = Scene(claim.continuation, claim.reason.tactic, coachStrikes = true)
    val lets = "that ${still(claim.reason)}lets me"
    val lead = claim.reason.taken?.let { "You took a ${name(it)}, but $lets" } ?: lets.replaceFirstChar(Char::uppercase)
    val tactic = claim.reason.tactic
    val sans = claim.continuation.sans
    val evened = tactic.owed == null && tactic.paid.isEmpty() && tactic.won == listOf(claim.reason.taken)
    val outcome = if (evened) " That gets me the ${name(claim.reason.taken)} back." else scene.outcome()
    val threat = when {
        tactic.motif == Motif.COMBINATION -> "$lead win ${scene.haul()}${scene.unnamed()}"
        tactic.isDirect && tactic.motif != Motif.PROMOTION -> "$lead take ${scene.victim()} with ${sans.first()}: ${scene.whyItFalls()}.$outcome"
        else -> "$lead play ${scene.opening()}: ${scene.mechanism()}.$outcome"
    }
    return listOfNotNull(threat, cause(claim.reason, scene), remedy(claim.reason, scene)).joinToString(" ")
}

internal fun Renderer.playsTactic(claim: Claim.PlaysTactic): String {
    val scene = Scene(claim.continuation, claim.tactic, coachStrikes = false)
    val lead = if (claim.tactic.motif == Motif.COMBINATION) "Your move starts a sequence that wins ${scene.haul()}" else scene.mechanism()
    return lead.replaceFirstChar { it.uppercase() } + "." + if (claim.tactic.motif == Motif.COMBINATION) "" else scene.outcome()
}

internal fun Renderer.missedWin(claim: Claim.MissedWin): String {
    val sans = claim.continuation.sans
    if (claim.mate) {
        return if (sans.size == 1) "You had checkmate: ${claim.san}."
        else "You had checkmate in ${(sans.size + 1) / 2}: ${sans.joinToString(" ")}."
    }
    val tactic = claim.tactic ?: return "${claim.san} would have won my ${name(claim.captured)}."
    val scene = Scene(claim.continuation, tactic, coachStrikes = false)
    if (claim.takesBack) {
        return if (tactic.isDirect) "You could have recaptured: ${claim.san} takes ${scene.victim()}."
        else if (tactic.motif == Motif.COMBINATION) "You could have recaptured${scene.unnamed()}" + scene.outcome()
        else "You could have recaptured with ${scene.opening()}: ${scene.mechanism()}." + scene.outcome()
    }
    if (tactic.motif == Motif.COMBINATION) return "You could have won ${scene.haul()}${scene.unnamed()}"
    if (tactic.isDirect && tactic.motif != Motif.PROMOTION) return "You could have won ${scene.haul()} with ${claim.san}: ${scene.whyItFalls()}."
    return "You had ${scene.opening()}: ${scene.mechanism()}." + scene.outcome()
}

/** A single capture: whose fault it is that the piece can be taken, and why taking it pays. */
internal fun Renderer.exposed(claim: Claim.ExposesPiece, reason: Reason): String {
    val scene = Scene(claim.continuation, reason.tactic, coachStrikes = true)
    val piece = "${name(claim.piece)} on ${claim.square}"
    val capture = claim.captureSan
    val pays = when (reason.tactic.motif) {
        Motif.CHEAPER_ATTACKER -> "I can take it with $capture, and even if you recapture I win a ${name(claim.piece)} for a ${scene.capturer()}."
        Motif.OUTNUMBERED -> "I attack it with more pieces than you guard it with, so I win it with $capture."
        Motif.PINNED_GUARD -> "I can take it with $capture: ${scene.whyItFalls()}."
        Motif.HANGING -> "Nothing guards it, so I can take it with $capture."
        else -> "I can take it with $capture, and " + (scene.noWayBack() ?: "the trades on ${claim.square} end in my favor") + "."
    }
    val mover = name(reason.cause?.mover)
    val lead = when (reason.cause?.kind) {
        CauseKind.BAD_CAPTURE -> return "The ${name(reason.taken)} you took on ${claim.square} was guarded. I recapture with $capture and win ${scene.haul()}."
        CauseKind.WALKED_INTO -> "Your ${name(claim.piece)} isn’t safe on ${claim.square}."
        CauseKind.LEFT_GUARD -> scene.guardLost(reason, "your $piece")
        CauseKind.OPENED_LINE -> "Moving your $mover opened the line to your $piece."
        CauseKind.BLOCKED_GUARD -> "Your $mover now blocks the guard of your $piece."
        CauseKind.IGNORED ->
            if (claim.square == reason.played.to) "Your ${name(claim.piece)} was already in danger, and it isn’t safe on ${claim.square} either."
            else "Your $piece was already in danger, and this move didn’t save it."
        CauseKind.BLOCKED_ESCAPE, null -> "That leaves your $piece in danger."
    }
    return "$lead $pays"
}

/** What let the opponent's mate or tactic in, for claims whose own sentence covers the rest. */
internal fun Renderer.background(reason: Reason?, line: Continuation): String {
    if (reason == null) return ""
    val scene = Scene(line, reason.tactic, coachStrikes = true)
    val shutIn = when (reason.tactic.motif) {
        Motif.BACK_RANK_MATE -> "your king is shut in on the back rank by its own pieces."
        Motif.SMOTHERED_MATE -> "your own pieces take every square around your king."
        else -> null
    }?.let { if (scene.isShutIn()) it.replaceFirstChar(Char::uppercase) else "At the end $it" }
    return listOfNotNull(shutIn, cause(reason, scene), remedy(reason, scene)).joinToString("") { " $it" }
}

private fun Renderer.cause(reason: Reason, scene: Scene): String? {
    val cause = reason.cause ?: return null
    val mover = name(cause.mover)
    return when (cause.kind) {
        CauseKind.IGNORED -> "I was already threatening this."
        CauseKind.WALKED_INTO, CauseKind.BAD_CAPTURE -> "Moving your $mover to ${cause.square} made this possible."
        CauseKind.LEFT_GUARD -> scene.guardLost(reason, scene.place(cause.square!!, reason))
        CauseKind.OPENED_LINE -> "Your $mover was standing in the way until it moved."
        CauseKind.BLOCKED_GUARD -> "Your ${scene.moved(reason)} now stands between ${scene.place(cause.square!!, reason)} and its guard."
        CauseKind.BLOCKED_ESCAPE -> "Your ${scene.moved(reason)} now stands on ${cause.square}, a square your ${scene.cornered()} needed."
    }
}

internal fun Renderer.remedy(reason: Reason, line: Continuation): String? = remedy(reason, Scene(line, reason.tactic, coachStrikes = true))

private fun Renderer.remedy(reason: Reason, scene: Scene): String? {
    val remedy = reason.remedy ?: return null
    remedy.guard?.let { return "After ${remedy.san} your ${name(it)} would have guarded ${scene.place(remedy.square, reason)}." }
    return remedy.san + when (remedy.kind) {
        RemedyKind.KEEPS_GUARD -> " would have kept ${scene.place(remedy.square, reason)} guarded."
        RemedyKind.GUARDS -> " would have guarded ${scene.place(remedy.square, reason)}."
        RemedyKind.MOVES_AWAY -> " would have moved your ${scene.unitBefore(remedy.square, reason)} out of danger."
        RemedyKind.TRADES -> " would at least have taken my ${scene.unitBefore(remedy.square, reason)} in return."
        RemedyKind.TAKES_ATTACKER -> " would have taken my ${scene.unitBefore(remedy.square, reason)} first."
        RemedyKind.BLOCKS -> " would have blocked the line of my ${scene.unitBefore(remedy.square, reason)}."
        RemedyKind.MAKES_ESCAPE -> " would have given your king a way out."
    }
}

/**
 * One tactic replayed for the reader. "My" pieces are always the coach's and
 * "your" pieces the player's; [coachStrikes] says which of them wins here.
 */
private class Scene(line: Continuation, private val tactic: Tactic, private val coachStrikes: Boolean) {
    private val sans = line.sans
    private val positions = line.moves.runningFold(Position.fromFen(line.startFen)) { position, move -> position.play(move) }
    private val start = positions.first()
    private val striker: Side = start.sideToMove
    private val threatened = positions[tactic.key + 1]

    /** The move that makes the threat, after the moves that lead to it. */
    fun opening(): String = if (tactic.key == 0) sans[0] else "${sans.take(tactic.key).joinToString(" ")} and then ${sans[tactic.key]}"

    fun mechanism(): String {
        val attacker = tactic.attacker
        val first = tactic.targets.first()
        return when (tactic.motif) {
            Motif.FORK -> "${unit(attacker, bare = true)} attacks ${tactic.targets.joinWithAnd(::unit)} at once"
            Motif.MATE_THREAT -> "${if (coachStrikes) "I" else "you"} attack ${unit(first)} and threaten checkmate on ${tactic.via} at the same time"
            Motif.CHECK_FIRST -> if (coachStrikes) "you have to deal with the check, and then I take ${unit(first)}" else "I have to deal with the check, and then you take ${unit(first)}"
            Motif.SKEWER -> "${unit(first)} has to move, and ${unit(attacker, bare = true)} takes the ${typeAt(tactic.targets[1])} behind it on ${tactic.targets[1]}"
            Motif.DISCOVERED_ATTACK ->
                if (typeAt(first) == "king") "moving the ${typeAt(tactic.via)} uncovers a check from ${unit(attacker)}" +
                    (tactic.targets.getOrNull(1)?.let { ", and ${unit(it)} falls next" } ?: "")
                else "moving the ${typeAt(tactic.via)} opens the line from ${unit(attacker)} to ${unit(first)}"
            Motif.REMOVED_GUARD -> "that takes the ${Renderer.name(positions[tactic.key].pieceAt(tactic.via!!)?.type)} guarding ${unit(first)}, which falls next"
            Motif.OVERLOADED_GUARD ->
                if (tactic.isDirect) whyItFalls() else "${unit(tactic.via!!)} can recapture, but then it no longer guards ${unit(first)}"
            Motif.DEFLECTION -> deflection(first)
            Motif.PIN -> "${unit(first)} is pinned to ${unit(tactic.targets[1], bare = true)} by ${unit(attacker)} and can’t get away"
            Motif.TRAPPED_PIECE -> "${unit(first)} is attacked and has no safe square"
            Motif.PROMOTION -> promotion()
            else -> whyItFalls()
        }
    }

    private fun deflection(target: Square): String {
        val post = tactic.via!!
        val shields = post in Lines.between(tactic.attacker, target)
        val job = if (shields) "shielding ${unit(target)} from ${unit(tactic.attacker)}" else "guarding ${unit(target)}"
        val takesBack = tactic.line[tactic.key + 1].to == tactic.line[tactic.key].to
        return when {
            takesBack -> "${unit(post)} can recapture, but then it stops $job"
            threatened.isCheck() -> "the check draws ${unit(post)} away from $job"
            Facts.threatenedMates(threatened, striker).isNotEmpty() -> "the threat of checkmate draws ${unit(post)} away from $job"
            else -> "that attacks ${unit(post)}, and once it moves it stops $job"
        }
    }

    private fun promotion(): String {
        val (mine, i, you) = if (coachStrikes) Triple("my", "I", "you") else Triple("your", "you", "I")
        val piece = Renderer.name(tactic.line[tactic.payoff].promotion)
        val isTaken = tactic.line.getOrNull(tactic.payoff + 1)?.to == tactic.line[tactic.payoff].to
        return if (isTaken && tactic.won.isNotEmpty()) "$mine pawn becomes a $piece, and even if $you take it $i win ${haul()}"
        else "$mine pawn gets through and becomes a $piece"
    }

    /** How a win without a name goes: every move of it, or the capture and what speaks against taking back. */
    fun unnamed(): String {
        val takesBack = tactic.line.getOrNull(1)?.to == tactic.line.first().to
        if (!tactic.isDirect || takesBack) return ": ${sans.joinToString(" ")}."
        return noWayBack()?.let { " with ${sans.first()}, and $it." } ?: " with ${sans.first()}. Recapturing would cost ${if (coachStrikes) "you" else "me"} more."
    }

    /** What keeps the other side from recapturing at all; null when it can. */
    fun noWayBack(): String? {
        val taken = positions[1]
        val other = if (coachStrikes) "you" else "me"
        return when {
            taken.legalMoves().any { taken.capturedSquare(it) == tactic.line.first().to } -> null
            taken.isCheck() -> "the check stops $other from recapturing"
            else -> "nothing can recapture"
        }
    }

    /** What a direct tactic takes. */
    fun victim(): String = start.capturedPiece(tactic.line.first())?.let { piece ->
        "${if (coachStrikes) "your" else "my"} ${Renderer.name(piece.type)} on ${start.capturedSquare(tactic.line.first())}"
    } ?: "material"

    fun capturer(): String = Renderer.name(start.pieceAt(tactic.attacker)?.type)

    /** Why a single capture wins. */
    fun whyItFalls(): String = when (tactic.motif) {
        Motif.HANGING -> "nothing was guarding it"
        Motif.CHEAPER_ATTACKER -> "it doesn’t matter that it was guarded, because ${if (coachStrikes) "my" else "your"} ${capturer()} is worth less"
        Motif.OUTNUMBERED -> "more pieces attacked it than guarded it"
        Motif.PINNED_GUARD -> "${unit(tactic.via!!)} looks like a guard, but it is pinned to ${if (coachStrikes) "your" else "my"} king"
        Motif.OVERLOADED_GUARD -> "${unit(tactic.via!!)} can recapture, but then ${if (coachStrikes) "I take" else "you take"} ${unit(tactic.targets[1])}"
        else -> sans.joinToString(" ")
    }

    fun outcome(): String = if (tactic.motif == Motif.PROMOTION) "" else " That wins ${if (coachStrikes) "me" else "you"} ${haul()}."

    /** "a rook for a knight", "two pawns". */
    fun haul(): String {
        fun list(types: List<PieceType>) = types.distinct().joinWithAnd { type ->
            val count = types.count { it == type }
            if (count == 1) "a ${Renderer.name(type)}" else "${NUMBERS.getOrElse(count) { "$count" }} ${Renderer.name(type)}s"
        }
        val won = tactic.won.ifEmpty { return "material" }
        return list(won) + if (tactic.paid.isEmpty()) "" else " for ${list(tactic.paid)}"
    }

    /** The trapped piece or the king. */
    fun cornered(): String = if (tactic.isMate) "king" else typeAt(tactic.targets.first())

    /** The mated king stands where it is mated, between the same pieces, before the first move. */
    fun isShutIn(): Boolean {
        val owner = striker.opposite
        val king = tactic.targets.first()
        fun walls(position: Position) = Facts.kingZone(position, owner).filter { position.pieceAt(it)?.side == owner }
        return start.kingSquare(owner) == king && walls(start).containsAll(walls(positions.last()))
    }

    /** The piece that made the played move, as it stands on the board now. */
    fun moved(reason: Reason): String = Renderer.name(start.pieceAt(reason.played.to)?.type)

    /** The moved piece no longer guards [what]. A pinned one can still look as if it did. */
    fun guardLost(reason: Reason, what: String): String {
        val post = reason.played.to
        val isPinned = reason.cause?.square in start.attackedSquares(post) && post in start.pinnedPieces(striker.opposite)
        return if (isPinned) "On $post your ${moved(reason)} is pinned to your king, so it no longer guards $what."
        else "Your ${Renderer.name(reason.cause?.mover)} was guarding $what until it moved."
    }

    /** "c2", or "your knight on c2" when the player had a piece there before the played move as well. */
    fun place(square: Square, reason: Reason): String =
        start.pieceAt(square)?.takeIf { it.side != striker && square != reason.played.to }?.let { "your ${Renderer.name(it.type)} on $square" } ?: square.name

    /** The piece that stood on [square] before the played move, whichever side it belongs to. */
    fun unitBefore(square: Square, reason: Reason): String = Renderer.name(
        when (square) {
            reason.played.from -> if (reason.played.promotion != null) PieceType.PAWN else start.pieceAt(reason.played.to)?.type
            reason.played.to -> reason.taken
            else -> start.pieceAt(square)?.type
        },
    )

    private fun typeAt(square: Square?): String = Renderer.name(square?.let(threatened::pieceAt)?.type)

    /** "my knight on c2" or "your king"; [bare] leaves out a square the move has already named. */
    private fun unit(square: Square, bare: Boolean = false): String {
        val piece = threatened.pieceAt(square)
        val owner = if ((piece?.side == striker) == coachStrikes) "my" else "your"
        val place = if (bare || piece?.type == PieceType.KING) "" else " on $square"
        return "$owner ${Renderer.name(piece?.type)}$place"
    }

    private fun unit(square: Square): String = unit(square, bare = false)

    private companion object {
        val NUMBERS = listOf("no", "one", "two", "three", "four")
    }
}

private const val ALL_MINOR_PIECES = 4

private fun <T> List<T>.joinWithAnd(text: (T) -> String): String = when (size) {
    0, 1 -> joinToString { text(it) }
    else -> dropLast(1).joinToString(", ") { text(it) } + " and " + text(last())
}
