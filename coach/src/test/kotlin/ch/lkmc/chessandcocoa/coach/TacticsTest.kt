// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach

import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.tactics.Motif
import ch.lkmc.chessandcocoa.coach.tactics.Replies
import ch.lkmc.chessandcocoa.coach.tactics.ReplyEffect
import ch.lkmc.chessandcocoa.coach.tactics.Tactic
import ch.lkmc.chessandcocoa.coach.tactics.Tactics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Names for winning lines, on boards small enough to check by eye and on puzzles other people have labelled. */
class TacticsTest {

    @Test
    fun aForkNamesTheAttackerAndEverythingItHits() {
        val fork = find("r3k3/8/8/1N6/8/8/8/4K3 w - - 0 1", "Nc7+ Kd7 Nxa8")
        assertEquals(Motif.FORK, fork.motif)
        assertEquals("c7", fork.attacker.name)
        assertEquals(listOf("e8", "a8"), fork.targets.map { it.name })
        assertEquals(listOf(PieceType.ROOK), fork.won)
        assertEquals(500, fork.gain)
    }

    @Test
    fun attackingTwoGuardedPawnsIsNotAFork() {
        val start = Position.fromFen("6k1/8/1p1p4/2p1p3/8/3N4/8/6K1 w - - 0 1")
        assertNull(Tactics.find(start, line(start, "Nf2 Kf7 Ne4")))
    }

    @Test
    fun aPinnedPieceIsAttackedAndCannotLeave() {
        val pin = find("4k3/8/8/4n3/8/8/3P4/4R1K1 w - - 0 1", "d4 Ke7 dxe5")
        assertEquals(Motif.PIN, pin.motif)
        assertEquals("e1", pin.attacker.name)
        assertEquals(listOf("e5", "e8"), pin.targets.map { it.name })
    }

    @Test
    fun aPinOnAGuardedPieceWinsNothingYet() {
        // The king guards the knight. The rook only takes it because the pawns decide the game.
        val start = Position.fromFen("4R3/8/8/1P6/6n1/5pk1/P7/6K1 w - - 0 61")
        assertNull(Tactics.find(start, line(start, "Rg8 f2+ Kf1 Kf4 Rxg4+ Ke5 Kxf2 Kd6")))
    }

    @Test
    fun aSkewerTakesWhatStandsBehind() {
        val skewer = find("4q3/8/8/4k3/8/8/8/R5K1 w - - 0 1", "Re1+ Kd6 Rxe8")
        assertEquals(Motif.SKEWER, skewer.motif)
        assertEquals(listOf("e5", "e8"), skewer.targets.map { it.name })
    }

    @Test
    fun aDiscoveredAttackCreditsThePieceThatStoodStill() {
        val discovered = find("6k1/1q6/8/8/4N3/8/6B1/6K1 w - - 0 1", "Nf6+ Kf7 Bxb7")
        assertEquals(Motif.DISCOVERED_ATTACK, discovered.motif)
        assertEquals("g2", discovered.attacker.name)
        assertEquals("f6", discovered.via?.name)
    }

    @Test
    fun losingAGuardIsToldApartByHowItWasLost() {
        val removed = find("6k1/5ppp/5n2/3b2B1/8/2N5/8/6K1 w - - 0 1", "Bxf6 gxf6 Nxd5")
        assertEquals(Motif.REMOVED_GUARD to Square.parse("f6"), removed.motif to removed.via)

        // The rook on d8 guards both d5 and b8.
        val overloaded = find("1b1r2k1/5ppp/8/3n4/8/8/8/1R1R2K1 w - - 0 1", "Rxd5 Rxd5 Rxb8+")
        assertEquals(Motif.OVERLOADED_GUARD to Square.parse("d8"), overloaded.motif to overloaded.via)

        // The knight on c3 takes back, and no longer stands between g7 and a1.
        val deflected = find("r1bqr1k1/pp2ppbp/6p1/2nQ2N1/8/1PN1P1P1/P4PBP/R4RK1 b - - 0 16", "Qxd5 Nxd5 Bxa1 Rxa1")
        assertEquals(Motif.DEFLECTION to Square.parse("c3"), deflected.motif to deflected.via)
        assertEquals(listOf(PieceType.ROOK) to listOf(PieceType.BISHOP), deflected.won to deflected.paid)
    }

