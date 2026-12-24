// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.ui

import android.view.View
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import ch.lkmc.chessandcocoa.App
import ch.lkmc.chessandcocoa.AppContainer
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.analysis.AnalystBudgets
import ch.lkmc.chessandcocoa.coach.analysis.EngineAnalyst
import ch.lkmc.chessandcocoa.coach.analysis.Searcher
import ch.lkmc.chessandcocoa.coach.decide.Difficulty
import ch.lkmc.chessandcocoa.coach.game.Coach
import ch.lkmc.chessandcocoa.coach.game.GameRecord
import ch.lkmc.chessandcocoa.coach.render.Renderer
import ch.lkmc.chessandcocoa.coach.teach.BoardSide
import ch.lkmc.chessandcocoa.coach.teach.ExperiencePreferences
import ch.lkmc.chessandcocoa.coach.teach.DisclosureSetting
import ch.lkmc.chessandcocoa.coach.teach.GameReview
import ch.lkmc.chessandcocoa.coach.teach.HintLevel
import ch.lkmc.chessandcocoa.coach.teach.Practice
import ch.lkmc.chessandcocoa.coach.teach.CommentaryLevel
import ch.lkmc.chessandcocoa.data.GameStore
import ch.lkmc.chessandcocoa.data.PracticeStore
import ch.lkmc.chessandcocoa.data.PreferencesStore
import ch.lkmc.chessandcocoa.engine.ProcessUciTransport
import ch.lkmc.chessandcocoa.engine.UciEngine
import ch.lkmc.chessandcocoa.session.BoardSnapshot
import ch.lkmc.chessandcocoa.session.GameSession
import ch.lkmc.chessandcocoa.session.GameSummary
import ch.lkmc.chessandcocoa.session.Phase
import ch.lkmc.chessandcocoa.session.PracticeBook
import ch.lkmc.chessandcocoa.session.SideChoice
import ch.lkmc.chessandcocoa.ui.about.AboutScreen
import ch.lkmc.chessandcocoa.ui.board.ChessBoard
import ch.lkmc.chessandcocoa.ui.game.GameNavigation
import ch.lkmc.chessandcocoa.ui.game.GameScreen
import ch.lkmc.chessandcocoa.ui.home.HomeActions
import ch.lkmc.chessandcocoa.ui.home.HomeScreen
import ch.lkmc.chessandcocoa.ui.review.ReviewContext
import ch.lkmc.chessandcocoa.ui.review.ReviewScreen
import ch.lkmc.chessandcocoa.ui.settings.SettingsScreen
import ch.lkmc.chessandcocoa.ui.theme.Appearance
import ch.lkmc.chessandcocoa.ui.theme.CocoaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNotNull

