// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.coach.analysis.Analyst
import ch.lkmc.chessandcocoa.coach.analysis.AnalystBudgets
import ch.lkmc.chessandcocoa.coach.analysis.Searcher
import ch.lkmc.chessandcocoa.coach.assess.Confidence
import ch.lkmc.chessandcocoa.coach.assess.MoveAssessor
import ch.lkmc.chessandcocoa.coach.assess.QualityAssessment
import ch.lkmc.chessandcocoa.coach.assess.QualityCategory
import ch.lkmc.chessandcocoa.coach.decide.Difficulty
import ch.lkmc.chessandcocoa.coach.evidence.Claim
import ch.lkmc.chessandcocoa.coach.evidence.ClaimBuilder
import ch.lkmc.chessandcocoa.coach.evidence.ClaimVerifier
import ch.lkmc.chessandcocoa.coach.render.Renderer
import ch.lkmc.chessandcocoa.coach.teach.ExperiencePreferences
import ch.lkmc.chessandcocoa.coach.teach.TeachingPolicy
import ch.lkmc.chessandcocoa.engine.AnalysisRequest
import ch.lkmc.chessandcocoa.engine.Score
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MoveAssessorTest {

    @Test
    fun aMuchFasterForcedLossIsNotCalledBest() {
        // Mated in 1 where the best defense lasts 8 moves: not "as strong as any move".
        assertNotEquals(QualityCategory.BEST, MoveAssessor.categorize(Score.Mate(-8), Score.Mate(-1)))
        assertEquals(QualityCategory.BEST, MoveAssessor.categorize(Score.Mate(-8), Score.Mate(-7)))
    }

    @Test
    fun aDistantMateIsNoBlunderOnceTheGameIsDecided() {
        // Down a queen already, a mate in seven gives the player nothing to act on. A mate in two does.
        assertEquals(QualityCategory.INACCURACY, MoveAssessor.categorize(Score.Centipawns(-950), Score.Mate(-7)))
        assertEquals(QualityCategory.BLUNDER, MoveAssessor.categorize(Score.Centipawns(-950), Score.Mate(-2)))
        assertEquals(QualityCategory.BLUNDER, MoveAssessor.categorize(Score.Centipawns(-100), Score.Mate(-7)))
        // The same goes for a mate missed by a player who is winning anyway.
        assertEquals(QualityCategory.INACCURACY, MoveAssessor.categorize(Score.Mate(7), Score.Centipawns(950)))
        assertEquals(QualityCategory.MISTAKE, MoveAssessor.categorize(Score.Mate(2), Score.Centipawns(950)))
        assertEquals(QualityCategory.BLUNDER, MoveAssessor.categorize(Score.Mate(7), Score.Centipawns(100)))
    }

    @Test
    fun aMateThatOnlyALaterSearchFindsIsNoWorseThanTheBestMove() {
        assertEquals(QualityCategory.BEST, MoveAssessor.categorize(Score.Centipawns(266), Score.Mate(5)))
    }

    @Test
    fun aPieceThatWasAlreadyHangingIsNotBlamedOnTheMove() = runBlocking {
        // The knight on d5 is already attacked by the c6 pawn and undefended; a3 ignores it.
        val parent = Game.new("6k1/pp3ppp/2p5/3N4/8/8/PP3PPP/6K1 w - - 0 1")
        val move = parent.current.parseSan("a3")
        val assessment = MoveAssessor(TestEngine.searcher(), AnalystBudgets())
            .assess(parent, move, prior = null, priorPlan = null, planWindowCp = Difficulty.STEADY.planWindowCp, assisted = false)

        val claims = ClaimVerifier.verified(ClaimBuilder.forHumanMove(parent, assessment, null, null, emptyList()), parent.play(move))
        val exposed = claims.filterIsInstance<Claim.ExposesPiece>().single()
        val text = Renderer.render(exposed)
        assertTrue(text.startsWith("Your knight on d5 was already in danger, and this move didn’t save it. Nothing guards it, so I can take it with cxd5."), text)
    }

    @Test
    fun ignoringAnAttackedPawnExplainsTheLossAndTheRecaptureDefense() = runBlocking {
        val parent = Game.new(PAWN_FEN)
        val move = parent.current.parseSan("a3")
        val assessment = MoveAssessor(TestEngine.searcher(), AnalystBudgets())
            .assess(parent, move, prior = null, priorPlan = null, planWindowCp = Difficulty.STEADY.planWindowCp, assisted = false)

        val claims = ClaimVerifier.verified(ClaimBuilder.forHumanMove(parent, assessment, null, null, emptyList()), parent.play(move))
        val exposed = assertNotNull(claims.filterIsInstance<Claim.ExposesPiece>().singleOrNull(), "the pawn loss needs a concrete explanation")
        assertEquals(PieceType.PAWN, exposed.piece)
        assertTrue(exposed.alreadyExposed)
        val text = Renderer.render(exposed)
        assertTrue("pawn on e4" in text, text)
        assertTrue("f3" in text && "if I play dxe4" in text && "fxe4" in text, text)
        val defense = assertNotNull(exposed.defense)
        assertEquals(listOf("f3", "dxe4", "fxe4"), defense.sans)
        assertEquals(parent.ply, defense.fromPly)
        assertEquals(parent.current.fen(), defense.startFen)
        val event = assertNotNull(TeachingPolicy.select(claims, ExperiencePreferences(), "pawn", 1, 1))
        assertEquals(text, event.brief)
        assertEquals(exposed.continuation, event.evidence)
        assertEquals(defense, event.alternative)
    }

    @Test
    fun aMoveIsOnlyCalledWeakAfterASearchOfItsOwn() {
        // The lines of one search share its nodes, so a listed move is seen less deeply than the best one.
        val (weak) = kingMove(listed = 120, alone = 90)
        assertEquals(QualityCategory.MISTAKE, weak.category)
        assertEquals(176, weak.lossCp)

        // A move that is good enough already needs no second look.
        val (good, searches) = kingMove(listed = 250, alone = 90)
        assertEquals(QualityCategory.GOOD, good.category)
        assertEquals(1, searches)
    }

    @Test
    fun whenTwoSearchesDisagreeBothMovesGetALongerOne() {
        // Alone, the king move is seen more deeply than the best one was, so that score does not clear it yet.
        val (weak) = kingMove(listed = 120, alone = 275, longer = 240, longerBest = 330)
        assertEquals(QualityCategory.INACCURACY, weak.category)
        assertEquals(90, weak.lossCp)
        assertEquals(Confidence.FULL, weak.confidence)

        val (good, searches) = kingMove(listed = 120, alone = 275, longer = 260, longerBest = 290)
        assertEquals(QualityCategory.GOOD, good.category)
        assertEquals(30, good.lossCp)
        assertEquals(4, searches)

        val (better) = kingMove(listed = 120, alone = 275, longer = 280, longerBest = 270)
        assertEquals(QualityCategory.BEST, better.category)
        assertEquals(Confidence.REDUCED, better.confidence)
    }

    @Test
    fun aMoveThatIsNotListedIsNoBetterThanTheLastOneThatIs() {
        val other = "Rd4 g5 b4 Re8 h4 gxh4"
        val (weak) = kingMove(second = other, listed = 120, alone = 275, longer = 240, longerBest = 330)
        assertEquals(QualityCategory.INACCURACY, weak.category)
        assertEquals(90, weak.lossCp)

        // The last listed move is good, so the shared search leaves open what this one is worth.
        val (good, searches) = kingMove(second = other, listed = 250, alone = 240)
        assertEquals(QualityCategory.GOOD, good.category)
        assertEquals(26, good.lossCp)
        assertEquals(2, searches)
    }

    /**
     * How Kd4 is graded where Re3 is best, and after how many searches. The
     * first one lists Re3 at 266 and the [second] move at [listed]. Then come
     * Kd4 [alone] and, for each of the two moves, a [longer] search.
     */
    private fun kingMove(
        listed: Int,
        alone: Int,
        longer: Int = 0,
        longerBest: Int = 0,
        second: String = "Kd4 Kd7 Rf3 Re8 Rf7+ Re7",
    ): Pair<QualityAssessment, Int> = runBlocking {
        val parent = Game.new("8/2k5/2p1r1p1/2K1P3/8/1P1R3P/8/8 w - - 3 51")
        val budgets = AnalystBudgets()
        fun best(cp: Int) = parent.scripted("Re3 g5 b4 Kc8 Kb6 Kd8", Score.Centipawns(cp))
        fun played(cp: Int) = parent.scripted("Kd4 Re8 Rf3 Kd7 Rf7+ Re7", Score.Centipawns(cp))
        val analyst = object : Analyst {
            override var searchCount = 0
            override val nodeCount = 0L

            override suspend fun analyze(request: AnalysisRequest) = request.answered(
                when {
                    request.searchMoves.isEmpty() -> listOf(best(266), parent.scripted(second, Score.Centipawns(listed)))
                    request.limit.nodes == budgets.assessNodes -> listOf(played(alone))
                    parent.move("Re3").uci in request.searchMoves -> listOf(best(longerBest))
                    else -> listOf(played(longer))
                },
            ).also { searchCount++ }
        }
        val assessment = MoveAssessor(Searcher(analyst), budgets)
            .assess(parent, parent.move("Kd4"), prior = null, priorPlan = null, planWindowCp = Difficulty.STEADY.planWindowCp, assisted = false)
        assessment.quality to assessment.searches
    }

    private companion object {
        const val PAWN_FEN = "6k1/pp3ppp/8/3p4/4P3/8/PP3PPP/6K1 w - - 0 1"
    }
}