    @Test
    fun aGuardThatShieldsSomethingBiggerCannotTakeBack() {
        val tied = find("rnb1kb1r/p3p1pp/2p2p2/1p2q3/8/P1NBPQ2/1P1P1PPP/R1B1K2R w KQkq - 0 11", "Bxb5 Qc7 d4 e5")
        assertEquals(Motif.OVERLOADED_GUARD, tied.motif)
        assertTrue(tied.isDirect)
        assertEquals("c6", tied.via?.name)
        assertEquals(listOf("b5", "a8"), tied.targets.map { it.name })
    }

    @Test
    fun aTrappedPieceHasNowhereSafeToGo() {
        val trapped = find("4k3/1pp5/p7/8/B7/1P1P4/2P5/4K3 b - - 0 1", "b5 Ke2 bxa4 bxa4")
        assertEquals(Motif.TRAPPED_PIECE, trapped.motif)
        assertEquals(listOf(PieceType.BISHOP) to listOf(PieceType.PAWN), trapped.won to trapped.paid)

        // Without the pawn on b3 the bishop simply steps back.
        val start = Position.fromFen("4k3/1pp5/p7/8/B7/3P4/2P5/4K3 b - - 0 1")
        assertNull(Tactics.find(start, line(start, "b5 Bb3 a5")))
    }

    @Test
    fun aKingDoesNotTrapAGuardedPiece() {
        // The knight has no safe square, but the king could not take it until the bishop left the diagonal for no reason.
        val start = Position.fromFen("6k1/6b1/8/8/8/8/P6P/nK6 w - - 0 1")
        assertNull(Tactics.find(start, line(start, "h3 Bf8 Kxa1")))
    }

    @Test
    fun aTrapCountsFromTheMoveThatClosesIt() {
        val trapped = find("rn2k1n1/p2q2p1/1pp2pNr/b2p3p/3P1Qb1/2PBP3/PP1B1PPP/R3K1NR w KQq - 4 12", "h3 Be6 b4 Bf7 Qg3 c5 bxa5")
        assertEquals(Motif.TRAPPED_PIECE to 2, trapped.motif to trapped.key)
        assertEquals(listOf("a5"), trapped.targets.map { it.name })
    }

    @Test
    fun aGuardCanBeDrivenOff() {
        val driven = find("6k1/5ppp/8/4n3/8/2P2p2/3P1P2/3Q2K1 w - - 0 1", "d4 Nc6 Qxf3")
        assertEquals(Motif.DEFLECTION to Square.parse("e5"), driven.motif to driven.via)
        assertEquals("f3", driven.targets.first().name)
    }

    @Test
    fun aGuardWithAnotherWayToGuardIsNotDrivenOff() {
        // After ...Nd4 the queen could go to d3 and still guard e4. What wins the pawn is the first move, which hits both.
        val fork = find("r1bqkbnr/pppp1ppp/2n5/4p2Q/4P3/P7/1PPP1PPP/RNB1KBNR b KQkq - 0 3", "Nf6 Qe2 Nd4 Qd1 Nxe4 d3 Nf6")
        assertEquals(Motif.FORK to 0, fork.motif to fork.key)
        assertEquals(listOf("h5", "e4"), fork.targets.map { it.name })
    }

    @Test
    fun aPieceGivenAwayByAFreeMoveIsNotAWin() {
        // Only ...Be6 leaves b7 unguarded. Nothing made Black play it.
        val start = Position.fromFen("r1bqk2r/ppp5/2n3pn/1Q1p1p2/3Pp3/P1b1P3/1PP2PP1/R1B1KBNR w KQkq - 0 12")
        assertNull(Tactics.find(start, line(start, "bxc3 Be6 Qxb7"), PieceType.KNIGHT))
    }

