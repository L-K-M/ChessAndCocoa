// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.coach.evidence.ClaimVerifier
import ch.lkmc.chessandcocoa.coach.render.Renderer
import ch.lkmc.chessandcocoa.coach.render.benefit
import ch.lkmc.chessandcocoa.coach.render.effect
import ch.lkmc.chessandcocoa.coach.render.readBoard
import ch.lkmc.chessandcocoa.coach.teach.HintLevel
import ch.lkmc.chessandcocoa.coach.teach.Hints
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PositionTeachingTest {
    @Test
    fun unevenMaterialReadsLikeASentence() {
        fun material(fen: String) = Renderer.readBoard(Game.new(fen)).material
        assertEquals("You have a knight for my pawn and bishop.", material("6k1/5n2/8/8/8/8/P7/2B3K1 b - - 0 1"))
        assertEquals("You have a rook for my 2 pawns and bishop.", material("6k1/2b2pp1/8/8/8/8/8/R5K1 w - - 0 1"))
        assertEquals("You’re up a pawn, a knight and a rook.", material("6k1/8/8/8/8/8/P7/RN4K1 w - - 0 1"))
    }

    @Test
    fun checkNeedsAnAnswerEvenWithoutAPlan() = runBlocking {
        val game = gameOf("e4", "d5", "Bb5+")
        val search = TestEngine.searcher().search(game, 5000)
        val hint = Hints.hint(game, HintLevel.THREAT, null, search)
        assertTrue("bishop" in hint.text && "b5" in hint.text && "check" in hint.text, hint.text)
    }

    @Test
    fun aMateWarningNamesTheMoveAndSupport() = runBlocking {
        val game = gameOf("e4", "e5", "Bc4", "Nc6", "Qh5")
        val search = TestEngine.searcher().search(game, 5000)
        val hint = Hints.hint(game, HintLevel.THREAT, null, search)
        assertTrue("Qxf7#" in hint.text && "c4" in hint.text, hint.text)
    }

    @Test
    fun developmentPressureAndDefenseReferToTheirOwnPly() {
        val opening = gameOf("e4", "e5")
        val reading = Renderer.readBoard(opening)
        assertTrue("e5" in reading.question && "attack" in reading.question, reading.question)
        assertTrue("bishop on f1" in reading.changes.first())
        assertTrue("bishop on f8" in reading.changes.last())
        val line = gameOf("e4", "e5", "Nf3", "Nc6")
        assertEquals(
            listOf("You · 2. Nf3 attacks my pawn on e5.", "Me · 2... Nc6 defends my attacked pawn on e5."),
            Renderer.readBoard(line).changes,
        )
        val black = Renderer.readBoard(line.undo())
        assertTrue(black.question.contains("your pawn on e5"), black.question)
        assertTrue(black.changes.last().startsWith("Me · 2. Nf3"))
    }

    @Test
    fun theLiveQuestionDoesNotGiveAwayTheMatingMove() {
        val reading = Renderer.readBoard(gameOf("e4", "e5", "Bc4", "Nc6", "Qh5"))
        assertTrue("h5" in reading.question && "e8" in reading.question && "Qxf7" !in reading.question)
    }

    @Test
    fun aPassedPawnHasADirectionAndMaterialHasAPerspective() {
        val fen = "6k1/8/8/8/3p4/8/8/6K1"
        val white = Renderer.readBoard(Game.new("$fen w - - 0 1"))
        assertTrue("My passed pawn on d4" in white.question && "d1" in white.question)
        assertEquals("I’m up a pawn.", white.material)
        val black = Renderer.readBoard(Game.new("$fen b - - 0 1"))
        assertTrue("Your passed pawn on d4" in black.question && "d1" in black.question)
        assertEquals("You’re up a pawn.", black.material)
    }

    @Test
    fun moveEffectsRespectPinsAndSpecialMoves() {
        fun note(game: Game, uci: String) =
            Renderer.effect(requireNotNull(ClaimVerifier.effect(game.current, Move.parseUci(uci))), coach = Side.BLACK)
        assertEquals("pins my knight on c6 to my king", note(gameOf("e4", "d6", "Nf3", "Nc6"), "f1b5"))
        assertTrue("pawn on d5 en passant" in note(gameOf("e4", "a6", "e5", "d5"), "e5d6"))
        assertTrue("rook to f1" in note(gameOf("e4", "e5", "Nf3", "Nc6", "Bc4", "Nf6"), "e1g1"))
        assertTrue("promotes the pawn to a knight" in note(Game.new("7k/3P4/8/8/8/8/8/6K1 w - - 0 1"), "d7d8n"))
    }

    @Test
    fun everyPieceBelongsToSomebody() {
        fun note(game: Game, uci: String, coach: Side) =
            Renderer.effect(requireNotNull(ClaimVerifier.effect(game.current, Move.parseUci(uci))), coach)
        val opening = gameOf("e4", "e5", "Nf3", "Nc6")
        assertEquals("takes my pawn on e5", note(opening, "f3e5", coach = Side.BLACK))
        assertEquals("takes your pawn on e5", note(opening, "f3e5", coach = Side.WHITE))

        // The bishop that gives the check, or makes the pin, only needs naming when another piece moved.
        val discovery = Game.new("4k3/p7/8/8/4N3/8/4Q3/4K3 w - - 0 1")
        assertEquals("gives check with your queen on e2", note(discovery, "e4c5", coach = Side.BLACK))
        assertEquals("gives check", note(Game.new("4k3/p7/8/8/8/8/3Q4/4K3 w - - 0 1"), "d2e2", coach = Side.BLACK))
    }

    @Test
    fun aLineIsOnlyOpenWhenThePieceGainsByIt() {
        fun change(fen: String, san: String) = Position.fromFen(fen).let { requireNotNull(ClaimVerifier.effect(it, it.parseSan(san))) }
        assertEquals("opens a diagonal for your bishop on f1 and covers d5", Renderer.effect(change(Position.START_FEN, "e4"), coach = Side.BLACK))
        // f4 lets the bishop on e3 go back to f2 and g1, but takes g5 and h6 away from it.
        val shut = "r1b1k1nr/ppp2ppp/3p2n1/8/3Nq3/2P1B1Q1/P1P1BPPP/R3K2R w KQkq - 2 11"
        assertEquals("adds control of e5 in the center", Renderer.effect(change(shut, "f4"), coach = Side.BLACK))

        // The bishop on g5 takes the rook back, so the open file is not the point.
        val trade = "rn1R1rk1/p1p2ppp/1p2p3/4P1B1/2P5/3B1P2/P1K2P1P/b6R b - - 0 15"
        assertEquals("takes my rook on d8", Renderer.benefit(change(trade, "Rxd8"), coach = Side.WHITE, played = change(trade, "f5")))
    }

    @Test
    fun examplesAreLegalShortAndStopAtAutomaticDraws() {
        assertNull(ClaimVerifier.example(Game.new(), listOf("e2e4", "e7e4")))
        val repetition = gameOf("Nf3", "Nf6", "Ng1", "Ng8", "Nf3", "Nf6", "Ng1")
        val example = ClaimVerifier.example(repetition, listOf("f6g8", "e2e4"))
        assertEquals(listOf("Ng8"), example?.sans)
    }

    @Test
    fun captureMarkersRequireLegalRepliesAndRespectTheDrawClock() {
        fun replies(fen: String, uci: String) = ClaimVerifier.captureReply(Game.new(fen), Move.parseUci(uci))?.sans
        // The d5 pawn attacks e4 but moving it would expose its own king to Rd1.
        assertNull(replies("3k4/8/8/3p4/8/8/4P3/3R2K1 w - - 0 1", "e2e4"))
        assertEquals(listOf("e4", "dxe4", "fxe4"), replies("6k1/8/8/3p4/8/5P2/4P3/6K1 w - - 0 1", "e2e4"))
        assertEquals(listOf("e4", "dxe3"), replies("6k1/8/8/8/3p4/8/4P3/6K1 w - - 0 1", "e2e4"))
        val position = "6k1/8/8/3p4/8/8/4R3/6K1 w - -"
        assertEquals(listOf("Re4", "dxe4"), replies("$position 98 1", "e2e4"))
        assertNull(replies("$position 99 1", "e2e4"))
    }

    @Test
    fun incompleteOrStaleAnalysisCannotSuggestMoves() = runBlocking {
        val game = gameOf("e4", "e5")
        val search = TestEngine.searcher().search(game, 5000)
        val stopped = search.copy(result = search.result.copy(complete = false))
        assertNull(Hints.hint(game, HintLevel.MOVE, null, stopped).suggestion)
        assertNull(Hints.hint(game.undo(), HintLevel.MOVE, null, search).suggestion)
    }
}
