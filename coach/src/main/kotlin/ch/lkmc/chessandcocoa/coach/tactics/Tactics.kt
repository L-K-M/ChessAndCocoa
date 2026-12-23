// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.tactics

import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.facts.Facts
import kotlinx.serialization.Serializable

/** How a line wins, by the names chess players use. A name is given only where the board fits it exactly. */
@Serializable
enum class Motif {
    MATE,
    BACK_RANK_MATE,
    SMOTHERED_MATE,

    /** Nothing guards the piece. */
    HANGING,

    /** Guarded, but the capturing piece is worth less. */
    CHEAPER_ATTACKER,

    /** Guarded, but by fewer pieces than attack it. */
    OUTNUMBERED,

    /** Every guard is pinned to the king. */
    PINNED_GUARD,
    FORK,

    /** An attack on a piece together with a threat of mate. */
    MATE_THREAT,

    /** A check while a piece is under attack. The check has to be answered, and the piece falls. */
    CHECK_FIRST,
    SKEWER,
    DISCOVERED_ATTACK,

    /** The guard is captured first. */
    REMOVED_GUARD,

    /** One guard has two jobs and can only do one. */
    OVERLOADED_GUARD,

    /** A piece is drawn off its post, or off the line it was closing. */
    DEFLECTION,
    PIN,
    TRAPPED_PIECE,
    PROMOTION,

    /** Wins by force, without one name for the reason. */
    COMBINATION,
}

/**
 * A win for the side to move at the start of [line] (the striker), by mate or
 * by material it keeps. The move at index [key] makes the threat and the one
 * at [payoff] collects; for a direct capture they are the same move.
 *
 * [attacker] and [targets] name squares in the position after the key move,
 * or before it when the key move itself collects. [via] is the piece the
 * motif turns on: the guard, or the piece that uncovered the attack.
 * [owed] is what the striker had just lost to the move before [line]; the win
 * is counted after getting that back, so an even trade is not a win.
 */
@Serializable
data class Tactic(
    val motif: Motif,
    val line: List<Move>,
    val key: Int,
    val payoff: Int,
    val attacker: Square,
    val targets: List<Square>,
    val via: Square? = null,
    val owed: PieceType? = null,
    /**
     * Pieces taken and given up, with equal ones cancelled. A promotion gives
     * a pawn for a new piece. Empty for mate, or when the line ends mid-exchange.
     */
    val won: List<PieceType> = emptyList(),
    val paid: List<PieceType> = emptyList(),
    /** Material gained, in [PieceType.value] units; 0 for mate. */
    val gain: Int = 0,
) {
    /** The capture or mate works at once, with no threat to set up. */
    val isDirect: Boolean get() = payoff == 0
    val isNamed: Boolean get() = motif != Motif.COMBINATION

    /** Every move up to the promotion is a step of the same pawn. */
    val isPawnRun: Boolean get() = motif == Motif.PROMOTION &&
        line.take(payoff + 1).filterIndexed { ply, _ -> ply % 2 == 0 }.zipWithNext().all { (step, next) -> step.to == next.from }

    val isMate: Boolean get() = motif in MATES

    private companion object {
        val MATES = setOf(Motif.MATE, Motif.BACK_RANK_MATE, Motif.SMOTHERED_MATE)
    }
}

/**
 * Reads the reason out of a winning line. A pure function of the start
 * position and the moves, so a claim built on a [Tactic] can be checked by
 * finding it again (`ClaimVerifier`). The engine supplies the line; nothing
 * here judges whether the replies in it are best.
 */
object Tactics {

    /**
     * What the side to move wins from [start] along [line], or null when the
     * line is illegal, wins nothing lasting, or takes too long to follow. The
     * result holds the shortest part of the line that shows it, and finding
     * again from that part gives the same result.
     */
    fun find(start: Position, line: List<Move>, owed: PieceType? = null): Tactic? {
        val walk = Walk.of(start, line, owed) ?: return null
        if (walk.positions.last().isCheckmate()) return walk.takeIf { it.moves.size % 2 == 1 }?.let(::mate)

        val whole = walk.take(minOf(walk.moves.size, MAX_PLIES))
        val total = whole.total()
        // The first substantial gain that lasts explains more than whatever else the line picks up later.
        // When that comes too late to follow, a smaller early one is still worth pointing out.
        return listOf(maxOf(PieceType.PAWN.value, total * 2 / 5), PieceType.PAWN.value).distinct()
            .firstNotNullOfOrNull { enough -> gain(whole, enough)?.takeIf(::canBeFollowed) }
    }

