// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.endings

import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import kotlin.math.abs
import kotlin.math.max

/**
 * A king with nothing left against a queen or a rook: the endings everybody
 * has to be able to win. The method is the same in all of them. Take squares
 * from the king, bring your own king when one piece cannot do it alone, and
 * leave it a move until it is checkmate.
 */
internal class LoneKing private constructor(val position: Position, val hunter: Side) {

    private val lone = hunter.opposite
    val square: Square = position.kingSquare(lone)

    /** The queens and rooks, the strongest first. */
    val majors: List<Square> = listOf(PieceType.QUEEN, PieceType.ROOK).flatMap { position.squaresOf(hunter, it) }

    private val covered: Set<Square> by lazy { position.pieces(hunter).keys.flatMapTo(HashSet()) { covers(it) } }

    /** Squares the lone king can walk to, one step after another, while no other piece moves; its own included. */
    val room: Set<Square> by lazy {
        val seen = hashSetOf(square)
        val next = ArrayDeque(seen)
        while (next.isNotEmpty()) {
            for (step in neighbors(next.removeFirst())) {
                if (step !in covered && position.pieceAt(step)?.side != hunter && seen.add(step)) next += step
            }
        }
        seen
    }

    /** Ranks and files between the kings. They may not touch, so two apart means that they face each other. */
    val kingsApart: Int get() = position.kingSquare(hunter).let { abs(it.file - square.file) + abs(it.rank - square.rank) }

    /** An unguarded queen or rook that the lone king can take. */
    val loosePiece: Square? get() = majors.firstOrNull { distance(it, square) == 1 && !position.isAttacked(it, hunter) }

    /** The kings stand on one rank or file with a single square between them, so neither can step forward. */
    private val kingsFaceEachOther: Boolean
        get() = kingsApart == 2

    /** The lone king can get to an unguarded rook with its next step. It never gets that near to a queen. */
    private val isRookInReach: Boolean
        get() = majors.any { position.pieceAt(it)?.type == PieceType.ROOK && distance(it, square) <= 2 && !position.isAttacked(it, hunter) }

    /** Moves until checkmate with the best play of both sides, for the endings that are solved exactly. */
    val mateIn: Int? by lazy { MateTable.distance(position) }

    /**
     * What to do next, for [hunter] to move. With one queen or rook only a
     * kind of move that brings checkmate closer comes up, by the exact table
     * for that piece and the king.
     * With more of them it is the ladder: one holds the line next to the
     * king, and another gives check on the king's own line.
     */
    fun step(): Step = when {
        loosePiece != null -> Step.SAVE
        majors.size > 1 -> ladderStep()
        else -> soloStep()
    }

    /** The line next to the king that is held already, if one is; where a check is ready or the push is short first. */
    val ladder: Ladder? by lazy {
        val held = Line.entries.flatMap { line -> majors.filter { abs(line.of(it) - line.of(square)) == 1 }.map { Ladder(it, line) } }.filter(::isClosed)
        held.minWithOrNull(compareBy({ rungs(it).none(::isSafeRung) }, { pushesLeft(it) }))
    }

    /** No square on the holder's line is open. A piece of its own side can cut it short. */
    private fun isClosed(ladder: Ladder): Boolean =
        Square.all.filter { ladder.line.of(it) == ladder.line.of(ladder.holder) }.all { it in covered || position.pieceAt(it)?.side == hunter }

    /** Checks on the king's own line while the holder stays where it is. The king has to step away from the holder. */
    private fun rungs(ladder: Ladder): List<Move> = position.legalMoves().filter {
        it.from in majors && it.from != ladder.holder && ladder.line.of(it.to) == ladder.line.of(square) && position.givesCheck(it) && after(it) != null
    }

    /** From farther away the piece can check again. Next to the king it gets attacked, and the other one would be tied to guarding it. */
    private fun isSafeRung(move: Move): Boolean =
        position.pieceAt(move.from)?.type == PieceType.QUEEN || distance(move.to, square) > 2 || distance(move.to, position.kingSquare(hunter)) == 1

    /** Lines between the king and the edge it is pushed to. */
    private fun pushesLeft(ladder: Ladder): Int =
        ladder.line.of(square).let { if (ladder.line.of(ladder.holder) < it) 7 - it else it }

