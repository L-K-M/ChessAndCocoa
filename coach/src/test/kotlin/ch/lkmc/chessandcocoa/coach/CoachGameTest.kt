// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach

import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.OutcomeReason
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.coach.analysis.Searcher
import ch.lkmc.chessandcocoa.coach.assess.QualityCategory
import ch.lkmc.chessandcocoa.coach.assess.TacticalFinding
import ch.lkmc.chessandcocoa.coach.decide.Difficulty
import ch.lkmc.chessandcocoa.coach.evidence.Claim
import ch.lkmc.chessandcocoa.coach.evidence.ClaimBuilder
import ch.lkmc.chessandcocoa.coach.evidence.ClaimVerifier
import ch.lkmc.chessandcocoa.coach.game.Coach
import ch.lkmc.chessandcocoa.coach.game.GameRecord
import ch.lkmc.chessandcocoa.coach.render.Renderer
import ch.lkmc.chessandcocoa.coach.teach.CommentaryLevel
import ch.lkmc.chessandcocoa.coach.teach.ExperiencePreferences
import ch.lkmc.chessandcocoa.coach.teach.HintLevel
import ch.lkmc.chessandcocoa.engine.Score
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A whole game through the coach's public API, as the app's session drives it. */
class CoachGameTest {

    private val preferences = ExperiencePreferences(commentary = CommentaryLevel.DETAILED)
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; allowStructuredMapKeys = true }

    private fun resume(record: GameRecord) =
        json.decodeFromString(GameRecord.serializer(), json.encodeToString(GameRecord.serializer(), record))

    @Test
    fun enPassantAndCastlingSurviveRepeatedResume() {
        val coach = Coach(Searcher(ScriptedAnalyst()))
        val fen = "r3k2r/8/8/3pP3/8/8/8/R3K2R w KQkq d6 0 20"
        var record = resume(coach.newGame("rules", Side.WHITE, Difficulty.STEADY, 1, 0, fen))
        for (san in listOf("exd6", "O-O-O", "O-O")) {
            val move = record.game.current.parseSan(san)
            record = resume(record.copy(moves = record.moves + move))
        }
        assertEquals("2kr3r/8/3P4/8/8/8/8/R4RK1 b - - 2 21", record.game.current.fen())
    }

    @Test
    fun promotionSurvivesResumeWithTheMoveCountersIntact() {
        val coach = Coach(Searcher(ScriptedAnalyst()))
        val fen = "7k/P7/8/8/8/8/8/7K w - - 8 37"
        val initial = coach.newGame("promotion", Side.WHITE, Difficulty.STEADY, 1, 0, fen)
        val move = initial.game.current.parseSan("a8=Q+")
        val restored = resume(initial.copy(moves = listOf(move)))
        assertEquals("Q6k/8/8/8/8/8/8/7K b - - 0 37", restored.game.current.fen())
    }

    @Test
    fun repetitionIsCountedAcrossResume() {
        val coach = Coach(Searcher(ScriptedAnalyst()))
        var record = coach.newGame("repetition", Side.WHITE, Difficulty.STEADY, 1, 0)
        repeat(2) { cycle ->
            for (san in listOf("Nf3", "Nf6", "Ng1", "Ng8")) {
                val move = record.game.current.parseSan(san)
                record = record.copy(moves = record.moves + move)
            }
            record = resume(record)
            if (cycle == 0) assertEquals(null, record.outcome)
        }
        assertEquals(OutcomeReason.THREEFOLD_REPETITION, record.outcome?.reason)
    }

    @Test
    fun takeBackAfterResumeKeepsTheAbandonedReply() = runBlocking {
        val analyst = ScriptedAnalyst(
            gameOf().scripted("e4 e5 Nf3", Score.Centipawns(20)),
            gameOf("e4").scripted("e5 Nf3 Nc6", Score.Centipawns(-20)),
        )
        val coach = Coach(Searcher(analyst))
        val initial = coach.newGame("takeback", Side.WHITE, Difficulty.STEADY, 1, 0)
        val played = coach.playHumanMove(initial, initial.game.current.parseSan("e4"), preferences, 0)
        val reply = coach.playComputerMove(played.record, preferences, 0)
        val restored = resume(reply.record)
        assertEquals(2, restored.ply)
        val backed = resume(coach.takeBack(restored, 1))
        assertEquals(initial.game.current.fen(), backed.game.current.fen())
        assertEquals(restored.moves, backed.abandoned.single().moves)
        assertEquals(restored.assessments, backed.abandoned.single().assessments)
        assertEquals(restored.decisions, backed.abandoned.single().decisions)
        assertTrue(backed.branchId != restored.branchId)
    }

    @Test
    fun thePlayersMateBlunderGetsTheSameAssessmentOnGentleAndKeen() = runBlocking {
        val coach = Coach(TestEngine.searcher())
        val fen = gameOf("e4", "e5", "Bc4", "Nc6", "Qh5").current.fen()
        val steps = listOf(Difficulty.GENTLE, Difficulty.KEEN).map { difficulty ->
            val record = coach.newGame("analyst-$difficulty", Side.BLACK, difficulty, 1, 0, fen)
            coach.playHumanMove(record, record.game.current.parseSan("Nf6"), preferences, 0)
        }

        val assessments = steps.map { it.record.assessments.single() }
        assertEquals(QualityCategory.BLUNDER, assessments.first().quality.category)
        assertEquals(assessments.first().quality, assessments.last().quality)
        assertTrue(steps.all { step -> step.event?.claims?.any { it is Claim.AllowsMate } == true })
    }

    @Test
    fun aGameKeepsItsHistoryHonestThroughHintsTakebacksAndSaves() = runBlocking {
        val coach = Coach(TestEngine.searcher())
        val random = Random(11)
        var record = coach.newGame("game-1", Side.BLACK, Difficulty.STEADY, seed = 5, nowMillis = 0)
        val frozen = mutableMapOf<Int, ch.lkmc.chessandcocoa.coach.decide.DecisionRecord>()

        while (record.outcome == null && record.ply < PLIES) {
            if (!record.isHumanTurn) {
                record = coach.playComputerMove(record, preferences, 0).record
                frozen[record.decisions.last().ply] = record.decisions.last()
                continue
            }
            if (record.ply == HINT_PLY) record = coach.hint(record, HintLevel.THREAT, 0).first
            // A weak, seeded learner: random legal moves, so mistakes and plans both show up.
            val moves = record.game.current.legalMoves()
            val before = record.revision
            val step = coach.playHumanMove(record, moves[random.nextInt(moves.size)], preferences, 0)
            record = step.record
            assertEquals(before + 1, record.revision)

            // Every displayed claim replays from its own state.
            step.event?.let { event -> assertEquals(event.claims, ClaimVerifier.verified(event.claims, record.game)) }
        }

        // Temporal integrity (R2): decisions recorded earlier were never edited later.
        record.decisions.forEach { assertEquals(frozen.getValue(it.ply), it) }
        assertEquals(record.decisions.size, record.moves.indices.count { it % 2 == 0 })
        assertTrue(record.assessments.any { it.assisted })

        // Save and resume: the same record, intentions included.
        val restored = json.decodeFromString(GameRecord.serializer(), json.encodeToString(GameRecord.serializer(), record))
        assertEquals(record, restored)

        // Takeback: back to the previous human decision, the line kept as an abandoned branch.
        val takenBack = coach.takeBack(record, 0)
        assertTrue(takenBack.ply < record.ply)
        assertTrue(takenBack.isHumanTurn || takenBack.outcome != null)
        assertEquals(record.abandoned.size + 1, takenBack.abandoned.size)
        assertTrue(takenBack.decisions.all { it.ply < takenBack.ply })
        assertTrue(takenBack.episodes.all { episode -> episode.revisions.all { it.ply < takenBack.ply } })

        val review = coach.review(record)
        assertEquals(record.assessments.size, review.humanMoves)
    }

    @Test
    fun comparisonEvidenceSurvivesSavingAndAnAbandonedBranch() = runBlocking {
        val coach = Coach(TestEngine.searcher())
        val before = coach.newGame("pawn", Side.WHITE, Difficulty.STEADY, 1, 0, PAWN_FEN)
        val result = coach.playHumanMove(before, before.game.move("a3"), preferences, 0)
        val event = assertNotNull(result.event)
        assertNotNull(event.alternative)

        val restored = json.decodeFromString(GameRecord.serializer(), json.encodeToString(GameRecord.serializer(), result.record))
        assertEquals(result.record, restored)
        assertTrue(restored.events.single().claims.all { ClaimVerifier.verify(it, restored.game) })
        assertTrue(coach.review(restored).moments.single().text.contains("fxe4"))
        val takenBack = coach.takeBack(restored, 0)
        assertEquals(0, takenBack.ply)
        assertTrue(takenBack.events.isEmpty())
        assertEquals(event.alternative, takenBack.abandoned.single().events.single().alternative)
    }

    @Test
    fun reviewRejectsInvalidSavedRecaptureEvidence() = runBlocking {
        val coach = Coach(TestEngine.searcher())
        val before = coach.newGame("pawn", Side.WHITE, Difficulty.STEADY, 1, 0, PAWN_FEN)
        val result = coach.playHumanMove(before, before.game.move("a3"), preferences, 0)
        val assessment = result.record.assessments.single()
        val finding = assessment.tactics.filterIsInstance<TacticalFinding.LeavesPieceExposed>().single()
        val quality = ClaimBuilder.forHumanMove(before.game, assessment, null, null, emptyList()).filterIsInstance<Claim.MoveQuality>().single()

        // Damaged saves can contain a short line or a legal line with no recapture.
        val invalidLines = listOf(finding.recaptureLine.take(1), finding.recaptureLine.take(2) + Move.parseUci("f3f4"))
        invalidLines.forEach { line ->
            val invalid = assessment.copy(tactics = listOf(finding.copy(recaptureLine = line)))
            val record = result.record.copy(assessments = listOf(invalid))
            val restored = json.decodeFromString(GameRecord.serializer(), json.encodeToString(GameRecord.serializer(), record))
            val review = coach.review(restored)
            assertEquals(1, review.humanMoves)
            val text = review.moments.single().text
            assertTrue(Renderer.render(quality) in text && "recapture" !in text, text)
        }
    }

    private companion object {
        const val PLIES = 24
        const val HINT_PLY = 3
        const val PAWN_FEN = "6k1/pp3ppp/8/3p4/4P3/8/PP3PPP/6K1 w - - 0 1"
    }
}
