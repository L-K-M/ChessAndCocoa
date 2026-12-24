// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.coach.decide.Difficulty
import ch.lkmc.chessandcocoa.coach.evidence.Claim
import ch.lkmc.chessandcocoa.coach.game.Coach
import ch.lkmc.chessandcocoa.coach.teach.ExperiencePreferences
import ch.lkmc.chessandcocoa.coach.teach.Habit
import ch.lkmc.chessandcocoa.coach.teach.NewPositions
import ch.lkmc.chessandcocoa.coach.teach.Practice
import ch.lkmc.chessandcocoa.coach.teach.PracticeResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The positions that ship with the app, and the rounds made of them. */
class NewPositionsTest {

    private val text = File("../app/src/main/assets/practice/new-positions.json").readText()
    private val cards = Practice.decode(text)
    private val positions = NewPositions { text }

    @Test
    fun everyBundledPositionCanBePlayed() {
        assertEquals(Json.parseToJsonElement(text).jsonArray.size, cards.size, "a card was left out as damaged")
        assertTrue(cards.none { it.isOwn }, "a new position is not the player's mistake")
        assertEquals(cards.size, cards.distinctBy { Game.fromMoves(it.initialFen, it.moves).current.fen() }.size)
    }

    @Test
    fun aRoundIsAboutOneHabitAndStaysTheSameForAGame() {
        cards.map { it.habit }.distinct().forEach { habit ->
            val round = positions.round(habit, "game")
            assertEquals(3, round.size, "$habit")
            assertTrue(round.all { it.habit == habit })
            assertEquals(round, NewPositions { text }.round(habit, "game"))
            assertEquals(round, cards.filter { it in round }, "the easiest comes first, as in the file")
        }
    }

    @Test
    fun otherGamesLeadToOtherPositions() {
        val habit = Habit.READ_THE_THREAT
        val seen = (1..100).flatMap { positions.round(habit, "game $it") }.distinct()
        assertEquals(cards.count { it.habit == habit }, seen.size)
    }

    @Test
    fun withoutAFileThereAreNoRounds() {
        assertEquals(emptyList(), NewPositions { null }.round(Habit.READ_THE_THREAT, "game"))
        assertEquals(emptyList(), NewPositions { "not a list" }.round(Habit.READ_THE_THREAT, "game"))
    }

    /** One position of each habit, through the coach as it is now: the best move solves it, and the coach says why. */
    @Test
    fun theBestMoveSolvesAPositionAndIsExplained() = runBlocking {
        val searcher = TestEngine.searcher()
        val coach = Coach(searcher)
        cards.distinctBy { it.habit }.forEach { card ->
            val record = coach.practice(card, "try", nowMillis = 0)
            val missed = coach.playHumanMove(
                coach.newGame("game", card.side, Difficulty.STEADY, seed = 1, nowMillis = 0, card.initialFen).copy(moves = card.moves),
                card.played, ExperiencePreferences(), nowMillis = 0,
            ).record.assessments.last()
            val solved = coach.tryAgain(record, card, missed.quality.bestMove, ExperiencePreferences(), nowMillis = 0)
            assertEquals(PracticeResult.SOLVED, solved.result, card.gameId)
            assertIs<Claim.ImprovesOn>(solved.event?.claims?.first(), card.gameId)
        }
    }
}
