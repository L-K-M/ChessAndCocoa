// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.coach.analysis.AnalystBudgets
import ch.lkmc.chessandcocoa.coach.assess.MoveAssessor
import ch.lkmc.chessandcocoa.coach.assess.QualityCategory
import ch.lkmc.chessandcocoa.coach.decide.Difficulty
import ch.lkmc.chessandcocoa.coach.evidence.Claim
import ch.lkmc.chessandcocoa.coach.evidence.ClaimBuilder
import ch.lkmc.chessandcocoa.coach.evidence.ClaimVerifier
import ch.lkmc.chessandcocoa.coach.render.Renderer
import ch.lkmc.chessandcocoa.coach.teach.ExperiencePreferences
import ch.lkmc.chessandcocoa.coach.teach.TeachingPolicy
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

    private companion object {
        const val PAWN_FEN = "6k1/pp3ppp/8/3p4/4P3/8/PP3PPP/6K1 w - - 0 1"
    }
}
