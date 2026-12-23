// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.session

import ch.lkmc.chessandcocoa.coach.game.GameRecord
import ch.lkmc.chessandcocoa.coach.teach.Practice
import ch.lkmc.chessandcocoa.coach.teach.PracticeCard
import ch.lkmc.chessandcocoa.data.GameStore
import ch.lkmc.chessandcocoa.data.PracticeStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/**
 * The positions kept for practice. Games add the player's mistakes, practice
 * reports how trying them again went, and both work on this one copy. Every
 * change waits for those before it, the first of which is loading, so a game
 * that ends while the file is still being read loses nothing.
 */
class PracticeBook(
    private val store: PracticeStore,
    private val scope: CoroutineScope,
    keepPractice: Boolean,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {

    private val _cards = MutableStateFlow(emptyList<PracticeCard>())
    val cards: StateFlow<List<PracticeCard>> = _cards.asStateFlow()

    /** Game saves share this queue so reading a replaced game cannot race a save or a clear. */
    internal val writer = storageDispatcher.limitedParallelism(1)

    @Volatile
    private var lastChange: Job = scope.launch(writer) {
        // The app may have stopped after saving the preference but before clearing the file.
        if (keepPractice) _cards.value = store.load() else runCatching { store.save(emptyList()) }
    }

    /** What to practice now. Time makes positions due, so ask again rather than keep the answer. */
    fun due(): List<PracticeCard> = Practice.due(cards.value, clock())

    /** Adds the mistakes in [record] that are most worth another try. */
    fun keep(record: GameRecord) = change { Practice.keep(it, record, clock()) }

    /** Read and keep in one turn, before the new game reaches disk. */
    internal fun keepReplacedGame(games: GameStore) = change { cards ->
        val previous = games.latestUnfinished() ?: return@change cards
        Practice.keep(cards, previous, clock())
    }

    /** Moves [card] on, or back to the start, after a first try. */
    fun answered(card: PracticeCard, solvedAlone: Boolean) = change { Practice.answered(it, card, solvedAlone, clock()) }

    fun remove(card: PracticeCard) = change { cards -> cards.filterNot(card::isSamePosition) }

    fun clear() = change { emptyList() }

    /** Waits until every change made so far is on disk. */
    suspend fun flush() = lastChange.join()

    private fun change(update: (List<PracticeCard>) -> List<PracticeCard>) {
        lastChange = scope.launch(writer) {
            val before = _cards.value
            val after = update(before)
            if (after == before) return@launch
            _cards.value = after
            // Should this fail, the positions stay in use and the next change writes them all again.
            runCatching { store.save(after) }
        }
    }
}
