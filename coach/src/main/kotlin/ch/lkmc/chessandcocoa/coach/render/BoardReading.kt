// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.render

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.endings.LoneKing
import ch.lkmc.chessandcocoa.coach.evidence.ClaimVerifier
import ch.lkmc.chessandcocoa.coach.evidence.Continuation
import ch.lkmc.chessandcocoa.coach.evidence.MoveEffect
import ch.lkmc.chessandcocoa.coach.facts.Facts
import ch.lkmc.chessandcocoa.coach.plan.PassedPawnTemplate

/**
 * A short annotation, with SAN as the subject. No claim about why anybody chose
 * the move. "My" pieces are those of [coach], "your" pieces the player's.
 */
internal fun Renderer.effect(effect: MoveEffect, coach: Side): String = with(effect) {
    if (after.isCheckmate()) return "gives checkmate"
    if (after.isStalemate()) return "leaves no legal move and draws by stalemate"
    hunt(this, coach)?.let { return it }
    val action = action(this, coach) ?: return furtherEffect(this, coach) ?: "moves the ${name(piece)} from ${move.from} to ${move.to}"
    if (checkers.isEmpty()) action else "$action and ${check(this, coach)}"
}

/**
 * What sets a better move apart from the [played] one, or null when nothing
 * on the board does. A plain check is no reason by itself, and neither is an
 * attack that threatens nothing or anything that the played move did as well.
 */
internal fun Renderer.benefit(effect: MoveEffect, coach: Side, played: MoveEffect?): String? = with(effect) {
    if (after.isCheckmate()) return effect(this, coach)
    pawnEnding(this, coach)?.let { return it.takeIf { _ -> played?.let { other -> pawnEnding(other, coach) } != it } }
    // Every legal move gets the king out of check, and which square it is blocked on is not the point.
    fun MoveEffect.blocks() = before.isCheck() && piece != PieceType.KING && captured == null
    val stepsAway = before.isCheck() && piece == PieceType.KING && captured == null
    val action = action(this, coach)
        ?.takeUnless { stepsAway || blocks() && played?.blocks() == true || it == played?.let { other -> action(other, coach) } }
    // Queens and rooks look at the center from anywhere, which decides little.
    val foothold = center.takeIf { checkers.isEmpty() && (piece == PieceType.PAWN || piece == PieceType.KNIGHT || piece == PieceType.BISHOP) }
    val mate = mateThreat?.takeIf { it != played?.mateThreat }?.let { "threatens checkmate on $it" }
    val change = mate ?: change(this, coach, threats, foothold.orEmpty(), played)
    when {
        action == null && (checkers.isEmpty() || change == null && checkers == listOf(move.to)) -> change
        checkers.isNotEmpty() -> listOfNotNull(action ?: change, check(this, coach)).joinToString(" and ")
        change != null && (mate != null || captured != null && (newPin != null || attacksPiece)) -> "$action and $change"
        else -> action
    }
}

/** What the move itself is, when that comes before anything it changes around it. */
private fun Renderer.action(effect: MoveEffect, coach: Side): String? = with(effect) {
    when {
        before.isCastling(move) -> "castles and brings the rook to ${if (move.to.file == 6) "f" else "d"}${move.to.rank + 1}"
        move.promotion != null -> "promotes the pawn to a ${name(piece)}"
        captured != null -> "takes ${owner(side.opposite, coach)} ${name(captured)} on ${before.capturedSquare(move)}" +
            if (before.isEnPassant(move)) " en passant" else ""
        before.isCheck() -> if (piece == PieceType.KING) "moves the king out of check" else "blocks the check on ${move.to}"
        else -> null
    }
}

internal fun Renderer.check(effect: MoveEffect, coach: Side): String = with(effect) {
    when {
        checkers.size > 1 -> "gives double check"
        checkers.first() == move.to -> "gives check"
        else -> "gives check with ${unit(after, checkers.first(), coach)}"
    }
}

private fun owner(side: Side, coach: Side) = if (side == coach) "my" else "your"

