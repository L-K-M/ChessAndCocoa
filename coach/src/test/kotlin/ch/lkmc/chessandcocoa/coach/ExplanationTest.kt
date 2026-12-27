// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.analysis.AnalystBudgets
import ch.lkmc.chessandcocoa.coach.analysis.Searcher
import ch.lkmc.chessandcocoa.coach.assess.MoveAssessor
import ch.lkmc.chessandcocoa.coach.evidence.Claim
import ch.lkmc.chessandcocoa.coach.evidence.ClaimBuilder
import ch.lkmc.chessandcocoa.coach.evidence.ClaimVerifier
import ch.lkmc.chessandcocoa.coach.evidence.MarkedSquare
import ch.lkmc.chessandcocoa.coach.evidence.SquareRole
import ch.lkmc.chessandcocoa.coach.tactics.Cause
import ch.lkmc.chessandcocoa.coach.tactics.CauseKind
import ch.lkmc.chessandcocoa.coach.tactics.Motif
import ch.lkmc.chessandcocoa.coach.tactics.Principle
import ch.lkmc.chessandcocoa.coach.tactics.ReplyEffect
import ch.lkmc.chessandcocoa.coach.teach.ExperiencePreferences
import ch.lkmc.chessandcocoa.coach.teach.Habit
import ch.lkmc.chessandcocoa.coach.teach.TeachingEvent
import ch.lkmc.chessandcocoa.coach.teach.TeachingPolicy
import ch.lkmc.chessandcocoa.engine.Score
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What a player reads after a move, from fixed engine lines: the whole way
 * from the board to the words. Most positions are from games between
 * beginners, with the lines Stockfish gave for them.
 */
class ExplanationTest {

    @Test
    fun theGuardThatLeftIsNamed() {
        val told = explain(
            "rn2kbnr/ppp2ppp/8/2q1pb2/8/2NPBN2/PPP2PPP/R2QKB1R b KQkq - 2 6",
            played = "Qc6 Nxe5 Qf6 Qf3 c6 Nc4", at = -406, best = "Qa5 d4 Nd7 a3 c6 dxe5 Nxe5", bestAt = -113,
        )
        told.reads(
            "Your queen was guarding your pawn on e5 until it moved. Nothing guards it, so I can take it with Nxe5. " +
                "Qa5 would let you recapture: if I play Nxe5, you could play Qxe5.",
            "Unguarded piece", Habit.ASK_WHAT_IT_GUARDS,
        )
        assertEquals(listOf("Qa5", "Nxe5", "Qxe5"), told.event.alternative?.sans)
    }

    @Test
    fun theBetterMoveIsNamedOnce() {
        // The note already says what Qa5 does about the loss. How much better it is adds nothing, except to someone who asked for numbers.
        val saved = explain(
            "rn2kbnr/ppp2ppp/8/2q1pb2/8/2NPBN2/PPP2PPP/R2QKB1R b KQkq - 2 6",
            played = "Qc6 Nxe5 Qf6 Qf3 c6 Nc4", at = -406, best = "Qa5 d4 Nd7 a3 c6 dxe5 Nxe5", bestAt = -113,
        )
        assertEquals(emptyList(), saved.event.expanded)
        val numbers = TeachingPolicy.select(saved.claims, ExperiencePreferences(showNumbers = true), "e", saved.game.ply, 1)!!
        assertTrue("by the engine's estimate" in numbers.expanded.single(), "${numbers.expanded}")

        // Here the note only says what went wrong, so the stronger move still needs a mention.
        val opened = explain(
            "rn2kbnr/pp3p1p/2p1bqp1/8/2B1p3/6Q1/PPP2PPP/RNB1K1NR w KQkq - 2 9",
            played = "b3 Qxa1 Ne2 Bxc4 Nbc3 Bxe2 Kxe2", at = -692, best = "Bb3 Qe7 Nc3 Nd7 Nge2 Ngf6", bestAt = -80,
        )
        assertTrue(opened.event.expanded.single().startsWith("Bb3 was much stronger."), "${opened.event.expanded}")
    }

    @Test
    fun onlyAPieceUnderThreatIsMovedOutOfDanger() {
        // The fork needs the king on g8. Before castling nothing threatened the queen.
        val castled = brief(
            "r1b1k2r/p2p1pp1/1pq4p/3NPP2/2B1Q3/4K3/PP4PP/n6R b kq - 0 18",
            played = "O-O Ne7+ Kh8 Nxc6 Bb7 f6 gxf6 Rxa1 Bxc6 Qg4 d5", at = -693, best = "Qc5+ Kf3 Nc2 Qxc2 Bb7 Qe4 b5 Bb3 O-O-O Rd1 Kb8 h3", bestAt = 312,
        )
        assertTrue(castled.endsWith("Moving your king to g8 made this possible. Qc5+ would have kept your queen safe."), castled)

        // Here it is the king that does better elsewhere, and it is in no danger either.
        val king = brief(
            "r3k1r1/pp3pPp/2p4Q/7P/3qb3/3B4/PPP3P1/2K1R3 b q - 1 18",
            played = "f5 Qe6+ Kd8 Qxg8+ Kc7 Qxh7 Kb6 g8=Q Rxg8 Qxg8 Bxd3 cxd3", at = -892, best = "O-O-O Bxe4", bestAt = 198,
        )
        assertTrue(king.endsWith("Your pawn was guarding e6 until it moved. O-O-O would have kept your king out of it."), king)
    }

    @Test
    fun theStrongerMoveGetsNoCreditForWhatThePlayedOneDidToo() {
        // Queen and rook both take the bishop and pin the pawn.
        val sameCapture = explain(
            "rn2k2r/ppp2ppp/5n2/3q4/4p3/3P3P/PPP1bPPK/RNBQR3 w kq - 0 12",
            played = "Rxe2 O-O", at = -2, best = "Qxe2 Nc6 dxe4 Qe6 f3 O-O-O", bestAt = 201,
        )
        assertTrue(sameCapture.event.brief.endsWith(" Qxe2 was clearly stronger."), sameCapture.event.brief)

        // Both squares bring the bishop out. Only one of them reaches e5.
        val sameBishop = explain(
            "2k1r2r/pp1n1Npp/8/1Bbp1b2/8/8/PP3PPP/R1B1R1K1 w - - 1 16",
            played = "Bd2 Rxe1+", at = 13, best = "Bf4 Rxe1+ Rxe1 Rf8 Nd6+ Bxd6", bestAt = 325,
        )
        // The rooks can come off after either move, so that trade explains nothing and stays out of the note.
        assertEquals("Bf4 was much stronger. It adds control of e5 in the center. You were winning, and now the game is about even.", sameBishop.event.brief)

        // Both take on a3. What is left of the difference, a look at a guarded pawn, threatens nothing.
        val sameSquare = explain(
            "rn1qk1nr/ppp2ppp/4p3/3p1b2/3P4/bQP5/PP2PPPP/R1B1KBNR w KQkq - 0 5",
            played = "bxa3 Nd7 Bf4 Ngf6 e3 O-O", at = -94, best = "Qxa3 Nd7 Bf4 Ngf6 e3 c5", bestAt = 30,
        )
        assertTrue(sameSquare.event.brief.endsWith(" Qxa3 was clearly stronger."), sameSquare.event.brief)
    }

    @Test
    fun aThreatOfCheckmateIsTheFirstThingToSayAboutAMove() {
        val bishop = explain(
            "r1bqkbnr/pppp1ppp/2n5/4p2Q/4P3/8/PPPP1PPP/RNB1KBNR w KQkq - 2 3",
            played = "a3 g6 Qd1 Nf6 Nc3 Bg7", at = -60, best = "Bc4 g6 Qf3 Nf6 Ne2 Bg7", bestAt = 20,
        )
        assertTrue(bishop.event.brief.endsWith(" Bc4 was stronger. It threatens checkmate on f7."), bishop.event.brief)

        // Both queen moves threaten it.
        val queen = explain(
            "r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/8/PPPP1PPP/RNBQK1NR w KQkq - 2 3",
            played = "Qf3 Nf6 Ne2 Bc5 d3 d6", at = -70, best = "Qh5 g6 Qf3 Nf6 Ne2 Bg7", bestAt = 20,
        )
        assertFalse("checkmate" in queen.event.brief, queen.event.brief)
    }

