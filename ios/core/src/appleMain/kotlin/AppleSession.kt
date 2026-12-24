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
import ch.lkmc.chessandcocoa.coach.teach.Lesson
import ch.lkmc.chessandcocoa.coach.teach.NewPositions
import ch.lkmc.chessandcocoa.coach.teach.PracticeCard
import ch.lkmc.chessandcocoa.coach.teach.TeachingEvent
import ch.lkmc.chessandcocoa.data.GameStore
import ch.lkmc.chessandcocoa.data.PracticeStore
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

/** One lifetime for the engine and everything that uses it. */
class AppleApp(storage: Storage, transport: UciTransport) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val engine = UciEngine(transport)
    private val coach = Coach(Searcher(EngineAnalyst(engine)))
    private val preferences = PreferencesStore(storage)
    private val book = PracticeBook(PracticeStore(storage), scope, keepPractice = preferences.load().keepPractice)
    val game = AppleSession(GameSession(coach, GameStore(storage), preferences, scope, book), scope)

    /** Positions to try again, apart from the game in progress. */
    val practice = AppleSession(GameSession(coach, store = null, preferences, scope, book), scope)

    private val newPositions = NewPositions(storage::readNewPositions)

    init {
        scope.launch(storageDispatcher) { newPositions.prepare() }
    }

    fun start(ready: (Boolean) -> Unit) {
        scope.launch {
            val success = withContext(Dispatchers.Default) { runCatching { engine.start() }.isSuccess }
            ready(success)
        }
    }

    /** Calls [changed] whenever positions are added, tried or removed. Time makes them due as well, so ask [due] again on return to the app. */
    fun observePractice(changed: () -> Unit) {
        scope.launch { book.cards.collect { changed() } }
    }

    fun due(): List<PracticeCard> = book.due()

    /** New positions to practice the [lesson] of a game in. A name that begins with "new" would be changed for Swift. */
    fun roundAbout(lesson: Lesson, gameId: String): List<PracticeCard> = newPositions.round(lesson.habit, gameId)

    /** How many positions of one game were kept for another day. */
    fun kept(gameId: String): Int = book.cards.value.count { it.gameId == gameId }
}

/** The intents and observations of one session, all on main. */
class AppleSession internal constructor(private val session: GameSession, private val scope: CoroutineScope) {
    val initial get() = Presentation(session.state.value)

    fun observe(changed: (Presentation) -> Unit) {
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
    fun practiceCard(ply: Int) = session.practiceCard(ply)
    fun startPractice(cards: List<PracticeCard>) = session.startPractice(cards)
    fun nextPosition() = session.nextPosition()
    fun showAnswer() = session.showAnswer()
    fun forgetPosition() = session.forgetPosition()
    fun target(episode: EpisodeSummary) = episode.target.name
    fun evidence(event: TeachingEvent, line: EvidenceLine) = session.evidence(event, line).map(::ReplayFrame)
    fun flush(done: () -> Unit) {
        scope.launch { session.flushSaves(); done() }
    }
}
