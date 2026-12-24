// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.session

import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.decide.Difficulty
import ch.lkmc.chessandcocoa.coach.evidence.MarkedSquare
import ch.lkmc.chessandcocoa.coach.evidence.SquareRole
import ch.lkmc.chessandcocoa.coach.game.Coach
import ch.lkmc.chessandcocoa.coach.game.GameRecord
import ch.lkmc.chessandcocoa.coach.render.BoardReading
import ch.lkmc.chessandcocoa.coach.teach.CommentaryLevel
import ch.lkmc.chessandcocoa.coach.teach.ExperiencePreferences
import ch.lkmc.chessandcocoa.coach.teach.DisclosureSetting
import ch.lkmc.chessandcocoa.coach.teach.GameReview
import ch.lkmc.chessandcocoa.coach.teach.Hint
import ch.lkmc.chessandcocoa.coach.teach.HintLevel
import ch.lkmc.chessandcocoa.coach.teach.MoveComparison
import ch.lkmc.chessandcocoa.coach.teach.OpponentIntent
import ch.lkmc.chessandcocoa.coach.teach.Practice
import ch.lkmc.chessandcocoa.coach.teach.PracticeCard
import ch.lkmc.chessandcocoa.coach.teach.PracticeResult
import ch.lkmc.chessandcocoa.coach.teach.TeachingEvent
import ch.lkmc.chessandcocoa.data.GameStore
import ch.lkmc.chessandcocoa.data.PreferencesStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.uuid.Uuid

enum class Phase {
    NO_GAME,
    HUMAN_TURN,
    HINTING,
    ASSESSING,
    OPPONENT_THINKING,

    /** Practice only: the move has been judged, and nobody replies to it. */
    JUDGED,
    GAME_OVER,
}

enum class SideChoice { WHITE, BLACK, RANDOM }

/** What the UI shows; one immutable snapshot at a time. */
data class SessionState(
    val phase: Phase = Phase.NO_GAME,
    val record: GameRecord? = null,
    val board: BoardSnapshot? = null,
    /** The player's move, shown while it is being assessed. */
    val pendingMove: Move? = null,
    /** Feedback for the current turn: on the player's last move, then any news from the opponent's reply. */
    val events: List<TeachingEvent> = emptyList(),
    /** The move list as numbered rows in SAN, e.g. "1. e4 e5", "2. Nf3". */
    val moves: List<MoveRow> = emptyList(),
    val reading: BoardReading? = null,
    private val lastChoice: MoveComparison? = null,
    val hint: Hint? = null,
    val opponentIntent: OpponentIntent? = null,
    val preferences: ExperiencePreferences = ExperiencePreferences(),
    /** The game "Continue" would open, or null when there is none. */
    val resumable: GameSummary? = null,
    /** Set while the board shows positions to try again instead of a game. */
    val practice: PracticeState? = null,
    val error: SessionError? = null,
) {
    val canContinue: Boolean get() = resumable != null
    val comparison: MoveComparison? get() = lastChoice?.takeIf {
        preferences.commentary != CommentaryLevel.QUIET && hint == null && phase != Phase.HINTING
    }

    /** Use the snapshot that supplied the annotations even if the opponent has since replied. */
    fun compare(index: Int): List<EvidenceFrame> {
        val orientation = record?.humanSide ?: return emptyList()
        val line = comparison?.lines?.getOrNull(index)?.line ?: return emptyList()
        return line.frames(orientation, lastMove = null)
    }
}

/** Where the player is in a round of practice, and how the current try went. */
data class PracticeState(
    val cards: List<PracticeCard>,
    val index: Int,
    /** The move to improve on, in SAN. */
    val playedSan: String,
    /** False for a position tried straight from a review, which may not come back. */
    val isKept: Boolean,
    val result: PracticeResult? = null,
    /** The habit this position teaches: from the start when the player came to practice it, otherwise once the position has been tried. */
    val advice: String? = null,
    val answerShown: Boolean = false,
) {
    val card: PracticeCard get() = cards[index]
    val isLast: Boolean get() = index == cards.lastIndex

    /** The stronger move stays the player's to find until they have found it or asked for it. */
    val isAnswerOpen: Boolean get() = result == PracticeResult.SOLVED || answerShown
}

/** One numbered line of the move list; a side that has not moved on that line is null. */
data class MoveRow(val number: Int, val white: String?, val black: String?)

