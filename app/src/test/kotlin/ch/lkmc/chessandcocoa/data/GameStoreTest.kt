// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.data

import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.coach.decide.Difficulty
import ch.lkmc.chessandcocoa.coach.game.GameRecord
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class GameStoreTest {

    private lateinit var directory: File

    @Before
    fun setUp() {
        directory = Files.createTempDirectory("games").toFile()
    }

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    /** The home screen looks for a game to continue while a new one is already being saved. */
    @Test
    fun aSaveSurvivesBeingReadAtTheSameTime() {
        val store = GameStore(directory)
        val done = AtomicBoolean(false)
        val reader = thread { while (!done.get()) store.latestUnfinished() }

        try {
            repeat(SAVES) { revision ->
                store.save(record(revision))
                assertEquals(revision, store.load(GAME_ID)?.revision)
            }
        } finally {
            done.set(true)
            reader.join()
        }
    }

    /** The clock was set forward, a game was played to its end, and the clock was set back. */
    @Test
    fun aFinishedGameFromTheFutureDoesNotHideTheOneInProgress() {
        val store = GameStore(directory)
        val future = System.currentTimeMillis() + 3_600_000
        store.save(record(1).copy(gameId = "finished", resignedBy = Side.WHITE, updatedAtMillis = future))
        assertTrue(directory.resolve("finished.json").setLastModified(future))
        store.save(record(2))

        assertEquals(GAME_ID, store.latestUnfinished()?.gameId)
    }

    private fun record(revision: Int) = GameRecord(
        gameId = GAME_ID,
        branchId = "main",
        revision = revision,
        humanSide = Side.WHITE,
        difficulty = Difficulty.STEADY,
        seed = 1L,
        initialFen = Position.START_FEN,
        moves = emptyList(),
        createdAtMillis = 0,
        updatedAtMillis = 0,
    )

    private companion object {
        const val GAME_ID = "game"
        const val SAVES = 200
    }
}