    /** What the side to move is ahead at the end of [line], in [PieceType.value] units. */
    fun balance(start: Position, line: List<Move>, owed: PieceType? = null): Int {
        val walk = Walk.of(start, line, owed) ?: return 0
        return walk.take(minOf(walk.moves.size, MAX_PLIES)).total()
    }

    /** Whether the piece on [square] is lost somewhere along [line], for less than half its worth. */
    fun falls(start: Position, line: List<Move>, square: Square): Boolean {
        var position = start
        var at = square
        var captured = 0
        line.forEach { move ->
            if (!position.isLegal(move)) return false
            if (position.capturedSquare(move) == at) return (position.see(move) - captured) * 2 >= Facts.pieceValue(position.pieceAt(at))
            if (move.from == at) {
                captured += Facts.pieceValue(position.capturedPiece(move))
                at = move.to
            }
            position = position.play(move)
        }
        return false
    }

    /** Whether the pawn on [square] promotes somewhere along [line] and the new piece is still there at the end. */
    fun promotes(start: Position, line: List<Move>, square: Square): Boolean {
        var position = start
        var at = square
        var isPromoted = false
        line.forEach { move ->
            if (!position.isLegal(move) || position.capturedSquare(move) == at) return false
            if (move.from == at) {
                at = move.to
                isPromoted = isPromoted || move.promotion != null
            }
            position = position.play(move)
        }
        return isPromoted
    }

    /**
     * A name says enough about a longer line. Without one the reader has to
     * play through every move. A pawn that only walks is easy to follow.
     */
    private fun canBeFollowed(tactic: Tactic) = tactic.isPawnRun ||
        tactic.key <= MAX_KEY && (tactic.isNamed || tactic.payoff <= MAX_KEY && tactic.line.size <= MAX_UNNAMED_PLIES)

    private fun gain(whole: Walk, enough: Int): Tactic? {
        val end = (1..whole.moves.size).firstOrNull {
            whole.settled(it) >= enough && whole.lasting(it) >= enough && whole.settled(whole.quietFrom(it)) >= enough
        } ?: return null
        val shown = whole.take(whole.quietFrom(end))
        if (shown.moves.size < whole.moves.size) return find(shown.positions.first(), shown.moves, shown.owed)

        val payoff = (0 until end).lastOrNull { it % 2 == 0 && shown.collects(it) } ?: return null
        return classify(shown, payoff)
    }

    private fun mate(walk: Walk): Tactic {
        val last = walk.moves.lastIndex
        val after = walk.positions.last()
        val king = after.kingSquare(after.sideToMove)
        val mover = walk.moves[last].to
        val checker = after.attackers(king, walk.striker).let { if (mover in it) mover else it.first() }

        val home = if (after.sideToMove == Side.WHITE) 0 else 7
        val neighbours = Facts.kingZone(after, after.sideToMove)
        val (blocked, open) = neighbours.filter { it.rank != king.rank }.partition { after.pieceAt(it)?.side == after.sideToMove }
        val motif = when {
            after.pieceAt(checker)?.type == PieceType.KNIGHT &&
                neighbours.all { after.pieceAt(it)?.side == after.sideToMove } -> Motif.SMOTHERED_MATE
            king.rank == home && checker.rank == home && blocked.size > open.size && after.pieceAt(checker)?.type in ROOK_LIKE -> Motif.BACK_RANK_MATE
            else -> Motif.MATE
        }
        return Tactic(motif, walk.moves, last, last, checker, listOf(king))
    }

