// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.analysis.AnalystBudgets
import ch.lkmc.chessandcocoa.coach.analysis.Searcher
import ch.lkmc.chessandcocoa.coach.assess.Confidence
import ch.lkmc.chessandcocoa.coach.assess.QualityAssessment
import ch.lkmc.chessandcocoa.coach.assess.QualityCategory
import ch.lkmc.chessandcocoa.coach.decide.Difficulty
import ch.lkmc.chessandcocoa.coach.evidence.Claim
import ch.lkmc.chessandcocoa.coach.evidence.ClaimVerifier
import ch.lkmc.chessandcocoa.coach.evidence.Flaw
import ch.lkmc.chessandcocoa.coach.evidence.SquareRole
import ch.lkmc.chessandcocoa.coach.game.Coach
import ch.lkmc.chessandcocoa.coach.game.GameRecord
import ch.lkmc.chessandcocoa.coach.game.PracticeStep
import ch.lkmc.chessandcocoa.coach.tactics.Reply
import ch.lkmc.chessandcocoa.coach.tactics.ReplyEffect
import ch.lkmc.chessandcocoa.coach.teach.CommentaryLevel
import ch.lkmc.chessandcocoa.coach.teach.ExperiencePreferences
import ch.lkmc.chessandcocoa.coach.teach.Habit
import ch.lkmc.chessandcocoa.coach.teach.Practice
import ch.lkmc.chessandcocoa.coach.teach.PracticeCard
import ch.lkmc.chessandcocoa.coach.teach.PracticeResult
import ch.lkmc.chessandcocoa.coach.teach.Tone
import ch.lkmc.chessandcocoa.engine.Score
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Mistakes from the player's games, kept, asked again and judged. */
class PracticeTest {

    private val detailed = ExperiencePreferences(commentary = CommentaryLevel.DETAILED)

    /** White's pawn on e4 is attacked. f3 guards it, and a3 forgets it. */
    private val pawnLoss = Game.new("6k1/pp3ppp/8/3p4/4P3/8/PP3PPP/6K1 w - - 0 1")

    private fun pawnLossCoach(vararg more: ScriptedLine) = Coach(
        Searcher(
            ScriptedAnalyst(
                pawnLoss.scripted("f3 dxe4 fxe4 Kf8 Kf2 Ke7", Score.Centipawns(20)),
                pawnLoss.scripted("a3 dxe4 Kf1 f5 Ke2 Kf7", Score.Centipawns(-130)),
                *more,
            ),
        ),
    )

    private fun Coach.game(fen: String, side: Side = Side.WHITE, id: String = "game") =
        newGame(id, side, Difficulty.STEADY, seed = 1, nowMillis = 0, fen)

    private suspend fun Coach.played(record: GameRecord, san: String): GameRecord =
        playHumanMove(record, record.game.move(san), detailed, nowMillis = 0).record

    private suspend fun Coach.retry(card: PracticeCard, san: String): PracticeStep {
        val record = practice(card, "practice", nowMillis = 0)
        return tryAgain(record, card, record.game.move(san), detailed, nowMillis = 0)
    }

    private fun cp(value: Int) = Score.Centipawns(value)

    /**
     * What the coach says when a mistake from [fen] is tried again. The lines
     * are Stockfish's, and each begins with the move that is played: the
     * [mistake], the [best] move, and the [try] when it is another one.
     * [retry] is how my old idea goes after the better move, and [before] is
     * the move that led from [fen] to the decision, if there was one.
     */
    private fun solve(
        fen: String,
        mistake: Pair<String, Score>,
        best: Pair<String, Score>,
        tried: Pair<String, Score> = best,
        retry: String? = null,
        before: String? = null,
    ): Solved = runBlocking {
        val start = Game.new(fen).let { game -> before?.let { game.play(game.move(it)) } ?: game }
        val move = tried.first.substringBefore(' ')
        val lines = listOf(best, mistake, tried).map { (sans, score) -> start.scripted(sans, score) } +
            listOfNotNull(retry?.let { start.play(start.move(move)).scripted(it, cp(0)) })
        val coach = Coach(Searcher(ScriptedAnalyst(*lines.toTypedArray())))
        val record = coach.game(fen, start.current.sideToMove).copy(moves = start.moves)
        val card = Practice.cards(coach.played(record, mistake.first.substringBefore(' ')), NOW).single()
        val step = coach.retry(card, move)
        assertEquals(PracticeResult.SOLVED, step.result)
        val claim = step.event!!.claims.filterIsInstance<Claim.ImprovesOn>().single()
        assertTrue(ClaimVerifier.verify(claim, step.record.game))
        Solved(step, claim)
    }

