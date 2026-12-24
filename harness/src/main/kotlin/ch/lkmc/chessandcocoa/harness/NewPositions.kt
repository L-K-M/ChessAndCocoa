// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.harness

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.coach.analysis.EngineAnalyst
import ch.lkmc.chessandcocoa.coach.analysis.Searcher
import ch.lkmc.chessandcocoa.coach.decide.Difficulty
import ch.lkmc.chessandcocoa.coach.evidence.Claim
import ch.lkmc.chessandcocoa.coach.game.Coach
import ch.lkmc.chessandcocoa.coach.teach.ExperiencePreferences
import ch.lkmc.chessandcocoa.coach.teach.Habit
import ch.lkmc.chessandcocoa.coach.teach.Practice
import ch.lkmc.chessandcocoa.coach.teach.PracticeCard
import ch.lkmc.chessandcocoa.coach.teach.PracticeResult
import ch.lkmc.chessandcocoa.engine.ProcessUciTransport
import ch.lkmc.chessandcocoa.engine.Score
import ch.lkmc.chessandcocoa.engine.UciEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.random.Random

/**
 * Collects the positions the app offers for practicing one habit away from
 * the player's own games. They come from two sources: puzzles, and random
 * king and pawn endings. A puzzle gives up to two of them, the mistake that
 * makes it possible and the answer to that mistake. Each goes through the
 * coach like a move in a game, so the app can explain a try the same way.
 *
 * A position is kept when only few moves hold, when the coach can name the
 * habit, and when it can say what the best move does. A habit without enough
 * of them for a round gets none.
 *
 * Usage: harness positions --puzzles FILE --out FILE [--list FILE] [--cache FILE] [--workers N] [--per-habit N]
 *
 * The puzzles are lines of id, FEN, moves, rating and themes, separated by tabs.
 */
internal fun positions(args: List<String>) {
    val options = args.chunked(2).associate { (key, value) -> key.removePrefix("--") to value }
    val stockfish = File(options["stockfish"] ?: "build/stockfish-host/stockfish")
    val cache = SearchCache(options["cache"]?.let(::File))
    val puzzles = File(options.getValue("puzzles")).readLines().filter { it.isNotBlank() }
    val sources = puzzles.map(Source::Puzzle) + pawnEndings(PAWN_ENDINGS).mapIndexed { index, game -> Source.Ending("ending$index-1", game) }
    val next = AtomicInteger()

    val found = runBlocking {
        (1..(options["workers"]?.toInt() ?: 4)).map {
            async(Dispatchers.IO) {
                UciEngine(ProcessUciTransport(stockfish)).use { engine ->
                    engine.start()
                    val finder = Finder(Searcher(cache.over(EngineAnalyst(engine))))
                    buildList {
                        while (true) {
                            when (val source = sources.getOrNull(next.getAndIncrement()) ?: break) {
                                is Source.Puzzle -> addAll(finder.fromPuzzle(source.line))
                                is Source.Ending -> addAll(finder.fromEnding(source))
                            }
                        }
                    }
                }
            }
        }.awaitAll().flatten()
    }

    val kept = choose(found, options["per-habit"]?.toInt() ?: 24)
    File(options.getValue("out")).writeText(Practice.encode(kept.map { it.card }) + "\n")
    options["list"]?.let { File(it).writeText(kept.joinToString("\n", postfix = "\n", transform = ::row)) }
    println("${sources.size} sources, ${found.size} usable, ${kept.size} kept")
    found.groupBy { it.card.habit }.toSortedMap().forEach { (habit, all) -> println("$habit: ${all.size} usable, ${kept.count { it.card.habit == habit }} kept") }
}

private sealed interface Source {
    data class Puzzle(val line: String) : Source
    data class Ending(val id: String, val game: Game) : Source
}

/** A usable position. [holding] is how many moves are as good as the best one. */
private class Found(val card: PracticeCard, val rating: Int, val idea: String?, val best: Move, val holding: Int, val legal: Int, val told: String)

private class Finder(private val searcher: Searcher) {
    private val coach = Coach(searcher)

    suspend fun fromPuzzle(line: String): List<Found> {
        val (id, fen, moves, rating) = line.split('\t')
        val before = Game.new(fen)
        val mistake = Move.parseUci(moves.substringBefore(' '))
        val answer = before.play(mistake)
        return listOfNotNull(
            use(before, "$id-1", rating.toInt()) { mistake },
            // There is something to win here. A habit about my threats would not lead to it.
            use(answer, "$id-2", rating.toInt()) { it }?.takeIf { it.card.habit in CHANCE_HABITS },
        )
    }

    /** An empty board teaches little about threats and guards, so only the lessons about pawn endings come from here. */
    suspend fun fromEnding(source: Source.Ending): List<Found> = listOfNotNull(
        use(source.game, source.id, ENDING_RATING) { it }?.takeIf {
            it.card.habit in PAWN_ENDING_HABITS && (it.card.habit != Habit.LEAD_WITH_THE_KING || leads(source.game.current, it.best))
        },
    )

    /** The king goes to the pawn's file or near it. Far from there, only the distance to the other king counts. */
    private fun leads(position: Position, best: Move): Boolean {
        val pawn = Side.entries.firstNotNullOf { position.squaresOf(it, PieceType.PAWN).firstOrNull() }
        return position.pieceAt(best.from)?.type == PieceType.KING && abs(best.to.file - pawn.file) <= 2
    }