/**
 * Renders each screen on the JVM and saves it to docs/screenshots/ for
 * review, in both themes, on a compact phone, with large text and in
 * landscape. The game screens drive real games against the host Stockfish,
 * through the same accessibility labels TalkBack reads, and skip without it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = android.app.Application::class)
class ScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private val screenshots = File(System.getProperty("screenshots.dir") ?: "build/screenshots")

    @Test
    fun home() {
        show { HomeScreen(resumable = savedGame(), engineStarting = false, actions = homeActions()) }
        compose.onRoot().captureRoboImage(shot("home"))
    }

    @Test
    fun homeWithPositionsToPractice() {
        show { HomeScreen(resumable = savedGame(), engineStarting = false, actions = homeActions(), practiceDue = 3) }
        compose.onNodeWithText("Practice 3 positions from your games").assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("home-practice"))
    }

    @Test
    fun homeInTheEvening() {
        show(Appearance.EVENING) { HomeScreen(resumable = savedGame(), engineStarting = false, actions = homeActions()) }
        compose.onRoot().captureRoboImage(shot("home-evening"))
    }

    @Test
    fun homeOnFirstLaunch() {
        show { HomeScreen(resumable = null, engineStarting = true, actions = homeActions()) }
        compose.onRoot().captureRoboImage(shot("home-first-launch"))
    }

    @Test
    fun newGameSheet() {
        show { HomeScreen(resumable = savedGame(), engineStarting = false, actions = homeActions()) }
        compose.onNodeWithText("New game").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Start game").assertExists()
        captureScreenRoboImage(shot("new-game"))
    }

    @Test
    fun ceramicPiecesFromWhiteSide() {
        val position = Position.fromFen(CERAMIC_OVERLAP_FEN)
        val board = BoardSnapshot.of(position, Side.WHITE, lastMove = null, playable = false)
        show { ChessBoard(board, Modifier.size(328.dp).testTag("ceramic-board")) }
        compose.onNodeWithTag("ceramic-board").captureRoboImage(shot("ceramic-board-white"))
    }

    @Test
    fun ceramicPiecesFromBlackSide() {
        val position = Position.fromFen(CERAMIC_OVERLAP_FEN)
        val board = BoardSnapshot.of(position, Side.BLACK, lastMove = null, playable = false)
        show { ChessBoard(board, Modifier.size(328.dp).testTag("ceramic-board")) }
        compose.onNodeWithTag("ceramic-board").captureRoboImage(shot("ceramic-board-black"))
    }

    @Test
    fun settings() {
        show { SettingsScreen(ExperiencePreferences(), onChange = {}, onBack = {}) }
        compose.onRoot().captureRoboImage(shot("settings"))
    }

    @Test
    fun settingsInTheEvening() {
        show(Appearance.EVENING) { SettingsScreen(ExperiencePreferences(), onChange = {}, onBack = {}) }
        compose.onRoot().captureRoboImage(shot("settings-evening"))
    }

    @Test
    fun intentCanBeEnabledFromSettingsDuringAGame() {
        val session = engineSession()
        session.newGame(SideChoice.BLACK, Difficulty.STEADY, startFen = INTENT_FEN)
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }
        val settings = mutableStateOf(true)
        show {
            val state by session.state.collectAsStateWithLifecycle()
            if (settings.value) SettingsScreen(state.preferences, session::updatePreferences, onBack = { settings.value = false })
            else GameScreen(session, navigation().copy(onSettings = { settings.value = true }))
        }

        compose.onNodeWithText("With my move").performScrollTo().performClick()
        compose.onNodeWithText("With my move").assertIsSelected()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        val intent = assertNotNull(session.state.value.opponentIntent)
        assertTrue("open file" in intent.text && "b7" in intent.text, intent.text)
        compose.onNodeWithText("My idea").assertIsDisplayed()
        compose.onNodeWithText(intent.text).assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("opponent-intent"))

        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Settings").performClick()
        compose.onNodeWithText("Only in the review").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("My idea").assertDoesNotExist()
        assertTrue(session.state.value.record!!.assistedAt(1))
    }

    @Test
    fun intentInTheEvening() {
        gameWithIntent(Appearance.EVENING)
        compose.onRoot().captureRoboImage(shot("opponent-intent-evening"))
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    fun intentOnACompactPhoneWithLargeText() {
        gameWithIntent(fontScale = LARGEST_FONT)
        compose.onRoot().captureRoboImage(shot("opponent-intent-large-text"))
        compose.onNodeWithText("Your reply is marked as assisted.").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land-xxhdpi")
    fun intentInLandscape() {
        gameWithIntent()
        compose.onRoot().captureRoboImage(shot("opponent-intent-landscape"))
    }

    @Test
    @Config(qualifiers = "w734dp-h800dp-xxhdpi")
    fun intentOnANearlySquareScreen() {
        gameWithIntent()
        assertPanelBesideBoard()
        compose.onRoot().captureRoboImage(shot("opponent-intent-near-square"))
    }

    @Test
    @Config(qualifiers = "w734dp-h734dp-xxhdpi")
    fun intentOnASquareScreenWithLargeText() {
        gameWithIntent(Appearance.EVENING, fontScale = LARGEST_FONT)
        assertPanelBesideBoard()
        compose.onRoot().captureRoboImage(shot("opponent-intent-square-large-text"))
        compose.onNodeWithText("Your reply is marked as assisted.").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w600dp-h600dp-xxhdpi")
    fun intentAtTheMinimumTwoPaneWidthWithLargeText() {
        gameWithIntent(fontScale = LARGEST_FONT)
        assertPanelBesideBoard()
        compose.onRoot().captureRoboImage(shot("opponent-intent-minimum-two-pane-large-text"))
        compose.onNodeWithText("Your reply is marked as assisted.").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w600dp-h960dp-xxhdpi")
    fun aShortTabletKeepsTheExplanationActionInView() {
        val session = engineSession()
        session.newGame(SideChoice.BLACK, Difficulty.STEADY, startFen = SCHOLAR_FEN)
        show { GameScreen(session, navigation()) }
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }
        compose.onNodeWithContentDescription("g8, black knight").performClick()
        compose.onNodeWithContentDescription("f6, empty").performClick()
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.GAME_OVER }
        compose.waitForIdle()

        val explanation = compose.onAllNodesWithText("Show me why").onFirst().getUnclippedBoundsInRoot()
        val panel = compose.onNode(hasScrollAction(), useUnmergedTree = true).getBoundsInRoot()
        assertTrue(explanation.bottom <= panel.bottom, "the explanation action should fit without scrolling on a wide screen")
        assertPanelBesideBoard("a8, black rook")
        compose.onRoot().captureRoboImage(shot("feedback-short-tablet"))
    }

    @Test
    @Config(qualifiers = "w734dp-h1280dp-xxhdpi")
    fun aTallTabletKeepsCoachingBelowTheBoard() {
        gameWithIntent()
        val corner = compose.onNodeWithContentDescription("a8, empty").getBoundsInRoot()
        val panel = compose.onNode(hasScrollAction(), useUnmergedTree = true).getBoundsInRoot()
        assertTrue(corner.bottom <= panel.top, "a tall screen should leave coaching below the board")
    }

    @Test
    @Config(qualifiers = "w734dp-h800dp-xxhdpi")
    fun aNearlySquareScreenLeavesRoomForFeedbackAndEvidence() {
        val session = engineSession()
        session.newGame(SideChoice.BLACK, Difficulty.STEADY, startFen = SCHOLAR_FEN)
        show(Appearance.EVENING) { GameScreen(session, navigation()) }
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }
        compose.onNodeWithContentDescription("g8, black knight").performClick()
        compose.onNodeWithContentDescription("f6, empty").performClick()
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.GAME_OVER }
        compose.waitForIdle()

        assertPanelBesideBoard("a8, black rook")
        compose.onAllNodesWithText("Show me why").onFirst().assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("feedback-near-square"))

        compose.onAllNodesWithText("Show me why").onFirst().performClick()
        compose.waitForIdle()
        assertPanelBesideBoard("a8, black rook")
        compose.onNodeWithText("Exploring here does not change your game.").assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("evidence-near-square"))
        compose.onNodeWithText("Next step").performClick()
        compose.onNodeWithContentDescription("f7, white queen").assertIsDisplayed()
        compose.onNodeWithText("Back to game").performClick()
        compose.onNodeWithText("Take back").performClick()
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }
        assertEquals(0, session.state.value.record!!.ply)
    }

    @Test
    fun about() {
        show { AboutScreen(onOpen = {}, onBack = {}) }
        compose.onRoot().captureRoboImage(shot("about"))
    }

    @Test
    @Config(qualifiers = "w360dp-h400dp-xxhdpi")
    fun settingsMakeRoomForTheNavigationBarOnce() {
        showOverNavigationBar { SettingsScreen(ExperiencePreferences(), onChange = {}, onBack = {}) }
        assertScrolledEndClearsNavigationBarOnce()
    }

    @Test
    @Config(qualifiers = "w360dp-h400dp-xxhdpi")
    fun aboutMakesRoomForTheNavigationBarOnce() {
        showOverNavigationBar { AboutScreen(onOpen = {}, onBack = {}) }
        assertScrolledEndClearsNavigationBarOnce()
    }

    /**
     * The teaching flow on concept Section 13.2 (after 3.Qh5, the player has
     * Black): a hint, the blunder and its explanation, "Show me why" in and
     * out, the review, a takeback, and resuming the saved game.
     */
    @Test
    fun aBlunderIsExplainedOnTheBoard() {
        val store = Files.createTempDirectory("games").toFile()
        val session = engineSession(store)
        session.newGame(SideChoice.BLACK, Difficulty.STEADY, startFen = SCHOLAR_FEN)
        val review = mutableStateOf<GameReview?>(null)
        show {
            val shown = review.value
            if (shown == null) GameScreen(session, navigation())
            else ReviewScreen(shown, ReviewContext(Side.BLACK, Difficulty.STEADY, onNewGame = {}, onBack = {}, onTryAgain = {}))
        }
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }

        // A hint first: it marks the decision as assisted.
        compose.onNodeWithText("Hint").performClick()
        compose.waitUntil(TIMEOUT) { session.state.value.hint != null && session.state.value.phase == Phase.HUMAN_TURN }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(shot("hint"))

        compose.onNodeWithContentDescription("g8, black knight").performClick()
        compose.onNodeWithContentDescription("f6, empty").performClick()
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.GAME_OVER }
        compose.waitForIdle()

        val record = session.state.value.record!!
        assertTrue(record.events.any { it.brief.startsWith("That still allows checkmate: Qxf7#") })
        compose.onRoot().captureRoboImage(shot("game-over"))

        // With no move to make, TalkBack is not offered 64 buttons that do nothing.
        compose.onNodeWithContentDescription("a8, black rook").assert(hasClickAction().not())

        // Hiding the feedback leaves a "Show" toggle, not a second "Show me why".
        compose.onAllNodesWithText("Hide").onFirst().performClick()
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("Show me why").fetchSemanticsNodes().isEmpty())
        compose.onAllNodesWithText("Show").onFirst().performClick()
        compose.waitForIdle()

        // "Show me why" replays the mate on the board itself, clearly marked, leaving the game untouched.
        compose.onAllNodesWithText("Show me why").onFirst().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Exploring here does not change your game.").assertExists()
        compose.onRoot().captureRoboImage(shot("evidence"))
        compose.onNodeWithText("Next step").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("f7, white queen").assertExists()
        compose.onRoot().captureRoboImage(shot("evidence-step"))
        compose.onNodeWithText("Back to game").performClick()
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("Exploring here does not change your game.").fetchSemanticsNodes().isEmpty())
        assertEquals(record, session.state.value.record, "exploring changed the game")

        review.value = session.review()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(shot("review-finished"))
        review.value = null
        compose.waitForIdle()

        // An explicit takeback returns to the decision; the game is saved and resumes as it was.
        compose.onNodeWithText("Take back").performClick()
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }
        val restored = session.state.value.record!!
        assertEquals(0, restored.ply)
        assertTrue(restored.assistedAt(0))

        runBlocking { session.flushSaves() }
        val resumed = engineSession(store)
        compose.waitUntil(TIMEOUT) { resumed.state.value.canContinue }
        resumed.resume()
        compose.waitUntil(TIMEOUT) { resumed.state.value.phase == Phase.HUMAN_TURN }
        val reloaded = resumed.state.value.record!!
        assertEquals(restored.gameId, reloaded.gameId)
        assertEquals(restored.branchId, reloaded.branchId)
        assertEquals(restored.revision, reloaded.revision)
        assertEquals(restored.hints, reloaded.hints)
    }

    @Test
    fun compareTheMoveOnTheBoardWithWhatActuallyHappened() {
        val session = engineSession()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY, startFen = PAWN_FEN)
        show { GameScreen(session, navigation()) }
        compose.onNodeWithContentDescription("a2, white pawn").performClick()
        compose.onNodeWithContentDescription("a3, empty").performClick()
        compose.waitUntil(TIMEOUT) { session.state.value.record?.ply == 2 && session.state.value.phase == Phase.HUMAN_TURN }
        val live = session.state.value.record!!
        // The note on this move offers the comparison, so no second card repeats both moves.
        compose.onNodeWithText("Coach chose f3", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Compare f3").assertIsDisplayed()
        compose.onNodeWithContentDescription("f2, white pawn").assert(hasStateDescription("Coach’s last choice, from f2 to f3"))
        compose.onRoot().captureRoboImage(shot("last-choice"))
        compose.onNodeWithText("Compare f3").performClick()
        compose.onNodeWithContentDescription("a2, white pawn").assert(hasClickAction().not())
        compose.onNodeWithText("Coach · f3").assertIsSelected()
        compose.onNodeWithText("You · a3 ", substring = true).assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("compare-start"))
        compose.onNodeWithText("Next step").performClick()
        compose.onNodeWithContentDescription("f3, white pawn").assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("compare-coach"))
        compose.onNodeWithText("You · a3").performClick()
        compose.onNodeWithContentDescription("f2, white pawn").assertIsDisplayed()
        compose.onNodeWithText("Next step").performClick()
        compose.onNodeWithContentDescription("a3, white pawn").assertIsDisplayed()
        compose.onNodeWithText("Next step").performClick()
        compose.onNodeWithText("Played in your game", substring = true).assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("compare-played"))
        compose.onNodeWithText("Back to game").performClick()
        assertEquals(live, session.state.value.record)
        compose.onNodeWithContentDescription("f2, white pawn").performClick()
        compose.onNodeWithText("Compare f3").assertDoesNotExist()
        compose.onNodeWithContentDescription("f2, white pawn").performClick()
        compose.onNodeWithText("Compare f3").assertIsDisplayed()
        compose.onNodeWithText("Take back").performClick()
        compose.onNodeWithText("Compare f3").assertDoesNotExist()
    }

    @Test
    fun selectingAPieceShowsAnImmediateCaptureAndARecapture() {
        val session = engineSession()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY, startFen = "6k1/8/8/3p4/8/5P2/4P3/6K1 w - - 0 1")
        show { GameScreen(session, navigation()) }
        compose.onNodeWithContentDescription("e2, white pawn").performClick()
        compose.onNodeWithText("After e4", substring = true).assertIsDisplayed()
        compose.onNodeWithText("dxe4", substring = true).assertIsDisplayed()
        compose.onNodeWithText("fxe4", substring = true).assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("capture-warning"))
        compose.onNodeWithContentDescription("e4, empty").performClick()
        compose.waitUntil(TIMEOUT) { session.state.value.record?.ply == 2 }
        assertTrue(!session.state.value.record!!.assessments.single().assisted)
    }

    @Test
    fun tappingAnExplanationShowsTheThreatAndTheRecaptureDefense() {
        val session = engineSession()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY, startFen = PAWN_FEN)
        show { GameScreen(session, navigation()) }
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }
        compose.onNodeWithContentDescription("a2, white pawn").performClick()
        compose.onNodeWithContentDescription("a3, empty").performClick()
        compose.waitUntil(TIMEOUT) { session.state.value.record?.ply == 2 && session.state.value.phase == Phase.HUMAN_TURN }
        compose.waitForIdle()

        val record = session.state.value.record!!
        val explanation = record.events.first { it.ply == 1 }.brief
        // The idea has a name and a habit to take along; hiding the note hides both.
        compose.onNodeWithText("Unguarded piece").assertIsDisplayed()
        compose.onNodeWithText("look first at what it attacks", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Hide").performClick()
        compose.onNodeWithText("Unguarded piece").assertDoesNotExist()
        compose.onNodeWithText("look first at what it attacks", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Show").performClick()

        compose.onNodeWithText(explanation).performScrollTo().assert(hasClickAction()).performClick()
        compose.onNodeWithText("Unguarded piece").assertExists()
        compose.onNodeWithText("look first at what it attacks", substring = true).assertExists()
        compose.onNodeWithText("Your move").assertIsSelected()
        compose.onNodeWithContentDescription("e4, white pawn").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "target"))
        compose.onNodeWithContentDescription("d5, black pawn").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "attacker"))
        compose.onNodeWithContentDescription("e4, white pawn").assert(hasClickAction().not())
        compose.onNodeWithText("Next: black pawn from d5 to e4 (dxe4)").performScrollTo().assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("pawn-loss-evidence"))

        compose.onNodeWithText("Next step").performClick()
        compose.onNodeWithContentDescription("e4, black pawn").assertIsDisplayed()
        compose.onNodeWithText("Better alternative").performScrollTo().performClick()
        compose.onNodeWithText("Better alternative").assertIsSelected()
        compose.onNodeWithContentDescription("e4, white pawn").assertIsDisplayed()
        compose.onNodeWithContentDescription("a2, white pawn").assertIsDisplayed()
        compose.onNodeWithText("Next step").performClick()
        compose.onNodeWithContentDescription("f3, white pawn").assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("recapture-defense-evidence"))
        compose.onNodeWithText("Next step").performClick()
        compose.onNodeWithContentDescription("e4, black pawn").assertIsDisplayed()
        compose.onNodeWithText("Next: white pawn from f3 to e4 (fxe4)").performScrollTo().assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("recapture-defense-step"))
        compose.onNodeWithText("Next step").performClick()
        compose.onNodeWithContentDescription("e4, white pawn").assertIsDisplayed()
        compose.onNodeWithContentDescription("f3, empty").assertIsDisplayed()

        compose.onNodeWithText("Your move").performScrollTo().performClick()
        compose.onNodeWithContentDescription("d5, black pawn").assertIsDisplayed()
        compose.onNodeWithText("Back to game").performClick()
        assertEquals(record, session.state.value.record, "exploring changed the live game")
        compose.onNodeWithText("Take back").performClick()
        compose.waitUntil(TIMEOUT) { session.state.value.record?.ply == 0 }
        compose.onNodeWithText("Better alternative").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    fun comparisonControlsRemainReachableWithLargeText() {
        val session = engineSession()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY, startFen = PAWN_FEN)
        show(Appearance.EVENING, fontScale = LARGEST_FONT) { GameScreen(session, navigation()) }
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }
        session.play(Move.parseUci("a2a3"))
        compose.waitUntil(TIMEOUT) { session.state.value.record?.ply == 2 && session.state.value.phase == Phase.HUMAN_TURN }
        compose.waitForIdle()

        compose.onNodeWithText("Compare f3").performScrollTo().performClick()
        compose.onNodeWithText("Coach · f3").performScrollTo().assertIsSelected()
        compose.onNodeWithText("Next step").performClick()
        compose.onNodeWithContentDescription("f3, white pawn").assertIsDisplayed()
        compose.onNodeWithText("Back to game").performClick()
        val explanation = session.state.value.record!!.events.first { it.ply == 1 }.brief
        compose.onNodeWithText(explanation).performScrollTo().performClick()
        compose.onNodeWithText("Better alternative").performScrollTo().performClick()
        compose.onNodeWithText("Next: white pawn from f2 to f3 (f3)").performScrollTo().assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("recapture-defense-compact-large-text"))
        compose.onNodeWithText("Next step").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("f3, white pawn").assertIsDisplayed()
        compose.onNodeWithText("Back to game").assertIsDisplayed().performClick()
    }

    /** A mistake is tried again from the review: a miss that keeps the answer back, the answer, and the solution. */
    @Test
    fun aMistakeCanBeTriedAgain() {
        val practice = reviewWithPractice()
        compose.onNodeWithText("What to work on").assertIsDisplayed()
        compose.onNodeWithText("1 position from this game comes back for practice tomorrow.").assertIsDisplayed()

        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText("Find a better move than a3.").assertIsDisplayed()
        compose.onNodeWithText("You play White").assertIsDisplayed()
        compose.onNodeWithContentDescription("More options").assertDoesNotExist()
        compose.onNodeWithText("My pawn on d5 attacks your pawn on e4", substring = true).assertDoesNotExist()

        compose.onNodeWithContentDescription("h2, white pawn").performClick()
        compose.onNodeWithContentDescription("h3, empty").performClick()
        practice.awaitVerdict()
        compose.onNodeWithText("Not yet. There is a stronger move.").assertIsDisplayed()
        compose.onNodeWithText("Remember: After each move of mine, look first at what it attacks.").assertIsDisplayed()
        compose.onNodeWithText("Hide").assertDoesNotExist()
        assertTrue(compose.onAllNodesWithText("f3", substring = true).fetchSemanticsNodes().isEmpty(), "the answer is given away")
        compose.onRoot().captureRoboImage(shot("practice-missed"))

        compose.onNodeWithText("Show answer").performClick()
        compose.onNodeWithText("The stronger move was f3.").assertIsDisplayed()
        compose.onNodeWithText("Compare f3").assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("practice-answer"))

        compose.onNodeWithText("Try again").performClick()
        compose.waitUntil(TIMEOUT) { practice.state.value.phase == Phase.HUMAN_TURN }
        compose.onNodeWithContentDescription("f2, white pawn").performClick()
        compose.onNodeWithContentDescription("f3, empty").performClick()
        practice.awaitVerdict()
        compose.onNodeWithText("That works.").assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("practice-solved"))

        compose.onNodeWithText("Show me why").performClick()
        compose.onNodeWithText("Back to position").performClick()
        compose.onNodeWithText("Done").performClick()
        compose.onNodeWithText("What to work on").assertIsDisplayed()
    }

    /** A whole beginner's game: the review picks one habit out of several mistakes, and the worst come back as a round. */
    @Test
    fun aRoundOfPracticeFromABeginnersGame() {
        val coach = engineCoach(AnalystBudgets(assessNodes = 20_000))
        val games = Files.createTempDirectory("games").toFile()
        GameStore(games).save(beginnersGame(coach))
        val session = engineSession(games, coach)
        val practice = engineSession(store = null, coach)
        session.resume()
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }
        val review = session.review()!!
        val cards = Practice.cards(session.state.value.record!!, nowMillis = 0)
        assertEquals(3, cards.size)

        val practising = mutableStateOf(false)
        show {
            if (practising.value) GameScreen(practice, GameNavigation(onBack = { practising.value = false }))
            else ReviewScreen(review, ReviewContext(Side.BLACK, Difficulty.STEADY, onNewGame = {}, onBack = {}, onTryAgain = {}, comingBack = cards.size, newPositions = 3))
        }
        compose.onNodeWithText("What to work on").assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("review-lesson"))
        compose.onNodeWithText("3 positions from this game come back for practice tomorrow.").performScrollTo().assertIsDisplayed()

        practice.startPractice(cards)
        practising.value = true
        compose.waitForIdle()
        cards.indices.forEach { index ->
            compose.onNodeWithText("Position ${index + 1} of 3, you play Black").assertIsDisplayed()
            if (index == 1) compose.onRoot().captureRoboImage(shot("practice"))
            compose.onNodeWithText("Skip").performClick()
            compose.waitForIdle()
        }
        compose.onNodeWithText("What to work on").assertIsDisplayed()
    }

    /** From the lesson of a finished game to positions from other games, in the app as it ships, and back. */
    @Test
    fun aLessonCanBeTriedInNewPositions() {
        val app = RuntimeEnvironment.getApplication()
        GameStore(File(app.filesDir, "games")).save(beginnersGame(engineCoach(AnalystBudgets(assessNodes = 20_000))))
        val container = AppContainer(app)
        show { App(container) }
        awaitText("Continue")
        compose.onNodeWithText("Continue").performClick()
        awaitText("You play Black")
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Resign").performClick()
        compose.onNodeWithText("Resign").performClick()
        compose.onNodeWithText("Review game").performClick()

        compose.onNodeWithText("Try it in 3 new positions").assertIsDisplayed().performClick()
        repeat(3) { index ->
            compose.onNodeWithText("Position ${index + 1} of 3", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Find a better move than", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Remember: After each move of mine, look first at what it attacks.").assertIsDisplayed()
            if (index == 1) compose.onRoot().captureRoboImage(shot("practice-new-position"))
            compose.onNodeWithText("Skip").performClick()
            compose.waitForIdle()
        }
        compose.onNodeWithText("What to work on").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    fun practiceOnACompactPhoneWithTheLargestText() {
        val practice = reviewWithPractice(Appearance.EVENING, LARGEST_FONT)
        compose.onNodeWithText("Try again").performScrollTo().performClick()
        practice.play(Move.parseUci("h2h3"))
        practice.awaitVerdict()
        listOf("Try again", "Show answer", "Done").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        compose.onRoot().captureRoboImage(shot("practice-missed-compact-largest-text"))
        compose.onNodeWithText("Remember: After each move of mine, look first at what it attacks.").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land-xxhdpi")
    fun practiceInLandscape() {
        val practice = reviewWithPractice()
        compose.onNodeWithText("Try again").performScrollTo().performClick()
        practice.play(Move.parseUci("h2h3"))
        practice.awaitVerdict()
        compose.onRoot().captureRoboImage(shot("practice-missed-landscape"))
    }

    @Test
    fun aGameInProgressWithFeedback() {
        val session = engineSession()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY)
        val review = mutableStateOf<GameReview?>(null)
        show {
            val shown = review.value
            if (shown == null) GameScreen(session, navigation())
            else ReviewScreen(shown, ReviewContext(Side.WHITE, Difficulty.STEADY, onNewGame = {}, onBack = {}, onTryAgain = {}))
        }

        // A short scripted line ending in a queen grab that draws a comment.
        for ((from, to) in listOf("e2" to "e4", "f1" to "c4", "d1" to "f3", "f3" to "f6")) {
            compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }
            val board = session.state.value.board!!
            val fromSquare = Square.parse(from)
            if (board.legalMoves[fromSquare]?.any { it.to.name == to } != true) break
            compose.onNodeWithContentDescription(describe(board, fromSquare)).performClick()
            compose.onNodeWithContentDescription(describe(board, Square.parse(to))).performClick()
        }
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }
        compose.waitForIdle()
        assertTrue(session.state.value.record!!.ply >= 4, "moves were not played: ${session.state.value.moves}")
        compose.onRoot().captureRoboImage(shot("game"))

        // The name of the idea explains itself on request, and goes back to being a name.
        val meaning = "One side gives up more than it gets. Count roughly: a pawn is worth 1, a knight or bishop 3, a rook 5 and a queen 9."
        compose.onNodeWithText(meaning).assertDoesNotExist()
        compose.onNodeWithText("Bad trade").performClick()
        compose.onNodeWithText(meaning).assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("idea-explained"))
        compose.onNodeWithText("Bad trade").performClick()
        compose.onNodeWithText(meaning).assertDoesNotExist()

        review.value = session.review()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(shot("review"))
        compose.onNodeWithText("Bad trade").performClick()
        compose.onNodeWithText(meaning).assertIsDisplayed()
    }

    @Test
    fun theGameInTheEvening() {
        scholarWithKnightSelected(Appearance.EVENING)
        compose.onRoot().captureRoboImage(shot("game-evening"))
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    fun aCompactPhoneKeepsTheBoardWhole() {
        scholarWithKnightSelected()
        assertBoardClearOfToolbar()
        compose.onRoot().captureRoboImage(shot("game-compact"))
    }

    @Test
    fun largeTextStillLeavesRoomForTheBoard() {
        scholarWithKnightSelected(fontScale = LARGE_FONT)
        assertBoardClearOfToolbar()
        compose.onRoot().captureRoboImage(shot("game-large-text"))
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    fun theLargestTextOnACompactPhoneStillPlays() {
        scholarWithKnightSelected(fontScale = LARGEST_FONT)
        assertBoardClearOfToolbar()
        compose.onRoot().captureRoboImage(shot("game-compact-largest-text"))
    }

    @Test
    @Config(qualifiers = "w300dp-h340dp-xxhdpi")
    fun aVeryShortWindowNeverHidesTheBoardUnderTheToolbar() {
        scholarWithKnightSelected()
        assertBoardClearOfToolbar()
    }

    @Test
    fun theHighContrastBoardInTheEvening() {
        scholarWithKnightSelected(Appearance.EVENING, ExperiencePreferences(highContrastBoard = true))
        compose.onRoot().captureRoboImage(shot("game-high-contrast-evening"))
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land-xxhdpi")
    fun landscapeKeepsTheBoardAndPanelSideBySide() {
        scholarWithKnightSelected()
        compose.onRoot().captureRoboImage(shot("landscape"))
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land-xxhdpi")
    fun landscapePutsTheBoardOnTheRightWhenChosen() {
        scholarWithKnightSelected(preferences = ExperiencePreferences(boardSide = BoardSide.RIGHT))
        val board = compose.onNodeWithContentDescription("g8, black knight").getBoundsInRoot()
        val coaching = compose.onNodeWithText("Your move").getBoundsInRoot()
        assertTrue(coaching.right <= board.left, "the board should sit right of the coaching")
        compose.onRoot().captureRoboImage(shot("landscape-board-right"))
    }

    @Test
    fun quietMovesHaveAnExplanationAndHintsCanBeExploredWithoutPlaying() {
        val session = engineSession()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY)
        show { GameScreen(session, navigation()) }
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }
        val opening = assertNotNull(session.state.value.reading)
        awaitText(opening.question)
        compose.onNodeWithText(opening.question).assertIsDisplayed()
        compose.onNodeWithContentDescription("e2, white pawn").performClick()
        compose.onNodeWithContentDescription("e4, empty").performClick()
        compose.waitUntil(TIMEOUT) { session.state.value.record?.ply == 2 && session.state.value.phase == Phase.HUMAN_TURN }
        val state = session.state.value
        val reading = assertNotNull(state.reading)
        assertEquals(2, reading.changes.size)
        assertTrue("bishop on f1" in reading.changes.first())
        awaitText(reading.changes.last())
        reading.changes.forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        assertTrue(!state.record!!.assistedAt(2))
        compose.onNodeWithText("scored similarly", substring = true).assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("position"))
        compose.runOnIdle { session.updatePreferences(state.preferences.copy(commentary = CommentaryLevel.QUIET)) }
        compose.onNodeWithText(reading.question).assertDoesNotExist()
        compose.onNodeWithText("Compare", substring = true).assertDoesNotExist()
        compose.runOnIdle { session.updatePreferences(state.preferences) }

        for ((label, level) in listOf("Hint" to HintLevel.THREAT, "Find an idea" to HintLevel.IDEA, "Suggest moves" to HintLevel.MOVE)) {
            compose.onNodeWithText(label).performClick()
            compose.waitUntil(TIMEOUT) { session.state.value.hint?.level == level }
            compose.onNodeWithText(session.state.value.hint!!.text).assertIsDisplayed()
        }
        compose.onNodeWithText("Compare").assertDoesNotExist()
        val hinted = session.state.value
        assertTrue(hinted.record!!.assistedAt(2))
        val examples = hinted.hint!!.examples
        assertEquals(2, examples.size)
        compose.onRoot().captureRoboImage(shot("candidate-moves"))
        compose.onNodeWithText("Explore moves").performClick()
        compose.onNodeWithText("Next step").performClick()
        compose.onNodeWithText(examples.last().line.sans.first()).performClick()
        compose.onNodeWithText(examples.last().line.sans.first()).assertIsSelected()
        compose.onNodeWithContentDescription("e4, white pawn").assert(hasClickAction().not())
        compose.onNodeWithText("Next step").performClick()
        compose.onNodeWithText("Next step").performClick()
        compose.onNodeWithText(examples.last().annotations[1], substring = true).assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("candidate-reply"))
        compose.onNodeWithText("Back to game").performClick()
        assertEquals(hinted.record, session.state.value.record)
        compose.onNodeWithContentDescription("e4, white pawn").assert(hasClickAction())
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    fun aCompactBoardKeepsTheCurrentQuestionReachableAtLargeType() {
        val session = engineSession()
        session.newGame(SideChoice.BLACK, Difficulty.STEADY, startFen = SCHOLAR_FEN)
        show(Appearance.EVENING, fontScale = LARGEST_FONT) { GameScreen(session, navigation()) }
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }
        val reading = assertNotNull(session.state.value.reading)
        awaitText(reading.question)
        compose.onNodeWithText(reading.question).assertIsDisplayed()
        compose.onRoot().captureRoboImage(shot("position-compact"))
        compose.onNodeWithText(reading.material).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Hint").performClick()
        compose.waitUntil(TIMEOUT) { session.state.value.hint != null }
        compose.onNodeWithText(session.state.value.hint!!.text).assertIsDisplayed()
        compose.onNodeWithText("Find an idea").assertIsDisplayed()
    }

    @Test
    fun tappingAnyPieceShowsHowItIsProtected() {
        val session = engineSession()
        session.newGame(SideChoice.BLACK, Difficulty.STEADY, startFen = SCHOLAR_FEN)
        show { GameScreen(session, navigation()) }
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }

        // The opponent's pieces can be inspected too.
        compose.onNodeWithContentDescription("c4, white bishop").performClick()
        compose.onNodeWithText("White bishop on c4").assertIsDisplayed()
        compose.onNodeWithText("Not protected by any piece.").assertIsDisplayed()

        // So can a piece that cannot move; its defenders are marked on the board.
        compose.onNodeWithContentDescription("e5, black pawn").performClick()
        compose.onNodeWithText("Black pawn on e5").assertIsDisplayed()
        compose.onNodeWithText("Protected by 1 piece:").assertIsDisplayed()
        compose.onNodeWithText("black knight on c6").assertIsDisplayed()
        compose.onNodeWithContentDescription("c6, black knight").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "defender"))
        compose.onNodeWithText("white queen on h5").assertIsDisplayed()
        compose.onNodeWithContentDescription("h5, white queen").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "attacker"))
        compose.onRoot().captureRoboImage(shot("piece-protection"))

        // Tapping it again clears the selection, and with it the note.
        compose.onNodeWithContentDescription("e5, black pawn").performClick()
        compose.onNodeWithText("Black pawn on e5").assertDoesNotExist()
        assertTrue(session.state.value.record!!.hints.isEmpty(), "inspecting a piece is not a hint")
    }

    @Test
    fun aBoardWaitingForAHintNeverCallsASelectedPieceUnprotected() {
        val session = engineSession()
        session.newGame(SideChoice.BLACK, Difficulty.STEADY, startFen = SCHOLAR_FEN)
        show { GameScreen(session, navigation()) }
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }
        compose.onNodeWithContentDescription("e5, black pawn").performClick()
        compose.onNodeWithText("Protected by 1 piece:").assertIsDisplayed()

        // The board takes no moves while the hint loads, so it carries no defenders; the first frame must not read that as none.
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { session.hint() }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Not protected by any piece.").assertDoesNotExist()
        compose.mainClock.autoAdvance = true
    }

    @Test
    fun aPawnPromotesThroughTheChooser() {
        val session = engineSession()
        session.newGame(SideChoice.WHITE, Difficulty.STEADY, startFen = PROMOTION_FEN)
        show { GameScreen(session, navigation()) }
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }

        compose.onNodeWithContentDescription("e7, white pawn").performClick()
        compose.onNodeWithContentDescription("e8, empty").performClick()
        compose.waitForIdle()
        captureScreenRoboImage(shot("promotion"))

        // Switch Access and Voice Access activate through the semantic click action, not a touch.
        compose.onNodeWithContentDescription("white queen").assert(hasClickAction())
        compose.onNodeWithContentDescription("white queen").performClick()
        compose.waitUntil(TIMEOUT) { (session.state.value.record?.ply ?: 0) >= 1 }
        val promoted = session.state.value.record!!.moves.first()
        assertEquals(PieceType.QUEEN, promoted.promotion)
    }

    private fun scholarWithKnightSelected(
        appearance: Appearance = Appearance.DAYLIGHT,
        preferences: ExperiencePreferences = ExperiencePreferences(),
        fontScale: Float = 1f,
    ) {
        val session = engineSession()
        session.updatePreferences(preferences)
        session.newGame(SideChoice.BLACK, Difficulty.STEADY, startFen = SCHOLAR_FEN)
        show(appearance, fontScale) { GameScreen(session, navigation()) }
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }
        compose.onNodeWithContentDescription("g8, black knight").performClick()
        compose.waitForIdle()
    }

    private fun gameWithIntent(appearance: Appearance = Appearance.DAYLIGHT, fontScale: Float = 1f) {
        val session = engineSession()
        session.updatePreferences(session.state.value.preferences.copy(disclosure = DisclosureSetting.WITH_MOVE))
        session.newGame(SideChoice.BLACK, Difficulty.STEADY, startFen = INTENT_FEN)
        show(appearance, fontScale) { GameScreen(session, navigation()) }
        // The session answers from another thread, so its state can be ready before the screen is.
        compose.waitUntil(TIMEOUT) { compose.onNodeWithText("My idea").isDisplayed() }
        val corner = compose.onNodeWithContentDescription("h8, black rook").getBoundsInRoot()
        val toolbar = compose.onNodeWithText("Hint").getBoundsInRoot()
        assertTrue(corner.bottom <= toolbar.top || corner.right <= toolbar.left, "the board overlaps the toolbar")
    }

    private fun assertPanelBesideBoard(cornerDescription: String = "a8, empty") {
        val root = compose.onRoot().getBoundsInRoot()
        val corner = compose.onNodeWithContentDescription(cornerDescription).getBoundsInRoot()
        val panel = compose.onNode(hasScrollAction(), useUnmergedTree = true).getBoundsInRoot()
        assertTrue(corner.right <= panel.left, "coaching should sit beside the board on a wide, square-ish screen")
        assertTrue(panel.bottom - panel.top >= (root.bottom - root.top) / 2, "coaching should have at least half the screen's height")
        assertTrue(corner.bottom <= root.bottom, "the board should stay inside the screen")
    }

    /** The bottom rank (Black's back rank here) sits fully above the toolbar and inside the screen. */
    private fun assertBoardClearOfToolbar() {
        val root = compose.onRoot().getBoundsInRoot()
        val corner = compose.onNodeWithContentDescription("a8, black rook").getBoundsInRoot()
        val toolbar = compose.onNodeWithText("Hint").getBoundsInRoot()
        assertTrue(corner.bottom <= toolbar.top, "the board's bottom edge ${corner.bottom} runs under the toolbar at ${toolbar.top}")
        assertTrue(corner.right <= root.right, "the board's right edge ${corner.right} leaves the screen at ${root.right}")
    }

    /** Shows [content] edge to edge, as the app does, with a button navigation bar along the bottom. */
    private fun showOverNavigationBar(content: @Composable () -> Unit) {
        lateinit var view: View
        show {
            view = LocalView.current
            content()
        }
        val bar = with(compose.density) { NAVIGATION_BAR.roundToPx() }
        val insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, bar)).build()
        compose.runOnIdle { ViewCompat.dispatchApplyWindowInsets(view, insets) }
        compose.waitForIdle()
    }

    /** Scrolled to the end, the last line sits just above the navigation bar, not a second bar's height higher. */
    private fun assertScrolledEndClearsNavigationBarOnce() {
        val scroller = compose.onNode(hasScrollAction(), useUnmergedTree = true)
        scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, SCROLL_TO_END) }
        compose.waitForIdle()

        val bar = with(compose.density) { NAVIGATION_BAR.toPx() }
        val barTop = compose.onRoot().getBoundsInRoot().bottom.let { with(compose.density) { it.toPx() } } - bar
        val contentBottom = scroller.fetchSemanticsNode().lowestDescendantBottom()
        assertTrue(barTop - contentBottom < bar, "the content ends ${barTop - contentBottom}px above the navigation bar, a second bar's height")
    }

    private fun SemanticsNode.lowestDescendantBottom(): Float =
        children.maxOfOrNull { maxOf(it.boundsInRoot.bottom, it.lowestDescendantBottom()) } ?: boundsInRoot.bottom

    private fun show(appearance: Appearance = Appearance.DAYLIGHT, fontScale: Float = 1f, content: @Composable () -> Unit) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                CocoaTheme(appearance) { content() }
            }
        }
    }

    private fun savedGame(): GameSummary {
        val position = Position.fromFen(SAVED_FEN)
        return GameSummary(
            difficulty = Difficulty.STEADY,
            humanSide = Side.WHITE,
            moveNumber = position.fullmoveNumber,
            humanToMove = true,
            board = BoardSnapshot.of(position, Side.WHITE, lastMove = null, playable = false),
        )
    }

    private fun homeActions() = HomeActions({}, { _, _ -> }, {}, {})

    private fun describe(board: BoardSnapshot, square: Square): String {
        val piece = board.pieces[square] ?: return "${square.name}, empty"
        val side = if (piece.side == Side.WHITE) "white" else "black"
        return "${square.name}, $side ${Renderer.name(piece.type)}"
    }

    /** The session can be a step ahead of the screen, which still has to draw what a test has just read from it. */
    private fun awaitText(text: String) = compose.waitUntil(TIMEOUT) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun engineCoach(budgets: AnalystBudgets = AnalystBudgets()): Coach {
        val binary = File(System.getProperty("stockfish.path") ?: "")
        assumeTrue("host Stockfish not built", binary.canExecute())
        return Coach(Searcher(EngineAnalyst(UciEngine(ProcessUciTransport(binary)).apply { start() })), budgets)
    }

    /** Four clear mistakes by Black: 4... Bg4, 9... Nh6, 10... Rg8 and 11... a4. */
    private fun beginnersGame(coach: Coach): GameRecord = runBlocking {
        val start = coach.newGame("beginner", Side.BLACK, Difficulty.STEADY, SEED, nowMillis = 0)
        val moves = "e4 d6 Qh5 g6 Qf3 h5 Bc4 Bg4 Qxf7+ Kd7 Bb5+ c6 Ba4 b5 Bb3 a5 Qxg6 Nh6 Qg5 Rg8 Qf4 a4 Bxg8"
        moves.split(" ").fold(start) { record, san ->
            val position = record.game.current
            val move = position.legalMoves().single { position.san(it) == san }
            if (record.isHumanTurn) coach.playHumanMove(record, move, ExperiencePreferences(), nowMillis = 0).record
            else record.copy(moves = record.moves + move)
        }
    }

    private fun engineSession(store: File? = Files.createTempDirectory("games").toFile(), coach: Coach = engineCoach()): GameSession {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        return GameSession(
            coach = coach,
            store = store?.let(::GameStore),
            preferencesStore = PreferencesStore(RuntimeEnvironment.getApplication()),
            scope = scope,
            book = PracticeBook(PracticeStore(File(Files.createTempDirectory("practice").toFile(), "practice.json")), scope, keepPractice = true),
            // A fixed seed makes the opponent's choices, and so the screenshots, repeatable.
            seeds = { SEED },
        )
    }

    /** The review of a game in which White forgot an attacked pawn, and the way from there into practice and back. */
    private fun reviewWithPractice(appearance: Appearance = Appearance.DAYLIGHT, fontScale: Float = 1f): GameSession {
        val coach = engineCoach()
        val session = engineSession(coach = coach)
        val practice = engineSession(store = null, coach)
        session.newGame(SideChoice.WHITE, Difficulty.STEADY, startFen = PAWN_FEN)
        compose.waitUntil(TIMEOUT) { session.state.value.phase == Phase.HUMAN_TURN }
        session.play(Move.parseUci("a2a3"))
        compose.waitUntil(TIMEOUT) { session.state.value.record?.ply == 2 && session.state.value.phase == Phase.HUMAN_TURN }
        session.resign()

        val review = session.review()!!
        val trying = mutableStateOf(false)
        val context = ReviewContext(
            Side.WHITE,
            Difficulty.STEADY,
            onNewGame = {},
            onBack = {},
            onTryAgain = { ply ->
                practice.startPractice(listOf(session.practiceCard(ply)!!))
                trying.value = true
            },
            comingBack = 1,
        )
        show(appearance, fontScale) {
            if (trying.value) GameScreen(practice, GameNavigation(onBack = { trying.value = false })) else ReviewScreen(review, context)
        }
        return practice
    }

    private fun GameSession.awaitVerdict() {
        compose.waitUntil(TIMEOUT) { state.value.phase == Phase.JUDGED }
        compose.waitForIdle()
    }

    private fun navigation() = GameNavigation(onBack = {}, onNewGame = {}, onReview = {}, onSettings = {})

    private fun shot(name: String): String = File(screenshots, "$name.png").path

    private companion object {
        const val TIMEOUT = 60_000L
        const val SEED = 3L
        const val LARGE_FONT = 1.5f
        const val LARGEST_FONT = 2f
        const val SCROLL_TO_END = 100_000f
        val NAVIGATION_BAR = 48.dp
        // Queens on adjacent ranks expose overlap in front of the back-rank queens and kings.
        const val CERAMIC_OVERLAP_FEN = "rnbqkbnr/pppqqppp/8/8/8/8/PPPQQPPP/RNBQKBNR w - - 0 1"
        const val SCHOLAR_FEN = "r1bqkbnr/pppp1ppp/2n5/4p2Q/2B1P3/8/PPPP1PPP/RNB1K1NR b KQkq - 3 3"
        const val SAVED_FEN = "r1bqk2r/pppp1ppp/2n2n2/2b1p3/2B1P3/3P1N2/PPP2PPP/RNBQK2R w KQkq - 1 5"
        const val PROMOTION_FEN = "8/4P3/8/8/8/8/k7/4K3 w - - 0 1"
        const val INTENT_FEN = "6kr/1p3ppp/8/8/8/8/PP1PPPPP/R5K1 w - - 0 1"
        const val PAWN_FEN = "6k1/pp3ppp/8/3p4/4P3/8/PP3PPP/6K1 w - - 0 1"
    }
}
