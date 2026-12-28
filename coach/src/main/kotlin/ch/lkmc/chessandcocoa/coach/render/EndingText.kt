// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.render

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.endings.KingAndPawn
import ch.lkmc.chessandcocoa.coach.endings.LoneKing
import ch.lkmc.chessandcocoa.coach.evidence.ClaimVerifier
import ch.lkmc.chessandcocoa.coach.evidence.MoveEffect
import ch.lkmc.chessandcocoa.coach.facts.Facts

/** The question for the next step against my lone king. It names the kind of move to look for, not the move. */
internal fun Renderer.question(ending: LoneKing): String {
    val room = squares(ending.room.size)
    val piece = name(ending.position.pieceAt(ending.majors.first())?.type)
    val several = ending.majors.size > 1
    val ladder = ending.ladder?.takeIf { several }?.let {
        "Your ${name(ending.position.pieceAt(it.holder)?.type)} on ${it.holder} keeps my king from crossing ${line(it.line, it.holder)}."
    }
    val step = when (ending.step()) {
        LoneKing.Step.SAVE -> ending.loosePiece!!.let {
            return "My king attacks your ${name(ending.position.pieceAt(it)?.type)} on $it, and nothing guards it. Where is it safe and still in my king’s way?"
        }
        LoneKing.Step.FENCE ->
            if (several) "My king can still walk to $room. Which rank or file right next to my king could one piece guard, so that another can push it back?"
            else "My king can still walk to $room. Which $piece move, without a check, takes the most of them away?"
        LoneKing.Step.APPROACH -> "Your $piece keeps my king to $room, but it can’t give checkmate alone. How can your king come closer?"
        LoneKing.Step.DRIVE -> ladder?.let { "$it Which safe check on ${line(ending)} pushes my king back?" }
            ?: "My king can walk to $room. Which check with your $piece makes it step back?"
        LoneKing.Step.REGROUP -> "$ladder The next check belongs on ${line(ending)}, but not from right beside my king. Which move prepares it?"
        LoneKing.Step.CLEAR -> "$ladder The next check belongs on ${line(ending)}, but your own king stands there. Where can it go without blocking a piece?"
        LoneKing.Step.WAIT -> "Your $piece already keeps my king to $room. Which $piece move holds that line, out of my king’s reach, so that my king has to give way?"
        LoneKing.Step.SQUEEZE -> "My king can walk to $room. Which move takes one more away and still leaves it a move?"
    }
    return if (ending.isStalemateNear) "$step Take care: some moves here are stalemate, and that is a draw." else step
}

/** The rank or file of the lone king on which the next check of the ladder comes. */
private fun line(ending: LoneKing) = line(ending.ladder!!.line, ending.square)

private fun line(line: LoneKing.Line, square: Square) = when (line) {
    LoneKing.Line.RANK -> "rank ${square.rank + 1}"
    LoneKing.Line.FILE -> "the ${square.name.first()}-file"
}

/** The player's own king is alone. */
internal fun Renderer.lastStand(ending: LoneKing): String {
    val king = ending.square
    val isOnEdge = king.file == 0 || king.file == 7 || king.rank == 0 || king.rank == 7
    return if (isOnEdge) "Your king is alone on the edge, where checkmate is easiest. If I leave you no legal move without giving check, the game is a draw."
    else "Your king is alone. Which move keeps it away from the edge, where checkmate is easiest?"
}

/** What a move does in the hunt for a lone king; null for the lone king's own moves and in every other position. */
internal fun Renderer.hunt(effect: MoveEffect, coach: Side): String? = with(effect) {
    val earlier = LoneKing.of(before)?.takeIf { it.hunter == side } ?: return null
    val now = LoneKing.of(after) ?: return null
    if (move.promotion != null) return null
    val whose = if (side == coach) "your" else "my"
    val from = earlier.room.size
    val to = now.room.size
    val room = when {
        to < from -> "leaves $whose king ${squares(to)} to walk to instead of $from"
        to > from -> "leaves $whose king more room, ${squares(to)} instead of $from"
        else -> null
    }
    val nearer = now.kingsApart < earlier.kingsApart
    when {
        piece == PieceType.KING && nearer -> "brings the king closer" + (room?.let { " and $it" } ?: "")
        checkers.isNotEmpty() -> check(this, coach) + (room?.let { " and $it" } ?: "")
        else -> room ?: "leaves $whose king the same ${squares(to)}"
    }
}