    private class Solved(val step: PracticeStep, val claim: Claim.ImprovesOn) {
        val event get() = step.event!!
        val shown get() = event.evidence?.sans?.joinToString(" ")
        val marked get() = event.marks.associate { it.square.name to it.role }
    }

    /** Whatever the earlier move did wrong, there is only one thing to say about a move that ends the game. */
    @Test
    fun aCheckmateIsTheNews() {
        // The queen on a3 could take back on f3 with checkmate, and was forked on a2 instead.
        val takenBack = solve(
            "2kr4/ppp2ppp/2n5/8/1P1PrP2/q4bP1/P3N2P/1R1Q1RBK w - - 1 18",
            "Qxa2 Nc3 Rexd4 Bxd4 Qc4 Qe2 Rxd4" to cp(-700),
            "Qxf3#" to Score.Mate(1),
            before = "Rxf3",
        )
        assertEquals("You found checkmate: Qxf3#.", takenBack.event.brief)

        // The bishop on e6 took away the last flight square, and nothing was said about Rxd4#.
        val stopped = solve(
            "1Rb5/5kp1/p4pNp/3p1n1P/3P1K2/5P2/P2r2P1/8 b - - 4 34",
            "Be6 Rf8#" to Score.Mate(-1),
            "Rxd4#" to Score.Mate(1),
        )
        assertEquals("Rxd4# is checkmate.", stopped.event.brief)
    }

    @Test
    fun aClearMistakeIsKeptWithWhatItAllowed() = runBlocking {
        val coach = pawnLossCoach()
        val record = coach.played(coach.game(pawnLoss.initialFen), "a3")
        val card = Practice.cards(record, NOW).single()

        assertEquals(record.gameId, card.gameId)
        assertEquals(emptyList(), card.moves)
        assertEquals("a2a3", card.played.uci)
        assertEquals(QualityCategory.MISTAKE, card.category)
        assertEquals(Habit.READ_THE_THREAT, card.habit)
        assertEquals("d5e4", card.flaw.allowed?.tactic?.line?.first()?.uci)
        assertEquals(card, Practice.card(record, ply = 0, NOW))
        assertNull(Practice.card(record, ply = 1, NOW))

        assertEquals(listOf(card), Practice.decode(Practice.encode(listOf(card))))
    }

    @Test
    fun onlyAMistakeThatTeachesSomethingIsKept() = runBlocking {
        val coach = pawnLossCoach(pawnLoss.scripted("exd5 Kf8 f4 Ke7 Kf2 Kd6", Score.Centipawns(-60)))
        val fresh = coach.game(pawnLoss.initialFen)
        val mistake = coach.played(fresh, "a3")
        fun kept(change: (QualityAssessment) -> QualityAssessment) =
            Practice.cards(mistake.copy(assessments = mistake.assessments.map { it.copy(quality = change(it.quality)) }), NOW)

        assertEquals(1, kept { it }.size)
        assertEquals(emptyList(), Practice.cards(coach.played(fresh, "f3"), NOW), "a good move")
        assertEquals(emptyList(), Practice.cards(coach.played(fresh, "exd5"), NOW), "a small slip")
        assertEquals(emptyList(), kept { it.copy(confidence = Confidence.REDUCED) }, "searches that disagree")
        assertEquals(emptyList(), kept { it.copy(playedScore = Score.Centipawns(-1200), bestScore = Score.Centipawns(-900)) }, "a lost game")
        val silent = mistake.assessments.single().copy(tactics = emptyList(), reply = null, principle = null)
        assertEquals(emptyList(), Practice.cards(mistake.copy(assessments = listOf(silent)), NOW), "nothing to say about it")
    }