/** "my knight on c6" or "your knight on c6". */
private fun Renderer.unit(position: Position, square: Square, coach: Side): String =
    position.pieceAt(square)?.let { "${owner(it.side, coach)} ${name(it.type)} on $square" } ?: square.name

/** The most telling change, counting only these [attacks] and [center] squares, and nothing that [played] brings about too. */
private fun Renderer.change(
    effect: MoveEffect,
    coach: Side,
    attacks: List<Pair<Square, Square>>,
    center: List<Square>,
    played: MoveEffect?,
): String? = with(effect) {
    fun unit(square: Square) = unit(after, square, coach)
    newPin?.takeIf { it.key != played?.newPin?.key }?.let { (target, from) ->
        return "pins ${unit(target)} to ${owner(side.opposite, coach)} king" + if (from == move.to) "" else " with ${unit(from)}"
    }
    if (offersTrade && played?.offersTrade != true) return "offers to trade ${name(piece)}s"
    if (pushesPassedPawn && !attacksPiece && played?.pushesPassedPawn != true) return "pushes the passed pawn toward promotion"
    val own = attacks.filter { (_, target) -> played == null || played.attacks.none { it.second == target } }
    own.firstOrNull()?.let { (from, target) ->
        if (from == unpinned) return "unpins ${unit(from)}, which now attacks ${unit(target)}"
        if (from != move.to) return "opens an attack by ${unit(from)} on ${unit(target)}"
        val second = own.drop(1).firstOrNull { it.first == from }?.second
        return "attacks ${unit(target)}" + (second?.let { " and ${unit(it)}" } ?: "")
    }
    guards.firstOrNull { played == null || it !in played.guards }
        ?.let { return "defends ${owner(side, coach)} attacked ${name(after.pieceAt(it)?.type)} on $it" }
    unpinned?.takeIf { it != played?.unpinned }?.let { return "unpins ${unit(it)}" }
    val gained = center.filter { played == null || it !in played.center }
    freedBishop?.takeIf { it != played?.freedBishop }
        ?.let { return "opens a diagonal for ${unit(it)}" + (gained.firstOrNull()?.let { sq -> " and covers $sq" } ?: "") }
    val control = gained.takeIf { it.isNotEmpty() }?.joinToString(" and ")
    if (develops && played?.develops != true) return "brings the ${name(piece)} off the back rank" + (control?.let { " and covers $it" } ?: "")
    if (control != null) return "adds control of $control in the center"
    closedBishop?.takeIf { it != played?.closedBishop }?.let { return "closes the diagonal of ${unit(it)}" }
    if (opensFile && captured == null && !(played?.opensFile == true && played.move.to.file == move.to.file)) return "puts the rook on the open ${move.to.name.first()}-file"
    null
}

/** What the move changes for other pieces, or for its own reach; null for a move that only goes somewhere. */
internal fun Renderer.furtherEffect(effect: MoveEffect, coach: Side): String? = with(effect) {
    if (checkers.isNotEmpty()) return check(this, coach)
    change(this, coach, attacks, center, played = null)?.let { return it }
    val targets = after.attackedSquares(move.to).filter { after.pieceAt(it) == null && move.to in Facts.effectiveAttackers(after, it, side) }
    val gained = targets.firstOrNull { it !in before.attackedSquares(move.from) && it != move.from }
    if (gained != null && piece != PieceType.KING) "brings $gained under the ${name(piece)}’s control" else null
}

internal fun Renderer.annotate(change: MoveEffect, san: String, coach: Side): String {
    val defense = if (Facts.threatenedMates(change.before, change.side.opposite).isNotEmpty() &&
        Facts.mateInOneMoves(change.after).isEmpty() && !change.after.isCheckmate()
    ) " That stops the immediate mate." else ""
    return "$san ${effect(change, coach)}.$defense"
}

internal fun Renderer.captureReply(line: Continuation): String {
    val position = Position.fromFen(line.startFen).play(line.moves.first())
    val capture = line.moves[1]
    val attacker = name(position.pieceAt(capture.from)?.type)
    val special = if (position.isEnPassant(capture)) " en passant" else ""
    val answer = line.sans.getOrNull(2)?.let { " You could recapture with $it." }.orEmpty()
    return "After ${line.sans.first()}, my $attacker on ${capture.from} could take it$special with ${line.sans[1]}.$answer"
}