    @Test
    fun aCheckIsNotAReasonByItself() {
        val guards = explain(
            "r2q1k2/pp3r2/2pp4/7Q/1P3P1b/6N1/PB5P/1R2KB1R b K - 0 20",
            played = "Rxf4 Qh6+ Ke8 Qxf4 Bg5 Qe4+", at = -1006, best = "Qe7+ Kd1 Rh7 Qf5+ Rf7 Qg6", bestAt = -817,
        )
        assertEquals(listOf("Qe7+ was stronger. It defends your attacked rook on f7 and gives check."), guards.event.expanded)
        val bare = explain(
            "2k3r1/ppp2p1p/2n1bBp1/b1P1P3/5NqP/4K3/4B1P1/7R b - - 4 31",
            played = "g5 Bxg4 gxf4+ Kxf4 Bxg4 Kg3", at = 880, best = "Bd2+ Kxd2 Qxf4+ Kd1 Bb3+ Ke1", bestAt = 1304,
        )
        assertEquals(listOf("Bd2+ was stronger."), bare.event.expanded)

        // What a check does is take the choice away.
        val reply = explain(
            "rr6/2kbqp1p/p7/Bp2p1PP/2P1P3/3B4/8/3QKR2 b - - 0 31",
            played = "Kc6 Rf6+", at = 175, best = "Kb7 Qa1 Rc8 Qb2 Ra7 cxb5", bestAt = 282,
        )
        assertEquals(
            "I could answer Rf6+, and you would have to deal with the check first. Kb7 was stronger. After it, Rf6 wouldn’t have given check.",
            reply.event.brief,
        )
        assertEquals(Habit.EXPECT_THE_REPLY, reply.event.habit)
    }

    @Test
    fun aThreatThatWasMissedIsToldApartFromOneTheMoveMade() {
        explain(
            "rn1qk2r/pbp2pbp/1p1ppnp1/8/1P1P1P2/P1P1P1P1/7P/RNBQKBNR w KQkq - 1 8",
            played = "h4 Bxh1 Nf3 O-O Ra2 a5 b5 Bxf3 Qxf3", at = -902, best = "Nf3 Nbd7 Bg2 O-O O-O c5", bestAt = -113,
        ).reads(
            "Your rook on h1 was already in danger, and this move didn’t save it. Nothing guards it, so I can take it with Bxh1. " +
                "Nf3 would have blocked the line of my bishop.",
            "Unguarded piece", Habit.READ_THE_THREAT,
        )
        explain(
            "rn2kbnr/pp3p1p/2p1bqp1/8/2B1p3/6Q1/PPP2PPP/RNB1K1NR w KQkq - 2 9",
            played = "b3 Qxa1 Ne2 Bxc4 Nbc3 Bxe2 Kxe2", at = -692, best = "Bb3 Qe7 Nc3 Nd7 Nge2 Ngf6", bestAt = -80,
        ).reads(
            "Moving your pawn opened the line to your rook on a1. Nothing guards it, so I can take it with Qxa1.",
            "Unguarded piece", Habit.WATCH_THE_LINES,
        )
        explain(
            "4r1k1/5p1p/p2Bp1p1/3b4/2p5/5P1Q/r1P3PP/1R1R2K1 w - - 0 26",
            played = "Rb2 Rxb2 Be5 Rb5 Qh6 f6 Bxf6", at = 857, best = "Qh6 f6 Be7 e5 Bxf6 Kf7", bestAt = 1626,
        ).reads("Your rook isn’t safe on b2. Nothing guards it, so I can take it with Rxb2.", "Unguarded piece", Habit.CHECK_THE_SQUARE)
        explain(
            "3r3k/5ppp/8/3N4/8/8/4BPPP/3R2K1 w - - 0 1",
            played = "Bd3 Rxd5 Rc1 g6 Bf1 Rd7", at = 599, best = "Bf3 g5 Be2 f5 Bc4 f4", bestAt = 828,
        ).reads(
            "Your bishop now blocks the guard of your knight on d5. Nothing guards it, so I can take it with Rxd5. " +
                "Bf3 would let you recapture: if I play Rxd5, you could play Rxd5.",
            "Unguarded piece", Habit.KEEP_GUARDS_CONNECTED,
        )
    }

    @Test
    fun aTradeUnderWayAtTheEndOfTheLineIsNoLoss() {
        // The engine's line is weighed up to Qxc5, when Nxc5 is still to come.
        explain(
            "r1b2rk1/ppp3pp/2nb1q2/3p4/6n1/2P2N2/PP2BPPP/R1BQRNK1 b - - 3 13",
            played = "Bc5 Qxd5+ Be6 Qxc5 Rae8 Bg5 Qg6 Ng3 Nge5 Nxe5 Qxg5 Nd3 Qxc5 Nxc5 Bf7 Nce4", at = -739,
            best = "Be6 Bg5 Nxf2 Qc1 Bc5 Bxf6 Nh3+ Kh1 Nf2+", bestAt = 0,
        ).reads(
            "That lets me play Qxd5+: my queen attacks your king and your bishop on c5 at once. That wins me a bishop and a pawn. " +
                "Moving your bishop to c5 made this possible. Be6 would have guarded your pawn on d5.",
            "Fork", Habit.EXPECT_THE_REPLY,
        )
    }

    @Test
    fun aLossCountsEvenWhenTheBestLineGivesUpMaterialToo() {
        // Bb6 leaves the knight on a4 for an attack that is worth it.
        explain(
            "rnb1kb1r/3p1ppp/p1q1p3/4P3/Np4n1/4BN2/PPP1BPPP/R2QR1K1 w kq - 1 12",
            played = "Nb6 Nxe3 fxe3 Qxb6 Nd2 Nc6 Nc4 Qc5 a3 Rb8 axb4 Rxb4", at = -679,
            best = "Bb6 Qxa4 Nd4 Nxe5 b3 Qa3 Bh5 Nec6 Rxe6+ dxe6 Nxc6 Nxc6", bestAt = 22,
        ).reads(
            "That lets me play Nxe3: that takes the bishop guarding your knight on b6, which falls next. That wins me a bishop. " +
                "Moving your knight to b6 made this possible.",
            "Removing the guard", Habit.EXPECT_THE_REPLY,
        )
    }

    @Test
    fun aThreatOnlyStoodBeforeWhenItWorkedBefore() {
        // From a6 the queen would have taken back on d6.
        explain(
            "r4k2/pp1R1ppp/q3p3/8/8/5PQP/P1P2P2/6K1 b - - 2 24",
            played = "Qxa2 Qd6+ Kg8 Rd8+ Rxd8 Qxd8#", at = null, mateIn = -3, best = "Kg8 Qc7 Rf8 Rd8 g6 Rxf8+", bestAt = 0,
            passed = "Qd6+ Qxd6 Rxd6 Rc8 Rd7 Rxc2",
        ).reads(
            "That allows a forced checkmate in 3: Qd6+ Kg8 Rd8+ Rxd8 Qxd8#. At the end your king is shut in on the back rank by its own pieces. " +
                "Your queen was guarding d6 until it moved. Kg8 would have kept d6 guarded.",
            "Back-rank mate", Habit.ASK_WHAT_IT_GUARDS,
        )
        // From e8 the king could have gone to d7, where it guards the rook.
        assertEquals(
            "That lets me play Rh8+: your king has to move, and my rook takes the rook behind it on c8. That wins me a rook for a bishop. " +
                "Moving your king to f8 made this possible.",
            brief(
                "2r1k3/7R/p1n1p1p1/4Bp2/B3p2P/6P1/1P3PK1/2r5 b - - 0 36",
                played = "Kf8 Rh8+ Ke7 Rxc8 Nxe5 Rxc1 Nd3 Rc7+ Kf6 Ra7 f4 gxf4", at = -732, best = "Ra1 Rh8+ Kf7 Rh7+", bestAt = 0,
                passed = "Rh8+ Kd7 Rh7+ Ke8",
            ),
        )
    }

    @Test
    fun aThreatThatAlreadyStoodIsNotBlamedOnTheMove() {
        // On f8 the rook was one of the knight's targets as well.
        val told = explain(
            "1r3rk1/pp2q1p1/1np4p/3pN3/3P1R2/2PB2P1/PPQ2PK1/8 b - - 2 26",
            played = "Rxf4 Bh7+ Kh8 Ng6+ Kxh7 Nxe7+ Re4 f3 Re8 fxe4 Rxe7 exd5+", at = -581, best = "g5 Ng6 Qe6 Nxf8 Rxf8 Bh7+", bestAt = -62,
            passed = "Bh7+ Kh8 Ng6+ Kxh7 Nxf8+ Kg8 Qh7#",
        )
        told.reads(
            "You took a rook, but that still lets me play Bh7+ Kh8 and then Ng6+: my knight attacks your king, your queen on e7 and your rook on f4 at once. " +
                "That wins me a queen for a knight and a bishop. I was already threatening this.",
            "Fork", Habit.READ_THE_THREAT,
        )
        // The line after a pass is the evidence for it.
        val claim = told.claims.filterIsInstance<Claim.AllowsTactic>().single()
        assertFalse(ClaimVerifier.verify(claim.copy(reason = claim.reason.copy(threat = emptyList())), told.game))

        // The knight on d6 hit the bishop on b7 as well.
        explain(
            "8/1bP5/1p1N4/6p1/1P1K1k2/P4p2/8/8 b - - 2 51",
            played = "Bc8 Nxc8 f2 Nxb6 f1=Q Nd5+", at = -504, best = "f2 Nxb7 f1=Q Nc5 bxc5+ Kxc5", bestAt = 531,
        ).reads(
            "Your bishop was already in danger, and it isn’t safe on c8 either. Nothing guards it, so I can take it with Nxc8.",
            "Unguarded piece", Habit.READ_THE_THREAT,
        )
    }

