// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.session

import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.coach.analysis.EngineAnalyst
import ch.lkmc.chessandcocoa.coach.analysis.Searcher
import ch.lkmc.chessandcocoa.coach.decide.Difficulty
import ch.lkmc.chessandcocoa.coach.teach.ExperiencePreferences
import ch.lkmc.chessandcocoa.coach.teach.EpisodeSummary
import ch.lkmc.chessandcocoa.coach.evidence.MarkedSquare
import ch.lkmc.chessandcocoa.coach.game.Coach
import ch.lkmc.chessandcocoa.coach.teach.TeachingEvent
import ch.lkmc.chessandcocoa.data.GameStore
import ch.lkmc.chessandcocoa.data.PreferencesStore
import ch.lkmc.chessandcocoa.data.Storage
import ch.lkmc.chessandcocoa.engine.UciEngine
import ch.lkmc.chessandcocoa.engine.UciTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val storageDispatcher get() = Dispatchers.Default

/** Project value-class squares to their algebraic names at the Objective-C boundary. */
class BoardViewData(snapshot: BoardSnapshot) {
    val whiteBelow = snapshot.orientation == Side.WHITE
    val pieces = snapshot.pieces.entries.associate { it.key.name to it.value.fenChar.toString() }
    val attackers = snapshot.attackers.entries.associate { it.key.name to it.value.map { square -> square.name } }
    val defenders = snapshot.defenders.entries.associate { it.key.name to it.value.map { square -> square.name } }
    val moves = snapshot.legalMoves.values.flatten().map { it.uci }
    val last = snapshot.lastMove?.uci
    val check = snapshot.checkSquare?.name
}

class ReplayFrame(frame: EvidenceFrame) {
    val board = BoardViewData(frame.board)
    val san = frame.san
    val marks = frame.marks.associateByRole()
}

private fun List<MarkedSquare>.associateByRole() =
    groupBy({ it.square.name }, { it.role.name })

class Presentation(val state: SessionState) {
    val live = state.board?.let(::BoardViewData)
    val preview = state.resumable?.board?.let(::BoardViewData)
    fun compare(index: Int) = state.compare(index).map(::ReplayFrame)
    val previousChoice = state.comparison?.choice?.uci
    val suggestion = state.hint?.suggestion?.uci
    val marks = state.events.filter { state.pendingMove == null && it.ply == state.record?.ply }.flatMap { it.marks }.associateByRole()
    val hintMarks = state.hint?.marks.orEmpty().associateByRole()
    val hasHint = state.record?.let { it.hintLevelAt(it.ply) != null } ?: false
}

/** One lifetime for the engine and session. UI intents and observations run on main. */
class AppleSession(storage: Storage, transport: UciTransport) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val engine = UciEngine(transport)
    private val session = GameSession(Coach(Searcher(EngineAnalyst(engine))), GameStore(storage), PreferencesStore(storage), scope)
    val initial get() = Presentation(session.state.value)

    fun start(ready: (Boolean) -> Unit, changed: (Presentation) -> Unit) {
        scope.launch {
            val success = withContext(Dispatchers.Default) { runCatching { engine.start() }.isSuccess }
            ready(success)
        }
        scope.launch { session.state.collect { changed(Presentation(it)) } }
    }

    fun newGame(side: SideChoice, difficulty: Difficulty) = session.newGame(side, difficulty)
    fun resume(onMissing: () -> Unit) = session.resume(onMissing)
    fun play(uci: String) {
        session.state.value.board?.legalMoves?.values?.flatten()?.firstOrNull { it.uci == uci }?.let(session::play)
    }
    fun captureReplies(origin: String): Map<String, String> {
        val square = session.state.value.board?.legalMoves?.keys?.firstOrNull { it.name == origin } ?: return emptyMap()
        return session.captureReplies(square).mapKeys { it.key.name }
    }
    fun preview(index: Int) = session.preview(index).map(::ReplayFrame)
    fun hint() = session.hint()
    fun takeBack() = session.takeBack()
    fun resign() = session.resign()
    fun dismissError() = session.dismissError()
    fun configure(preferences: ExperiencePreferences) = session.updatePreferences(preferences)
    fun review() = session.review()
    fun target(episode: EpisodeSummary) = episode.target.name
    fun evidence(event: TeachingEvent, line: EvidenceLine) = session.evidence(event, line).map(::ReplayFrame)
    fun flush(done: () -> Unit) {
        scope.launch { session.flushSaves(); done() }
    }
}
