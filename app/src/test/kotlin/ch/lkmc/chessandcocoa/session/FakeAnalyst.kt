// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.session

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.coach.analysis.Analyst
import ch.lkmc.chessandcocoa.engine.AnalysisRequest
import ch.lkmc.chessandcocoa.engine.AnalysisResult
import ch.lkmc.chessandcocoa.engine.CandidateLine
import ch.lkmc.chessandcocoa.engine.EngineException
import ch.lkmc.chessandcocoa.engine.Score
import ch.lkmc.chessandcocoa.engine.ScoreBound
import kotlinx.coroutines.CompletableDeferred

/**
 * An engine-free analyst for session tests: every legal (or searchmoves)
 * candidate scores 0, in move order, unless [lines] says otherwise. [gate]
 * lets a test hold searches open to reproduce slow analysis and stale results.
 */
class FakeAnalyst : Analyst {
    @Volatile
    var gate: CompletableDeferred<Unit>? = null

    /** The next this many searches fail, as an engine that stopped working would. */
    @Volatile
    var failures = 0

    /** What there is to find in a position, by FEN: centipawns for the side to move, and the line. Its other moves are [WEAK]. */
    var lines: Map<String, Map<String, Int>> = emptyMap()

    override var searchCount = 0
        private set
    override var nodeCount = 0L
        private set

    override suspend fun analyze(request: AnalysisRequest): AnalysisResult {
        gate?.await()
        if (failures > 0) {
            failures--
            throw EngineException("fake engine failure")
        }
        searchCount++
        val game = Game.fromMoves(request.initialFen, request.moves.map(Move::parseUci))
        val legal = game.current.legalMoves().map { it.uci }
        val candidates = if (request.searchMoves.isEmpty()) legal else legal.filter { it in request.searchMoves }
        val known = lines[game.current.fen()]
        val scored = candidates.map { move ->
            val line = known?.entries?.firstOrNull { it.key.startsWith(move) }
            (line?.key?.split(" ") ?: listOf(move)) to (line?.value ?: if (known == null) 0 else WEAK)
        }
        val found = scored.sortedByDescending { it.second }.take(request.multiPv).mapIndexed { index, (pv, score) ->
            CandidateLine(index + 1, pv.first(), Score.Centipawns(score), ScoreBound.EXACT, depth = 1, nodes = 1, pv = pv)
        }
        return AnalysisResult(request, "fake", found, found.firstOrNull()?.move, complete = true, nodes = 1)
    }

    private companion object {
        const val WEAK = -140
    }
}