    @Test
    fun aPieceThatShieldedTheKingIsMissed() {
        assertEquals(
            "That allows a forced checkmate in 2: Re1+ Kh2 Qh5#. Your pawn was standing in the way until it moved. " +
                "Rxg6 would have taken my queen first.",
            brief(
                "8/1Q4pk/pR4q1/4r1b1/P4p1P/8/1P3PP1/6K1 w - - 0 36",
                played = "hxg5 Re1+ Kh2 Qh5#", at = null, mateIn = -2, best = "Rxg6 Kxg6 hxg5 Re1+ Kh2 Re5", bestAt = 904,
            ),
        )
        // From e8 the rook closed the line to the king. On g8 it still looks at d8, until it is taken.
        assertEquals(
            "That allows a forced checkmate in 2: Qxg8+ Kxg8 d8=Q#. Your rook was standing in the way until it moved.",
            brief(
                "4r2k/3PP3/4Q1K1/2p2p2/3b1P1q/7P/P5P1/8 b - - 0 41",
                played = "Rg8+ Qxg8+ Kxg8 d8=Q#", at = null, mateIn = -2, best = "Qh7+ Kg5 Rg8+ Qxg8+ Qxg8+ Kxf5", bestAt = 700,
            ),
        )
        // The king was no shield on g1.
        assertEquals(
            "That allows a forced checkmate in 2: Bc4+ Re2 Qh1#. At the end your king is shut in on the back rank by its own pieces.",
            brief(
                "8/pQ4pp/4b1k1/7r/3P3q/2P1B3/P1P2PP1/R3R1K1 w - - 1 24",
                played = "Kf1 Bc4+ Re2 Qh1#", at = null, mateIn = -2, best = "f3 Qh2+ Kf2 Qh4+ Ke2 Qg3", bestAt = 872,
            ),
        )
    }

    @Test
    fun aCaptureThatWasTooExpensiveNamesTheTrade() {
        explain(
            "rnbqk1nr/p1ppppbp/1p4p1/8/7P/5R2/PPPPPPP1/RNBQKBN1 w Qkq - 0 4",
            played = "Rxf7 Kxf7 e4 Ke8 d4 c5 h5", at = -553, best = "d4 Nf6 g3 O-O Bg2 d5", bestAt = -116,
        ).reads("The pawn you took on f7 was guarded. I recapture with Kxf7 and win a rook for a pawn.", "Bad trade", Habit.COUNT_THE_TRADE)
    }

    @Test
    fun anOpponentsTacticIsNamedShownAndExplained() {
        val fork = explain(
            "r2q1k2/pp3r2/2pp4/7Q/1P3P1b/6N1/PB5P/1R2KB1R b K - 0 20",
            played = "Rxf4 Qh6+ Ke8 Qxf4 Bg5 Qe4+ Qe7", at = -1006, best = "Qe7+ Kd1 Rh7 Qf5+ Rf7 Qg6", bestAt = -817,
        )
        fork.reads(
            "You took a pawn, but that lets me play Qh6+: my queen attacks your king and your rook on f4 at once. " +
                "That wins me a rook for a pawn. Moving your rook to f4 made this possible.",
            "Fork", Habit.EXPECT_THE_REPLY,
        )
        assertEquals(
            setOf("h5" to SquareRole.ATTACKER, "h6" to SquareRole.THREAT, "f8" to SquareRole.TARGET, "f4" to SquareRole.TARGET),
            fork.event.marks.map { it.square.name to it.role }.toSet(),
        )

        explain(
            "rnbqkr2/1p4pp/2p1p2n/p2pP1b1/3P1NP1/1BP2Q2/PP3P1K/RNB2R2 w q - 5 17",
            played = "Kg3 Bxf4+ Bxf4 g5 Rh1 Rxf4 Nd2 Rxf3+ Nxf3", at = -402, best = "Qg3 b6 Bc2 Bh4 Qh3 Ra7", bestAt = 61,
            passed = "Bxf4+ Bxf4 g5 Qh3 Nxg4+ Qxg4 Rxf4 Qh5+",
        ).reads(
            "That lets me play Bxf4+ Bxf4 and then g5: your bishop on f4 is pinned to your queen by my rook on f8 and can’t get away. That wins me a knight.",
            "Pin", Habit.EXPECT_THE_REPLY,
        )
        explain(
            "r3kb1r/pp4pp/2P2p1n/8/Q7/P2q1N2/3P1PPP/Bb2KB1R b kq - 2 14",
            played = "Bc2 cxb7+ Bxa4 bxa8=Q+ Kf7 Bxd3", at = -232, best = "Qe4+ Qxe4+ Bxe4 cxb7 Bxb7 Bb5+", bestAt = 638,
        ).reads(
            // The pawn on b7 only pays for the one that replaces the queen.
            "That lets me play cxb7+: moving the pawn uncovers a check from my queen on a4, and your rook on a8 falls next. That wins me a rook.",
            "Discovered attack", Habit.EXPECT_THE_REPLY,
        )
        explain(
            "3k4/2p2p2/B7/7p/3P4/1p1P1P2/2b4P/4K3 w - - 0 34",
            played = "Bc4 b2 Ba2 b1=Q+ Bxb1 Bxb1 Kf2 Ke7", at = -581, best = "Kd2 h4 f4 Kd7 Bb7 c6", bestAt = -3,
        ).reads(
            "That lets me play b2 Ba2 and then b1=Q+: my pawn becomes a queen, and even if you take it I win a bishop for a pawn.",
            "Promotion", Habit.EXPECT_THE_REPLY,
        )
    }

    @Test
    fun aPieceForAPawnIsReasonEnoughForABigLoss() {
        // The engine sees more than eight pawns, and a knight for a pawn is how it starts.
        val told = explain(
            "3r1rk1/p4p1p/1p4pq/2pp4/8/2N3R1/PPP2Q1P/3K2R1 w - - 0 29",
            played = "Re3 d4 Rd3 dxc3 bxc3 Qg7 Kd2 Rxd3+ cxd3 Qh6+ Kc2 Re8", at = -613,
            best = "Rg5 f6 Rf5 Rfe8 Rxf6 d4 Nb1 c4 Qf4 Qxf4 Rxf4 Re3", bestAt = 229,
        )
        told.reads(
            "That lets me play d4: my pawn attacks your rook on e3 and your knight on c3 at once. That wins me a knight for a pawn. " +
                "Moving your rook to e3 made this possible. Rg5 would have kept your rook safe.",
            "Fork", Habit.EXPECT_THE_REPLY,
        )
    }

    @Test
    fun havingToTakeBackIsNoFreeMove() {
        // The bishop pins the knight on c6 until it has to take back on e2.
        val told = explain(
            "r3k2r/pb3ppp/2n1p3/bBp4q/8/2P2N2/PP2QPPP/R1B2RK1 w kq - 5 14",
            played = "Ne5 Qxe2 Bxe2 Nxe5 Bf4 Bc7 Rad1 Ke7 Rd2 Rhd8 Rfd1 f6", at = -544,
            best = "Qe4 Rc8 Ne5 Qf5 Qxf5 exf5 Bf4 O-O Nd7 Rfe8 Nxc5 Ba8", bestAt = 403,
        )
        assertTrue(told.event.brief.startsWith("That lets me win a knight: Qxe2 Bxe2 Nxe5."), told.event.brief)
    }

    @Test
    fun aNewQueenIsPartOfWhatIsWon() {
        val told = explain(
            "8/5P1R/2p2r2/2kp4/8/3K4/8/8 b - - 6 66",
            played = "Kd6 Rh6 Rxh6 f8=Q+ Kc7 Qxh6 d4 Qg7+ Kc8 Qg8+ Kc7 Qf7+", at = -678, best = "Rf5 Ke3 Kb5 Kd3 Ka4 Rh4+ Ka5 Rh7 Kb5 Rg7", bestAt = 72,
        )
        assertTrue(
            told.event.brief.startsWith("That lets me play Rh6 Rxh6 and then f8=Q+: my queen attacks your king and your rook on h6 at once. That wins me a new queen for a pawn."),
            told.event.brief,
        )
    }

    @Test
    fun aPromotionThatOnlyOneMoveSurvivesIsStillTheReason() {
        // After Nf5 the pawn promotes too, but the new queen has to give itself up to stop the mate.
        val told = explain(
            "8/Pb2rp1k/1R1n3p/6pK/8/5P2/2P3PP/8 b - - 0 33",
            played = "Nc8 Rxb7 Rxb7 a8=Q Rb4 g3 Ne7 Qf8 Ng8 Qxf7+ Kh8 Qc7", at = -574,
            best = "Nf5 Rxb7 Rxb7 a8=Q Rb4 Qe4 Rxe4 fxe4 Ne3 h4 gxh4 Kxh4", bestAt = 611,
        )
        assertTrue(told.event.brief.startsWith("That lets me play Rxb7 Rxb7 and then a8=Q: my pawn gets through and becomes a queen."), told.event.brief)
    }

