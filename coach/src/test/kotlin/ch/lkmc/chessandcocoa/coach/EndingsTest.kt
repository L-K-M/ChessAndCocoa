// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.OutcomeReason
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.coach.analysis.Searcher
import ch.lkmc.chessandcocoa.coach.decide.Difficulty
import ch.lkmc.chessandcocoa.coach.endings.KingAndPawn
import ch.lkmc.chessandcocoa.coach.endings.LoneKing
import ch.lkmc.chessandcocoa.coach.endings.MateTable
import ch.lkmc.chessandcocoa.coach.evidence.Claim
import ch.lkmc.chessandcocoa.coach.evidence.ClaimVerifier
import ch.lkmc.chessandcocoa.coach.evidence.MoveEffect
import ch.lkmc.chessandcocoa.coach.game.Coach
import ch.lkmc.chessandcocoa.coach.game.GameRecord
import ch.lkmc.chessandcocoa.coach.render.Renderer
import ch.lkmc.chessandcocoa.coach.render.pawnEnding
import ch.lkmc.chessandcocoa.coach.render.readBoard
import ch.lkmc.chessandcocoa.coach.teach.CommentaryLevel
import ch.lkmc.chessandcocoa.coach.teach.ExperiencePreferences
import ch.lkmc.chessandcocoa.coach.teach.Habit
import ch.lkmc.chessandcocoa.coach.teach.HintLevel
import ch.lkmc.chessandcocoa.coach.teach.Practice
import ch.lkmc.chessandcocoa.coach.teach.PracticeResult
import ch.lkmc.chessandcocoa.coach.teach.Reviews
import ch.lkmc.chessandcocoa.coach.teach.TeachingEvent
import ch.lkmc.chessandcocoa.coach.teach.Tone
import ch.lkmc.chessandcocoa.engine.Score
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Finishing a won game: the basic endings, and the draws that throw one away. */
class EndingsTest {

    /** Every legal position with the pawn on files a to d, counted by a separate solver written with python-chess. */
    @Test
    fun kingAndPawnIsSolvedExactly() {
        val pawns = (8..55).filter { it % 8 <= 3 }
        fun won(side: Char) = positions('P', pawns, side).count { KingAndPawn.isWon(it) == true }
        assertEquals(62480, won('w'))
        assertEquals(48802, won('b'))
    }

    /** Every legal position by the moves it takes to checkmate, counted by the same separate solver. */
    @Test
    fun checkmateWithAQueenOrARookIsSolvedExactly() {
        fun distances(piece: Char) = positions(piece, 0..63, side = 'w').groupingBy { MateTable.distance(it) }.eachCount()
        assertEquals(mapOf<Int?, Int>(1 to 2448, 2 to 5012, 3 to 9064, 4 to 19964, 5 to 26164, 6 to 32064, 7 to 32104, 8 to 15000, 9 to 2680, 10 to 8), distances('Q'))
        assertEquals(
            mapOf<Int?, Int>(
                1 to 1512, 2 to 4676, 3 to 3852, 4 to 1900, 5 to 4848, 6 to 8708, 7 to 11320, 8 to 17172,
                9 to 20088, 10 to 19016, 11 to 20476, 12 to 21480, 13 to 17824, 14 to 16136, 15 to 5244, 16 to 916,
            ),
            distances('R'),
        )
    }

    @Test
    fun theOppositionDecidesAPawnEnding() {
        fun isWon(fen: String) = KingAndPawn.isWon(Position.fromFen(fen))
        // Kings face to face: whoever has to move gives way, for either color and on either wing.
        assertEquals(true, isWon("4k3/8/4K3/4P3/8/8/8/8 w - - 0 1"))
        assertEquals(false, isWon("8/4k3/8/4K3/4P3/8/8/8 w - - 0 1"))
        assertEquals(true, isWon("8/4k3/8/4K3/4P3/8/8/8 b - - 0 1"))
        assertEquals(true, isWon("8/8/8/8/3p4/3k4/8/3K4 w - - 0 1"))
        // A rook's pawn is stopped by a king in the corner.
        assertEquals(false, isWon("k7/8/K7/P7/8/8/8/8 w - - 0 1"))
        assertNull(isWon("4k3/4p3/4K3/4P3/8/8/8/8 w - - 0 1"))
        assertNull(isWon("4k3/8/4K3/4R3/8/8/8/8 w - - 0 1"))
    }