    @Test
    fun aMistakeThatWasTakenBackIsKeptToo() = runBlocking {
        val coach = Coach(TestEngine.searcher(), QUICK)
        // Two takebacks, the second one further back than the first.
        var record = coach.game(Game.new().initialFen)
        fun reply(san: String) { record = record.copy(moves = record.moves + record.game.move(san)) }
        record = coach.played(record, "e4"); reply("e5")
        record = coach.played(record, "Nf3"); reply("Nc6")
        record = coach.played(record, "Bc4"); reply("Nd4")
        record = coach.played(record, "Nxe5"); reply("Qg5")
        record = coach.takeBack(record, nowMillis = 0)
        record = coach.played(record, "c3"); reply("Nxf3+")
        record = coach.takeBack(record, nowMillis = 0)
        record = coach.takeBack(record, nowMillis = 0)
        assertEquals("e2e4 e7e5 g1f3 b8c6", record.moves.joinToString(" ") { it.uci })
        record = coach.played(record, "Bb5")

        val card = Practice.cards(record, NOW).first()
        assertEquals("f3e5", card.played.uci)
        assertEquals("e2e4 e7e5 g1f3 b8c6 f1c4 c6d4", card.moves.joinToString(" ") { it.uci })
        assertEquals(Side.WHITE, coach.practice(card, "practice", 0).humanSide)
    }

    @Test
    fun theWorstMistakesComeFirstAndDifferentHabitsBeforeTheSameOneTwice() = runBlocking {
        val coach = Coach(TestEngine.searcher(), QUICK)
        var record = coach.game(Game.new().initialFen, Side.BLACK)
        // A beginner's game with four clear mistakes by Black: Bg4, Nh6, Rg8 and a4.
        val moves = "e4 d6 Qh5 g6 Qf3 h5 Bc4 Bg4 Qxf7+ Kd7 Bb5+ c6 Ba4 b5 Bb3 a5 Qxg6 Nh6 Qg5 Rg8 Qf4 a4".split(" ")
        moves.chunked(2).forEach { (yours, mine) ->
            record = record.copy(moves = record.moves + record.game.move(yours))
            record = coach.played(record, mine)
        }

        val cards = Practice.cards(record, NOW)
        val weak = record.assessments.filter { it.quality.category >= QualityCategory.MISTAKE }
        assertTrue(weak.size > 3, "${weak.map { it.san }}")
        assertEquals(3, cards.size)
        assertEquals(weak.maxOf { it.quality.category }, cards.first().category)
        assertEquals(cards.size, cards.map { it.moves }.distinct().size)
        val distinct = cards.map { it.habit }.distinct().size
        assertEquals(cards.take(distinct).map { it.habit }.distinct().size, distinct, "${cards.map { it.habit }}")
        cards.forEach { card -> assertEquals(card.played, record.moves[card.moves.size]) }
    }

    @Test
    fun aBetterMoveSaysWhatItDoesAboutTheOldMistake() = runBlocking {
        val coach = pawnLossCoach()
        val card = Practice.cards(coach.played(coach.game(pawnLoss.initialFen), "a3"), NOW).single()

        val solved = coach.retry(card, "f3")
        assertEquals(PracticeResult.SOLVED, solved.result)
        assertEquals("f3 guards your pawn on e4, so dxe4 no longer works.", solved.event?.brief)
        assertEquals(Tone.ENCOURAGING, solved.event?.tone)
        assertNull(solved.event?.idea?.name, "a move that stops a tactic is not that tactic")
        assertEquals("After each move of mine, look first at what it attacks.", solved.advice)
        // The proof is what happens when I try it anyway.
        assertEquals(listOf("f3", "dxe4", "fxe4"), solved.event?.evidence?.sans)
        assertEquals(mapOf("e4" to SquareRole.THREAT, "f3" to SquareRole.DEFENDER), solved.event?.marks?.associate { it.square.name to it.role })
        assertEquals(1, solved.record.ply)
    }

