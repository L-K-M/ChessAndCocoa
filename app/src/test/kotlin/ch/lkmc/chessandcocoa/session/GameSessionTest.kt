// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.session

import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Piece
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.analysis.Searcher
import ch.lkmc.chessandcocoa.coach.assess.Confidence
import ch.lkmc.chessandcocoa.coach.decide.Difficulty
import ch.lkmc.chessandcocoa.coach.evidence.MarkedSquare
import ch.lkmc.chessandcocoa.coach.evidence.ClaimBuilder
import ch.lkmc.chessandcocoa.coach.evidence.SquareRole
import ch.lkmc.chessandcocoa.coach.game.Coach
import ch.lkmc.chessandcocoa.coach.teach.CommentaryLevel
import ch.lkmc.chessandcocoa.coach.teach.DisclosureSetting
import ch.lkmc.chessandcocoa.coach.teach.HintLevel
import ch.lkmc.chessandcocoa.coach.teach.TeachingEvent
import ch.lkmc.chessandcocoa.coach.teach.Tone
import ch.lkmc.chessandcocoa.data.GameStore
import ch.lkmc.chessandcocoa.data.PracticeStore
import ch.lkmc.chessandcocoa.data.PreferencesStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class GameSessionTest {

    private lateinit var directory: File
    private lateinit var scope: CoroutineScope
    private val analyst = FakeAnalyst()

    @Before
    fun setUp() {
        directory = Files.createTempDirectory("games").toFile()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() {
        scope.cancel()
        directory.deleteRecursively()
    }

    @Test
    fun opponentMovesFirstWhenThePlayerTakesBlack() = runBlocking {
        val session = session()
        session.newGame(SideChoice.BLACK, Difficulty.STEADY)
        val state = awaitPhase(session, Phase.HUMAN_TURN)
        assertEquals(Side.BLACK, state.record!!.humanSide)
        assertEquals(1, state.record!!.ply)
        assertNull(state.opponentIntent)
        assertTrue(state.record!!.intentReveals.isEmpty())
    }

    @Test
    fun showingIntentIsOptionalAndSurvivesHidingSavingAndTakingBack() = runBlocking {
        val session = session()
        session.newGame(SideChoice.BLACK, Difficulty.STEADY)
        val before = awaitPhase(session, Phase.HUMAN_TURN).record!!

        session.updatePreferences(session.state.value.preferences.copy(disclosure = DisclosureSetting.WITH_MOVE))
        val shown = session.state.value
        assertEquals(before.lastDecision!!.id, assertNotNull(shown.opponentIntent).decisionId)
        assertEquals(before.decisions, shown.record!!.decisions)
        assertTrue(shown.record!!.assistedAt(1))

        session.updatePreferences(shown.preferences.copy(disclosure = DisclosureSetting.REVIEW_ONLY))
        assertNull(session.state.value.opponentIntent)
        assertTrue(session.state.value.record!!.assistedAt(1))
        session.flushSaves()

        val resumed = session()
        resumed.resume()
        val restored = awaitPly(resumed, 1)
        assertEquals(DisclosureSetting.REVIEW_ONLY, restored.preferences.disclosure)
        assertNull(restored.opponentIntent)
        assertTrue(restored.record!!.assistedAt(1))

        resumed.play(restored.board!!.legalMoves.values.flatten().first())
        val replied = awaitPly(resumed, 3)
        assertTrue(replied.record!!.assessments.single().assisted)
        assertEquals(1, resumed.review()!!.assistedMoves)
        resumed.takeBack()
        assertTrue(awaitPly(resumed, 1).record!!.assistedAt(1))
    }

    @Test
    fun intentAppearsWithTheOpponentsMoveAndClearsAsSoonAsThePlayerMoves() = runBlocking {
        val session = session()
        session.updatePreferences(session.state.value.preferences.copy(disclosure = DisclosureSetting.WITH_MOVE))
        val gate = CompletableDeferred<Unit>()
        analyst.gate = gate
        session.newGame(SideChoice.BLACK, Difficulty.STEADY)
        assertNull(awaitPhase(session, Phase.OPPONENT_THINKING).opponentIntent)
        gate.complete(Unit)
        analyst.gate = null

        val shown = awaitPly(session, 1)
        assertNotNull(shown.opponentIntent)
        session.flushSaves()
        val resumed = session()
        resumed.resume()
        assertEquals(shown.opponentIntent, awaitPly(resumed, 1).opponentIntent)

        analyst.gate = CompletableDeferred()
        resumed.play(resumed.state.value.board!!.legalMoves.values.flatten().first())
        assertNull(resumed.state.value.opponentIntent)
        resumed.takeBack()
        assertNotNull(resumed.state.value.opponentIntent)
        resumed.newGame(SideChoice.WHITE, Difficulty.GENTLE)
        assertNull(resumed.state.value.opponentIntent)
    }

    @Test
    fun aFailedAssessmentRestoresTheIntentWithTheBoard() = runBlocking {
        val session = session()
        session.updatePreferences(session.state.value.preferences.copy(disclosure = DisclosureSetting.WITH_MOVE))
        session.newGame(SideChoice.BLACK, Difficulty.STEADY)
        awaitPhase(session, Phase.HUMAN_TURN)

        // Finish warming the shared root; a move outside its candidates needs a fresh search.
        session.hint()
        val ready = withTimeout(TIMEOUT) { session.state.first { it.hint != null && it.phase == Phase.HUMAN_TURN } }
        val intent = assertNotNull(ready.opponentIntent)
        analyst.failures = 1
        session.play(ready.board!!.legalMoves.values.flatten().last())

        val failed = withTimeout(TIMEOUT) { session.state.first { it.error == SessionError.ENGINE_UNAVAILABLE && it.phase == Phase.HUMAN_TURN } }
        assertEquals(ready.board, failed.board)
        assertEquals(intent, failed.opponentIntent)
    }

    @Test
    fun aMoveIsAssessedAndAnsweredThenSaved() = runBlocking {
        val session = session()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY)
        awaitPhase(session, Phase.HUMAN_TURN)

        session.play(Move.parseUci("e2e4"))
        val state = awaitPly(session, 2)
        assertEquals(Phase.HUMAN_TURN, state.phase)
        assertEquals(1, state.record!!.assessments.size)
        assertEquals(1, state.record!!.decisions.size)

        // Resume in a new session: the same record, decisions included (Section 14.3).
        session.flushSaves()
        val resumed = session()
        resumed.resume()
        val restored = awaitPly(resumed, 2).record!!
        assertEquals(state.record!!.decisions, restored.decisions)
    }

    @Test
    fun compareAnOrdinaryMoveEvenWithoutFeedbackAndResumeIt() = runBlocking {
        val session = session()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY)
        val opening = awaitPly(session, 0)
        assertNull(opening.comparison)
        val move = opening.record!!.game.current.legalMoves().last()
        session.play(move)
        val state = awaitPly(session, 2)
        val record = state.record!!
        val comparison = assertNotNull(state.comparison)
        assertTrue(state.events.isEmpty())
        assertTrue(comparison.similarScores)
        assertEquals(record.assessments.single().quality.bestMove, comparison.choice)
        assertEquals(record.moves, comparison.played.line.moves)
        assertEquals(move, comparison.played.line.moves.first())
        val actual = state.compare(0)
        val alternative = state.compare(1)
        assertEquals(actual.first(), alternative.first())
        assertEquals(state.board!!.pieces, actual.last().board.pieces)
        assertEquals(comparison.choice, alternative[1].board.lastMove)
        assertTrue((actual + alternative).all { it.board.legalMoves.isEmpty() })
        assertTrue(state.compare(-1).isEmpty() && state.compare(2).isEmpty())
        assertEquals(record, session.state.value.record)
        session.flushSaves()

        val resumed = session()
        resumed.resume()
        assertEquals(comparison, awaitPly(resumed, 2).comparison)
        resumed.updatePreferences(state.preferences.copy(commentary = CommentaryLevel.QUIET))
        assertNull(resumed.state.value.comparison)
        assertTrue(resumed.state.value.compare(0).isEmpty())
        resumed.updatePreferences(state.preferences)
        assertEquals(comparison, resumed.state.value.comparison)
        resumed.hint()
        assertNull(resumed.state.value.comparison)
        assertNull(awaitPly(resumed, 2).comparison)
        resumed.takeBack()
        assertNull(awaitPly(resumed, 0).comparison)
    }

    @Test
    fun matchingTheCoachHasOnlyOneLineAndAnUncertainChoiceStaysHidden() = runBlocking {
        val session = session()
        session.newGame(SideChoice.BLACK, Difficulty.STEADY, BLACK_TO_MOVE_FEN)
        val opening = awaitPly(session, 0)
        val move = opening.record!!.game.current.legalMoves().first()
        session.play(move)
        val state = awaitPly(session, 2)
        assertEquals(move, assertNotNull(state.comparison).choice)
        assertTrue(state.compare(1).isEmpty())
        assertEquals(Side.BLACK, state.compare(0).first().board.orientation)
        val record = state.record!!
        val assessment = record.assessments.single()
        val coach = Coach(Searcher(analyst))
        val uncertain = assessment.copy(quality = assessment.quality.copy(confidence = Confidence.REDUCED))
        assertNull(coach.compareLastMove(record.copy(assessments = listOf(uncertain))))
        val unrelated = assessment.copy(coachLine = listOf("e2e4"))
        assertNull(coach.compareLastMove(record.copy(assessments = listOf(unrelated))))
        val wrongPly = assessment.copy(ply = 1)
        assertNull(coach.compareLastMove(record.copy(assessments = listOf(wrongPly))))
    }

    @Test
    fun captureWarningsAreOptionalAndDoNotChangeTheRecord() = runBlocking {
        val session = session()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY, "6k1/8/8/8/3p4/8/4P3/6K1 w - - 0 1")
        val opening = awaitPly(session, 0)
        val replies = session.captureReplies(Square.parse("e2"))
        assertTrue("en passant" in replies.getValue(Square.parse("e4")))
        assertTrue(session.captureReplies(Square.parse("d4")).isEmpty())
        assertEquals(opening.record, session.state.value.record)
        session.updatePreferences(opening.preferences.copy(commentary = CommentaryLevel.QUIET))
        assertTrue(session.captureReplies(Square.parse("e2")).isEmpty())
    }

    @Test
    fun aTakebackDiscardsTheOpponentsStaleAnswer() = runBlocking {
        val session = session()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY)
        awaitPhase(session, Phase.HUMAN_TURN)

        // Hold every search so the opponent's answer is still pending at the takeback.
        val gate = CompletableDeferred<Unit>()
        analyst.gate = gate
        session.play(Move.parseUci("e2e4"))
        withTimeout(TIMEOUT) { session.state.first { it.phase == Phase.ASSESSING } }
        session.takeBack()
        gate.complete(Unit)
        analyst.gate = null

        val state = awaitPhase(session, Phase.HUMAN_TURN)
        assertEquals(0, state.record!!.ply)
        Thread.sleep(SETTLE_MILLIS)
        assertEquals(0, session.state.value.record!!.ply, "a stale result was applied")
    }

    @Test
    fun experienceSettingsNeverChangeTheOpponent() = runBlocking {
        val session = session()
        session.newGame(SideChoice.WHITE, Difficulty.GENTLE)
        val before = awaitPhase(session, Phase.HUMAN_TURN).record!!

        session.updatePreferences(session.state.value.preferences.copy(commentary = CommentaryLevel.QUIET, showNumbers = true))
        val after = session.state.value.record!!
        assertEquals(before, after)
        assertEquals(Difficulty.GENTLE, after.difficulty)
    }

    @Test
    fun aHintMarksTheMoveAsAssisted() = runBlocking {
        val session = session()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY)
        awaitPhase(session, Phase.HUMAN_TURN)

        session.hint()
        val hinted = withTimeout(TIMEOUT) { session.state.first { it.hint != null } }
        assertNotNull(hinted.hint)
        session.play(Move.parseUci("d2d4"))
        val state = awaitPly(session, 2)
        assertTrue(state.record!!.assessments.single().assisted)
    }

    @Test
    fun aFailedOpponentMoveIsTriedAgainAfterTheError() = runBlocking {
        val session = session()
        analyst.failures = 1
        session.newGame(SideChoice.BLACK, Difficulty.STEADY)
        withTimeout(TIMEOUT) { session.state.first { it.error == SessionError.ENGINE_UNAVAILABLE } }

        session.dismissError()
        val state = awaitPhase(session, Phase.HUMAN_TURN)
        assertEquals(1, state.record!!.ply)
    }

    @Test
    fun anErrorDismissedTheMomentItAppearsStillRetriesTheMove() = runBlocking {
        val session = session()
        analyst.failures = 1

        // The failing job publishes its error before it finishes restoring the board. An unconfined
        // collector dismisses it inside that update, so the job is certainly still running.
        val dismissed = scope.launch(Dispatchers.Unconfined) {
            session.state.first { it.error == SessionError.ENGINE_UNAVAILABLE }
            session.dismissError()
        }
        session.newGame(SideChoice.BLACK, Difficulty.STEADY)
        withTimeout(TIMEOUT) { dismissed.join() }

        val state = awaitPhase(session, Phase.HUMAN_TURN)
        assertEquals(1, state.record!!.ply)
    }

    @Test
    fun aDismissalWithNoErrorShownDoesNotRetryALaterFailure() = runBlocking {
        val session = session()
        val gate = CompletableDeferred<Unit>()
        analyst.gate = gate
        analyst.failures = 1
        session.newGame(SideChoice.BLACK, Difficulty.STEADY)
        awaitPhase(session, Phase.OPPONENT_THINKING)

        // A stray dismissal, e.g. the second tap of a double tap, while the opponent still thinks.
        session.dismissError()
        gate.complete(Unit)
        withTimeout(TIMEOUT) { session.state.first { it.error == SessionError.ENGINE_UNAVAILABLE } }

        // The player has not dismissed this failure yet, so the game waits for them.
        assertNull(withTimeoutOrNull(SETTLE_MILLIS) { session.state.first { it.phase == Phase.HUMAN_TURN } })
        session.dismissError()
        assertEquals(1, awaitPhase(session, Phase.HUMAN_TURN).record!!.ply)
    }

    @Test
    fun aTakebackKeepsTheHintShownForThatDecision() = runBlocking {
        val session = session()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY)
        awaitPhase(session, Phase.HUMAN_TURN)

        session.hint()
        withTimeout(TIMEOUT) { session.state.first { it.hint != null } }
        session.play(Move.parseUci("d2d4"))
        awaitPly(session, 2)
        session.takeBack()

        // Back at the hinted decision: the help was already seen, so a new move there is still assisted.
        val record = awaitPly(session, 0).record!!
        assertTrue(record.assistedAt(0))
        assertEquals(HintLevel.THREAT, record.hintLevelAt(0))
    }

    @Test
    fun theReviewUsesTheGamesOwnMoveNumbers() = runBlocking {
        // A practice position at move 30; Gentle concedes often against the all-equal fake analyst.
        val session = session(seed = CONCESSION_SEED)
        session.newGame(SideChoice.WHITE, Difficulty.GENTLE, startFen = MOVE_30_FEN)
        repeat(PRACTICE_MOVES) { index ->
            val board = awaitPly(session, index * 2).board!!
            session.play(board.legalMoves.values.flatten().first())
        }
        awaitPly(session, PRACTICE_MOVES * 2)

        val review = session.review()!!
        assertTrue(review.concessions.isNotEmpty(), "no concession to check")
        val numbers = review.concessions.map { Regex("On move (\\d+)").find(it)!!.groupValues[1].toInt() }
        assertTrue(numbers.all { it >= 30 }, "move numbers were $numbers")
    }

    @Test
    fun theMoveListIsNumberedPairs() = runBlocking {
        val session = session()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY)
        awaitPhase(session, Phase.HUMAN_TURN)

        session.play(Move.parseUci("e2e4"))
        val rows = awaitPly(session, 2).moves
        assertEquals(1, rows.size)
        assertEquals(1, rows.single().number)
        assertNotNull(rows.single().black)
        assertEquals("e4", rows.single().white)
    }

    @Test
    fun aGameStartingWithBlackOpensItsFirstRowWithoutWhite() = runBlocking {
        val session = session()
        session.newGame(SideChoice.BLACK, Difficulty.STEADY, startFen = BLACK_TO_MOVE_FEN)
        awaitPhase(session, Phase.HUMAN_TURN)

        session.play(Move.parseUci("g8f6"))
        val rows = withTimeout(TIMEOUT) { session.state.first { it.record?.ply == 2 } }.moves
        assertEquals(MoveRow(3, null, "Nf6"), rows.first())
        assertNotNull(rows[1].white)
        assertEquals(4, rows[1].number)
    }

    @Test
    fun aSavedGameIsOfferedToContinue() = runBlocking {
        val first = session()
        first.newGame(SideChoice.BLACK, Difficulty.KEEN)
        awaitPhase(first, Phase.HUMAN_TURN)
        first.flushSaves()

        val second = session()
        val summary = withTimeout(TIMEOUT) { second.state.first { it.resumable != null } }.resumable!!
        assertEquals(Difficulty.KEEN, summary.difficulty)
        assertEquals(Side.BLACK, summary.humanSide)
        assertTrue(summary.humanToMove)
        assertEquals(1, summary.moveNumber)
        assertEquals(32, summary.board.pieces.size)
    }

    @Test
    fun aFinishedGameIsNotOfferedToContinue() = runBlocking {
        val session = session()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY)
        awaitPhase(session, Phase.HUMAN_TURN)
        assertTrue(session.state.value.canContinue)

        session.resign()
        val state = awaitPhase(session, Phase.GAME_OVER)
        assertEquals(null, state.resumable)
    }

    @Test
    fun aGameLeftForANewOneIsNotOfferedOnceThatHasEnded() = runBlocking {
        val first = session()
        first.newGame(SideChoice.WHITE, Difficulty.STEADY)
        val left = awaitPhase(first, Phase.HUMAN_TURN).record!!.gameId
        first.flushSaves()
        // Files are put in order by their time, and the two games are only moments apart here.
        assertTrue(directory.resolve("$left.json").setLastModified(1_000))

        val second = session()
        second.newGame(SideChoice.WHITE, Difficulty.KEEN)
        awaitPhase(second, Phase.HUMAN_TURN)
        second.flushSaves()
        assertEquals(Difficulty.KEEN, GameStore(directory).latestUnfinished()?.difficulty)

        second.resign()
        awaitPhase(second, Phase.GAME_OVER)
        second.flushSaves()
        assertNull(GameStore(directory).latestUnfinished())
    }

    /** A point with no line to replay is still shown on its own position, never on a later one. */
    @Test
    fun aPointWithoutALineIsShownOnThePositionItExplains() = runBlocking {
        val session = session()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY)
        awaitPhase(session, Phase.HUMAN_TURN)
        session.play(Move.parseUci("e2e4"))
        val replied = awaitPly(session, 2).record!!

        // Read after the reply, a note about 1. e4 shows the board right after 1. e4.
        val note = TeachingEvent(
            id = "note", ply = 1, revision = replied.revision, tone = Tone.CALM, moveLabel = "1. e4",
            brief = "", expanded = listOf(""), marks = listOf(MarkedSquare(Square.parse("e4"), SquareRole.MOVED)),
            evidence = null, claims = emptyList(),
        )
        val board = session.evidence(note).single().board
        assertEquals(Move.parseUci("e2e4"), board.lastMove)
        assertEquals(Side.BLACK, board.sideToMove)
        assertEquals(Piece(Side.WHITE, PieceType.PAWN), board.pieces[Square.parse("e4")])
        assertEquals(Position.initial().pieces(Side.BLACK), board.pieces.filterValues { it.side == Side.BLACK })
        assertTrue(board.legalMoves.isEmpty())

        // A note from a damaged save that names no real position shows nothing rather than crashing.
        assertTrue(session.evidence(note.copy(ply = -1)).isEmpty())
        assertTrue(session.evidence(note.copy(ply = replied.ply + 1)).isEmpty())
    }

    @Test
    fun replayMarksFollowParticipantsThroughCaptures() {
        val game = Game.new("6k1/pp3ppp/8/3p4/4P3/8/PP3PPP/6K1 w - - 0 1")
        val target = MarkedSquare(Square.parse("e4"), SquareRole.TARGET)
        val attacker = MarkedSquare(Square.parse("d5"), SquareRole.ATTACKER)
        val defender = MarkedSquare(Square.parse("f2"), SquareRole.MOVED)
        val line = ClaimBuilder.continuation(game, listOf("f2f3", "d5e4", "f3e4").map(Move::parseUci))
        val frames = line.frames(Side.WHITE, null, listOf(target, attacker, defender))

        assertEquals(listOf(target, attacker, defender), frames.first().marks)
        assertTrue(defender.copy(square = Square.parse("f3")) in frames[1].marks)
        assertEquals(listOf(attacker.copy(square = target.square), defender.copy(square = Square.parse("f3"))), frames[2].marks)
        assertEquals(listOf(defender.copy(square = target.square)), frames.last().marks)
        assertTrue(frames.all { it.board.legalMoves.isEmpty() })
    }

    @Test
    fun anEmptySquareTargetStaysAnchoredWhenACaptureReachesIt() {
        val game = Game.new("6k1/pp3ppp/3p4/8/4P3/8/PP3PPP/6K1 w - - 0 1")
        val target = MarkedSquare(Square.parse("e5"), SquareRole.TARGET)
        val line = ClaimBuilder.continuation(game, listOf("e4e5", "d6e5").map(Move::parseUci))
        assertTrue(line.frames(Side.WHITE, null, listOf(target)).all { it.marks == listOf(target) })
    }

    @Test
    fun anEnPassantReplayRemovesTheVictimsMarkFromItsOwnSquare() {
        val game = Game.new("6k1/pp3ppp/8/8/3pP3/8/PP3PPP/6K1 b - e3 0 1")
        val target = MarkedSquare(Square.parse("e4"), SquareRole.TARGET)
        val attacker = MarkedSquare(Square.parse("d4"), SquareRole.ATTACKER)
        val line = ClaimBuilder.continuation(game, listOf(Move.parseUci("d4e3")))
        assertEquals(listOf(attacker.copy(square = Square.parse("e3"))), line.frames(Side.WHITE, null, listOf(target, attacker)).last().marks)
    }

    @Test
    fun aCastlingReplayMovesTheRooksMarkAsWellAsTheKings() {
        val game = Game.new("4k3/8/8/8/8/8/8/4K2R w K - 0 1")
        val rook = MarkedSquare(Square.parse("h1"), SquareRole.DEFENDER)
        val line = ClaimBuilder.continuation(game, listOf(Move.parseUci("e1g1")))
        assertEquals(listOf(rook.copy(square = Square.parse("f1"))), line.frames(Side.WHITE, null, listOf(rook)).last().marks)
    }

    private fun session(seed: Long = 1L): GameSession {
        val context = RuntimeEnvironment.getApplication()
        val book = PracticeBook(PracticeStore(File(directory, "practice")), scope, keepPractice = true)
        return GameSession(Coach(Searcher(analyst)), GameStore(directory), PreferencesStore(context), scope, book, seeds = { seed })
    }

    private suspend fun awaitPhase(session: GameSession, phase: Phase): SessionState =
        withTimeout(TIMEOUT) { session.state.first { it.phase == phase } }

    private suspend fun awaitPly(session: GameSession, ply: Int): SessionState =
        withTimeout(TIMEOUT) { session.state.first { it.record?.ply == ply && it.phase == Phase.HUMAN_TURN } }

    private companion object {
        const val TIMEOUT = 20_000L
        const val SETTLE_MILLIS = 300L
        const val CONCESSION_SEED = 7L
        const val PRACTICE_MOVES = 8
        const val MOVE_30_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 30"
        const val BLACK_TO_MOVE_FEN = "r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/5Q2/PPPP1PPP/RNB1K1NR b KQkq - 3 3"
    }
}