    private fun classify(walk: Walk, payoff: Int): Tactic? {
        val (won, paid) = walk.haul()
        val capture = walk.moves[payoff]
        val position = walk.positions[payoff]
        val victim = position.capturedSquare(capture) ?: capture.to

        fun tactic(motif: Motif, key: Int, attacker: Square, targets: List<Square>, via: Square? = null) =
            Tactic(motif, walk.moves, key, payoff, attacker, targets, via, walk.owed, won, paid, walk.settled(walk.moves.size))

        capture.promotion?.let { new ->
            val promotion = tactic(Motif.PROMOTION, payoff, capture.from, listOf(capture.to))
            val taken = if (walk.lasts(payoff)) won - new else won
            if (!position.isCapture(capture) || taken.isEmpty() && canBeFollowed(promotion)) return promotion
        }
        if (payoff == 0) return direct(position, capture, victim).let { tactic(it.motif, 0, it.attacker, it.targets, it.via) }

        val latest = threat(walk, payoff, victim)?.let { tactic(it.motif, payoff - 2, it.attacker, it.targets, it.via) }
        if (latest != null && latest.key <= MAX_KEY) return latest
        for (key in 0..minOf(payoff - 4, MAX_KEY) step 2) {
            standing(walk, key, walk.trace(victim, payoff, key + 1))?.let { return tactic(it.motif, key, it.attacker, it.targets) }
        }
        if (latest != null || givenAway(walk, payoff)) return latest
        // A capture that was only possible because of the moves before it needs more than "it was hanging".
        return tactic(Motif.COMBINATION, payoff, capture.from, listOf(victim))
    }

    /** The owner let the piece go with a free move: before that move, nothing threatened to win it. */
    private fun givenAway(walk: Walk, payoff: Int): Boolean {
        val threatened = walk.positions[payoff - 1]
        val reply = walk.moves[payoff - 1]
        // Taking back is no free move.
        val takesBack = reply.to == walk.moves[payoff - 2].to && walk.collects(payoff - 2)
        if (walk.moves[payoff].to == reply.to || takesBack || pressed(threatened)) return false
        return threatened.passTurn()?.let { it.isLegal(walk.moves[payoff]) && it.see(walk.moves[payoff]) > 0 } != true
    }

    /** The side to move is in check, or mated next if it does nothing. */
    private fun pressed(position: Position) = position.isCheck() || position.passTurn()?.let(Facts::mateInOneMoves).orEmpty().isNotEmpty()

    /** A fork or trap that the owner can put off with other moves, but not escape. */
    private fun standing(walk: Walk, key: Int, victim: Square): Threat? {
        val threatened = walk.positions[key + 1]
        val worker = walk.moves[key].to
        val hit = if (victim in threatened.attackedSquares(worker)) forked(threatened, worker, victim) else emptyList()
        return if (hit.size >= 2) Threat(Motif.FORK, worker, hit) else trapped(threatened, victim)
    }

    /** Why a capture wins by itself. */
    private fun direct(position: Position, capture: Move, victim: Square): Threat {
        fun because(motif: Motif, via: Square? = null, also: Square? = null) = Threat(motif, capture.from, listOfNotNull(victim, also), via)
        val owner = position.sideToMove.opposite
        val after = position.play(capture)
        val recaptures = after.legalMoves().filter { after.capturedSquare(it) == capture.to }
        val guards = position.attackers(victim, owner)
        val (pinned, free) = (guards - position.kingSquare(owner)).partition { it in position.pinnedPieces(owner) }

        if (recaptures.isEmpty()) {
            return when {
                guards.isEmpty() -> because(Motif.HANGING)
                // A guard that could move is kept from taking back by a check.
                free.isNotEmpty() -> because(Motif.COMBINATION)
                pinned.isNotEmpty() -> because(Motif.PINNED_GUARD, pinned.first())
                // Only the king "guarded" it, and may not step into the attack.
                else -> because(Motif.OUTNUMBERED)
            }
        }
        val attackerValue = Facts.pieceValue(position.pieceAt(capture.from))
        val cheaper = position.pieceAt(capture.from)?.type != PieceType.KING && attackerValue < Facts.pieceValue(position.pieceAt(victim))
        if (cheaper) return because(Motif.CHEAPER_ATTACKER)
        if (position.see(capture) > 0) return because(if (takesLast(after, capture.to)) Motif.OUTNUMBERED else Motif.COMBINATION)
        return tiedGuard(position, after, capture, recaptures) ?: because(Motif.COMBINATION)
    }