    @Test
    fun stalematingAWonGameIsALesson() = runBlocking {
        val told = judge(
            "k7/8/8/1Q6/8/8/8/4K3 w - - 0 1",
            played = "Qb6" to Score.Centipawns(0), best = "Ke2 Ka7 Kd3 Ka8 Kc4 Ka7 Kc5 Ka8 Kc6 Ka7 Qb7#" to Score.Mate(6),
        )
        assertEquals(
            "Stalemate: I have no legal move and I am not in check, so the game is a draw. You were winning. " +
                "Qb6 took the last square from my king: a7. After Ke2 I would still have had a move.",
            told.event.brief,
        )
        assertEquals(Tone.SERIOUS, told.event.tone)
        assertEquals(Habit.LEAVE_A_MOVE, told.event.habit)
        assertEquals(emptyList(), told.event.expanded, "a checkmate six moves away is no use here")
        assertEquals(listOf("Qb6"), told.event.evidence?.sans)

        // It comes back for practice, and the review builds its lesson on it.
        assertEquals(Habit.LEAVE_A_MOVE, Reviews.review(told.record).lesson?.habit)
        val card = Practice.cards(told.record, nowMillis = 0).single()
        assertEquals(OutcomeReason.STALEMATE, card.flaw.draw)
        assertEquals(listOf(card), Practice.decode(Practice.encode(listOf(card))))

        val again = told.coach.practice(card, "again", nowMillis = 0)
        val solved = told.coach.tryAgain(again, card, again.game.move("Ke2"), DETAILED, nowMillis = 0)
        assertEquals(PracticeResult.SOLVED, solved.result)
        assertEquals("After Ke2 I still have a move, so the game goes on, and you are winning.", solved.event?.brief)
        val repeated = told.coach.tryAgain(again, card, again.game.move("Qb6"), DETAILED, nowMillis = 0)
        assertEquals(PracticeResult.REPEATED, repeated.result)
        assertFalse("Ke2" in repeated.event!!.brief, repeated.event!!.brief)
    }

    @Test
    fun repeatingAWonPositionIsALesson() = runBlocking {
        // The queen goes back and forth. Two visits are allowed, and the panel says so before the third.
        val parent = Game.new("8/6k1/8/8/8/8/3Q4/K7 b - - 0 1").playing("Kf7 Qd1 Kg7 Qd2 Kf7 Qd1 Kg7")
        assertEquals("You’re up a queen. We have had this position twice. The third time is a draw.", Renderer.readBoard(parent).material)

        val told = judge(parent, played = "Qd2" to Score.Centipawns(0), best = "Kb2 Kf6 Kc3 Ke5" to Score.Mate(9))
        assertEquals("The same position has come up three times, so the game is a draw. You were winning. Kb2 would have kept the game going.", told.event.brief)
        assertEquals(Habit.MAKE_PROGRESS, told.event.habit)
        assertEquals(OutcomeReason.THREEFOLD_REPETITION, Practice.cards(told.record, nowMillis = 0).single().flaw.draw)
    }

