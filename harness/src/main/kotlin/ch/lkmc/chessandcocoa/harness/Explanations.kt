// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.harness

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.coach.analysis.Analyst
import ch.lkmc.chessandcocoa.coach.analysis.AnalystBudgets
import ch.lkmc.chessandcocoa.coach.analysis.EngineAnalyst
import ch.lkmc.chessandcocoa.coach.analysis.GameSearch
import ch.lkmc.chessandcocoa.coach.analysis.Searcher
import ch.lkmc.chessandcocoa.coach.assess.QualityCategory
import ch.lkmc.chessandcocoa.coach.decide.Difficulty
import ch.lkmc.chessandcocoa.coach.evidence.Claim
import ch.lkmc.chessandcocoa.coach.game.Coach
import ch.lkmc.chessandcocoa.coach.tactics.ReplyEffect
import ch.lkmc.chessandcocoa.coach.teach.ExperiencePreferences
import ch.lkmc.chessandcocoa.coach.teach.TeachingEvent
import ch.lkmc.chessandcocoa.engine.AnalysisRequest
import ch.lkmc.chessandcocoa.engine.AnalysisResult
import ch.lkmc.chessandcocoa.engine.ProcessUciTransport
import ch.lkmc.chessandcocoa.engine.UciEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * How often feedback on a real player's move says what it wins, loses or
 * allows, rather than only naming a stronger one. Reads one game prefix per
 * line in SAN; the last move is the one assessed, as the app would assess it.
 * The puzzles that [motifs] reads work too. Their first move is the mistake.
 *
 * Usage: harness explain --positions FILE [--cache FILE] [--transcript FILE] [--workers N]
 */
internal fun explain(args: List<String>) {
    val options = args.chunked(2).associate { (key, value) -> key.removePrefix("--") to value }
    val stockfish = File(options["stockfish"] ?: "build/stockfish-host/stockfish")
    val lines = File(options.getValue("positions")).readLines().filter { it.isNotBlank() }
    val cache = SearchCache(options["cache"]?.let(::File))
    val next = AtomicInteger()

    val results = runBlocking {
        (1..(options["workers"]?.toInt() ?: 4)).map {
            async(Dispatchers.IO) {
                UciEngine(ProcessUciTransport(stockfish)).use { engine ->
                    engine.start()
                    val searcher = Searcher(cache.over(EngineAnalyst(engine)))
                    buildList {
                        while (true) {
                            val index = next.getAndIncrement()
                            if (index >= lines.size) break
                            add(index to feedback(searcher, lines[index]))
                        }
                    }
                }
            }
        }.awaitAll().flatten().sortedBy { it.first }.map { it.second }
    }
    options["transcript"]?.let { File(it).writeText(results.joinToString("\n", transform = ::describe)) }
    println(table(results))
}

internal class Feedback(
    val before: Game,
    val san: String,
    val quality: QualityCategory,
    val event: TeachingEvent?,
    /** The analyst's lines behind the feedback: after the played move, and after the best one. */
    val lines: List<String>,
) {
    val depth: Depth = event?.claims?.map(::depth)?.minOrNull() ?: Depth.SILENT
}

/** How far feedback goes, best first. */
internal enum class Depth(val label: String) {
    OUTCOME("Names what was won, lost or missed"),
    EFFECT("Names what the move allows or gives up"),
    REPLY("Names only the best answer"),
    MOVE("Names only a better move"),
    SILENT("Silent"),
}

private fun depth(claim: Claim): Depth = when (claim) {
    is Claim.MoveQuality, is Claim.GameOver -> Depth.MOVE
    is Claim.StrongReply -> if (claim.reply.effect == ReplyEffect.PLAIN && claim.cause == null) Depth.REPLY else Depth.EFFECT
    is Claim.PrincipleMissed, is Claim.PlanRevealed, is Claim.PlanImpact -> Depth.EFFECT
    else -> Depth.OUTCOME
}

private suspend fun feedback(searcher: Searcher, line: String): Feedback {
    val coach = Coach(searcher)
    val (before, move) = parse(line)
    val record = coach.newGame("explain", before.current.sideToMove, Difficulty.STEADY, seed = 1, nowMillis = 0, before.initialFen)
        .copy(moves = before.moves)
    val step = coach.playHumanMove(record, move, ExperiencePreferences(), nowMillis = 0)
    val quality = step.record.assessments.last().quality
    val nodes = AnalystBudgets().assessNodes
    val played = searcher.search(before, nodes, searchMoves = listOf(move))
    val best = searcher.search(before, nodes, multiPv = minOf(AnalystBudgets().assessMultiPv, before.current.legalMoves().size))
    return Feedback(before, before.current.san(move), quality.category, step.event, listOf(readable(played), readable(best)))
}