    /** With every piece taking on [square] that can, cheapest first, the side to move runs out before the other one. */
    private tailrec fun takesLast(position: Position, square: Square): Boolean {
        fun cheapest(board: Position) = board.legalMoves().filter { board.capturedSquare(it) == square }
            .minByOrNull { Facts.pieceValue(board.pieceAt(it.from)) }
        val taken = cheapest(position)?.let(position::play) ?: return true
        val takenBack = cheapest(taken)?.let(taken::play) ?: return false
        return takesLast(takenBack, square)
    }

    /** Taking back is possible, but whichever piece does it lets something bigger fall. */
    private fun tiedGuard(position: Position, after: Position, capture: Move, recaptures: List<Move>): Threat? {
        val balance = Facts.pieceValue(position.capturedPiece(capture)) - Facts.pieceValue(position.pieceAt(capture.from))
        val punished = recaptures.mapNotNull { recapture ->
            val next = after.play(recapture)
            val (here, elsewhere) = next.legalMoves().filter(next::isCapture).partition { it.to == capture.to }
            // A recapture that loses the exchange on the square itself was no guard.
            if (balance + (here.maxOfOrNull(next::see) ?: 0) >= PieceType.PAWN.value) return@mapNotNull null
            val follow = elsewhere.maxByOrNull(next::see) ?: return null
            if (balance + next.see(follow) < PieceType.PAWN.value) return null
            recapture.from to next.capturedSquare(follow)!!
        }
        val (guard, second) = punished.firstOrNull() ?: return null
        return Threat(Motif.OVERLOADED_GUARD, capture.from, listOf(position.capturedSquare(capture)!!, second), guard)
    }

    private data class Threat(val motif: Motif, val attacker: Square, val targets: List<Square>, val via: Square? = null)

    /** The threat made one move before the payoff, when it has a name. */
    private fun threat(walk: Walk, payoff: Int, victim: Square): Threat? {
        val key = walk.moves[payoff - 2]
        val reply = walk.moves[payoff - 1]
        val capture = walk.moves[payoff]
        val before = walk.positions[payoff - 2]
        val threatened = walk.positions[payoff - 1]
        val collecting = walk.positions[payoff]
        val striker = walk.striker
        val owner = striker.opposite

        val worker = key.to
        val captor = capture.from
        // The victim may have moved, or taken the attacker, and still been lost.
        val stood = if (reply.to == victim) reply.from else victim
        val stayed = captor != worker && before.pieceAt(captor) == collecting.pieceAt(captor)

        // Uncovered: the captor stood still while the key move left its line, and nothing else stands on it.
        val path = Lines.between(captor, victim)
        if (stayed && key.from in path && path.all { threatened.pieceAt(it) == null } && threatened.pieceAt(victim)?.side == owner) {
            return Threat(Motif.DISCOVERED_ATTACK, captor, listOf(victim), worker)
        }
        val king = threatened.kingSquare(owner)
        val uncovered = threatened.attackers(king, striker).firstOrNull { it != worker && threatened.isCheck() }
        if (uncovered != null) return Threat(Motif.DISCOVERED_ATTACK, uncovered, listOf(king, stood).distinct(), worker)

        val front = reply.from
        if (captor == worker && reply.to != victim) {
            // The front piece had to leave, and the one behind it on the same line falls.
            val frontPiece = threatened.pieceAt(front)
            if (front in Lines.between(worker, victim) && front in threatened.attackedSquares(worker) &&
                (frontPiece?.type == PieceType.KING || Facts.pieceValue(frontPiece) >= Facts.pieceValue(threatened.pieceAt(victim)))
            ) {
                return Threat(Motif.SKEWER, worker, listOf(front, victim))
            }
        }
        if (captor == worker || stood != victim) {
            val hit = forked(threatened, worker, stood)
            if (hit.size >= 2 && stood in hit) return Threat(Motif.FORK, worker, hit)
        }

        guardGone(walk, payoff, victim)?.let { return it }

        // A pin wins the piece only when it can be taken at a profit where it stands.
        if (threatened.pieceAt(stood)?.type != PieceType.KING && (threatened.isCheck() || (Facts.bestCaptureSee(threatened, stood, striker) ?: 0) > 0)) {
            Lines.pinnedTo(threatened, stood)?.let { (pinner, behind) -> return Threat(Motif.PIN, pinner, listOf(stood, behind)) }
        }
        val attackers = Facts.effectiveAttackers(threatened, stood, striker)
        if (threatened.isCheck()) {
            // Further down the line, whatever put the piece in danger explains more than the check that comes in between.
            val first = payoff == 2 && captor in attackers && stood == victim && reply.from != stood
            return if (first) Threat(Motif.CHECK_FIRST, captor, listOf(stood)) else null
        }
        // A king cannot take a guarded piece.
        val hunter = attackers.firstOrNull { threatened.pieceAt(it)?.type != PieceType.KING || Facts.defenders(threatened, stood).isEmpty() }
        if (hunter != null && threatened.pieceAt(stood)?.side == owner) {
            threatened.passTurn()?.let(Facts::mateInOneMoves)?.firstOrNull()?.let { mate ->
                return Threat(Motif.MATE_THREAT, hunter, listOf(stood), mate.to)
            }
        }
        return trapped(threatened, stood)
    }