    @Test
    fun aDrawThatSavesALostGameIsNotScolded() = runBlocking {
        // White is a queen down, and the checks repeat.
        val parent = Game.new("8/6k1/8/8/8/8/3q4/K7 w - - 0 1").playing("Kb1 Qd1+ Ka2 Qd2+ Kb1 Qd1+ Ka2 Qd2+")
        val told = judge(parent, played = "Kb1" to Score.Centipawns(0), best = "Kb1" to Score.Centipawns(0))
        assertEquals("The same position has come up three times, so the game is a draw. You were behind in material, so that is a good result for you.", told.event.brief)
        assertEquals(Tone.ENCOURAGING, told.event.tone)
        assertNull(told.event.habit)
        assertEquals(emptyList(), Practice.cards(told.record, nowMillis = 0))
    }

    @Test
    fun aDrawIsALessonFromTheScoreThatCountsAsWinning() = runBlocking {
        val told = judge(
            "k7/8/8/1Q6/8/8/8/4K3 w - - 0 1",
            played = "Qb6" to Score.Centipawns(0), best = "Ke2 Ka7 Kd3 Ka8" to Score.Centipawns(350),
        )
        assertTrue("You were winning." in told.event.brief, told.event.brief)
        assertEquals(Habit.LEAVE_A_MOVE, told.event.habit)
    }

    @Test
    fun aLostQueenComesBeforeADistantCheckmate() = runBlocking {
        val told = judge(
            "8/8/8/4k3/8/8/8/2Q1K3 w - - 0 1",
            played = "Qf4+ Kxf4 Kd2 Ke4 Kc3 Ke3" to Score.Centipawns(0),
            best = "Qc5+ Kf6 Qd6+ Kg7 Ke2 Kg8 Ke3 Kg7 Kf4 Kg8 Kf5 Kg7 Qd7+ Kf8 Kf6 Kg8 Qg7#" to Score.Mate(9),
        )
        assertTrue(told.event.brief.startsWith("That lets me take your queen on f4 with Kxf4"), told.event.brief)
        assertEquals("Unguarded piece", told.event.idea?.name)
        assertTrue(told.event.expanded.none { "checkmate in 9" in it }, "${told.event.expanded}")
        // Within three moves the checkmate stays the point.
        val near = judge("k7/8/1K6/8/8/8/8/2Q5 w - - 0 1", played = "Qc7" to Score.Centipawns(0), best = "Qc8#" to Score.Mate(1))
        assertTrue(near.event.expanded.any { it == "You had checkmate: Qc8#." }, "${near.event.expanded}")
    }

    @Test
    fun theKingCanStepInFrontOfThePawnOrStayThere() {
        fun explain(fen: String, uci: String): String? {
            val before = Position.fromFen(fen)
            val move = before.legalMoves().single { it.uci == uci }
            return Renderer.pawnEnding(MoveEffect(before, move), coach = Side.BLACK)
        }

        val stepsIn = "brings the king out in front of the pawn"
        val stays = "keeps the king in front of the pawn"
        assertEquals(stepsIn, explain("8/8/8/3k4/4pK2/8/8/8 w - - 0 1", "f4e3"))
        assertEquals(stepsIn, explain("8/8/8/4Pk2/3K4/8/8/8 b - - 0 1", "f5e6"))
        // On g2 the king is ahead in rank but two files away.
        assertEquals(stepsIn, explain("8/8/8/3k4/4p3/8/6K1/8 w - - 0 1", "g2f2"))
        assertEquals(stays, explain("8/8/8/3k4/4p3/4K3/8/8 w - - 0 1", "e3e2"))
        assertNull(explain("8/8/8/3k4/4pK2/8/8/8 w - - 0 1", "f4g3"))
    }