    @Test
    fun aPieceFallsOnlyWhenItBringsInLessThanHalfItsWorth() {
        val start = Position.fromFen("6k1/p4ppp/8/3n4/8/2N5/5PPP/3R2K1 w - - 0 1")
        assertTrue(Tactics.falls(start, line(start, "Kf1 Nxc3"), Square.parse("c3")))
        assertFalse(Tactics.falls(start, line(start, "Nxd5 Kf8 Nb6 axb6"), Square.parse("c3")), "it took a knight first")
        assertFalse(Tactics.falls(start, line(start, "Rxd5 Kf8"), Square.parse("c3")))
    }

    @Test
    fun aLineCutOffBeforeARecaptureStillCountsIt() {
        // The rook that takes on b2 at the end is taken straight back, so White keeps the pawn from d5.
        val win = find("1r4k1/5ppp/8/3p4/8/8/1P3PPP/1R1R2K1 w - - 0 1", "Rxd5 h6 h3 Rxb2")
        assertEquals(Motif.HANGING to listOf(PieceType.PAWN), win.motif to win.won)
    }

    @Test
    fun aThreatOfMateMakesASecondAttackCount() {
        val threat = find("6k1/1r3ppp/8/8/8/8/4Q3/6K1 w - - 0 1", "Qe4 h6 Qxb7")
        assertEquals(Motif.MATE_THREAT, threat.motif)
        assertEquals("e8", threat.via?.name)
        assertEquals(listOf("b7"), threat.targets.map { it.name })
    }

    @Test
    fun aCheckLeavesNoTimeToSaveTheOtherPiece() {
        // The queen has plenty of squares. It falls because the king has to answer the rook first.
        val check = find("2r5/3Q1p1k/4b1p1/p6p/8/P4B2/1P2nPPP/2R2K2 b - - 2 29", "Rxc1+ Kxe2 Bxd7")
        assertEquals(Motif.CHECK_FIRST, check.motif)
        assertEquals("e6" to listOf("d7"), check.attacker.name to check.targets.map { it.name })
    }

    @Test
    fun aSingleCaptureSaysWhyItPays() {
        assertEquals(Motif.HANGING, find("6k1/8/8/3n4/8/8/8/3R2K1 w - - 0 1", "Rxd5").motif)
        assertEquals(Motif.OUTNUMBERED, find("3r2k1/8/8/3n4/8/8/3R4/3R2K1 w - - 0 1", "Rxd5 Rxd5 Rxd5").motif)
        assertEquals(Motif.PINNED_GUARD, find("4k3/8/4p3/3n4/8/1B6/8/4R1K1 w - - 0 1", "Bxd5").motif)
        // As many guards as attackers: the trades pay, but nobody was outnumbered.
        assertEquals(Motif.COMBINATION, find("6k1/8/8/8/7q/6RP/4n2K/4Q3 b - - 0 1", "Qxg3+ Qxg3 Nxg3 Kxg3").motif)
        val cheaper = find("6k1/5p2/4p3/3n4/4P3/8/8/6K1 w - - 0 1", "exd5 exd5")
        assertEquals(Motif.CHEAPER_ATTACKER, cheaper.motif)
        assertEquals(listOf(PieceType.KNIGHT) to listOf(PieceType.PAWN), cheaper.won to cheaper.paid)
    }

    @Test
    fun matesAreNamedByWhatHoldsTheKing() {
        assertEquals(Motif.BACK_RANK_MATE, find("6k1/5ppp/8/8/8/8/8/4R1K1 w - - 0 1", "Re8#").motif)
        assertEquals(Motif.SMOTHERED_MATE, find("6rk/6pp/8/6N1/8/8/8/6K1 w - - 0 1", "Nf7#").motif)
        assertEquals(Motif.MATE, find("7k/8/5KQ1/8/8/8/8/8 w - - 0 1", "Qg7#").motif)
    }

    @Test
    fun promotionCountsAsAWin() {
        assertEquals(Motif.PROMOTION, find("8/P5k1/8/8/8/8/8/6K1 w - - 0 1", "a8=Q").motif)
    }

