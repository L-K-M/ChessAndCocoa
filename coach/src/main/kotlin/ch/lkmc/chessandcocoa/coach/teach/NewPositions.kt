// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.teach

import kotlin.random.Random

/**
 * Positions the player has not seen, each about one [Habit]: a lesson from
 * one game is only learned when it helps in the next. The harness collects
 * them (`harness positions`), and [read] returns what it wrote, or null when
 * there is no such file.
 */
class NewPositions(private val read: () -> String?) {

    private val byHabit by lazy { read()?.let(Practice::decode).orEmpty().groupBy { it.habit } }

    /** Reads the file ahead of its first use. */
    fun prepare() {
        byHabit
    }

    /**
     * A round about [habit] in the order of the file, which begins with the
     * easiest puzzles; empty when there are no positions for it. The same
     * game always gets the same round, and another game most likely a
     * different one.
     */
    fun round(habit: Habit, gameId: String): List<PracticeCard> {
        val all = byHabit[habit].orEmpty()
        val chosen = all.indices.shuffled(Random(gameId.hashCode())).take(ROUND)
        return chosen.sorted().map(all::get)
    }

    private companion object {
        const val ROUND = 3
    }
}