    @Test
    fun aBetterMoveRecallsWhatTheOldOneCost() = runBlocking {
        // The queen stepped into the bishop's diagonal. Any developing move avoids that without doing anything about the bishop.
        val start = Game.new("rn1qkbnr/1b1p1ppp/pp2p3/2p1P1N1/8/3P4/PPP2PPP/RNBQKB1R w KQkq - 0 6")
        val coach = Coach(
            Searcher(
                ScriptedAnalyst(
                    start.scripted("Nf3 d6 exd6 Bxd6 Nc3 Nf6", Score.Centipawns(-10)),
                    start.scripted("Qf3 Bxf3 Nxf3 Nc6 Bf4 Nge7", Score.Centipawns(-650)),
                ),
            ),
        )
        val card = Practice.cards(coach.played(coach.game(start.initialFen), "Qf3"), NOW).single()
        val solved = coach.retry(card, "Nf3")
        assertEquals("Nf3 is better than Qf3, which let me win your queen for a bishop. It opens a diagonal for your bishop on c1 and covers d4.", solved.event?.brief)
        assertEquals(listOf("Qf3", "Bxf3"), solved.event?.evidence?.sans?.take(2), "the old move shows what it let happen")
        assertEquals(emptyList(), solved.event?.marks, "no square of that line is in danger now")
    }

    @Test
    fun aBetterMoveSaysWhatBecomesOfMyReply() {
        // The queen is out of the pawn's reach.
        val harmless = solve(
            "r1bqkb1r/pppp1ppp/2n2n2/4p2Q/4P3/5N2/PPPP1PPP/RNB1KB1R w KQkq - 4 4",
            mistake = "Qf5 d5 Qg5 h6 Qe3 dxe4 Nxe5 Nxe5" to cp(-823), best = "Qh4 Be7" to cp(-167),
        )
        assertEquals("After Qh4, d5 no longer attacks your queen.", harmless.event.brief)
        assertEquals("Qh4 d5", harmless.shown)

        val impossible = solve(
            "r2qk2r/p4ppp/4p3/2n5/5P2/2N3P1/P6P/RN1QK2R b KQkq - 0 16",
            mistake = "O-O Qxd8 Rfxd8 O-O Rac8 Na3" to cp(-396), best = "Qb6 Qe2 O-O Nd1 Rad8 Nbc3" to cp(-18),
        )
        assertEquals("After Qb6, I can’t play Qxd8 any more.", impossible.event.brief)
        assertEquals("O-O Qxd8 Rfxd8", impossible.shown, "the reply can only be shown after the old move")

        val falls = solve(
            "5bk1/p5pp/2q1p3/2p5/1p4P1/2N5/PPP1K2P/R1BQ4 w - - 0 21",
            mistake = "Nb1 Qg2+" to cp(214), best = "Kf2 Be7 Qf3 Qd6 Bf4 e5 Rd1" to cp(692),
        )
        assertEquals("After Kf2, you can answer Qg2+ with Kxg2.", falls.event.brief)
        assertEquals("Kf2 Qg2+ Kxg2", falls.shown)
        assertEquals(mapOf("g2" to SquareRole.THREAT, "f2" to SquareRole.DEFENDER), falls.marked)

        // The bishop move is still there, but the queen is not on e8.
        val misses = solve(
            "r1bq1rk1/p3bppp/1p2pn2/8/Q4B2/3B1N2/PPP2PPP/3R1RK1 b - - 5 15",
            mistake = "Qe8 Bb5 Bd7 Bxd7 Nxd7 Qxd7 Qxd7 Rxd7 Bf6 c3 g6 Be3" to cp(-689), best = "Bd7 Qd4 Bc5 Qe5 Qe7 Bg5 h6 Bh4" to cp(-41),
        )
        assertEquals("Bd7 is better than Qe8, which let me attack your queen with Bb5. It brings the bishop off the back rank.", misses.event.brief)
        assertEquals("Qe8 Bb5", misses.shown)
        assertEquals(emptyMap(), misses.marked, "the queen is not in danger now")
    }

