// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa

import android.app.Application
import ch.lkmc.chessandcocoa.coach.analysis.Searcher
import ch.lkmc.chessandcocoa.coach.game.Coach
import ch.lkmc.chessandcocoa.coach.teach.NewPositions
import ch.lkmc.chessandcocoa.data.GameStore
import ch.lkmc.chessandcocoa.data.PracticeStore
import ch.lkmc.chessandcocoa.data.PreferencesStore
import ch.lkmc.chessandcocoa.nativeengine.EngineHost
import ch.lkmc.chessandcocoa.session.GameSession
import ch.lkmc.chessandcocoa.session.PracticeBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * Composition root. The engine, coach and sessions live as long as the
 * process: the in-process engine can start only once, and a game keeps
 * thinking across rotations and screen changes.
 */
class ChessCocoaApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

class AppContainer(app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val engine = EngineHost(scope)

    private val coach = Coach(Searcher(engine.analyst))
    private val preferences = PreferencesStore(app)

    val book = PracticeBook(PracticeStore(File(app.filesDir, PRACTICE_FILE)), scope, keepPractice = preferences.load().keepPractice)

    val session = GameSession(coach, GameStore(File(app.filesDir, GAMES_DIR)), preferences, scope, book)

    /** Positions to try again, apart from the game in progress. */
    val practice = GameSession(coach, store = null, preferences, scope, book)

    /** Positions from other people's games, for a lesson the player has just had. */
    val newPositions = NewPositions { runCatching { app.assets.open(NEW_POSITIONS).use { it.readBytes().decodeToString() } }.getOrNull() }

    init {
        scope.launch(Dispatchers.IO) { newPositions.prepare() }
    }

    private companion object {
        const val NEW_POSITIONS = "practice/new-positions.json"
        const val GAMES_DIR = "games"
        const val PRACTICE_FILE = "practice.json"
    }
}