    private fun ladderStep(): Step {
        val ladder = ladder ?: return Step.FENCE
        val isOwnKingInTheWay = ladder.line.of(position.kingSquare(hunter)) == ladder.line.of(square)
        return when {
            rungs(ladder).any(::isSafeRung) -> Step.DRIVE
            isOwnKingInTheWay -> Step.CLEAR
            else -> Step.REGROUP
        }
    }

    private fun soloStep(): Step {
        val now = room.size
        val king = position.kingSquare(hunter)
        val sound = position.legalMoves().mapNotNull { move -> after(move)?.let { move to it } }
        // The win needs no other piece, so the table holds with a bishop or a pawn on the board too, unless that one is in the way.
        val goal = MateTable.distanceWithMajorOnly(this)?.minus(1)
        val moves = sound.filter { (_, next) -> goal != null && MateTable.distanceWithMajorOnly(next) == goal }.ifEmpty { sound }
        val byKing = moves.filter { (move, _) -> move.from == king }.map { it.second }
        val byMajor = moves.filter { (move, _) -> move.from in majors }.map { it.second }
        val (checks, quiet) = byMajor.filterNot { it.isRookInReach }.partition { it.position.isCheck() }
        fun List<LoneKing>.takesRoom() = any { now - it.room.size > now / 5 }
        return when {
            kingsFaceEachOther && checks.takesRoom() -> Step.DRIVE
            quiet.takesRoom() -> Step.FENCE
            byKing.any { it.kingsApart < kingsApart } -> Step.APPROACH
            checks.takesRoom() -> Step.DRIVE
            position.pieceAt(majors.single())?.type == PieceType.ROOK && quiet.any { it.room.size <= now } -> Step.WAIT
            else -> Step.SQUEEZE
        }
    }

    /** Some move would leave the lone king without a move and without a check. */
    val isStalemateNear: Boolean by lazy { position.legalMoves().any { position.play(it).isStalemate() } }

    /** The ending after [move], unless it draws or gives a piece away. */
    private fun after(move: Move): LoneKing? {
        val next = position.play(move)
        if (next.isStalemate() || next.legalMoves().any(next::isCapture)) return null
        return of(next)
    }

    /** What the piece on [from] covers. The lone king is no shelter: a line goes on behind it. */
    private fun covers(from: Square): Set<Square> {
        val seen = position.attackedSquares(from)
        val piece = position.pieceAt(from)!!.type
        if (square !in seen || piece == PieceType.KNIGHT || piece == PieceType.PAWN || piece == PieceType.KING) return seen
        val file = (square.file - from.file).coerceIn(-1, 1)
        val rank = (square.rank - from.rank).coerceIn(-1, 1)
        val behind = generateSequence(square.offset(file, rank)) { if (position.pieceAt(it) == null) it.offset(file, rank) else null }
        return seen + behind
    }

    private fun neighbors(from: Square): List<Square> =
        (-1..1).flatMap { file -> (-1..1).mapNotNull { rank -> from.offset(file, rank).takeIf { file != 0 || rank != 0 } } }

    enum class Line(val of: (Square) -> Int) { RANK(Square::rank), FILE(Square::file) }

    /** One step of the ladder: [holder] keeps the king from crossing the [line] next to it. */
    class Ladder(val holder: Square, val line: Line)

    /** The next thing to do, in the order in which these endings are won. */
    enum class Step {
        /** The lone king attacks a piece that nothing guards. */
        SAVE,

        /** A quiet move takes a good part of the king's squares. */
        FENCE,

        /** The queen or rook has done what it can alone. */
        APPROACH,

        /** A check pushes the king back. */
        DRIVE,

        /** One piece holds the line, and the other cannot give check on the next one from a safe distance yet. */
        REGROUP,

        /** The hunter's own king stands on the line where the check has to come. */
        CLEAR,

        /** The rook keeps its line and hands over the move: now the lone king has to give way or step in front of the other. */
        WAIT,

        /** King and queen, or king and rook, together take the last squares. */
        SQUEEZE,
    }

    companion object {
        fun of(position: Position): LoneKing? = Side.entries.firstNotNullOfOrNull { hunter ->
            val isAlone = position.pieces(hunter.opposite).size == 1
            LoneKing(position, hunter).takeIf { isAlone && it.majors.isNotEmpty() }
        }

        /** In king's moves. */
        fun distance(a: Square, b: Square): Int = max(abs(a.file - b.file), abs(a.rank - b.rank))
    }
}