    /** [played] gets the most tempting weak move, the best of those that do not hold, and says which one to explain. */
    private suspend fun use(game: Game, id: String, rating: Int, played: (Move) -> Move): Found? {
        val position = game.current
        val side = position.sideToMove
        val legal = position.legalMoves()
        if (legal.size < MIN_CHOICE) return null
        val search = searcher.search(game, CHOICE_NODES, multiPv = legal.size)
        val best = search.bestScore(side)?.takeUnless(::isLost) ?: return null
        val (holding, weak) = search.result.lines.partition { holds(best, search.score(it, side)) }
        if (holding.size > MOST_HOLDING) return null
        // Hardly anybody is tempted by a rook where a queen is to be had.
        val tempting = weak.map { Move.parseUci(it.move) }.firstOrNull { it.promotion == null || it.promotion == PieceType.QUEEN } ?: return null

        val record = coach.newGame(id, side, Difficulty.STEADY, seed = 1, nowMillis = 0, game.initialFen).copy(moves = game.moves)
        val judged = coach.playHumanMove(record, played(tempting), PREFERENCES, nowMillis = 0).record
        val card = Practice.card(judged, game.ply, nowMillis = 0)?.copy(gameId = id, dueAtMillis = 0, isOwn = false) ?: return null
        val move = judged.assessments.last().quality.bestMove
        if (holding.none { it.move == move.uci }) return null
        val solved = coach.tryAgain(coach.practice(card, "try", nowMillis = 0), card, move, PREFERENCES, nowMillis = 0)
        val event = solved.event ?: return null
        val claim = event.claims.first() as? Claim.ImprovesOn ?: return null
        if (solved.result != PracticeResult.SOLVED || !claim.isExplained && card.habit !in PAWN_ENDING_HABITS) return null
        return Found(card, rating, judged.events.last().idea?.name, move, holding.size, legal.size, event.brief)
    }

    /** Finding the best move should save something. */
    private fun isLost(best: Score): Boolean = best is Score.Mate && best.moves < 0 || best is Score.Centipawns && best.cp < LOST_CP

    private fun holds(best: Score, score: Score): Boolean = when {
        best is Score.Centipawns && score is Score.Centipawns -> best.cp - score.cp <= HOLDS_CP
        best is Score.Mate -> score is Score.Mate && score.moves > 0 == best.moves > 0
        else -> score is Score.Mate && score.moves > 0
    }
}

/** The easiest first, but no idea more than its share while there are others, and both colors. */
private fun choose(found: List<Found>, perHabit: Int): List<Found> = found.groupBy { it.card.habit }.toSortedMap().values.filter { it.size >= ROUND }.flatMap { all ->
    val lanes = all.sortedWith(compareBy({ it.rating }, { it.card.gameId })).distinctBy { it.card.gameId.substringBeforeLast('-') }
        .groupBy { it.idea to it.card.side }.values.toList()
    val turns = (lanes.maxOfOrNull { it.size } ?: 0).let { rounds -> (0 until rounds).flatMap { round -> lanes.mapNotNull { it.getOrNull(round) } } }
    turns.take(perHabit).sortedWith(compareBy({ it.rating }, { it.card.gameId }))
}

/** King and pawn against king, with the same positions every time. */
private fun pawnEndings(count: Int): List<Game> {
    val random = Random(1)
    return generateSequence(0) { it + 1 }.mapNotNull { ending(random) }.distinctBy { it.initialFen }.take(count).toList()
}

private fun ending(random: Random): Game? {
    val squares = (0..63).shuffled(random)
    val side = if (random.nextBoolean()) Side.WHITE else Side.BLACK
    val board = CharArray(64) { '1' }
    board[squares[0]] = 'K'
    board[squares[1]] = 'k'
    board[squares[2]] = if (random.nextBoolean()) 'P' else 'p'
    val fen = (7 downTo 0).joinToString("/") { board.concatToString(it * 8, it * 8 + 8) } + (if (side == Side.WHITE) " w" else " b") + " - - 0 1"
    return runCatching { Game.new(fen) }.getOrNull()?.takeIf { it.outcome() == null }
}

private fun row(found: Found): String = with(found) {
    val position = Game.fromMoves(card.initialFen, card.moves).current
    listOf(card.habit, card.gameId, rating, idea ?: "-", "$holding/$legal", position.fen(), position.san(card.played), position.san(best), told).joinToString("\t")
}

private val PREFERENCES = ExperiencePreferences()

/** What to look for when the player has something to win. */
private val CHANCE_HABITS = setOf(Habit.FIND_LOOSE_PIECES, Habit.LOOK_AT_FORCING_MOVES, Habit.FOLLOW_THE_KING)

/** In these the coach knows for certain what each move leads to, and says so. */
private val PAWN_ENDING_HABITS = setOf(Habit.LEAD_WITH_THE_KING, Habit.COUNT_THE_RACE, Habit.STAY_BEFORE_THE_PAWN)

/** As many positions as the app shows at a time. */
private const val ROUND = 3

/** As many random endings as it takes to find enough in which one or two king moves decide. */
private const val PAWN_ENDINGS = 3000
private const val ENDING_RATING = 1000
private const val MIN_CHOICE = 5
private const val MOST_HOLDING = 2
private const val HOLDS_CP = 50
private const val LOST_CP = -200
private const val CHOICE_NODES = 400_000L