    @Test
    fun aPawnThatCannotBeCaughtIsNamed() {
        val short = explain(
            "8/7K/8/p4k1P/1pp5/8/PP6/8 w - - 0 39",
            played = "Kg7 c3 Kf8 c2 Ke8 c1=Q Kd8 Kg5 b3 Qc3", at = -890,
            best = "h6 c3 bxc3 bxc3 Kg8 c2 h7 c1=Q h8=Q Qc4+ Kh7 Qh4+", bestAt = -21,
        )
        assertEquals("That lets my pawn on c4 promote: c3 Kf8 c2 Ke8 c1=Q.", short.event.brief)
        assertEquals("Promotion", short.event.idea?.name)

        val long = explain(
            "8/5p2/8/8/8/1K2k3/1P6/8 w - - 1 42",
            played = "Kc4 f5 Kd5 f4 Kc4 f3 Kc5 f2 b4 f1=Q b5 Qf8+", at = -644, best = "Kc2 f5 b4 f4 Kd1 f3 Ke1 Kd4 Kf1 f2 Kxf2 Kc4", bestAt = 0,
        )
        assertEquals("That lets my pawn on f7 promote in 5 moves, starting with f5.", long.event.brief)

        // Here it promotes after the best move too. What a5 costs is a move in the race.
        val race = explain(
            "8/pp6/8/8/4P3/1k1K4/8/8 b - - 0 48",
            played = "a5 e5 a4 e6 Kb4 e7 a3 e8=Q a2 Qe1+", at = -655, best = "Kb4 Kd4 a5 e5 a4 e6 a3 e7 a2 e8=Q a1=Q+ Kd5", bestAt = 556,
        )
        assertTrue(race.claims.none { it is Claim.AllowsTactic }, race.event.brief)
    }

    @Test
    fun aRecaptureIsToldForItselfWhileMoreIsAtStake() {
        // After Kxh7 White can still take on c6 or d7, so the line has not settled yet.
        val told = explain(
            "r1b1r1k1/ppqn1ppp/2nbp3/3pN3/3P1B2/2PB1N1P/PP3PP1/R2Q1RK1 w - - 5 13",
            played = "Bxh7+ Kxh7 Qd3+ Kg8 Ng5 f5 Qf3 Bxe5", at = -312, best = "Ng5 f5 Qh5 Nf6 Qe2 Re7 Ngf3 Bd7", bestAt = 105,
        )
        assertTrue(told.event.brief.startsWith("The pawn you took on h7 was guarded. I recapture with Kxh7 and win a bishop for a pawn."), told.event.brief)
    }

    @Test
    fun aPieceThatComesBackIsNotTheReason() {
        // Both queens hang. Black gives one up and takes the other, but the clean capture was there at once.
        explain(
            "1nb1rk2/p2p1ppQ/1p3n2/6B1/1P1P4/2P5/P3BP1b/R3KN1q b Q - 0 17",
            played = "Qxf1+ Kxf1 Nxh7 Bd2 d5 f4 Nf6 Bd3", at = 825, best = "Nxh7 Be3 Rxe3 fxe3 Bc7 a3", bestAt = 1103,
        ).reads("You could have won a queen with Nxh7: nothing was guarding it.", "Unguarded piece", Habit.FIND_LOOSE_PIECES)
        // The queen on d4 is bait: it draws the other one away from a8, where the pawn promotes.
        explain(
            "8/P6p/1Q6/5p1k/3nq3/1P6/5RPP/6K1 w - - 1 37",
            played = "Qxd4 Qxd4 a8=Q f4 Qe8+ Kh6", at = 893, best = "Qa6 Qa8 Qa1 Ne6 Rxf5+ Ng5", bestAt = 1042, quiet = true,
        )
        // A pawn in return is no compensation for a knight.
        val told = explain(
            "6k1/1b3rb1/6Q1/1p2p2n/7B/2P1P3/1q1NKPP1/7R b - - 4 32",
            played = "Bd5 Rb1 Qxc3 Qxh5", at = 68, best = "Qa2 f3 e4 fxe4 b4 c4", bestAt = 231,
        )
        assertTrue(told.event.brief.startsWith("Your knight on h5 was already in danger, and this move didn’t save it."), told.event.brief)
    }

    @Test
    fun takingAPawnBesideItsSquareNeedsTheNameOfTheRule() {
        val told = explain(
            "5r2/7k/8/5pR1/4p1p1/4P1P1/5P1K/8 w - - 8 56",
            played = "f4 exf3 Rh5+ Kg6 Rh4 Rc8", at = -542, best = "Rh5+ Kg6 Rh4 Re8 Kg2 Kg5", bestAt = 0,
        )
        assertTrue(told.event.brief.startsWith("Your pawn isn’t safe on f4. I can take it en passant with exf3, and nothing can recapture."), told.event.brief)
    }

    @Test
    fun aPieceThatStepsIntoATrapHasNowhereToGo() {
        explain(
            "r1b1kbr1/ppp1qNpp/5n2/n2Pp3/2B5/3P4/PPP2PPP/RNBQK2R w KQq - 1 8",
            played = "Bg5 Nxc4 dxc4 Qxf7 Qe2 Bf5 Nc3", at = -438, best = "Ng5 Nxc4 dxc4 h6 Nf3 Bg4", bestAt = 133,
        ).reads(
            "That lets me play Nxc4: your knight on f7 is attacked and has no safe square. That wins me a bishop. " +
                "Your bishop now stands on g5, a square your knight needed. Ng5 would have kept your knight safe.",
            "Trapped piece", Habit.KEEP_AN_ESCAPE,
        )
        // The bishop on a5 is lost from b4 on, even though the capture comes later.
        explain(
            "rn1qk1n1/p5p1/1pp2pNr/b2p3p/3P1Qb1/2PBP3/PP1B1PPP/R3K1NR b KQq - 3 11",
            played = "Qd7 h3 Be6 b4 Bf7 Qg3 c5 bxa5 Nc6 Bc2 c4 Nh4", at = -748, best = "b5 Qg3 Bc7 f4 Qd7 Ne2", bestAt = -219,
            passed = "h3 Be6 b4 Bf7 Qg3 c5 bxa5 c4 Bc2",
        ).reads(
            "That still lets me play h3 Be6 and then b4: your bishop on a5 is attacked and has no safe square. That wins me a bishop. " +
                "I was already threatening this.",
            "Trapped piece", Habit.READ_THE_THREAT,
        )
    }

    @Test
    fun aMateNamesWhatAllowedItAndWhatStoppedIt() {
        explain(
            "3r2k1/2p2ppp/2N1pn2/3b4/3P4/8/r2N1PPP/1RR3K1 b - - 1 23",
            played = "Rd6 Rb8+ Rd8 Rxd8+ Ne8 Rxe8#", at = null, mateIn = -3, best = "Bxc6 Nc4 Be4 Rb3 h5 f3", bestAt = 712,
        ).reads(
            "That allows a forced checkmate in 3: Rb8+ Rd8 Rxd8+ Ne8 Rxe8#. Your king is shut in on the back rank by its own pieces. " +
                "Your rook was guarding b8 until it moved. Bxc6 would have kept b8 guarded.",
            "Back-rank mate", Habit.ASK_WHAT_IT_GUARDS,
        )
        explain(
            "3r2k1/5ppp/8/R7/8/8/P4PPP/6K1 w - - 0 1",
            played = "a3 Rd1#", at = null, mateIn = -1, best = "h3 Rd1+ Kh2 Rd2 Ra7 h6", bestAt = 150,
        ).reads(
            "That still allows checkmate: Rd1#. Your king is shut in on the back rank by its own pieces. " +
                "I was already threatening this. h3 would have given your king a way out.",
            "Back-rank mate", Habit.READ_THE_THREAT,
        )
    }

    @Test
    fun aMateThatNothingStopsIsNotBlamedOnTheMove() {
        val told = explain(
            "8/4Qk1p/4pPp1/8/2P5/5P2/2P3PP/2N3K1 b - - 2 31",
            played = "Kg8 Qg7#", at = null, mateIn = -1, best = "Kg8 Qg7#", bestAt = null, bestMateIn = -1,
        )
        assertEquals("I have checkmate next with Qg7#. No move here would have prevented a checkmate.", told.event.brief)
        assertNull(told.event.habit)
    }

