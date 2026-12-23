// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.coach.assess.QualityCategory
import ch.lkmc.chessandcocoa.coach.teach.Habit
import ch.lkmc.chessandcocoa.coach.teach.PracticeCard
import ch.lkmc.chessandcocoa.data.PracticeStore
import ch.lkmc.chessandcocoa.ui.theme.CocoaTheme
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Ways between the screens, without the native engine: nothing here needs a move to be judged. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class AppTest {

    @get:Rule
    val compose = createComposeRule()

    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Test
    fun aGameIsBackOnScreenAfterTheSystemEndedTheApp() {
        var container = AppContainer(app)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { CocoaTheme { App(container) } }
        compose.onNodeWithText("New game").performClick()
        compose.onNodeWithText("Start game").performClick()
        compose.onNodeWithText("You play White").assertIsDisplayed()
        runBlocking { container.session.flushSaves() }

        // A new container has only what is on disk, like a new process.
        container = AppContainer(app)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(TIMEOUT) { compose.onNodeWithText("You play White").isDisplayed() }
    }

    @Test
    fun aGameThatIsGoneLeadsHome() {
        var container = AppContainer(app)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { CocoaTheme { App(container) } }
        compose.onNodeWithText("New game").performClick()
        compose.onNodeWithText("Start game").performClick()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Resign").performClick()
        compose.onNodeWithText("Resign").performClick()
        compose.onNodeWithText("Review game").performClick()
        compose.onNodeWithText("I won this one").assertIsDisplayed()
        runBlocking { container.session.flushSaves() }

        container = AppContainer(app)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(TIMEOUT) { compose.onNodeWithText("About & licenses").isDisplayed() }
    }

    @Test
    fun duePositionsAreOfferedAtHomeAndLeadBackThere() {
        PracticeStore(File(app.filesDir, "practice.json")).save(listOf(card(dueAtMillis = 0), card(dueAtMillis = Long.MAX_VALUE).copy(gameId = "later")))
        var container = AppContainer(app)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { CocoaTheme { App(container) } }
        compose.waitUntil(TIMEOUT) { compose.onNodeWithText(OFFER).isDisplayed() }
        compose.onNodeWithText(OFFER).performClick()
        compose.onNodeWithText("Find a better move than a3.").assertIsDisplayed()

        // Leaving out a position that has served its purpose ends the round, and there is nothing left to offer.
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Remove from practice").performClick()
        compose.waitUntil(TIMEOUT) { !compose.onNodeWithText(OFFER).isDisplayed() && compose.onNodeWithText("New game").isDisplayed() }

        PracticeStore(File(app.filesDir, "practice.json")).save(listOf(card(dueAtMillis = 0)))
        container = AppContainer(app)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(TIMEOUT) { compose.onNodeWithText(OFFER).isDisplayed() }
        compose.onNodeWithText(OFFER).performClick()
        container = AppContainer(app)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(TIMEOUT) { compose.onNodeWithText(OFFER).isDisplayed() }
    }

    private fun card(dueAtMillis: Long) = PracticeCard(
        gameId = "game",
        initialFen = Position.START_FEN,
        moves = emptyList(),
        side = Side.WHITE,
        played = Move.parseUci("a2a3"),
        category = QualityCategory.MISTAKE,
        habit = Habit.READ_THE_THREAT,
        dueAtMillis = dueAtMillis,
    )

    private companion object {
        const val TIMEOUT = 20_000L
        const val OFFER = "Practice 1 position from your games"
    }
}