    /** What the piece on [from] attacks that it could take at a profit: the king, a bigger piece or an unguarded one. */
    private fun forked(position: Position, from: Square, victim: Square): List<Square> {
        val owner = position.sideToMove
        val own = position.pieceAt(from) ?: return emptyList()
        return position.attackedSquares(from).filter { target ->
            val piece = position.pieceAt(target)?.takeIf { it.side == owner } ?: return@filter false
            when {
                piece.type == PieceType.KING || target == victim -> true
                piece.type == PieceType.PAWN -> false
                else -> piece.type.value > own.type.value || Facts.defenders(position, target).isEmpty()
            }
        }.sortedByDescending { target ->
            position.pieceAt(target)!!.let { if (it.type == PieceType.KING) Int.MAX_VALUE else it.type.value }
        }
    }

    /** The victim lost its guard, or the piece in front of it, to the key move: captured, drawn away or driven off by it. */
    private fun guardGone(walk: Walk, payoff: Int, victim: Square): Threat? {
        val key = walk.moves[payoff - 2]
        val reply = walk.moves[payoff - 1]
        val before = walk.positions[payoff - 2]
        val threatened = walk.positions[payoff - 1]
        val collecting = walk.positions[payoff]
        val captor = walk.moves[payoff].from
        // An attack on the guard only drives it off when it has nowhere else to do its job from.
        val driven = threatened.passTurn()?.run { legalMoves().any { it.from == key.to && capturedSquare(it) == reply.from && see(it) > 0 } } == true &&
            !staysOnDuty(threatened, reply.from, victim, captor)
        val forced = reply.to == key.to || pressed(threatened) || driven
        val still = reply.to != victim && threatened.pieceAt(victim) == collecting.pieceAt(victim)
        if (forced && still && captor != key.to && reply.from in Lines.between(captor, victim)) {
            return Threat(Motif.DEFLECTION, captor, listOf(victim, key.to), reply.from)
        }
        // A guard only matters to a captor that would be a bad trade for its victim.
        val captorPiece = collecting.pieceAt(captor)
        if (captorPiece?.type != PieceType.KING && Facts.pieceValue(captorPiece) < Facts.pieceValue(collecting.pieceAt(victim))) return null

        val guard = reply.from
        val left = still && guard in Facts.defenders(threatened, victim) && reply.to !in Facts.defenders(collecting, victim)
        if (left && forced) return Threat(if (reply.to == key.to) Motif.OVERLOADED_GUARD else Motif.DEFLECTION, captor, listOf(victim, key.to), guard)

        val taken = before.capturedSquare(key) ?: return null
        val removed = taken != victim && before.pieceAt(victim) == collecting.pieceAt(victim) && taken in Facts.defenders(before, victim)
        // A guard that is left would have to be dealt with too.
        val loose = threatened.passTurn()?.let { it.isLegal(walk.moves[payoff]) && it.see(walk.moves[payoff]) > 0 } != false
        return if (removed && loose) Threat(Motif.REMOVED_GUARD, captor, listOf(victim), taken) else null
    }

    /** Some answer to the threat loses nothing at once and still leaves the piece on [guard] guarding or shielding [victim]. */
    private fun staysOnDuty(threatened: Position, guard: Square, victim: Square, captor: Square): Boolean =
        threatened.legalMoves().any { move ->
            val after = threatened.play(move)
            val post = if (move.from == guard) move.to else guard
            after.pieceAt(victim) == threatened.pieceAt(victim) &&
                (post in Facts.defenders(after, victim) || post in Lines.between(captor, victim)) &&
                after.bestCapture() <= Facts.pieceValue(threatened.capturedPiece(move)) &&
                Facts.mateInOneMoves(after).isEmpty()
        }