/** The game up to the move to explain, and that move. */
private fun parse(line: String): Pair<Game, Move> {
    if ('\t' in line) {
        val (_, fen, moves) = line.split('\t')
        return Game.new(fen) to Move.parseUci(moves.substringBefore(' '))
    }
    val sans = line.split(' ')
    val before = sans.dropLast(1).fold(Game.new()) { game, san -> game.play(game.current.parsePgn(san)) }
    return before to before.current.parsePgn(sans.last())
}

private fun readable(search: GameSearch): String {
    val line = search.result.best ?: return "no line"
    var position = search.game.current
    val sans = line.pv.take(LINE_PLIES).map { uci ->
        val move = Move.parseUci(uci)
        position.san(move).also { position = position.play(move) }
    }
    return "${line.score}: ${sans.joinToString(" ")}"
}

private const val LINE_PLIES = 12

private val pieceMove = Regex("([NBRQK])([a-h])?([1-8])?x?([a-h][1-8])")

/** PGN exports may name a file or rank that SAN leaves out ("Nb4a6"), so match on everything they do say. */
private fun Position.parsePgn(san: String): Move {
    val (letter, file, rank, target) = pieceMove.matchEntire(san.trimEnd('+', '#'))?.destructured ?: return parseSan(san)
    return legalMoves().single {
        it.to.name == target && file in it.from.name && rank in it.from.name &&
            pieceAt(it.from)?.type == PieceType.fromLetter(letter[0])
    }
}

private fun table(results: List<Feedback>): String = buildString {
    appendLine("| Move quality | Moves | ${Depth.entries.joinToString(" | ") { it.label }} |")
    appendLine("|---|---|${Depth.entries.joinToString("") { "---|" }}")
    QualityCategory.entries.forEach { quality ->
        val group = results.filter { it.quality == quality }
        appendLine("| $quality | ${group.size} | ${Depth.entries.joinToString(" | ") { depth -> share(group.count { it.depth == depth }, group.size) }} |")
    }
    appendLine()
    appendLine("| Main point on an inaccuracy or worse | Moves |")
    appendLine("|---|---|")
    results.filter { it.quality >= QualityCategory.INACCURACY }.groupingBy(::mainPoint).eachCount()
        .entries.sortedByDescending { it.value }.forEach { appendLine("| ${it.key} | ${it.value} |") }
}

private fun share(count: Int, of: Int): String = if (of == 0) "n/a" else "$count (${100 * count / of}%)"

/** The claim that leads, with the tactical idea it names. */
private fun mainPoint(feedback: Feedback): String {
    val event = feedback.event ?: return "silent"
    val claim = event.claims.first { it !is Claim.MoveQuality || event.claims.size == 1 }
    val reply = claim as? Claim.StrongReply
    return listOfNotNull(claim::class.simpleName, event.idea?.name ?: reply?.reply?.effect?.name, reply?.cause?.kind?.name).joinToString(" ")
}

private fun describe(feedback: Feedback): String = buildString {
    val position = feedback.before.current
    appendLine("${feedback.quality}  ${position.fullmoveNumber}${if (position.sideToMove.ordinal == 0) "." else "..."} ${feedback.san}   ${position.fen()}")
    appendLine("  ${feedback.event?.brief ?: "(silent)"}")
    feedback.event?.expanded?.forEach { appendLine("  + $it") }
    feedback.event?.idea?.name?.let { appendLine("  [$it]") }
    feedback.event?.nextTime?.let { appendLine("  > $it") }
    // The evidence behind each claim, for checking the words against it, then the analyst's lines.
    feedback.event?.claims?.mapNotNull { it.continuation }?.distinct()?.forEach { appendLine("  = ${it.fromPly - feedback.before.ply} ${it.sans.joinToString(" ")}") }
    feedback.lines.forEach { appendLine("  # $it") }
}

/**
 * Search results by request, appended to [file] as they arrive. Searches are
 * deterministic, so a rerun after a coaching change needs no engine time.
 */
internal class SearchCache(private val file: File?) {
    private val json = Json { encodeDefaults = true }
    private val results = ConcurrentHashMap<AnalysisRequest, AnalysisResult>()

    init {
        file?.takeIf { it.exists() }?.forEachLine { line ->
            val result = json.decodeFromString(AnalysisResult.serializer(), line)
            results[result.request] = result
        }
    }

    fun over(analyst: Analyst): Analyst = object : Analyst by analyst {
        override suspend fun analyze(request: AnalysisRequest): AnalysisResult =
            results[request] ?: analyst.analyze(request).also(::store)
    }

    @Synchronized
    private fun store(result: AnalysisResult) {
        results[result.request] = result
        file?.appendText(json.encodeToString(AnalysisResult.serializer(), result) + "\n")
    }
}