    @Test
    fun aMissedChanceSaysHowItWouldHaveWorked() {
        explain(
            "r2qk2r/ppp1bppp/2np1n2/8/4N1b1/4PQ2/PPP2PPP/R1B1KBNR w KQkq - 2 8",
            played = "Qf4 h5 Nxf6+ Bxf6 Nf3 Qe7", at = -86, best = "Nxf6+ Bxf6 Qxg4 d5 Bd3 Ne5 Qd1", bestAt = 745,
        ).reads(
            "You had Nxf6+: that takes the knight guarding my bishop on g4, which falls next. That wins you a bishop.",
            "Removing the guard", Habit.LOOK_AT_FORCING_MOVES,
        )
        val mate = explain(
            "4k3/1p2P2N/p3R1p1/1p3p2/2q4P/P7/6P1/7K w - - 2 33",
            played = "Rxg6 Qxh4+ Kg1 Qxh7 Rf6 Kxe7", at = -868, best = "Nf6+ Kf7 e8=Q+ Kg7 Qe7+ Kh6 Qf8#", bestAt = null, bestMateIn = 4,
            passed = "Qxh4+ Kg1 Qxh7 a4 bxa4 Re3",
        )
        // A knight that falls at once comes before a checkmate four moves away.
        mate.reads(
            "You took a pawn, but that still lets me play Qxh4+: my queen attacks your king and your knight on h7 at once. That wins me a knight. " +
                "I was already threatening this. Nf6+ would have moved your knight out of danger.",
            "Fork", Habit.READ_THE_THREAT,
        )
        assertEquals(listOf("You had checkmate in 4, starting with Nf6+."), mate.event.expanded)
    }

    @Test
    fun aForgottenRecaptureNamesThePieceThatWasThere() {
        val told = explain(
            "2rqk2r/3n1ppp/4b3/8/pPb1QB2/P1Np1P2/6PP/RN1K1B1R w k - 0 24",
            played = "O-O Qxd3 Qf6 Qd2 h6 Be2", at = -456, best = "Rxc4 Be3 Rc8 Ne4 O-O Nbd2", bestAt = 847, opponentPlayed = "Qxc4",
        )
        assertEquals("You could have recaptured: Rxc4 takes my queen on c4.", told.event.brief)
        assertNull(told.event.idea?.name, "taking back has no name of its own")

        // The knight that takes back uncovers the rook in the corner.
        explain(
            "r1bqr1k1/pp2ppbp/6p1/2nb2N1/8/1PNQP1P1/P4PBP/R4RK1 w - - 0 16",
            played = "Ne6 Qxd8 Rxd8 Rac1", at = 37, best = "Qxd5 Nxd5 Bxa1 Rxa1 Rb8 b4", bestAt = 413, opponentPlayed = "Qxd5",
        ).reads(
            "You could have recaptured with Qxd5: my knight on c3 can recapture, but then it stops shielding my rook on a1 from your bishop on g7. " +
                "That wins you a rook for a bishop.",
            "Deflection", Habit.LOOK_AT_FORCING_MOVES,
        )
    }

    @Test
    fun aCheckThatWinsTimeSaysSo() {
        // The queen on d7 has safe squares, only no time to go there.
        explain(
            "2r5/3Q1p1k/4b1p1/p6p/8/P4B2/1P2nPPP/2R3K1 w - - 1 29",
            played = "Kf1 Rxc1+ Kxe2 Bxd7 Ke3 Rc8 Be4 Kh6", at = -715, best = "Bxe2 Rxc1+ Qd1 Rxd1+ Bxd1 Kg7", bestAt = 378,
        ).reads(
            "That lets me play Rxc1+: you have to deal with the check, and then I take your queen on d7. That wins me a queen and a rook for a knight.",
            "Double threat", Habit.EXPECT_THE_REPLY,
        )

        // The check that comes first hits the rook as well, which says more than the one that follows.
        explain(
            "4k2r/2pn2qp/rp4p1/3B1p2/8/P4N2/3P1PPP/R2Q1RK1 b k - 0 21",
            played = "Nf6 Qe2+ Qe7 Bc6+ Kf7 Qxa6 Rf8 Rfe1", at = -433, best = "Ra5 Re1+ Kd8 Be6 Nc5 Ne5", bestAt = -272,
            passed = "Qe2+ Qe7 Qxa6 Kf8 Qc8+ Kg7 Qxc7 h5",
        ).reads(
            "That still lets me play Qe2+: my queen attacks your king and your rook on a6 at once. That wins me a rook. I was already threatening this. " +
                "Ra5 would have moved your rook out of danger.",
            "Fork", Habit.READ_THE_THREAT,
        )
    }

    @Test
    fun aLineCountsAsOpenOnlyWhenNothingElseStandsOnIt() {
        // The knight leaves the e-file, but the queen on e2 still closes it.
        assertEquals(
            "That lets me play Nxf3+: your queen on e2 can recapture, but then it stops shielding your rook on e1 from my rook on e8. " +
                "That wins me a rook and a pawn for a knight. Moving your rook to e1 made this possible. Rd1 would have kept your rook safe.",
            brief(
                "4r1k1/p5pp/3b4/3Nnp2/5B1q/5P2/PP2QP1P/R5K1 w - - 4 23",
                played = "Re1 Nxf3+ Qxf3 Rxe1+ Kg2 Bxf4", at = -647, best = "Rd1 Qh5 Kg2 Bb8 Re1 h6", bestAt = 144,
            ),
        )
        // The queen is the piece that steps into the check from b7, and falls there.
        assertEquals(
            "You took a knight, but that still lets me play e3+: moving the pawn uncovers a check from my bishop on b7, and your queen on f2 falls next. " +
                "That wins me a queen for a bishop and a knight. I was already threatening this. Qe3 would have moved your queen out of danger.",
            brief(
                "4r1k1/1b3ppp/8/1p2n3/3Bp3/P1P3PP/2P2Q2/7K w - - 0 31",
                played = "Bxe5 e3+ Qg2 Bxg2+ Kxg2 Rxe5", at = -890, best = "Qe3 f6 Bxe5 Rxe5 c4 bxc4", bestAt = 21,
                passed = "e3+ Kg1 exf2+ Kxf2 Nf3 Be3 Bd5 Kg2",
            ),
        )
    }

    @Test
    fun everyGuardIsCounted() {
        // The knight on e5 guards the bishop on d3, and so does the queen that takes back.
        assertEquals(
            "You took a pawn, but that lets me play Bxe5: your queen on e2 can recapture, but then it no longer guards your bishop on d3. " +
                "That wins me a knight for a pawn. Your pawn was standing in the way until it moved. Be4 would have kept your bishop safe.",
            brief(
                "r2q1rk1/pb3p1p/1p2pbp1/2p1N3/3P4/2PB4/PP2QPPP/R4RK1 w - - 0 14",
                played = "dxc5 Bxe5 Qxe5 Qxd3 cxb6 axb6", at = -628, best = "Be4 Bxe5 dxe5 Bxe4 Qxe4 Qd2", bestAt = -40,
            ),
        )
        // Two against two on d2 and on g3. The trades still pay, because a queen has to take back.
        assertEquals(
            "Your knight was guarding your knight on d2 until it moved. I can take it with Bxd2+, and the trades on d2 end in my favor. " +
                "Rxc3 would have taken my bishop first.",
            brief(
                "rnbqk2r/2p2p2/1pP1p2p/pP1p4/3Pn1p1/P1b1PNB1/3N1PPP/2RQKB1R w Kkq - 0 14",
                played = "Ne5 Bxd2+ Qxd2 Nxd2 Kxd2 Qe7", at = -302, best = "Rxc3 Nxc3 Qc2 Nxb5 Bxb5 gxf3", bestAt = 183,
            ),
        )
        val missed = explain(
            "r1b1r1k1/1p3pp1/p6p/2pp4/P6q/3P2RP/BPP1n1PK/R1B1Q3 b - - 1 19",
            played = "Bxh3 Rxg7+ Kxg7 Qxh4 Nxc1 Rxc1", at = -794, best = "Qxg3+ Qxg3 Nxg3 Kxg3 Be6 a5", bestAt = 624,
        )
        assertEquals(listOf("You could have won a rook for a knight: Qxg3+ Qxg3 Nxg3 Kxg3."), missed.event.expanded)
        // The knight on c3 cannot recapture on e2 through the check from g6.
        // White takes the checking queen instead, so the lasting gain is on f1.
        assertEquals(
            "That lets me play Bxe2+: moving the bishop uncovers a check from my queen on g6, and your rook on f1 falls next. " +
                "That wins me a rook for a bishop. Your knight was standing in the way until it moved. Rh1 would have kept your rook safe.",
            brief(
                "r3kb1r/1pp2pp1/p1p3qp/4p3/4P1b1/2NP1N2/PPP1QPK1/R1B2R2 w kq - 4 13",
                played = "Nh4 Bxe2+ Nxg6 Bxf1+ Kxf1 fxg6", at = -625, best = "Rh1 Bd7+", bestAt = 158,
            ),
        )
        // On g2 the queen still looks at h3.
        assertEquals(
            "That lets me play Rxh3+ Kg1 and then Qd4+: my queen attacks your king and your rook on a1 at once. That wins me a rook and a pawn. " +
                "On g2 your queen is pinned to your king, so it no longer guards your pawn on h3. Kg1 would have kept your pawn on h3 guarded.",
            brief(
                "8/1p3p1k/2p3pp/P2q4/6Q1/3r3P/8/R4R1K w - - 4 44",
                played = "Qg2 Rxh3+ Kg1 Qd4+ Rf2 Qxa1+", at = -694, best = "Kg1 f5", bestAt = 281,
            ),
        )
        // The bishop itself guards f3 now, so it takes nothing away from the knight there.
        assertEquals(
            "That lets me play Nxf3+: moving the knight opens the line from my queen on f6 to your bishop on b2. That wins me a bishop. " +
                "Nd4 would have blocked the line of my queen.",
            brief(
                "r1b1k1nr/1ppp1ppp/p2b1q2/4n3/8/1P2PN2/PBP2PPP/RN1QKB1R w KQkq - 0 7",
                played = "Be2 Nxf3+ Bxf3 Qxb2 Nd2 Qe5", at = -773, best = "Nd4 Bb4+ c3 Bc5 c4 d5", bestAt = 69,
            ),
        )
    }

