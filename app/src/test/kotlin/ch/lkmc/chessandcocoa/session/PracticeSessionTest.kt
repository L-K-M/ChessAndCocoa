// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.session

import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.coach.analysis.Searcher
import ch.lkmc.chessandcocoa.coach.decide.Difficulty
import ch.lkmc.chessandcocoa.coach.game.Coach
import ch.lkmc.chessandcocoa.coach.teach.CommentaryLevel
import ch.lkmc.chessandcocoa.coach.teach.ExperiencePreferences
import ch.lkmc.chessandcocoa.coach.teach.PracticeCard
import ch.lkmc.chessandcocoa.coach.teach.PracticeResult
import ch.lkmc.chessandcocoa.data.GameStore
import ch.lkmc.chessandcocoa.data.PracticeStore
import ch.lkmc.chessandcocoa.data.PreferencesStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Mistakes kept from games, and trying them again in a session of their own. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PracticeSessionTest {

    private lateinit var directory: File
    private lateinit var scope: CoroutineScope
    private lateinit var book: PracticeBook
    private lateinit var preferences: PreferencesStore
    private var now = START
    private val games get() = File(directory, "games")
    private val analyst = FakeAnalyst().apply {
        // White's pawn on e4 is attacked. f3 guards it, and a3 forgets it like nearly everything else.
        lines = mapOf(
            PAWN_FEN to mapOf(
                "f2f3 d5e4 f3e4 g8f8 g1f2 f8e7" to 20,
                "e4d5 g8f8 f2f4 f8e7 g1f2 e7d6" to -60,
                "a2a3 d5e4 g1f1 f7f5 f1e2 g8f7" to -130,
                "h2h3 d5e4 g1f1 f7f5 f1e2 g8f7" to -140,
            ),
        )
    }

    @Before
    fun setUp() {
        directory = Files.createTempDirectory("practice").toFile()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        preferences = PreferencesStore(RuntimeEnvironment.getApplication())
        book = book()
    }

    @After
    fun tearDown() {
        scope.cancel()
        directory.deleteRecursively()
    }

    @Test
    fun aFinishedGameKeepsItsMistakes() = runBlocking {
        val session = game()
        session.mistake()
        assertEquals(emptyList(), book.cards.value, "not while the game is going")

        session.resign()
        session.flushSaves()
        val card = book.cards.value.single()
        assertEquals("a2a3", card.played.uci)
        assertEquals(emptyList(), book.due(), "not on the same day")
        now += DAY
        assertEquals(listOf(card), book.due())
        assertEquals(listOf(card), book().also { it.flush() }.cards.value, "they are on disk")
    }

    @Test
    fun aGameLeftForANewOneKeepsItsMistakes() = runBlocking {
        val session = game()
        session.mistake()
        session.newGame(SideChoice.WHITE, Difficulty.GENTLE)
        session.flushSaves()
        assertEquals(1, book.cards.value.size)

        // The same when the app was closed in between.
        val before = game()
        before.mistake()
        before.flushSaves()
        val left = before.state.value.record!!.gameId
        val later = game()
        later.newGame(SideChoice.WHITE, Difficulty.GENTLE)
        later.flushSaves()
        assertEquals(left, book.cards.value.last().gameId)
        assertEquals(2, book.cards.value.size)
    }

    @Test
    fun aLeftGameKeepsItsMistakesOnlyOnce() = runBlocking {
        val before = game()
        before.mistake()
        before.flushSaves()
        assertTrue(games.resolve("${before.state.value.record!!.gameId}.json").setLastModified(1_000))
        val later = game()
        later.newGame(SideChoice.WHITE, Difficulty.GENTLE)
        later.await(Phase.HUMAN_TURN)
        later.resign()
        later.flushSaves()
        book.remove(book.cards.value.single())
        book.flush()

        val last = game()
        last.newGame(SideChoice.WHITE, Difficulty.GENTLE)
        last.flushSaves()
        assertEquals(emptyList(), book.cards.value, "a position that was removed stays away")
    }

    @Test
    fun turningPracticeOffWhileReadingAReplacedGameKeepsItOff() = runBlocking {
        val before = game()
        before.mistake()
        before.flushSaves()

        val store = GameStore(games)
        val later = GameSession(Coach(Searcher(analyst)), store, preferences, scope, book, clock = { now })
        // The old game cannot be read until the player has switched practice off.
        synchronized(store) {
            later.newGame(SideChoice.WHITE, Difficulty.GENTLE)
            later.updatePreferences(ExperiencePreferences(keepPractice = false))
        }
        later.flushSaves()
        assertEquals(emptyList(), book.cards.value)
        assertEquals(emptyList(), PracticeStore(File(directory, "practice.json")).load())
    }

    @Test
    fun restartFinishesClearingPracticeIfInterrupted() = runBlocking {
        keptCard()
        preferences.save(ExperiencePreferences(keepPractice = false))
        book = book()
        game().flushSaves()
        assertEquals(emptyList(), book.cards.value)
        assertEquals(emptyList(), PracticeStore(File(directory, "practice.json")).load())
    }

    @Test
    fun withoutConsentNothingIsKept() = runBlocking {
        val session = game()
        session.mistake()
        session.resign()
        session.flushSaves()
        assertEquals(1, book.cards.value.size)

        session.updatePreferences(ExperiencePreferences(keepPractice = false))
        session.flushSaves()
        assertEquals(emptyList(), book.cards.value)
        assertEquals(emptyList(), PracticeStore(File(directory, "practice.json")).load())

        session.newGame(SideChoice.WHITE, Difficulty.STEADY, startFen = PAWN_FEN)
        session.mistake()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY, startFen = PAWN_FEN)
        session.mistake()
        session.resign()
        session.flushSaves()
        assertEquals(emptyList(), book.cards.value)
    }

    @Test
    fun aTryIsJudgedWithoutAReplyAndWithoutGivingTheAnswerAway() = runBlocking {
        preferences.save(ExperiencePreferences(commentary = CommentaryLevel.QUIET))
        val session = practice()
        session.startPractice(listOf(keptCard()))
        val asked = session.await(Phase.HUMAN_TURN)
        assertEquals("a3", asked.practice?.playedSan)
        assertTrue(asked.practice!!.isKept && asked.practice.isLast)
        assertNull(asked.resumable)
        assertNull(asked.practice.advice, "the habit would be a hint")

        val missed = session.tries("h2h3")
        assertEquals(PracticeResult.MISSED, missed.practice?.result)
        assertEquals("After each move of mine, look first at what it attacks.", missed.practice?.advice)
        assertTrue("dxe4" in missed.events.single().brief, "practice explains even when games are quiet")
        assertNull(missed.comparison)
        assertEquals(1, missed.record?.ply)
        assertTrue(missed.board!!.legalMoves.isEmpty())

        session.takeBack()
        val again = session.await(Phase.HUMAN_TURN)
        assertEquals(0, again.record?.ply)
        assertNull(again.practice?.result)
        assertTrue(again.events.isEmpty())

        val solved = session.tries("f2f3")
        assertEquals(PracticeResult.SOLVED, solved.practice?.result)
        assertEquals("f3 guards your pawn on e4, so dxe4 no longer works.", solved.events.single().brief)
        assertNull(solved.comparison, "there is nothing left to compare")
        assertFalse(games.list().orEmpty().any { solved.record!!.gameId in it }, "practice is no game to continue")
    }

    /** The player comes for the habit, so it stays in view. Nothing about somebody else's mistake is kept. */
    @Test
    fun aNewPositionShowsItsHabitAndIsNotKept() = runBlocking {
        val card = keptCard()
        book.clear()
        val session = practice()
        session.startPractice(listOf(card.copy(gameId = "puzzle", isOwn = false, dueAtMillis = 0)))
        val asked = session.await(Phase.HUMAN_TURN)
        assertEquals("After each move of mine, look first at what it attacks.", asked.practice?.advice)
        assertFalse(asked.practice!!.isKept)

        assertEquals(PracticeResult.REPEATED, session.tries("a2a3").practice?.result)
        session.takeBack()
        assertEquals(asked.practice, session.await(Phase.HUMAN_TURN).practice)
        assertEquals(PracticeResult.SOLVED, session.tries("f2f3").practice?.result)
        book.flush()
        assertEquals(emptyList(), book.cards.value)
    }

    @Test
    fun theAnswerIsShownOnRequest() = runBlocking {
        val session = practice()
        session.startPractice(listOf(keptCard()))
        session.await(Phase.HUMAN_TURN)
        session.showAnswer()
        assertFalse(session.state.value.practice!!.answerShown, "there is a move to find first")

        val missed = session.tries("h2h3")
        assertFalse("f3" in missed.events.single().brief)
        session.showAnswer()
        val shown = session.state.value
        assertTrue(shown.practice!!.answerShown)
        assertEquals(PracticeResult.MISSED, shown.practice.result)
        assertEquals("f3", shown.comparison?.choiceSan)
        assertTrue(shown.events.single().let { "f3" in it.brief || it.expanded.any { line -> "f3" in line } }, "${shown.events}")
        assertNull(shown.events.single().nextTime, "the habit is shown once, below")
    }

    @Test
    fun onlyAFirstTryWithoutHelpCounts() = runBlocking {
        val card = keptCard()
        suspend fun round(vararg moves: String, hint: Boolean = false): PracticeCard {
            now = book.cards.value.single().dueAtMillis
            val session = practice()
            session.startPractice(book.due())
            session.await(Phase.HUMAN_TURN)
            if (hint) {
                session.hint()
                withTimeout(TIMEOUT) { session.state.first { it.hint != null && it.phase == Phase.HUMAN_TURN } }
            }
            moves.forEachIndexed { index, move ->
                if (index > 0) session.takeBack()
                session.tries(move)
            }
            book.flush()
            return book.cards.value.single()
        }
        assertEquals(0, card.solved)
        assertEquals(1, round("f2f3").solved)
        assertEquals(2, round("f2f3", "h2h3").solved, "what comes after a solved try does not matter")
        assertEquals(0, round("h2h3", "f2f3").solved)
        assertEquals(1, round("f2f3").solved)
        assertEquals(0, round("f2f3", hint = true).solved)
    }

    @Test
    fun aRoundGoesThroughItsPositionsAndLeavesTheGameAlone() = runBlocking {
        val card = keptCard()
        val session = game()
        session.mistake()
        val untouched = session.state.value

        val practice = practice()
        practice.startPractice(listOf(card, card.copy(gameId = "another")))
        assertEquals(0, practice.await(Phase.HUMAN_TURN).practice?.index)
        practice.nextPosition()
        val second = practice.await(Phase.HUMAN_TURN)
        assertEquals(1, second.practice?.index)
        assertFalse(second.practice!!.isKept, "never kept, so there is nothing to forget")
        assertTrue(second.practice.isLast)
        practice.nextPosition()
        assertEquals(second, practice.state.value)
        assertEquals(untouched, session.state.value)
    }

    @Test
    fun aMistakeCanBeTriedAgainStraightFromTheReview() = runBlocking {
        val session = game()
        session.mistake()
        val moment = session.review()!!.moments.single()
        assertTrue(moment.canTryAgain)
        val card = assertNotNull(session.practiceCard(moment.ply))
        assertNull(session.practiceCard(moment.ply + 1))

        val practice = practice()
        practice.startPractice(listOf(card))
        practice.await(Phase.HUMAN_TURN)
        assertFalse(practice.state.value.practice!!.isKept)
        assertEquals(PracticeResult.REPEATED, practice.tries("a2a3").practice?.result)
        assertEquals(emptyList(), book.cards.value)
    }

    @Test
    fun aPositionCanBeForgotten() = runBlocking {
        val session = practice()
        session.startPractice(listOf(keptCard()))
        session.await(Phase.HUMAN_TURN)
        session.forgetPosition()
        book.flush()
        assertEquals(emptyList(), book.cards.value)
        assertFalse(session.state.value.practice!!.isKept)
    }

    @Test
    fun aFailedSearchLeavesThePositionToTryAgain() = runBlocking {
        val session = practice()
        session.startPractice(listOf(keptCard()))
        session.await(Phase.HUMAN_TURN)
        // The analysis that runs while the player thinks may use up one of them.
        analyst.failures = 2
        session.play(Move.parseUci("h2h3"))
        val failed = withTimeout(TIMEOUT) { session.state.first { it.error != null && it.phase == Phase.HUMAN_TURN } }
        analyst.failures = 0
        assertEquals(0, failed.record?.ply)
        assertNull(failed.practice?.result)
        session.dismissError()
        assertEquals(PracticeResult.SOLVED, session.tries("f2f3").practice?.result)
        assertEquals(0, book.cards.value.single().solved, "it was not due yet")
    }

    @Test
    fun aDamagedFileCostsOnlyWhatIsDamaged() = runBlocking {
        val card = keptCard()
        val file = File(directory, "practice.json")
        PracticeStore(file).save(listOf(card.copy(played = Move.parseUci("a2a5")), card.copy(solved = -2), card))
        file.writeText(file.readText().dropLast(1) + ",{\"gameId\":\"incomplete\"}]")
        assertEquals(listOf(card), PracticeStore(file).load())
        file.writeText("{")
        assertEquals(emptyList(), PracticeStore(file).load())
    }

    private fun book() = PracticeBook(PracticeStore(File(directory, "practice.json")), scope, keepPractice = preferences.load().keepPractice, clock = { now })

    private fun game() = GameSession(Coach(Searcher(analyst)), GameStore(games), preferences, scope, book, clock = { now }, seeds = { 1L })

    private fun practice() = GameSession(Coach(Searcher(analyst)), store = null, preferences, scope, book, clock = { now })

    /** A game in which the player forgets the attacked pawn; it goes on after that. */
    private suspend fun GameSession.mistake() {
        if (state.value.record?.initialFen != PAWN_FEN || state.value.record!!.ply > 0) newGame(SideChoice.WHITE, Difficulty.STEADY, startFen = PAWN_FEN)
        await(Phase.HUMAN_TURN)
        play(Move.parseUci("a2a3"))
        withTimeout(TIMEOUT) { state.first { it.record?.ply == 2 && it.phase == Phase.HUMAN_TURN } }
    }

    private suspend fun keptCard(): PracticeCard {
        val session = game()
        session.mistake()
        session.resign()
        session.flushSaves()
        return book.cards.value.single()
    }

    private suspend fun GameSession.tries(uci: String): SessionState {
        play(Move.parseUci(uci))
        return await(Phase.JUDGED)
    }

    private suspend fun GameSession.await(phase: Phase): SessionState = withTimeout(TIMEOUT) { state.first { it.phase == phase } }

    private companion object {
        const val TIMEOUT = 20_000L
        const val DAY = 24 * 60 * 60 * 1000L
        const val START = 1_000 * DAY
        const val PAWN_FEN = "6k1/pp3ppp/8/3p4/4P3/8/PP3PPP/6K1 w - - 0 1"
    }
}