    @Test
    fun takingMyPieceIsNoAnswerWhenItCostsAsMuch() {
        // Taking the rook with the rook lets the pawn on g7 promote. Taking it with the pawn gives check.
        val fen = "8/3p1RP1/p1b1p3/1pP5/6r1/P3K1k1/8/8 b - - 2 45"
        val mistake = "Kh4 Rf4 e5 Rxg4+ Kxg4 g8=Q+ Kf5 Qf7+" to cp(-631)
        val best = "e5 Kd2 Kh4 a4 Rg6 axb5 axb5 Kc3" to cp(620)
        assertEquals("After e5, you can answer Rf4 with exf4+.", solve(fen, mistake, best).event.brief)

        val other = solve(fen, mistake, best, tried = "a5 Kd3 e5 Kc3 Kh4 Rf6 Rxg7" to cp(610), retry = "Rf4 Rxg7 Rf1 Rg5 Rf7 Re5+")
        assertEquals("a5 is better than Kh4. If I try Rf4 now, you can take my pawn with Rxg7.", other.event.brief)
        assertEquals("a5 Rf4 Rxg7", other.shown)
    }

    @Test
    fun whatTheBoardDoesNotShowIsTriedAgain() {
        val promotion = solve(
            "3k4/2p2p2/B7/7p/3P4/1p1P1P2/2b4P/4K3 w - - 0 34",
            mistake = "Bc4 b2 Ba2 b1=Q+ Bxb1 Bxb1 Kf2 Ke7" to cp(-581), best = "Kd2 h4 f4 Kd7 Bb7 c6" to cp(-3),
            retry = "b2 Kxc2 Ke7 Kxb2 Kf6 Bc4",
        )
        assertEquals("Kd2 is better than Bc4, which let my pawn promote. If I try b2 now, you can take my bishop with Kxc2.", promotion.event.brief)
        assertEquals("Kd2 b2 Kxc2", promotion.shown)

        val check = solve(
            "2r5/5pkp/5qp1/8/Q7/6P1/PP2R1PP/2r1R2K w - - 1 32",
            mistake = "Qe4 Qf1+ Rxf1 Rxf1#" to Score.Mate(-2), best = "h4 Rxe1+ Rxe1 Qxb2 Rf1 Rc2" to cp(38),
            tried = "Qa7 R8c2 Qg1 Rxe2 Rxc1 Qxb2" to cp(0), retry = "Qf1+ Qg1 Rxe1 Rxe1 Qf6 b3 Qb2 Qa7",
        )
        assertEquals("Qa7 is better than Qe4, which allowed checkmate. If I try Qf1+ now, you can block the check with Qg1.", check.event.brief)
        assertNull(check.event.idea?.name, "a mate that no longer works is not the point")
    }

    @Test
    fun anIdeaThatStillWorksIsNotCalledStopped() {
        // Qe7 wins a rook for the bishop, which falls all the same.
        val traded = solve(
            "rn1qk1nr/ppp2p1p/8/3pQb2/8/2B1P3/P1P2PPP/bN2KBNR b Kkq - 1 9",
            mistake = "Be6 Bxa1 Qf6 Qxf6 Nxf6 Bxf6" to cp(-511), best = "Qe7 Qxh8 Bxc3+ Nxc3 Kf8 Bd3" to cp(-22), retry = "Bxa1 Qxe5 Bxe5",
        )
        assertNull(traded.claim.reason)
        assertEquals("Qe7 is better than Be6. It offers to trade queens.", traded.event.brief)
        assertEquals("Qe7", traded.shown)
    }

    @Test
    fun aWinThatWasMissedIsFound() {
        val mate = solve(
            "4k3/1p2P2N/p3R1p1/1p3p2/2q4P/P7/6P1/7K w - - 2 33",
            mistake = "Rxg6 Qxh4+ Kg1 Qxh7 Rf6 Kxe7" to cp(-868), best = "Nf6+ Kf7 e8=Q+ Kg7 Qe7+ Kh6 Qf8#" to Score.Mate(4),
        )
        assertEquals("You found checkmate in 4.", mate.event.brief)
        assertEquals("Checkmate", mate.event.idea?.name)
        assertEquals("Nf6+ Kf7 e8=Q+ Kg7 Qe7+ Kh6 Qf8#", mate.shown)

        val pawn = solve(
            "rn2k1nr/pp3p1p/8/2p1p1p1/2NpP3/2qP1P2/P1P1KP1P/R2Q1BR1 w kq - 3 12",
            mistake = "Qb1 Ne7" to cp(207), best = "Rb1 b5 Rxb5 Ne7 Rxg5 Ng6 Qb1 Nd7 Rb3 O-O Rxc3" to cp(439),
        )
        assertEquals("This wins a pawn: Rb1 b5 Rxb5.", pawn.event.brief)
        assertEquals(emptyList(), pawn.event.expanded, "the same pawn is not won twice")
    }