/** How much closer the hunt has come, where that is known for certain. */
internal fun mateDistance(effect: MoveEffect): String {
    val moves = LoneKing.of(effect.after)?.takeIf { it.hunter == effect.side }?.mateIn?.takeIf { it > 0 } ?: return ""
    return " With best play, checkmate is ${if (moves == 1) "one move" else "$moves moves"} away."
}

/** How the better king move holds or takes the point in a king and pawn ending; null when no name fits. */
internal fun Renderer.pawnEnding(effect: MoveEffect, coach: Side): String? = with(effect) {
    if (piece != PieceType.KING || KingAndPawn.pawnSide(after) == null) return null
    if (facesKing(after)) {
        val other = if (side == coach) "you have" else "I have"
        val mustGiveWay = after.legalMoves().all { after.pieceAt(it.from)?.type == PieceType.KING }
        return "puts the kings face to face with one square between them" + (if (mustGiveWay) ", so $other to give way" else "") + ". That is called the opposition"
    }
    val pawnSide = KingAndPawn.pawnSide(after)!!
    val pawn = after.squaresOf(pawnSide, PieceType.PAWN).single()
    val ahead = if (pawnSide == Side.WHITE) move.to.rank - pawn.rank else pawn.rank - move.to.rank
    val wasAhead = if (pawnSide == Side.WHITE) move.from.rank - pawn.rank else pawn.rank - move.from.rank
    fun inFront(square: Square, lead: Int) = lead > 0 && kotlin.math.abs(square.file - pawn.file) <= 1
    if (!inFront(move.to, ahead) || wasAhead >= ahead && side == pawnSide) return null
    return if (inFront(move.from, wasAhead)) "keeps the king in front of the pawn" else "brings the king out in front of the pawn"
}

/** The kings stand on one rank or file with a single square between them. */
private fun facesKing(position: Position): Boolean {
    val a = position.kingSquare(Side.WHITE)
    val b = position.kingSquare(Side.BLACK)
    return LoneKing.distance(a, b) == 2 && (a.file == b.file || a.rank == b.rank)
}

/** A trade to look for when the player is a piece or more ahead, as long as enough is left to give checkmate. */
internal fun Renderer.tradeWhenAhead(game: Game): String? {
    val position = game.current
    val side = position.sideToMove
    if (position.material(side) - position.material(side.opposite) < PieceType.KNIGHT.value) return null
    val trade = position.legalMoves().mapNotNull { move ->
        val piece = position.pieceAt(move.from)!!.type
        if (piece == PieceType.PAWN || piece == PieceType.KING) return@mapNotNull null
        val canStillWin = (position.pieces(side) - move.from).values.any { it.type in WINS_ALONE }
        if (!canStillWin) return@mapNotNull null
        val isEven = position.capturedPiece(move)?.type == piece && position.see(move) == 0
        piece.takeIf { isEven || position.capturedPiece(move) == null && ClaimVerifier.effect(position, move)?.let { it.offersTrade && it.stays } == true }
    }.maxByOrNull { it.value } ?: return null
    return "You are ahead, so even trades usually help you. How could you trade ${name(trade)}s?"
}

/** A draw that is coming up without anybody offering one. */
internal fun Renderer.drawAhead(game: Game): String? {
    val position = game.current
    val key = position.repetitionKey()
    if (game.positions.count { it.repetitionKey() == key } == 2) return "We have had this position twice. The third time is a draw."
    val left = (FIFTY_MOVES - position.halfmoveClock + 1) / 2
    if (left > WARN_MOVES) return null
    return "In ${if (left == 1) "one more move" else "$left moves"} without a capture or a pawn move, the game is a draw."
}

private fun squares(count: Int) = if (count == 1) "one square" else "$count squares"

/** With one of these left, a king can still win. A pawn can become a queen. */
private val WINS_ALONE = setOf(PieceType.QUEEN, PieceType.ROOK, PieceType.PAWN)

/** Counted in single moves, as the rule's clock does. */
private const val FIFTY_MOVES = 100
private const val WARN_MOVES = 20