    @Test
    fun evenTradesAndUnfinishedOnesWinNothing() {
        val rooks = Position.fromFen("3r2k1/5ppp/8/8/8/8/5PPP/3R2K1 w - - 0 1")
        assertNull(Tactics.find(rooks, line(rooks, "Rxd8#").dropLast(1)))
        val trade = Position.fromFen("3rr1k1/5ppp/8/8/8/8/5PPP/3RR1K1 w - - 0 1")
        assertNull(Tactics.find(trade, line(trade, "Rxd8 Rxd8")))
        // The queen has only taken the rook; the recapture has not been played yet, but it is there.
        val guarded = Position.fromFen("3r2k1/4bppp/8/8/8/8/5PPP/3Q2K1 w - - 0 1")
        assertNull(Tactics.find(guarded, line(guarded, "Qxd8+")))
    }

    @Test
    fun whatTheStrikerHadJustLostIsPaidBackFirst() {
        // Black has just taken a knight on d4 and is recaptured: an even trade, unless nothing was owed.
        val start = Position.fromFen("6k1/5ppp/8/8/3b4/4P3/5PPP/6K1 w - - 0 1")
        val recapture = line(start, "exd4")
        assertNull(Tactics.find(start, recapture, owed = PieceType.KNIGHT))
        assertNotNull(Tactics.find(start, recapture, owed = PieceType.PAWN)).let {
            assertEquals(listOf(PieceType.BISHOP) to listOf(PieceType.PAWN), it.won to it.paid)
        }
    }

    @Test
    fun aWinTooFarAwayToFollowIsLeftOut() {
        val start = Position.fromFen("6k1/8/8/8/8/8/n7/2K1R3 w - - 0 1")
        val slow = line(start, "Kb1 Nc3+ Kb2 Na4+ Kb3 Nc5+ Kb4 Kf7 Kxc5")
        assertNull(Tactics.find(start, slow))
    }

    @Test
    fun aPromotionGivesAPawnForANewPiece() {
        // White has just taken the queen on a5. The new queen makes up for it, and is traded for the other one later.
        val start = Position.fromFen("r1b1k1nr/pp4pp/2n1p3/N7/1b3B2/P1pQ4/1P3PPP/R3KB1R b KQkq - 0 14")
        val even = assertNotNull(Tactics.find(start, line(start, "cxb2+ axb4 bxa1=Q+ Qd1 Qxd1+ Kxd1 Nxa5 bxa5"), owed = PieceType.QUEEN))
        assertEquals(listOf(PieceType.ROOK) to listOf(PieceType.BISHOP), even.won to even.paid)

        // The queens and a pair of rooks come off first, and the new queen costs the rook on d2. The pin decides, not the promotion at the end.
        val taken = Position.fromFen("r3q1k1/P4pp1/5bp1/1Q1p4/3P1P2/6P1/3r1B1P/1R5K w - - 0 36")
        val pin = assertNotNull(Tactics.find(taken, line(taken, "Qxe8+ Rxe8 Rb8 Rxb8 axb8=Q+ Kh7 Bg1"), owed = PieceType.ROOK))
        assertEquals(Motif.PIN, pin.motif)
        assertEquals(listOf(PieceType.QUEEN) to listOf(PieceType.ROOK, PieceType.PAWN), pin.won to pin.paid)

        // Nothing makes up for this one.
        val fork = find("8/5P1R/2pk1r2/3p4/8/3K4/8/8 w - - 7 67", "Rh6 Rxh6 f8=Q+ Kc7 Qxh6 d4 Qg7+")
        assertEquals(Motif.FORK, fork.motif)
        assertEquals(listOf(PieceType.QUEEN) to listOf(PieceType.PAWN), fork.won to fork.paid)
    }

    @Test
    fun aPawnThatOnlyHasToWalkIsEasyToFollow() {
        val run = find("8/6K1/8/p4k1P/1pp5/8/PP6/8 b - - 1 39", "c3 Kf8 c2 Ke8 c1=Q Kd8 Kg5")
        assertEquals(Motif.PROMOTION, run.motif)
        assertEquals(4, run.payoff)

        // With a move of the king in between, there is more to see than a pawn that walks.
        val start = Position.fromFen("8/6K1/8/p4k1P/1pp5/8/PP6/8 b - - 1 39")
        assertNull(Tactics.find(start, line(start, "Kg5 Kf8 c3 Ke8 c2 Kd8 c1=Q Kd7 Kxh5")))
    }