    /** The piece on [square] is attacked and loses material wherever it goes. A check says nothing about where it could go. */
    private fun trapped(position: Position, square: Square): Threat? {
        val piece = position.pieceAt(square)?.takeIf { it.side == position.sideToMove } ?: return null
        if (!Facts.isMinorOrMore(piece) || position.isCheck()) return null
        val guarded = Facts.defenders(position, square).isNotEmpty()
        val attacker = Facts.effectiveAttackers(position, square, piece.side.opposite)
            .filterNot { guarded && position.pieceAt(it)?.type == PieceType.KING }
            .minByOrNull { Facts.pieceValue(position.pieceAt(it)) } ?: return null
        val inDanger = !guarded || Facts.pieceValue(position.pieceAt(attacker)) < piece.type.value
        if (!inDanger) return null

        val escapes = position.legalMovesFrom(square).any { move ->
            val after = position.play(move)
            val loss = after.legalMoves().filter { after.capturedSquare(it) == move.to }.maxOfOrNull(after::see) ?: 0
            loss - Facts.pieceValue(position.capturedPiece(move)) <= 0
        }
        return if (escapes) null else Threat(Motif.TRAPPED_PIECE, attacker, listOf(square))
    }

    private val ROOK_LIKE = setOf(PieceType.ROOK, PieceType.QUEEN)

    /** Moves before the threat, or before a gain without a name, that a player can still hold in mind. */
    private const val MAX_KEY = 2
    private const val MAX_UNNAMED_PLIES = 5

    /** Enough of an engine line to see that a gain lasts, short enough that its tail still means something. */
    const val MAX_PLIES = 12
}

/** The most the side to move could win with one capture, by static exchange. */
private fun Position.bestCapture(): Int = maxOf(0, legalMoves().filter(::isCapture).maxOfOrNull(::see) ?: 0)

/** A replayed line with its material balance, seen by the side that starts it. */
private class Walk(val moves: List<Move>, val positions: List<Position>, val owed: PieceType?) {
    val striker = positions.first().sideToMove
    private val balance = positions.map { it.material(striker) - it.material(striker.opposite) }
        .let { all -> all.map { it - all.first() - (owed?.value ?: 0) } }

    /** The balance after [plies], less what the other side could win back at once. */
    fun settled(plies: Int): Int =
        if (positions[plies].sideToMove == striker) balance[plies] else balance[plies] - bestCapture(plies)

    /**
     * The least the striker is ahead from [plies] on, not counting an exchange
     * the striker is about to finish. A line that goes on for a while has shown
     * that the gain holds; one that stops at once must not leave it hanging.
     */
    fun lasting(plies: Int): Int = (plies..moves.size).minOf { ply ->
        when {
            ply == moves.size -> if (moves.size - plies >= CONFIRMING_PLIES) afterRecapture() else settled(ply)
            positions[ply].sideToMove == striker -> balance[ply] + bestCapture(ply)
            else -> balance[ply]
        }
    }

    /** The balance at the end. The line may stop in the middle of a trade that the striker is about to finish. */
    fun total(): Int = if (positions.last().sideToMove == striker) afterRecapture() else settled(moves.size)

    /** The balance at the end, once the piece that captured last has been taken back. */
    private fun afterRecapture(): Int = with(positions.last()) {
        val recapture = maxOf(0, legalMoves().filter { capturedSquare(it) == moves.last().to }.maxOfOrNull(::see) ?: 0)
        balance.last() + if (sideToMove == striker) recapture else -recapture
    }

    /** Where the piece on [square] after [ply] plies stood after [earlier] ones. */
    fun trace(square: Square, ply: Int, earlier: Int): Square =
        (ply - 1 downTo earlier).fold(square) { current, index -> if (moves[index].to == current) moves[index].from else current }

    private fun bestCapture(plies: Int): Int = positions[plies].bestCapture()