    @Test
    fun aPawnEndingSaysWhatBecameOfTheResult() = runBlocking {
        val slow = judge(
            "8/8/4k3/8/8/4K3/4P3/8 w - - 0 1",
            played = "Kf2 Kf6 Ke3 Ke5 Kf3 Kf5" to Score.Centipawns(0), best = "Ke4 Kd6 Kf5 Kd7 Kf6 Ke8" to Score.Centipawns(627),
        )
        assertEquals(
            "Now I can hold the draw, however well you play. Ke4 was much stronger. It puts the kings face to face with one square between them, " +
                "so I have to give way. That is called the opposition.",
            slow.event.brief,
        )
        assertEquals(Habit.LEAD_WITH_THE_KING, slow.event.habit)

        val hasty = judge(
            "8/8/3k4/8/8/2PK4/8/8 w - - 0 1",
            played = "c4 Kc5 Kc3 Kc6 Kd4 Kd6" to Score.Centipawns(0), best = "Kd4 Kc6 Kc4 Kd6 Kb5 Kc7" to Score.Centipawns(640),
        )
        assertTrue(hasty.event.brief.startsWith("Your pawn has gone ahead of your king. Now I can hold the draw, however well you play. Kd4 was much stronger."), hasty.event.brief)

        // Black faces the king too, but still has pawn moves, so nobody has to give way yet.
        val before = Position.fromFen("8/3pk3/8/8/3K4/8/8/8 w - - 0 1")
        val facing = Renderer.pawnEnding(MoveEffect(before, before.legalMoves().first { it.uci == "d4e5" }), coach = Side.BLACK)
        assertEquals("puts the kings face to face with one square between them. That is called the opposition", facing)

        // The same fight from the other side of the board.
        val defender = judge(
            "8/8/8/8/4pk2/8/4K3/8 w - - 0 1",
            played = "Kd1 Ke3 Ke1 Kd3 Kd1 e3" to Score.Centipawns(-640), best = "Kf2 e3+ Ke2 Ke4 Ke1 Kd3" to Score.Centipawns(0),
        )
        assertTrue(defender.event.brief.startsWith("Now I can bring my pawn through, however well you defend. Kf2 was much stronger."), defender.event.brief)
        assertEquals(Habit.STAY_BEFORE_THE_PAWN, defender.event.habit)
    }

    /** The king belongs in front of the pawn only while mine can still get there. */
    @Test
    fun aPawnThatCouldHaveRunIsAnotherLesson() = runBlocking {
        val king = judge(
            "8/1k6/8/p4K2/8/8/8/8 b - - 0 1",
            played = "Kc6 Ke4 Kc5 Kd3 a4 Kc3 Kb5" to Score.Centipawns(0), best = "a4 Ke4 a3 Kd3 a2 Ke4 a1=Q" to Score.Mate(14),
        )
        val told = "Your pawn could have run, and my king was too far away to catch it. Now I can hold the draw, however well you play."
        assertTrue(king.event.brief.startsWith("$told a4 was much stronger."), king.event.brief)
        assertEquals(Habit.COUNT_THE_RACE, king.event.habit)

        // One step instead of two is a pawn move as well, but not one that goes ahead of the king too soon.
        val step = judge(
            "8/8/8/8/K7/8/4k2P/8 w - - 0 1",
            played = "h3 Kf3 Kb5 Kg3 Kc6 Kxh3 Kd6" to Score.Centipawns(0), best = "h4 Ke3 h5 Ke4 h6 Ke5 h7" to Score.Mate(18),
        )
        assertTrue(step.event.brief.startsWith("$told h4 was much stronger."), step.event.brief)

        val card = Practice.cards(king.record, nowMillis = 0).single()
        val better = king.coach.tryAgain(king.coach.practice(card, "try", nowMillis = 0), card, Move.parseUci("a5a4"), DETAILED, nowMillis = 0)
        assertEquals("After a4, my king is too far away to catch your pawn.", better.event?.brief)
    }