    @Test
    fun aPrincipleThatIsKeptIsNamed() {
        val castling = solve(
            "rn2k2r/3p1ppp/p1p1pn2/1p6/P2P4/B1PBP3/2P1QP1q/R3KR2 w Qkq - 2 15",
            mistake = "Rb1 d5" to cp(-66), best = "e4 Qf4" to cp(93), tried = "Qf3 d5 Rh1 Qc7 Rg1 Nbd7" to cp(90),
        )
        assertEquals("After Qf3, your king can still castle.", castling.event.brief)
        assertEquals("Qf3", castling.shown)
    }

    @Test
    fun aTryThatFailsKeepsTheStrongerMoveSecret() = runBlocking {
        val coach = pawnLossCoach(
            pawnLoss.scripted("h3 dxe4 Kf1 f5 Ke2 Kf7", Score.Centipawns(-140)),
            pawnLoss.scripted("exd5 Kf8 f4 Ke7 Kf2 Kd6", Score.Centipawns(-60)),
        )
        val card = Practice.cards(coach.played(coach.game(pawnLoss.initialFen), "a3"), NOW).single()

        val missed = coach.retry(card, "h3")
        assertEquals(PracticeResult.MISSED, missed.result)
        assertEquals("Your pawn on e4 was already in danger, and this move didn’t save it. Nothing guards it, so I can take it with dxe4.", missed.event?.brief)
        assertNull(missed.event?.alternative)
        assertEquals(PracticeResult.REPEATED, coach.retry(card, "a3").result)
        assertEquals(PracticeResult.BETTER, coach.retry(card, "exd5").result)

        listOf("h3", "a3", "exd5").forEach { san ->
            val event = coach.retry(card, san).event ?: return@forEach
            assertFalse((event.expanded + event.brief).any { "f3" in it }, "$san: ${event.brief} ${event.expanded}")
        }
    }

    @Test
    fun theAnswerExplainsTheTryInFull() = runBlocking {
        val coach = pawnLossCoach(pawnLoss.scripted("h3 dxe4 Kf1 f5 Ke2 Kf7", Score.Centipawns(-140)))
        val card = Practice.cards(coach.played(coach.game(pawnLoss.initialFen), "a3"), NOW).single()
        val answer = assertNotNull(coach.answer(coach.retry(card, "h3").record))
        assertEquals("Your pawn on e4 was already in danger, and this move didn’t save it. Nothing guards it, so I can take it with dxe4. f3 would let you recapture: if I play dxe4, you could play fxe4.", answer.brief)
        assertNull(answer.habit)
    }

    @Test
    fun aClaimedImprovementMustHoldOnTheBoard() = runBlocking {
        val coach = pawnLossCoach(pawnLoss.scripted("h3 dxe4 Kf1 f5 Ke2 Kf7", Score.Centipawns(-140)))
        val card = Practice.cards(coach.played(coach.game(pawnLoss.initialFen), "a3"), NOW).single()
        val step = coach.retry(card, "f3")
        val claim = step.event!!.claims.filterIsInstance<Claim.ImprovesOn>().single()
        val game = step.record.game
        assertTrue(ClaimVerifier.verify(claim, game))

        // Another move does not get the credit, and neither does the old one.
        assertFalse(ClaimVerifier.verify(claim, pawnLoss.play(pawnLoss.move("h3"))))
        assertFalse(ClaimVerifier.verify(claim, pawnLoss.play(pawnLoss.move("a3"))))
        val reason = assertNotNull(claim.reason)
        assertFalse(ClaimVerifier.verify(claim.copy(reason = reason.copy(remedy = null)), game))
        assertFalse(ClaimVerifier.verify(claim.copy(earlier = pawnLoss.move("b3")), game))
        val short = claim.continuation.run { copy(moves = moves.dropLast(1), sans = sans.dropLast(1)) }
        assertFalse(ClaimVerifier.verify(claim.copy(continuation = short), game), "a guard that does not take back proves nothing")

        // Nor does it get credit for something that was not there to stop, win or try.
        val reply = Reply(ReplyEffect.PLAIN, listOf(pawnLoss.move("Kf1")), Square.parse("f1"))
        assertFalse(ClaimVerifier.verify(claim.copy(reply = reply), game))
        assertFalse(ClaimVerifier.verify(claim.copy(win = reason.tactic), game))
        assertFalse(ClaimVerifier.verify(claim.copy(retry = reason.tactic.line), game))

        // A saved reason that no longer holds leaves the plain comparison.
        val stale = card.copy(flaw = Flaw(allowed = reason.copy(tactic = reason.tactic.copy(targets = emptyList()), remedy = null)))
        assertTrue(coach.retry(stale, "f3").event!!.brief.isNotEmpty())
    }