    @Test
    fun aKingDoesNotThreatenAGuardedPiece() {
        // From a1 the king touches the rook on b2, but the queen on h2 guards it.
        val start = Position.fromFen("2k5/p1p4p/1p6/5p2/3P4/1QP5/PP4rq/1K2R3 w - - 0 28")
        val found = Tactics.find(start, line(start, "Qd5 Rxb2+ Ka1 Rxa2+ Qxa2 Qxa2+ Kxa2"))
        assertTrue(found == null || !found.isNamed, "$found")
    }

    @Test
    fun aPinnedPawnDoesNotHelpToWinAPiece() {
        // The rook on g1 holds the pawn on g6, so the queens would only be traded on f5.
        val start = Position.fromFen("r2q4/1pp3kp/p5p1/3P1B2/5b2/P1N1r3/1PQ5/3K2RR b - - 1 23")
        val reply = assertNotNull(Replies.read(start, line(start, "Qf6 Ne2")))
        assertTrue(reply.effect != ReplyEffect.THREATENS, "$reply")
    }

    @Test
    fun namesAgreeWithTheThemesOnLabelledPuzzles() {
        val named = puzzles().mapNotNull { (start, line, themes) -> Tactics.find(start, line)?.let { it to themes } }
        assertTrue(named.size >= 180, "only ${named.size} puzzles were explained")
        val disagreements = named.filter { (tactic, themes) -> THEMES[tactic.motif]?.none(themes::contains) == true }
        assertTrue(disagreements.size <= named.size / 10, disagreements.joinToString("\n") { (tactic, themes) -> "$tactic is not one of $themes" })
    }

    @Test
    fun aTacticIsFoundAgainOnItsOwnLine() {
        puzzles().forEach { (start, line, _) ->
            val tactic = Tactics.find(start, line) ?: return@forEach
            assertEquals(tactic, Tactics.find(start, tactic.line), start.fen())
        }
    }

    private fun find(fen: String, sans: String): Tactic {
        val start = Position.fromFen(fen)
        return assertNotNull(Tactics.find(start, line(start, sans)), "nothing found in $sans")
    }

    private fun line(start: Position, sans: String): List<Move> {
        var position = start
        return sans.split(' ').map { san -> position.parseSan(san).also { position = position.play(it) } }
    }

    private data class Puzzle(val start: Position, val line: List<Move>, val themes: Set<String>)

    /** The first move of a Lichess puzzle is the mistake that sets it up. */
    private fun puzzles(): List<Puzzle> = javaClass.getResource("/puzzles/sample.tsv")!!.readText().lines().filter { it.isNotBlank() }.map { row ->
        val (_, fen, moves, _, themes) = row.split('\t')
        val line = moves.split(' ').map(Move::parseUci)
        Puzzle(Position.fromFen(fen).play(line.first()), line.drop(1), themes.split(' ').toSet())
    }

    private companion object {
        val THEMES = mapOf(
            Motif.MATE to setOf("mate"),
            Motif.SMOTHERED_MATE to setOf("smotheredMate"),
            Motif.HANGING to setOf("hangingPiece"),
            Motif.PINNED_GUARD to setOf("pin"),
            Motif.PIN to setOf("pin"),
            Motif.FORK to setOf("fork"),
            Motif.SKEWER to setOf("skewer"),
            Motif.DISCOVERED_ATTACK to setOf("discoveredAttack", "doubleCheck"),
            Motif.REMOVED_GUARD to setOf("capturingDefender"),
            Motif.OVERLOADED_GUARD to setOf("deflection", "attraction"),
            Motif.DEFLECTION to setOf("deflection", "attraction"),
            Motif.TRAPPED_PIECE to setOf("trappedPiece"),
            Motif.PROMOTION to setOf("promotion", "advancedPawn"),
        )
    }
}