    @Test
    fun theReadingTeachesTheHunt() {
        assertAsks(LoneKing.Step.FENCE, "8/8/8/4k3/8/8/8/2Q1K3 w - - 0 1", "Which queen move, without a check, takes the most of them away?")
        assertAsks(LoneKing.Step.SAVE, "8/8/8/3k4/4R3/8/8/K7 w - - 0 1", "My king attacks your rook on e4, and nothing guards it. Where is it safe and still in my king’s way?")
        assertAsks(LoneKing.Step.APPROACH, "7k/4Q3/8/8/8/8/8/K7 w - - 0 1", "it can’t give checkmate alone. How can your king come closer?")
        assertAsks(LoneKing.Step.WAIT, "8/8/8/8/8/8/7R/1k1K4 w - - 0 1", "Which rook move holds that line, out of my king’s reach, so that my king has to give way?")
        assertAsks(LoneKing.Step.SQUEEZE, "8/8/8/8/4R3/3K1k2/8/8 w - - 0 1", "Which move takes one more away and still leaves it a move?")
        assertAsks(LoneKing.Step.APPROACH, "k7/8/8/1Q6/8/8/8/4K3 w - - 0 1", "Take care: some moves here are stalemate, and that is a draw.")
        // The lone king gets advice of its own, and nobody else is told about fences.
        assertTrue("away from the edge" in question("8/8/8/4k3/8/4K3/8/1q6 w - - 0 1"))
        assertNull(LoneKing.of(Position.initial()))
        assertNull(LoneKing.of(Position.fromFen("8/8/8/4k3/8/8/4P3/4K3 w - - 0 1")))
    }

    @Test
    fun twoRooksClimbALadder() {
        assertAsks(LoneKing.Step.FENCE, "8/8/8/3k4/8/7R/R7/4K3 w - - 0 1", "Which rank or file right next to my king could one piece guard, so that another can push it back?")
        assertAsks(
            LoneKing.Step.DRIVE, "8/8/8/3k4/R7/7R/8/4K3 w - - 0 1",
            "Your rook on a4 keeps my king from crossing rank 4. Which safe check on rank 5 pushes my king back?",
        )
        // On h5 the rook would stand right beside the king.
        assertAsks(
            LoneKing.Step.REGROUP, "8/8/8/6k1/R7/7R/8/4K3 w - - 0 1",
            "Your rook on a4 keeps my king from crossing rank 4. The next check belongs on rank 5, but not from right beside my king. Which move prepares it?",
        )
        assertAsks(
            LoneKing.Step.CLEAR, "8/8/8/8/8/R7/1R6/1K2k3 w - - 0 1",
            "Your rook on b2 keeps my king from crossing rank 2. The next check belongs on rank 1, but your own king stands there. Where can it go without blocking a piece?",
        )
        // White's own king cuts the rook's line, so rank 5 is open on the other side of it.
        assertAsks(LoneKing.Step.FENCE, "8/8/8/4K2R/2k5/8/8/7R w - - 0 1", "Which rank or file right next to my king could one piece guard, so that another can push it back?")
    }

    @Test
    fun roomCountsOnlyWhatTheKingCanReach() {
        // The rook on a4 keeps the king above the fourth rank and off the a-file, and the king is no shelter for the squares behind it.
        val cut = LoneKing.of(Position.fromFen("8/8/8/4k3/R7/8/8/4K3 w - - 0 1"))!!
        assertEquals(28, cut.room.size)
        val inLine = LoneKing.of(Position.fromFen("8/8/8/R3k3/8/8/8/4K3 b - - 0 1"))!!
        assertTrue(inLine.room.none { it.name in listOf("f5", "g5", "h5") }, "${inLine.room}")
    }

    @Test
    fun movesInTheHuntAreMeasured() {
        val start = Game.new("8/8/8/4k3/8/8/8/R3K3 w - - 0 1")
        fun told(moves: String) = Renderer.readBoard(start.playing(moves)).changes.first()
        assertEquals("You · 1. Ra4 leaves my king 28 squares to walk to instead of 48. With best play, checkmate is 14 moves away.", told("Ra4 Kd5"))
        assertEquals("You · 1. Ke2 brings the king closer and leaves my king 43 squares to walk to instead of 48. With best play, checkmate is 13 moves away.", told("Ke2 Kd5"))
    }