    @Test
    fun aBlockedSquareIsOneTheKingCouldHaveUsed() {
        assertEquals(
            "That allows a forced checkmate in 2: Qh8+ Kf7 Qe8#. Your pawn now stands on f6, a square your king needed.",
            brief(
                "5k2/1b3ppQ/p2q3p/2p5/P7/5NPP/4RP1K/3r4 b - - 3 29",
                played = "f6 Qh8+ Kf7 Qe8#", at = null, mateIn = -2, best = "Rh1+ Kg2 Bxf3+ Kxf3 Qc6+ Qe4", bestAt = 31,
            ),
        )
        // The rook has left g8. It is nowhere near the king on g8 when the mate comes.
        assertEquals(
            "That allows a forced checkmate in 2: Qxh6+ Kg8 Qxg7#.",
            brief(
                "6rk/6p1/1p5p/3p4/2q5/P1B4P/1P4P1/2Q4K b - - 0 36",
                played = "Re8 Qxh6+ Kg8 Qxg7#", at = null, mateIn = -2, best = "d4 Qf4 Rd8 Bd2 Qd5 Qf2", bestAt = 583,
            ),
        )
        // A king does not stand in its own way, and it is shut in only once the rook has been drawn to g1.
        assertEquals(
            "That allows a forced checkmate in 3: Nh3+ Kh1 Qg1+ Rxg1 Nf2#. At the end your own pieces take every square around your king. " +
                "Rxf2 would have taken my knight first.",
            brief(
                "r5k1/1p2b3/3p3p/PB1Ppb2/Q7/4q1N1/5nPP/R4R1K w - - 3 29",
                played = "Kg1 Nh3+ Kh1 Qg1+ Rxg1 Nf2#", at = null, mateIn = -3, best = "Rxf2 Qxf2 Rf1 Qxf1+ Bxf1 Bg6", bestAt = 814,
            ),
        )
    }

    @Test
    fun aBetterMoveIsCreditedWithWhatItReallyDoes() {
        // The queen that forks from d4 gets there by a trade. No line of the knight's is involved.
        val fork = explain(
            "r4r2/ppB2ppk/2n4p/2q5/8/P1PP1RQ1/2P3PP/R5K1 w - - 1 17",
            played = "d4 Nxd4 cxd4 Qxd4+ Re3 Qxa1+", at = -683, best = "Qf2 Qxc3 Rf1 Qxa3 d4 Qe7", bestAt = -12,
        )
        assertFalse("blocked the line" in fork.event.brief, fork.event.brief)
        // The bishop on d6 already closes the sixth rank as long as it stays.
        val shielded = explain(
            "3r2k1/5pp1/p1Qb1q1p/1pn5/3R4/1P3NP1/P4PBP/6K1 b - - 0 22",
            played = "Bf8 Qxf6 gxf6 Rxd8 b4 Nh4", at = -798, best = "Qe6 Nd2 Qd7 Qxd7 Rxd7 Bh3", bestAt = -9,
        )
        assertFalse("blocked the line" in shielded.event.brief, shielded.event.brief)
        // A king that steps aside is no shield.
        assertEquals(
            "That allows a forced checkmate in 2: Rxf4+ Kh5 Qh3#.",
            brief(
                "7k/8/p1p3Qp/4P3/5P2/1P3rNK/P6P/5q2 w - - 1 48",
                played = "Kg4 Rxf4+ Kh5 Qh3#", at = null, mateIn = -2, best = "Kh4 Rxf4+ Qg4 Qf3 h3 Qf2", bestAt = -887,
            ),
        )
        assertEquals(
            "That allows a forced checkmate in 3: Qb1+ Bc1 Qxc1+ Rd1 Qxd1#. Your king is shut in on the back rank by its own pieces. " +
                "Your rook was guarding b1 until it moved. Re1 would have kept b1 guarded.",
            brief(
                "1q1r4/2p1kppp/2Q1pn2/2P5/5B2/8/P1P2PPP/3R2K1 w - - 1 22",
                played = "Rxd8 Qb1+ Bc1 Qxc1+ Rd1 Qxd1#", at = null, mateIn = -3, best = "Re1 Nd5 Bg5+ Nf6 h3 h6", bestAt = 114,
            ),
        )
        // The bishop that comes to guard e8 is the one that stood there.
        assertEquals(
            "That still allows a forced checkmate in 3: Rxe8+ Rxe8 Qf7+ Kxh8 Qxe8#. At the end your king is shut in on the back rank by its own pieces. " +
                "I was already threatening this. Bd7 would have guarded e8.",
            brief(
                "r3b1kN/p5pp/2n1R3/q2pP3/8/5Q2/P2bB1PP/2B2K2 b - - 0 24",
                played = "Bxc1 Rxe8+ Rxe8 Qf7+ Kxh8 Qxe8#", at = null, mateIn = -3, best = "Bd7 Qf7+ Kxh8 Rf6 Qd8 Rxc6", bestAt = 361,
                passed = "Rxe8+ Rxe8 Qf7+ Kxh8 Qxe8#",
            ),
        )
        // The pawn on e3 stood between the bishop and c1. Nothing guarded that square before.
        assertEquals(
            "That still allows checkmate: Qc1#. I was already threatening this. After e4 your bishop would have guarded c1.",
            brief(
                "r5k1/ppp1p1b1/1n2P3/3p2B1/6Q1/2PBPP2/Pq5r/RN2K1R1 w Q - 0 21",
                played = "Bh4 Qc1#", at = null, mateIn = -1, best = "e4 Kh8 Bd2 Bf6 Qf4 Rh4", bestAt = 228,
            ),
        )
        // What matters is the last move of the line, not only the first.
        assertEquals(
            "That still allows a forced checkmate in 2: Ne2+ Nxe2 Qxh2#. I was already threatening this. Qg3 would have blocked the line of my queen.",
            brief(
                "3r1rk1/ppq2ppp/8/5N2/4Pnn1/2N1Q3/PPP2PPP/3R1RK1 w - - 5 18",
                played = "Qf3 Ne2+ Nxe2 Qxh2#", at = null, mateIn = -2, best = "Qg3 h5 h3 Qxc3 Qxf4 Qe5", bestAt = 563,
                passed = "Ne2+ Nxe2 Qxh2#",
            ),
        )
        // Both moves take on f6. What the queen would have got for herself is the knight that stood there.
        assertEquals(
            "Your queen on e6 was already in danger, and this move didn’t save it. Nothing guards it, so I can take it with Bxe6. " +
                "Qxf6 would at least have taken my knight in return.",
            brief(
                "6rk/1p4bp/4Qn2/3b4/8/P1BP4/1P3P2/2K3R1 w - - 2 31",
                played = "Bxf6 Bxe6 Rxg7 Rxg7 a4 Kg8", at = -508, best = "Qxf6 Bxf6 Bxf6+ Rg7 Rxg7 h6", bestAt = 952,
            ),
        )
        // The king leaves the queen's diagonal, so the pawn may capture again.
        val unpinned = explain(
            "7r/1p1qk1bp/p2ppnp1/3NB3/1QP5/8/PP3PPP/4RK2 b - - 5 22",
            played = "exd5 Bxd6+ Kf7 Re7+ Qxe7 Bxe7", at = -675, best = "Kf7 Nb6 Qc6 Qxd6 Qxd6 Bxd6", bestAt = -173,
        )
        assertEquals(listOf("Kf7 was much stronger. It unpins your pawn on d6, which now attacks my bishop on e5."), unpinned.event.expanded)
    }