    /** From [plies] on, the first point where no capture is waiting to be answered. */
    fun quietFrom(plies: Int): Int {
        var end = plies
        while (end < moves.size && (pending(end) || positions[end].isCapture(moves[end]) && moves[end].to == moves[end - 1].to)) end++
        return end
    }

    private fun pending(plies: Int) = positions[plies].sideToMove != striker && bestCapture(plies) > 0

    fun take(plies: Int) = Walk(moves.take(plies), positions.take(plies + 1), owed)

    fun collects(ply: Int): Boolean = positions[ply].isCapture(moves[ply]) || moves[ply].promotion != null

    /**
     * Pieces taken and given up, cancelling equals; a knight and a bishop count
     * as equal. A promotion gives a pawn for a new piece, as long as that one lasts.
     */
    fun haul(): Pair<List<PieceType>, List<PieceType>> {
        if (pending(moves.size)) return emptyList<PieceType>() to emptyList()
        val added = moves.indices.filter { it % 2 == 0 && moves[it].promotion != null && lasts(it) }.mapNotNull { moves[it].promotion }
        fun lost(side: Side, added: List<PieceType> = emptyList()) = PieceType.entries.flatMap { type ->
            val before = positions.first().squaresOf(side, type).size + added.count { it == type }
            List(maxOf(0, before - positions.last().squaresOf(side, type).size)) { type }
        }

        val won = (lost(striker.opposite) + added).sortedByDescending { it.value }.toMutableList()
        val paid = (lost(striker, added) + listOfNotNull(owed)).sortedByDescending { it.value }.toMutableList()
        won.toList().forEach { type -> if (paid.remove(type)) won.remove(type) }
        won.toList().forEach { type -> paid.firstOrNull { it.value == type.value }?.let { paid.remove(it); won.remove(type) } }
        return won to paid
    }

    /** The piece moved at [ply] is still on the board at the end. */
    fun lasts(ply: Int): Boolean {
        var at = moves[ply].to
        for (later in ply + 1..moves.lastIndex) {
            if (positions[later].capturedSquare(moves[later]) == at) return false
            if (moves[later].from == at) at = moves[later].to
        }
        return true
    }

    companion object {
        private const val CONFIRMING_PLIES = 3

        fun of(start: Position, moves: List<Move>, owed: PieceType?): Walk? {
            if (moves.isEmpty()) return null
            val positions = mutableListOf(start)
            moves.forEach { move ->
                if (!positions.last().isLegal(move)) return null
                positions += positions.last().play(move)
            }
            return Walk(moves, positions, owed)
        }
    }
}

/** Ranks, files and diagonals. */
internal object Lines {

    /** Squares strictly between [a] and [b] on a shared line; empty when they share none. */
    fun between(a: Square, b: Square): List<Square> {
        val df = b.file - a.file
        val dr = b.rank - a.rank
        if (a == b || (df != 0 && dr != 0 && df * df != dr * dr)) return emptyList()
        val step = (if (df == 0) 0 else df / kotlin.math.abs(df)) to (if (dr == 0) 0 else dr / kotlin.math.abs(dr))
        return generateSequence(a.offset(step.first, step.second)) { it.offset(step.first, step.second) }.takeWhile { it != b }.toList()
    }

    /**
     * The line piece holding the piece on [square] and what stands behind it:
     * the king, or a more valuable piece that would be lost if it moved.
     */
    fun pinnedTo(position: Position, square: Square): Pair<Square, Square>? {
        val piece = position.pieceAt(square) ?: return null
        position.pinnedPieces(piece.side)[square]?.let { return it to position.kingSquare(piece.side) }

        return position.pieces(piece.side.opposite).keys
            .filter { position.pieceAt(it)?.type in LINE_PIECES && square in position.attackedSquares(it) }
            .firstNotNullOfOrNull { pinner ->
                val behind = position.pieces(piece.side).keys.filter { square in between(pinner, it) }
                    .firstOrNull { target -> between(square, target).all { position.pieceAt(it) == null } } ?: return@firstNotNullOfOrNull null
                val value = Facts.pieceValue(position.pieceAt(behind))
                val worthMore = value > piece.type.value && value > Facts.pieceValue(position.pieceAt(pinner))
                if (worthMore) pinner to behind else null
            }
    }

    private val LINE_PIECES = setOf(PieceType.BISHOP, PieceType.ROOK, PieceType.QUEEN)
}