/** Current facts and a question to investigate, independent of engine scores and hidden plans. */
data class BoardReading(val question: String, val material: String, val changes: List<String>)

internal fun Renderer.readBoard(game: Game): BoardReading {
    val pos = game.current
    val latest = maxOf(0, game.ply - 2) until game.ply
    val changes = latest.mapNotNull { ply ->
        val move = game.moves[ply]
        val before = game.positions[ply]
        val change = ClaimVerifier.effect(before, move) ?: return@mapNotNull null
        val label = moveLabel(before.fullmoveNumber, before.sideToMove == Side.WHITE, before.san(move))
        val who = if (before.sideToMove == pos.sideToMove) "You" else "Me"
        "$who · $label ${effect(change, coach = pos.sideToMove.opposite)}.${mateDistance(change)}"
    }
    return BoardReading(question(game), listOfNotNull(material(pos), drawAhead(game)).joinToString(" "), changes)
}

private fun Renderer.material(pos: Position): String {
    val side = pos.sideToMove
    fun extra(owner: Side, article: String = "a "): String = PieceType.entries.mapNotNull { type ->
        val count = pos.squaresOf(owner, type).size - pos.squaresOf(owner.opposite, type).size
        when {
            count <= 0 -> null
            count == 1 -> "$article${name(type)}"
            else -> "$count ${name(type)}s"
        }
    }.joinWithAnd { it }
    val yours = extra(side)
    val mine = extra(side.opposite)
    return when {
        yours.isEmpty() && mine.isEmpty() -> "Material is even."
        yours.isEmpty() -> "I’m up $mine."
        mine.isEmpty() -> "You’re up $yours."
        else -> "You have $yours for my ${extra(side.opposite, article = "")}."
    }
}