/** What the home screen shows about the game "Continue" opens. */
data class GameSummary(
    val difficulty: Difficulty,
    val humanSide: Side,
    val moveNumber: Int,
    val humanToMove: Boolean,
    val board: BoardSnapshot,
)

enum class SessionError { ENGINE_UNAVAILABLE, SAVE_FAILED }

/**
 * The game session controller (concept Section 5): the only layer the UI
 * talks to. It owns the live [GameRecord], runs coach work off the main
 * thread, persists after every step, and discards results computed for a
 * revision that is no longer current (R11).
 *
 * ```
 *   UI ──intents──▶ GameSession ──▶ Coach (analysis, plans, teaching)
 *    ▲                   │     └──▶ GameStore / PreferencesStore / PracticeBook
 *    └──── state ────────┘
 * ```
 *
 * Practice runs in a second session without a [store], see [startPractice]:
 * trying an old position again never touches the game in progress.
 */
class GameSession(
    private val coach: Coach,
    private val store: GameStore?,
    private val preferencesStore: PreferencesStore,
    private val scope: CoroutineScope,
    private val book: PracticeBook,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val seeds: () -> Long = { Uuid.random().toLongs { high, _ -> high } },
) {

    private val _state = MutableStateFlow(SessionState(preferences = preferencesStore.load()))
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private var work: Job? = null
    private var warmup: Job? = null
    /** Read by [flushSaves] from any thread. */
    @Volatile
    private var lastSave: Job? = null

    /** One writer, first in first out: saves land in revision order. */
    private val saveDispatcher = book.writer

    init {
        // Off the main thread, and before a game can be resumed in the middle of an ending.
        if (store != null) scope.launch(storageDispatcher) { coach.prepareEndings() }
        if (store != null) scope.launch(storageDispatcher) {
            val saved = store.latestUnfinished()
            // A game started meanwhile is newer than anything on disk.
            _state.update { it.copy(resumable = if (it.record == null) saved?.let(::summary) else it.resumable) }
        }
    }

    /** Starts a game; [startFen] allows curated practice positions (concept Section 15.2). */
    fun newGame(side: SideChoice, difficulty: Difficulty, startFen: String = Position.START_FEN) {
        cancelWork()
        keepReplacedGame()
        val seed = seeds()
        val humanSide = when (side) {
            SideChoice.WHITE -> Side.WHITE
            SideChoice.BLACK -> Side.BLACK
            SideChoice.RANDOM -> if (seed and 1L == 0L) Side.WHITE else Side.BLACK
        }
        val record = coach.newGame(Uuid.random().toString(), humanSide, difficulty, seed, clock(), startFen)
        continueGame(commit(record, events = emptyList(), hint = null))
    }

    /** A game left for a new one ends there for the player, so its mistakes are kept like those of a finished one. */
    private fun keepReplacedGame() {
        val state = _state.value
        if (!state.preferences.keepPractice) return
        if (state.record == null) {
            store?.let(book::keepReplacedGame)
        } else if (state.record.outcome == null) {
            book.keep(state.record)
        }
    }

    /** Resumes the most recent unfinished game, with its recorded plans intact. */
    fun resume(onMissing: () -> Unit = {}) {
        cancelWork()
        work = scope.launch {
            val saved = withContext(storageDispatcher) { store?.latestUnfinished() }
            if (saved == null) {
                _state.update { it.copy(resumable = null) }
                onMissing()
                return@launch
            }
            continueGame(commit(saved, events = saved.events.filter { it.ply >= saved.ply - 1 }, hint = null))
        }
    }

    fun play(move: Move) {
        val current = _state.value
        val record = current.record ?: return
        if (current.phase != Phase.HUMAN_TURN) return
        if (current.board?.legalMoves?.get(move.from)?.contains(move) != true) return

        _state.update { it.copy(phase = Phase.ASSESSING, pendingMove = move, lastChoice = null, reading = null, hint = null, opponentIntent = null, board = pendingBoard(record, move)) }
        work = scope.launch {
            if (current.practice != null) return@launch tryAgain(current.practice, record, move, current.preferences)
            val result = runCatching { coach.playHumanMove(record, move, current.preferences, clock()) }
                .getOrElse { failure -> return@launch fail(failure) }
            if (!stillCurrent(record)) return@launch
            continueGame(commit(result.record, listOfNotNull(result.event), hint = null))
        }
    }

    /** The next, more revealing hint level (Section 4.2). */
    fun hint() {
        val current = _state.value
        val record = current.record ?: return
        if (current.phase != Phase.HUMAN_TURN) return
        val level = when (record.hintLevelAt(record.ply)) {
            null -> HintLevel.THREAT
            HintLevel.THREAT -> HintLevel.IDEA
            HintLevel.IDEA, HintLevel.MOVE -> HintLevel.MOVE
        }
        // The board waits while the hint loads, so a move cannot race the "assisted" mark.
        _state.update { it.copy(phase = Phase.HINTING, board = BoardSnapshot.of(record.game, record.humanSide, playable = false)) }
        work = scope.launch {
            val (next, hint) = runCatching { coach.hint(record, level, clock(), current.preferences.disclosure) }
                .getOrElse { failure -> return@launch fail(failure) }
            if (!stillCurrent(record)) return@launch
            commit(next, current.events, hint)
        }
    }

    /** Explicit takeback to the player's previous decision; never automatic (Section 4.4). */
    fun takeBack() {
        val current = _state.value
        val record = current.record ?: return
        cancelWork()

        // A move still being assessed is not in the record yet: taking it back just drops it.
        val restored = if (current.phase == Phase.ASSESSING) record else coach.takeBack(record, clock())
        val practice = current.practice?.let { it.copy(result = null, advice = adviceAhead(it.card), answerShown = false) }
        continueGame(commit(restored, events = if (restored === record) current.events else emptyList(), hint = null, practice))
    }

    /** The mistake at [ply] of this game as a position to try again, or null when there is none. */
    fun practiceCard(ply: Int): PracticeCard? = _state.value.record?.let { Practice.card(it, ply, clock()) }

    /** Works through [cards] one position at a time: the player looks for a better move, and nobody replies. */
    fun startPractice(cards: List<PracticeCard>) {
        if (cards.isEmpty()) return
        // Practice is about the explanations, so it gives them however quiet the coach is in a game.
        val preferences = preferencesStore.load().copy(commentary = CommentaryLevel.DETAILED)
        _state.update { it.copy(preferences = preferences) }
        showPosition(cards, index = 0)
    }

    /** Moves on, whether or not the current position was solved. */
    fun nextPosition() {
        val practice = _state.value.practice ?: return
        if (!practice.isLast) showPosition(practice.cards, practice.index + 1)
    }

    private fun showPosition(cards: List<PracticeCard>, index: Int) {
        cancelWork()
        val card = cards[index]
        val record = coach.practice(card, Uuid.random().toString(), clock())
        val practice = PracticeState(
            cards = cards,
            index = index,
            playedSan = record.game.current.san(card.played),
            isKept = book.cards.value.any(card::isSamePosition),
            advice = adviceAhead(card),
        )
        continueGame(commit(record, events = emptyList(), hint = null, practice))
    }

    /** The review has just named the habit of a new position. With a mistake of the player's own, it would be a hint. */
    private fun adviceAhead(card: PracticeCard): String? = card.advice.takeUnless { card.isOwn }

    private suspend fun tryAgain(practice: PracticeState, record: GameRecord, move: Move, preferences: ExperiencePreferences) {
        val step = runCatching { coach.tryAgain(record, practice.card, move, preferences, clock()) }
            .getOrElse { failure -> return fail(failure) }
        if (!stillCurrent(record)) return

        // Only the first try shows whether the position was remembered.
        if (record.abandoned.isEmpty()) {
            book.answered(practice.card, solvedAlone = step.result == PracticeResult.SOLVED && !step.record.assessments.last().assisted)
        }
        commit(step.record, listOfNotNull(step.event), hint = null, practice.copy(result = step.result, advice = step.advice))
    }

    /** Ends the search for the stronger move and explains it. */
    fun showAnswer() {
        val current = _state.value
        val record = current.record ?: return
        val practice = current.practice ?: return
        if (current.phase != Phase.JUDGED || practice.isAnswerOpen) return
        commit(record, listOfNotNull(coach.answer(record)), hint = null, practice.copy(answerShown = true))
    }

    /** The current position will not come back. */
    fun forgetPosition() {
        val practice = _state.value.practice ?: return
        book.remove(practice.card)
        _state.update { it.copy(practice = it.practice?.copy(isKept = false)) }
    }

    fun resign() {
        val record = _state.value.record ?: return
        cancelWork()
        commit(coach.resign(record, clock()), events = emptyList(), hint = null)
    }

    fun captureReplies(square: Square): Map<Square, String> {
        val current = _state.value
        val record = current.record ?: return emptyMap()
        if (current.phase != Phase.HUMAN_TURN || current.preferences.commentary == CommentaryLevel.QUIET) return emptyMap()
        return coach.captureReplies(record, square)
    }

    /** Read-only, like evidence. Only the current hint can supply a preview. */
    fun preview(index: Int): List<EvidenceFrame> {
        val state = _state.value
        val record = state.record ?: return emptyList()
        val line = state.hint?.examples?.getOrNull(index)?.line ?: return emptyList()
        if (state.phase != Phase.HUMAN_TURN || line.fromPly != record.ply || line.startFen != record.game.current.fen()) return emptyList()
        return line.frames(record.humanSide, lastMove = null)
    }

    fun review(): GameReview? = _state.value.record?.let(coach::review)

    /**
     * What "Show me why" shows for [event]: its continuation from its own start,
     * or, for a point with no line, the one position it explains (after its
     * move). Never the live board, which may have moved on since.
     */
    fun evidence(event: TeachingEvent, line: EvidenceLine = EvidenceLine.MAIN): List<EvidenceFrame> {
        val record = _state.value.record ?: return emptyList()
        val continuation = when (line) {
            EvidenceLine.MAIN -> event.evidence
            EvidenceLine.ALTERNATIVE -> event.alternative ?: return emptyList()
        }
        continuation?.let {
            val alternativeMove = it.moves.firstOrNull()?.takeIf { line == EvidenceLine.ALTERNATIVE }
            val marks = event.marks + listOfNotNull(alternativeMove?.let { move -> MarkedSquare(move.from, SquareRole.MOVED) })
            return it.frames(record.humanSide, lastMove = null, marks = marks.distinct())
        }
        if (event.ply !in 0..record.game.ply) return emptyList()

        val explained = BoardSnapshot.of(record.game.truncate(event.ply), record.humanSide, playable = false)
        return listOf(EvidenceFrame(explained, san = null, marks = event.marks))
    }

    fun updatePreferences(preferences: ExperiencePreferences) {
        val previousDisclosure = _state.value.preferences.disclosure
        preferencesStore.save(preferences)
        if (!preferences.keepPractice) book.clear()
        _state.update {
            it.copy(preferences = preferences, opponentIntent = it.opponentIntent.takeIf { preferences.disclosure == DisclosureSetting.WITH_MOVE })
        }
        val current = _state.value
        val record = current.record ?: return
        if (previousDisclosure != preferences.disclosure && current.phase == Phase.HUMAN_TURN) commit(record, current.events, current.hint)
    }

    /** Clears the error. An opponent move that failed is tried again, so the game never stalls on it. */
    fun dismissError() {
        // Only the dismissal that clears an error retries, so a second tap cannot retry a
        // later failure the player has not seen yet.
        val cleared = _state.getAndUpdate { it.copy(error = null) }.error != null
        if (!cleared || _state.value.phase != Phase.OPPONENT_THINKING) return

        // A failing job publishes its error before it finishes restoring the board, so the
        // retry waits for that job; a job started since then already carries the game on.
        val failed = work
        scope.launch {
            failed?.join()
            val current = _state.value
            val record = current.record ?: return@launch
            if (current.phase != Phase.OPPONENT_THINKING || work !== failed) return@launch
            continueGame(record)
        }
    }

    /** Starts whatever the position calls for: the opponent's move, or analysis while the player thinks. */
    private fun continueGame(record: GameRecord) {
        if (record.outcome != null) return
        if (record.isHumanTurn) {
            warmup = scope.launch { runCatching { coach.prepareHumanTurn(record) } }
            return
        }
        _state.update { it.copy(phase = Phase.OPPONENT_THINKING) }
        work = scope.launch {
            val preferences = _state.value.preferences
            val result = runCatching { coach.playComputerMove(record, preferences, clock()) }
                .getOrElse { failure -> return@launch fail(failure) }
            if (!stillCurrent(record)) return@launch
            // Keep the feedback on the player's move; the opponent's news joins it.
            continueGame(commit(result.record, _state.value.events + listOfNotNull(result.event), hint = null))
        }
    }

    private fun commit(
        source: GameRecord,
        events: List<TeachingEvent>,
        hint: Hint?,
        practice: PracticeState? = _state.value.practice,
    ): GameRecord {
        val (record, intent) = if (_state.value.preferences.disclosure == DisclosureSetting.WITH_MOVE) {
            coach.revealOpponentIntent(source, clock())
        } else {
            source to null
        }
        val phase = when {
            practice?.result != null -> Phase.JUDGED
            record.outcome != null -> Phase.GAME_OVER
            record.isHumanTurn -> Phase.HUMAN_TURN
            else -> Phase.OPPONENT_THINKING
        }
        // Issue the save before publishing the state, so anyone who sees this
        // revision and calls flushSaves also waits for it to reach the disk.
        if (store != null) {
            lastSave = scope.launch(saveDispatcher) {
                runCatching { store.save(record) }.onFailure { _state.update { it.copy(error = SessionError.SAVE_FAILED) } }
            }
        }
        if (phase == Phase.GAME_OVER && _state.value.preferences.keepPractice) book.keep(record)
        _state.update {
            it.copy(
                phase = phase,
                record = record,
                board = BoardSnapshot.of(record.game, record.humanSide, playable = phase == Phase.HUMAN_TURN),
                pendingMove = null,
                events = events,
                moves = moveRows(record),
                reading = coach.readBoard(record),
                lastChoice = coach.compareLastMove(record)?.takeIf { choice ->
                    // In practice the comparison waits for the answer, and a player who found the coach's move needs none.
                    practice == null || practice.isAnswerOpen && choice.alternative != null
                },
                hint = hint?.takeUnless { note ->
                    note.includesPlan && it.preferences.disclosure == DisclosureSetting.REVIEW_ONLY
                },
                opponentIntent = intent,
                resumable = if (practice == null && record.outcome == null) summary(record) else null,
                practice = practice,
            )
        }
        return record
    }

    /** Waits until every save issued so far is on disk (for leaving the app, and tests). */
    suspend fun flushSaves() {
        lastSave?.join()
        book.flush()
    }

    /** Numbered SAN rows, starting from the game's own first move number and side. */
    private fun moveRows(record: GameRecord): List<MoveRow> {
        val game = record.game
        val first = game.positions.first()
        val rows = mutableListOf<MoveRow>()
        var number = first.fullmoveNumber
        game.sanMoves().forEachIndexed { index, san ->
            val white = (first.sideToMove == Side.WHITE) == (index % 2 == 0)
            if (white) {
                rows += MoveRow(number, san, null)
                return@forEachIndexed
            }
            // Black's move completes the row White opened, or starts one when the game began with Black to move.
            val open = rows.lastOrNull()?.takeIf { it.number == number && it.black == null }
            if (open != null) rows[rows.lastIndex] = open.copy(black = san) else rows += MoveRow(number, null, san)
            number++
        }
        return rows
    }

    private fun summary(record: GameRecord): GameSummary = GameSummary(
        difficulty = record.difficulty,
        humanSide = record.humanSide,
        moveNumber = record.game.current.fullmoveNumber,
        humanToMove = record.isHumanTurn,
        board = BoardSnapshot.of(record.game, record.humanSide, playable = false),
    )

    /**
     * True while [record] is still the live revision and the calling job was
     * not cancelled; otherwise its result is stale and dropped (R11).
     */
    private suspend fun stillCurrent(record: GameRecord): Boolean {
        if (!currentCoroutineContext().isActive) return false
        val live = _state.value.record ?: return false
        return live.gameId == record.gameId && live.revision == record.revision
    }

    private fun pendingBoard(record: GameRecord, move: Move): BoardSnapshot =
        BoardSnapshot.of(record.game.play(move), record.humanSide, playable = false)

    private fun fail(failure: Throwable) {
        if (failure is kotlinx.coroutines.CancellationException) return
        _state.update { it.copy(error = SessionError.ENGINE_UNAVAILABLE, pendingMove = null) }
        val current = _state.value
        val record = current.record ?: return
        // Restore the board and its disclosure together after a failed, uncommitted move.
        commit(record, current.events, current.hint)
    }

    private fun cancelWork() {
        work?.cancel()
        warmup?.cancel()
        work = null
        warmup = null
    }
}