    @Test
    fun beingAheadIsAReasonToTrade() {
        val ahead = Renderer.readBoard(Game.new("3qk3/5ppp/8/8/8/2N5/5PPP/3Q2K1 w - - 0 1"))
        assertEquals("You are ahead, so even trades usually help you. How could you trade queens?", ahead.question)
        // Without the bishops only a knight is left, and that can never give checkmate.
        assertFalse("trade" in question("k7/5b2/8/8/2B5/8/8/N3K3 w - - 0 1"), question("k7/5b2/8/8/2B5/8/8/N3K3 w - - 0 1"))
        val even = Renderer.readBoard(Game.new("3qk3/2n2ppp/8/8/8/2N5/5PPP/3Q2K1 w - - 0 1"))
        assertFalse("trade" in even.question, even.question)
    }

    @Test
    fun aHintInTheHuntDoesNotSuggestARandomCheck() = runBlocking {
        val game = Game.new("8/8/8/4k3/8/8/8/2Q1K3 w - - 0 1")
        val coach = Coach(Searcher(ScriptedAnalyst(game.scripted("Qc4 Kd6 Ke2", Score.Mate(9)))))
        val record = coach.newGame("g", Side.WHITE, Difficulty.STEADY, 1, 0, game.initialFen)
        val hint = coach.hint(record, HintLevel.THREAT, 0).second
        assertTrue("without a check" in hint.text, hint.text)
        assertEquals("Look at your queen on c1. Where does it leave my king the fewest squares, but at least one?", coach.hint(record, HintLevel.IDEA, 0).second.text)
    }

    private fun assertAsks(step: LoneKing.Step, fen: String, text: String) {
        assertEquals(step, LoneKing.of(Position.fromFen(fen))!!.step())
        assertTrue(text in question(fen), question(fen))
    }

    private fun question(fen: String) = Renderer.readBoard(Game.new(fen)).question

    private fun Game.playing(sans: String) = sans.split(' ').fold(this) { game, san -> game.play(game.move(san)) }

    /** Every legal position with a white king, a black king and a white [piece] on one of [squares]. */
    private fun positions(piece: Char, squares: Iterable<Int>, side: Char): Sequence<Position> = sequence {
        for (at in squares) for (king in 0..63) for (other in 0..63) {
            if (king == at || other == at || king == other) continue
            val board = CharArray(64) { '1' }.also { it[at] = piece; it[king] = 'K'; it[other] = 'k' }
            val fen = (7 downTo 0).joinToString("/") { board.concatToString(it * 8, it * 8 + 8) } + " $side - - 0 1"
            runCatching { Position.fromFen(fen) }.getOrNull()?.let { yield(it) }
        }
    }

    private class Told(val coach: Coach, val record: GameRecord, private val selected: TeachingEvent?) {
        val event get() = assertNotNull(selected, "nothing was said")
        val claims get() = event.claims
    }

    private suspend fun judge(fen: String, played: Pair<String, Score>, best: Pair<String, Score>) = judge(Game.new(fen), played, best)

    private suspend fun judge(start: Game, played: Pair<String, Score>, best: Pair<String, Score>): Told {
        val coach = Coach(Searcher(ScriptedAnalyst(*listOf(best, played).map { (sans, score) -> start.scripted(sans, score) }.toTypedArray())))
        val record = coach.newGame("game", start.current.sideToMove, Difficulty.STEADY, seed = 1, nowMillis = 0, start.initialFen).copy(moves = start.moves)
        val step = coach.playHumanMove(record, start.move(played.first.substringBefore(' ')), ExperiencePreferences(), nowMillis = 0)
        step.event?.claims?.forEach { assertTrue(ClaimVerifier.verify(it, step.record.game), "$it") }
        return Told(coach, step.record, step.event)
    }

    private companion object {
        val DETAILED = ExperiencePreferences(commentary = CommentaryLevel.DETAILED)
    }
}