    @Test
    fun aPawnThatPromotesOnlyToBeTakenStillWinsSomething() {
        assertEquals(
            "That lets me play a1=Q: my pawn becomes a queen, and even if you take it I win a rook for a pawn. Your rook was guarding a1 until it moved. " +
                "Kd3 would have kept a1 guarded.",
            brief(
                "8/1kp3pp/2p5/2p1P3/2P5/2P3P1/pq1K3P/2R2R2 w - - 4 43",
                played = "Rc2 a1=Q Rxa1 Qxa1 e6 Kc8", at = -724, best = "Kd3 Kc8 e6 Kd8 Rce1 Ke7", bestAt = 0,
            ),
        )
    }

    @Test
    fun aMistakeThatLosesNothingSaysWhatTheReplyAchieves() {
        fun reply(fen: String, played: String, at: Int, best: String, bestAt: Int, effect: ReplyEffect, text: String, habit: Habit, answer: String?) {
            val told = explain(fen, played = played, at = at, best = best, bestAt = bestAt)
            assertEquals(effect, told.claims.filterIsInstance<Claim.StrongReply>().single().reply.effect)
            assertTrue(told.event.brief.startsWith("$text ${best.substringBefore(' ')} was "), told.event.brief)
            val swing = if (best.startsWith("Qb6")) " The game was about even, and now I am winning." else ""
            assertTrue(told.event.brief.endsWith("stronger." + answer?.let { " After it, $it" }.orEmpty() + swing), told.event.brief)
            assertEquals(habit, told.event.habit)
        }
        reply(
            "r1bqkb1r/pppp1ppp/2n2n2/4p2Q/4P3/5N2/PPPP1PPP/RNB1KB1R w KQkq - 4 4",
            "Qf5 d5 Qg5 h6 Qe3 dxe4", -823, "Qh4 Be7 Nc3 d6 Bc4 Be6", -167, ReplyEffect.GAINS_TIME,
            "I could answer d5. That attacks the queen you just moved, so you have to spend another move on it.", Habit.CHECK_THE_SQUARE,
            "d5 wouldn’t have attacked your queen.",
        )
        reply(
            "4r1k1/pp3pp1/2p4p/4r3/PP2P3/3PK3/5PPP/R6R b - - 3 22",
            "b6 Rac1 R5e6 Rc4 f5 f3", -457, "f5 f3 fxe4 fxe4 Ra8 Rhc1", -280, ReplyEffect.THREATENS,
            "I could answer Rac1, which threatens to win your pawn on c6. Your pawn was guarding it until it moved.", Habit.ASK_WHAT_IT_GUARDS,
            "Rac1 wouldn’t have threatened your pawn on c6.",
        )
        reply(
            "rnbqkb1r/ppp4p/5pp1/5p2/1P6/P4Q2/2PN1PPP/3RKBNR b Kkq - 1 9",
            "Qd4 Bb5+ Kf7 Ne2 Qe5 O-O", -104, "a5 Nc4 Qe7+ Be2 axb4 Nh3", 131, ReplyEffect.STOPS_CASTLING,
            "I could answer Bb5+. After Kf7 your king can no longer castle.", Habit.SETTLE_THE_KING,
            answer = null, // A block on c6 was there after either move.
        )
        reply(
            "r1bqkbnr/pppp1p1p/2n3p1/1B2p3/4P3/5Q2/PPPP1PPP/RNB1K1NR b KQkq - 1 4",
            "Nf6 Bxc6 bxc6 Qc3 Nxe4 Qxe5+", 50, "Nd4 Qd3 c6 Ba4 d5 Nf3", 174, ReplyEffect.DOUBLES_PAWNS,
            "I could trade my bishop for your knight with Bxc6. After bxc6 you have doubled pawns on the c-file, which can’t guard each other.",
            Habit.EXPECT_THE_REPLY, "I couldn’t have played Bxc6.",
        )
        reply(
            "r2qk2r/p4ppp/4p3/2n5/5P2/2N3P1/P6P/RN1QK2R b KQkq - 0 16",
            "O-O Qxd8 Rfxd8 O-O Rac8 Na3", -396, "Qb6 Qe2 O-O Nd1 Rad8 Nbc3", -18, ReplyEffect.TRADES_WHEN_AHEAD,
            "I could trade queens with Qxd8. I am ahead in material, so every trade helps me.", Habit.KEEP_PIECES_WHEN_BEHIND,
            "I couldn’t have played Qxd8.",
        )
        // The knight on f3 kept the queen off h4, and the pawn on g2 kept the pawn off f3.
        reply(
            "rnbqk1nr/pppp1ppp/8/2b5/4Pp2/5N2/PPPP2PP/RNBQKB1R w KQkq - 0 4",
            "Ne5 Qh4+ g3 fxg3 Qg4 g2+", -673, "d4 Bb6 Bxf4 Nf6 e5 Nd5", 136, ReplyEffect.PLAIN,
            "I could answer Qh4+, and you would have to deal with the check first. Your knight was guarding h4 until it moved.", Habit.ASK_WHAT_IT_GUARDS,
            "you could have answered Qh4+ with Nxh4.",
        )
        reply(
            "rn2k1nr/ppp3bp/3p4/5bp1/5p2/1PN5/PBPPN1PP/R3KB1R w KQkq - 2 10",
            "g3 f3 Nc1 Nc6 Nd3 O-O-O", -290, "O-O-O Kd7 h4 h6 Nd5 Rh7", 22, ReplyEffect.GAINS_TIME,
            "I could answer f3. That attacks your knight on e2, so you have to spend your next move on it. Your pawn was guarding f3 until it moved.",
            Habit.ASK_WHAT_IT_GUARDS, "you could have answered f3 with gxf3.",
        )
    }

    @Test
    fun anOpeningOrPawnMistakeNamesThePrinciple() {
        val home = explain(
            "rnbqkbnr/pp3ppp/2p5/4p3/Q2pP3/2PP4/PP3PPP/RNB1KBNR w KQkq - 0 5",
            played = "Qc4 c5 Nf3 Nc6 Be2 Nf6", at = -96, best = "Nf3 dxc3 Nxe5 Qe7 f4 cxb2", bestAt = 86,
        )
        assertTrue(
            home.event.brief.startsWith("Both your knights and both your bishops are still at home, and this move doesn’t bring one out. Nf3 was "),
            home.event.brief,
        )
        assertEquals(Habit.BRING_PIECES_OUT, home.event.habit)

        val doubled = explain(
            "rn1qk1nr/ppp2ppp/4p3/3p1b2/3P4/bQP5/PP2PPPP/R1B1KBNR w KQkq - 0 5",
            played = "bxa3 Nd7 Bf4 Ngf6 e3 O-O", at = -94, best = "Qxa3 Nd7 Bf4 Ngf6 e3 c5", bestAt = 30,
        )
        val claim = doubled.claims.filterIsInstance<Claim.PrincipleMissed>().single()
        assertEquals(Principle.DOUBLES_OWN_PAWNS, claim.principle)
        assertEquals(listOf("a2", "a3"), claim.pieces.map { it.first.name }.sorted())
        assertTrue(doubled.event.brief.startsWith("This leaves you with doubled pawns on the a-file, which can’t guard each other. Qxa3 was "), doubled.event.brief)
    }

    @Test
    fun aLossThatTheBetterMoveSuffersTooIsNotHeldAgainstTheMove() {
        // Black loses the pawn on b5 in both lines. The better one picks up a pawn first.
        val told = explain(
            "r2q4/p1k1r3/2pp1n2/1p2p2b/1PP1PbP1/N2P1P2/P6P/R2QK1NR b KQ g3 0 23",
            played = "Bg6 cxb5 cxb5 Nxb5+ Kb8 Ne2", at = 278, best = "Nxg4 fxg4 Rf7 h4 Qg8 cxb5 Bxg4 Ne2", bestAt = 422,
        )
        assertTrue(told.claims.none { it is Claim.ExposesPiece || it is Claim.AllowsTactic }, "${told.claims}")
    }

    @Test
    fun aGoodMoveIsPraisedForItsIdeaButATradeIsNot() {
        val trap = explain(
            "rnb3nr/ppppkpp1/7p/2P3N1/7P/3B2P1/PPP5/RNB2RK1 w - - 2 13",
            played = "Nxf7 Nc6 Nxh8 Ne5 Re1 d6", at = 970, best = "Nxf7 Nc6 Nxh8 Ne5 Re1 d6", bestAt = 970,
        )
        assertEquals("My rook on h8 is attacked and has no safe square. That wins you a rook and a pawn.", trap.event.brief)
        assertEquals("Trapped piece", trap.event.idea?.name)
        assertNull(trap.event.habit)

        // White has just taken a knight on c6: taking back is routine.
        val trade = explain(
            "6k1/ppp1rppp/2nb1q2/3p4/B2P4/5NPb/PPPN1P1P/R2Q2K1 w - - 0 14",
            played = "bxc6 c4 c5 cxd5 cxd4 Qb3", at = 121, best = "bxc6 c4 c5 cxd5 cxd4 Qb3", bestAt = 121, opponentPlayed = "Bxc6", quiet = true,
        )
        assertTrue(trade.claims.none { it is Claim.WinsMaterial })
    }