    @Test
    fun aPositionComesBackAfterLongerAndLongerPausesUntilItIsKnown() {
        val card = card(due = NOW)
        var cards = listOf(card, card(ply = 2, due = NOW + DAY))
        assertEquals(listOf(card), Practice.due(cards, NOW))

        // An early try changes nothing.
        assertEquals(cards, Practice.answered(cards, card, solvedAlone = true, NOW - DAY))

        var now = NOW
        val pauses = generateSequence {
            cards = Practice.answered(cards, card, solvedAlone = true, now)
            val next = cards.firstOrNull { it.isSamePosition(card) }?.dueAtMillis
            next?.let { due -> ((due - now + DAY / 2) / DAY).also { now = due } }
        }.toList()
        assertEquals(listOf(3L, 7L, 21L), pauses)
        assertEquals(1, cards.size, "known positions are not asked for ever")
    }

    @Test
    fun aMissOrAHintStartsAgainTomorrow() {
        val card = card(due = NOW).copy(solved = 2)
        val again = Practice.answered(listOf(card), card, solvedAlone = false, NOW).single()
        assertEquals(0, again.solved)
        assertTrue(again.dueAtMillis in NOW + DAY / 2..NOW + DAY)
    }

    @Test
    fun aSittingStaysShortAndTheListDoesNotGrowForEver() {
        val many = List(70) { card(gameId = "g$it", due = NOW - it) }
        assertEquals(5, Practice.due(many, NOW).size)
        assertEquals("g69", Practice.due(many, NOW).first().gameId, "the longest overdue comes first")
        val record = runBlocking { pawnLossCoach().let { it.played(it.game(pawnLoss.initialFen, id = "new"), "a3") } }
        val kept = Practice.keep(many, record, NOW)
        assertEquals(60, kept.size)
        assertEquals("new", kept.last().gameId)
        assertEquals(kept, Practice.keep(kept, record, NOW), "the same mistake is kept once")
        val practised = kept.map { if (it.gameId == "new") it.copy(solved = 2) else it }
        assertEquals(practised, Practice.keep(practised, record, NOW), "and does not start over")
    }

    @Test
    fun theReviewLeadsWithTheHabitThatWouldHaveHelped() = runBlocking {
        val coach = pawnLossCoach(pawnLoss.scripted("exd5 Kf8 f4 Ke7 Kf2 Kd6", Score.Centipawns(-60)))
        val fresh = coach.game(pawnLoss.initialFen)

        val review = coach.review(coach.played(fresh, "a3"))
        assertEquals(Habit.READ_THE_THREAT, review.lesson?.habit)
        assertEquals("It would have helped with 1. a3.", review.lesson?.evidence)
        assertTrue(review.moments.single().canTryAgain)
        assertNull(coach.review(coach.played(fresh, "f3")).lesson)
    }

    private fun card(gameId: String = "g", ply: Int = 0, due: Long) = PracticeCard(
        gameId, Game.new().initialFen, gameOf("e4", "e5", "Nf3", "Nc6").moves.take(ply), Side.WHITE,
        gameOf("a3").moves.single(), QualityCategory.MISTAKE, Habit.READ_THE_THREAT, dueAtMillis = due,
    )

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L
        const val NOW = 1_000 * DAY

        /** Plenty to see a beginner's blunder. */
        val QUICK = AnalystBudgets(assessNodes = 20_000)
    }
}