internal fun Renderer.question(game: Game): String {
    val pos = game.current
    val us = pos.sideToMove
    if (pos.isCheck()) {
        val checkers = pos.attackers(pos.kingSquare(us), us.opposite)
        val source = checkers.joinToString(" and ") { "${name(pos.pieceAt(it)?.type)} on $it" }
        val replies = pos.legalMoves()
        val options = replies.map { move ->
            when {
                pos.capturedSquare(move) in checkers -> "take the attacker"
                move.from == pos.kingSquare(us) -> "move your king"
                else -> "block the check"
            }
        }.distinct()
        return "My $source ${if (checkers.size == 1) "gives" else "give"} check. " +
            if (options.size == 1) "You must ${options.first()}." else "Should you ${options.joinToString(" or ")}?"
    }

    // Ask about the vulnerable king first, leaving the exact move for the hint.
    if (Facts.mateInOneMoves(pos).isNotEmpty()) {
        return "Look at my king on ${pos.kingSquare(us.opposite)}. Which check would cut off every escape?"
    }
    LoneKing.of(pos)?.let { return if (it.hunter == us) question(it) else lastStand(it) }
    Facts.threatenedMates(pos, us.opposite).firstOrNull()?.let { mate ->
        val source = name(pos.pieceAt(mate.from)?.type)
        return "Can my $source on ${mate.from} trap your king on ${pos.kingSquare(us)}?"
    }

    val pressure = pos.pieces().entries.filter { it.value.type != PieceType.KING }.mapNotNull { (target, piece) ->
        val attacker = Facts.effectiveAttackers(pos, target, piece.side.opposite)
            .filter { pos.pieceAt(it)?.type != PieceType.KING }
            .minByOrNull { Facts.pieceValue(pos.pieceAt(it)) } ?: return@mapNotNull null
        val loose = Facts.defenders(pos, target).isEmpty()
        val cheaper = Facts.pieceValue(pos.pieceAt(attacker)) < piece.type.value
        if (!loose && !cheaper) return@mapNotNull null
        target to attacker
    }.maxByOrNull { Facts.pieceValue(pos.pieceAt(it.first)) }
    pressure?.let { (target, attacker) ->
        val victim = pos.pieceAt(target)!!
        val source = name(pos.pieceAt(attacker)?.type)
        return if (victim.side == us) "My $source on $attacker attacks your ${name(victim.type)} on $target. What happens if you ignore it?"
        else "Your $source on $attacker attacks my ${name(victim.type)} on $target. What could I play after a capture?"
    }

    for (owner in listOf(us.opposite, us)) {
        val pawn = PassedPawnTemplate.bind(game, owner).firstOrNull()?.square ?: continue
        val goal = Square.of(pawn.file, if (owner == Side.WHITE) 7 else 0)
        return if (owner == us) "Your passed pawn on $pawn is heading for $goal. Which piece could help it advance?"
        else "My passed pawn on $pawn is heading for $goal. Can you stop it or make a stronger threat?"
    }
    tradeWhenAhead(game)?.let { return it }
    if (pos == Position.initial()) return "Which pawn move would occupy d4 or e4 and free a bishop?"
    val home = if (us == Side.WHITE) 0 else 7
    val development = pos.legalMoves().filter {
        it.from.rank == home && it.to.rank != home && pos.pieceAt(it.from)?.type in listOf(PieceType.KNIGHT, PieceType.BISHOP)
    }
    for (target in Facts.center) {
        val piece = pos.pieceAt(target) ?: continue
        if (piece.side == us) continue
        if (development.any { it.to in Facts.effectiveAttackers(pos.play(it), target, us) }) {
            return "My ${name(piece.type)} occupies $target. Can you develop a knight or bishop and attack it in one move?"
        }
    }
    development.firstOrNull()?.let { minor ->
        return "Your ${name(pos.pieceAt(minor.from)?.type)} is on ${minor.from}. Where could it join the fight for the center?"
    }
    if (pos.legalMoves().any(pos::isCastling)) return "You can castle. Which lines would open toward your king if it stayed on ${pos.kingSquare(us)}?"
    val contested = Facts.center.firstOrNull { pos.isAttacked(it, us) && pos.isAttacked(it, us.opposite) }
    if (contested != null) return "Both sides cover $contested. Who could recapture there after an exchange?"
    return "Compare the kings on ${pos.kingSquare(us)} and ${pos.kingSquare(us.opposite)}. After your move, what checks could I give?"
}

/** Goal before the move is revealed. Name a piece and a task, leaving the destination to find. */
internal fun Renderer.idea(change: MoveEffect): String = with(change) {
    val pieceName = name(before.pieceAt(move.from)?.type)
    val lead = "Look at your $pieceName on ${move.from}."
    val goal = when {
        after.isCheckmate() -> "Can it deliver checkmate?"
        LoneKing.of(before)?.hunter == side && move.promotion == null ->
            if (piece == PieceType.KING) "How can it help to take squares from my king?" else "Where does it leave my king the fewest squares, but at least one?"
        before.isCheck() -> "How can it get you out of check?"
        Facts.threatenedMates(before, side.opposite).isNotEmpty() && Facts.mateInOneMoves(after).isEmpty() ->
            "How could it prevent mate on the next move?"
        move.promotion != null -> "Which promotion would work best?"
        before.isCastling(move) -> "Can you shelter it and bring a rook into play together?"
        captured != null -> "What could I do if you took my ${name(captured)}?"
        after.isCheck() -> "Can you give check and force a reply?"
        newPin != null -> "Can you pin a piece to my king?"
        attacks.isNotEmpty() -> "Can you put pressure on my ${name(after.pieceAt(attacks.first().second)?.type)} on ${attacks.first().second}?"
        guards.isNotEmpty() -> "Can you add a defender to ${guards.first()}?"
        freedBishop != null -> "Can you open a diagonal for your bishop on $freedBishop?"
        center.isNotEmpty() -> "How could it control ${center.first()}?"
        else -> "Compare its destinations. Which would let me give check or win material?"
    }
    "$lead $goal"
}