    @Test
    fun takingBaitIsNoGain() {
        // White gives up the queen for a forced mate.
        val mated = "Kxh7 Rh5+ Kg8 Rh8#"
        explain("2brr1k1/p3bp1Q/1qp3p1/5R2/4B3/P1B5/1PP3PP/R6K b - - 0 21", mated, null, mated, null, mateIn = -2, bestMateIn = -2, quiet = true)
        // The fork with d4 gets the knight back.
        val fork = "Nxe5 d4 Bd6 dxe5 Bxe5 Bd3 Nf6 O-O d6 h3"
        explain("r1bqk1nr/pppp1ppp/2n5/2b1N3/4P3/2N5/PPPP1PPP/R1BQKB1R b KQkq - 0 4", fork, -70, fork, -70, quiet = true)
        // Nothing comes back for this pawn.
        val free = "exd5 Ne5 Be2 Bc5 Nc3 O-O O-O Re8 Nxe5 Qxe5 Bf3 Bd6"
        assertEquals("You win my pawn on d5.", brief("r1b1kb1r/ppp2ppp/2n2q2/3p4/4P3/5N2/PPP2PPP/RNBQKB1R w KQkq - 0 6", free, 729, free, 729))
    }

    @Test
    fun aClaimWithAChangedReasonIsRejected() {
        val told = explain(
            "r1b1kbr1/ppp1qNpp/5n2/n2Pp3/2B5/3P4/PPP2PPP/RNBQK2R w KQq - 1 8",
            played = "Bg5 Nxc4 dxc4 Qxf7 Qe2 Bf5 Nc3", at = -438, best = "Ng5 Nxc4 dxc4 h6 Nf3 Bg4", bestAt = 133,
        )
        val claim = told.claims.filterIsInstance<Claim.AllowsTactic>().single()
        val reason = claim.reason
        assertTrue(ClaimVerifier.verify(claim, told.game))
        listOf(
            reason.copy(tactic = reason.tactic.copy(motif = Motif.FORK)),
            reason.copy(tactic = reason.tactic.copy(won = listOf(PieceType.QUEEN))),
            reason.copy(tactic = reason.tactic.copy(targets = listOf(Square.parse("g5")))),
            reason.copy(cause = Cause(CauseKind.LEFT_GUARD, PieceType.BISHOP, Square.parse("f7"))),
            reason.copy(cause = null),
            reason.copy(remedy = reason.remedy!!.copy(square = Square.parse("c1"))),
            reason.copy(played = Move.parseUci("f7g5")),
            reason.copy(taken = PieceType.PAWN),
        ).forEach { assertFalse(ClaimVerifier.verify(claim.copy(reason = it), told.game), "$it") }
        assertFalse(ClaimVerifier.verify(claim.copy(continuation = claim.continuation.copy(moves = claim.continuation.moves.dropLast(1))), told.game))
    }

    @Test
    fun aReplyWithAChangedEffectIsRejected() {
        val told = explain(
            "r1bqkb1r/pppp1ppp/2n2n2/4p2Q/4P3/5N2/PPPP1PPP/RNB1KB1R w KQkq - 4 4",
            played = "Qf5 d5 Qg5 h6 Qe3 dxe4", at = -823, best = "Qh4 Be7 Nc3 d6 Bc4 Be6", bestAt = -167,
        )
        val claim = told.claims.filterIsInstance<Claim.StrongReply>().single()
        assertTrue(ClaimVerifier.verify(claim, told.game))
        assertFalse(ClaimVerifier.verify(claim.copy(reply = claim.reply.copy(effect = ReplyEffect.THREATENS)), told.game))
        assertFalse(ClaimVerifier.verify(claim.copy(reply = claim.reply.copy(square = Square.parse("h1"))), told.game))
        assertFalse(ClaimVerifier.verify(claim.copy(cause = null), told.game))
        assertFalse(ClaimVerifier.verify(claim.copy(takesBack = true), told.game))
    }

    @Test
    fun feedbackSavedBeforeThereWereReasonsStillOpens() {
        val told = explain(
            "4r1k1/5p1p/p2Bp1p1/3b4/2p5/5P1Q/r1P3PP/1R1R2K1 w - - 0 26",
            played = "Rb2 Rxb2 Be5 Rb5 Qh6 f6 Bxf6", at = 857, best = "Qh6 f6 Be7 e5 Bxf6 Kf7", bestAt = 1626,
        )
        val exposed = told.claims.filterIsInstance<Claim.ExposesPiece>().single()
        val old = told.event.copy(claims = listOf(exposed.copy(reason = null)), habit = null)
        val json = Json { classDiscriminator = "type" }
        val saved = json.encodeToString(TeachingEvent.serializer(), old)
        assertFalse("habit" in saved || "reason" in saved, saved)

        val restored = json.decodeFromString(TeachingEvent.serializer(), saved)
        assertEquals(old, restored)
        assertNull(restored.idea?.name)
        assertNull(restored.nextTime)
        assertEquals("That move left your rook on b2 undefended. I can take it with Rxb2.", ch.lkmc.chessandcocoa.coach.render.Renderer.render(exposed.copy(reason = null)))
    }

    /** What was said about one move, with the claims behind it. */
    private class Told(val game: Game, val claims: List<Claim>, private val selected: TeachingEvent?) {
        val event: TeachingEvent get() = assertNotNull(selected, "nothing was said")

        fun reads(brief: String, title: String, habit: Habit) {
            assertEquals(brief, event.brief)
            assertEquals(title, event.idea?.name)
            // Checkmate is the one word every player knows.
            assertEquals(title != "Checkmate", event.idea?.meaning != null, title)
            assertEquals(habit, event.habit)
        }
    }

    @Test
    fun aDecidedGameNeedsSomethingConcreteToTalkAbout() {
        // A queen and a rook up, "castling was stronger" teaches nothing.
        val fen = "1Qn4r/3pkpp1/B3p2p/4P3/8/2P5/PP3P1P/R3K2R w KQ - 1 21"
        explain(fen, "Bxc8 Rd8 Qd6+ Ke8", 1440, "O-O-O Nb6 Qxh8 g5", 1526, quiet = true)
        // The same remark is worth making while the game is open.
        assertNotNull(explain(fen, "Bxc8 Rd8 Qd6+ Ke8", 100, "O-O-O Nb6 Qxh8 g5", 186).event)
        // In a lost game a mate in seven is out of sight, but the pawn left behind is not.
        val lost = "3r2k1/1p3pp1/p4n1p/2p4P/P5P1/1P3P2/2r5/5RK1 w - - 0 24"
        val told = explain(lost, "g5 Rdd2 Re1 Nxh5 Re8+ Kh7 Re2 Rxe2", null, "Re1 g5 hxg6 Kg7 f4 Rdd2", -953, mateIn = -7)
        assertEquals(
            "Your pawn was guarding your pawn on h5 until it moved. Nothing guards it, so I can take it with Nxh5. Re1 would let you recapture: if I play Nxh5, you could play gxh5.",
            told.event.brief,
        )
        assertTrue(told.claims.none { it is Claim.AllowsForcedMate })
    }

    private fun explain(
        fen: String,
        played: String,
        at: Int?,
        best: String,
        bestAt: Int?,
        mateIn: Int = 0,
        bestMateIn: Int = 0,
        opponentPlayed: String? = null,
        quiet: Boolean = false,
        passed: String? = null,
    ): Told = runBlocking {
        val start = Game.new(fen)
        val parent = opponentPlayed?.let { start.play(start.move(it)) } ?: start
        fun score(cp: Int?, mate: Int) = cp?.let(Score::Centipawns) ?: Score.Mate(mate)
        val move = parent.move(played.substringBefore(' '))
        val lines = listOfNotNull(
            parent.scripted(best, score(bestAt, bestMateIn)),
            parent.scripted(played, score(at, mateIn)),
            passed?.let { Game.new(parent.current.passTurn()!!.fen()).scripted(it, Score.Centipawns(0)) },
        )
        val searcher = Searcher(ScriptedAnalyst(*lines.toTypedArray()))
        val assessment = MoveAssessor(searcher, AnalystBudgets()).assess(parent, move, null, null, planWindowCp = 50, assisted = false)
        val game = parent.play(move)
        val built = ClaimBuilder.forHumanMove(parent, assessment, null, null, emptyList())
        val claims = ClaimVerifier.verified(built, game)
        assertEquals(built, claims, "every claim holds on the board")
        val event = TeachingPolicy.select(claims, ExperiencePreferences(), "e", game.ply, 1)
        if (quiet) assertNull(event)
        Told(game, claims, event)
    }

    private fun brief(fen: String, played: String, at: Int?, best: String, bestAt: Int?, mateIn: Int = 0, passed: String? = null): String =
        explain(fen, played, at, best, bestAt, mateIn, passed = passed).event.brief
}
