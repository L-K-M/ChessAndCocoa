// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.coach.analysis.Analyst
import ch.lkmc.chessandcocoa.coach.analysis.EngineAnalyst
import ch.lkmc.chessandcocoa.coach.analysis.Searcher
import ch.lkmc.chessandcocoa.engine.AnalysisRequest
import ch.lkmc.chessandcocoa.engine.AnalysisResult
import ch.lkmc.chessandcocoa.engine.CandidateLine
import ch.lkmc.chessandcocoa.engine.ProcessUciTransport
import ch.lkmc.chessandcocoa.engine.Score
import ch.lkmc.chessandcocoa.engine.ScoreBound
import ch.lkmc.chessandcocoa.engine.UciEngine
import org.junit.Assume.assumeTrue
import java.io.File

/**
 * One host Stockfish shared by the engine-backed tests (built by
 * scripts/build-stockfish-host.sh). Tests that need it skip when it is absent.
 */
object TestEngine {

    private val engine: UciEngine? by lazy {
        val binary = File(System.getProperty("stockfish.path") ?: "")
        if (!binary.canExecute()) return@lazy null
        UciEngine(ProcessUciTransport(binary)).apply {
            start()
            Runtime.getRuntime().addShutdownHook(Thread { close() })
        }
    }

    private val analyst by lazy { engine?.let { EngineAnalyst(it) } }

    /** A searcher over the shared engine; skips the calling test when there is none. */
    fun searcher(): Searcher {
        val shared = analyst
        assumeTrue("host Stockfish not built", shared != null)
        return Searcher(shared!!)
    }
}

/** What the analyst sees from one position: a line and its score for the side to move. */
class ScriptedLine(val game: Game, val moves: List<Move>, val score: Score)

fun Game.scripted(sans: String, score: Score): ScriptedLine {
    var position = current
    return ScriptedLine(this, sans.split(' ').map { san -> position.parseSan(san).also { position = position.play(it) } }, score)
}

/** Knows these lines, the best one of each position first, and has nothing to add to any of them. */
class ScriptedAnalyst(private vararg val lines: ScriptedLine) : Analyst {
    override val searchCount = 0
    override val nodeCount = 0L

    override suspend fun analyze(request: AnalysisRequest): AnalysisResult {
        val known = lines.firstOrNull {
            it.game.initialFen == request.initialFen && it.game.uciMoves() == request.moves &&
                (request.searchMoves.isEmpty() || it.moves.first().uci in request.searchMoves)
        }
        return request.answered(listOfNotNull(known))
    }
}

/** The result that lists these lines, the best one first. */
fun AnalysisRequest.answered(lines: List<ScriptedLine>): AnalysisResult {
    val candidates = lines.mapIndexed { index, line ->
        val pv = line.moves.map { it.uci }
        CandidateLine(index + 1, pv.first(), line.score, ScoreBound.EXACT, depth = 16, nodes = 1, pv = pv)
    }
    return AnalysisResult(this, "Scripted lines", candidates, candidates.firstOrNull()?.move, complete = true, nodes = 1)
}

/** Plays SAN moves from the start position. */
fun gameOf(vararg sans: String): Game = sans.fold(Game.new()) { game, san -> game.play(game.current.parseSan(san)) }

fun Game.move(san: String): Move = current.parseSan(san)
