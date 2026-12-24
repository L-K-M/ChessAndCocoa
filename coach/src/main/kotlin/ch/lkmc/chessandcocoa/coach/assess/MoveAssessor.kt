// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.coach.assess

import ch.lkmc.chessandcocoa.chess.Game
import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.Piece
import ch.lkmc.chessandcocoa.chess.PieceType
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.analysis.AnalystBudgets
import ch.lkmc.chessandcocoa.coach.analysis.GameSearch
import ch.lkmc.chessandcocoa.coach.analysis.ScoreMath
import ch.lkmc.chessandcocoa.coach.analysis.Searcher
import ch.lkmc.chessandcocoa.coach.decide.CandidateValue
import ch.lkmc.chessandcocoa.coach.decide.DecisionRecord
import ch.lkmc.chessandcocoa.coach.decide.SelectionBasis
import ch.lkmc.chessandcocoa.coach.facts.Facts
import ch.lkmc.chessandcocoa.coach.plan.PlanInstance
import ch.lkmc.chessandcocoa.coach.tactics.Motif
import ch.lkmc.chessandcocoa.coach.tactics.Principles
import ch.lkmc.chessandcocoa.coach.tactics.Reasons
import ch.lkmc.chessandcocoa.coach.tactics.Replies
import ch.lkmc.chessandcocoa.coach.tactics.Reply
import ch.lkmc.chessandcocoa.coach.tactics.Tactic
import ch.lkmc.chessandcocoa.coach.tactics.Tactics
import ch.lkmc.chessandcocoa.engine.CandidateLine
import ch.lkmc.chessandcocoa.engine.Score

/**
 * Assesses a human move on two independent axes (concept Section 10):
 * overall quality against strong alternatives, and the effect on the
 * opponent's recorded plan. The analyst budget here never depends on the
 * opponent's difficulty (R9).
 */
class MoveAssessor(private val searcher: Searcher, private val budgets: AnalystBudgets) {

    private val impactAssessor = PlanImpactAssessor(searcher, budgets)

    /** The root analysis of a human decision; safe to run early, while the human thinks (Section 14.2). */
    suspend fun analyzeDecision(parent: Game): GameSearch =
        searcher.search(parent, budgets.assessNodes, multiPv = minOf(budgets.assessMultiPv, parent.current.legalMoves().size))

    /**
     * [prior] is the opponent's decision that led to [parent], with [priorPlan]
     * its plan as recorded then; [planWindowCp] is that plan's policy window.
     */
    suspend fun assess(
        parent: Game,
        move: Move,
        prior: DecisionRecord?,
        priorPlan: PlanInstance?,
        planWindowCp: Int,
        assisted: Boolean,
    ): MoveAssessment {
        val searchesBefore = searcher.searchCount
        val nodesBefore = searcher.nodeCount
        val position = parent.current
        val side = position.sideToMove

        val root = analyzeDecision(parent)
        val compared = compare(parent, root, move)
        val quality = quality(position, move, compared)
        val after = parent.play(move)

        val mistake = quality.category >= QualityCategory.INACCURACY
        val lines = Variations(
            played = if (mistake) longEnough(parent, compared.played.pv) else compared.played.pv,
            best = if (mistake) longEnough(parent, compared.best.pv) else compared.best.pv,
        )
        val tactics = tactics(parent, after, move, quality, lines, prior)
        val impact = priorPlan?.takeIf { it.isOpen && after.outcome() == null }?.let {
            impactAssessor.assess(parent, move, it, prior, root, planWindowCp)
        }

        val alternatives = root.result.lines.mapIndexed { index, line ->
            val candidate = Move.parseUci(line.move)
            CandidateValue(candidate, position.san(candidate), root.score(line, side), line.bound, line.depth, index + 1)
        }.filter { it.move != move }

        // "Another defense avoids both problems" (Section 10.4): a stronger move that also addresses the plan.
        val costlyDefense = impact != null && impact.addressed && quality.category >= QualityCategory.MISTAKE
        val betterDefense = if (costlyDefense && priorPlan != null) {
            alternatives.firstOrNull { it.score.rank() > quality.playedScore.rank() && impactAssessor.addresses(parent, it.move, priorPlan) }
        } else {
            null
        }

        return MoveAssessment(
            id = "a-${parent.ply}",
            ply = parent.ply,
            side = side,
            move = move,
            san = position.san(move),
            quality = quality,
            tactics = tactics,
            planImpact = impact,
            alternatives = alternatives,
            betterDefense = betterDefense,
            assisted = assisted,
            searches = searcher.searchCount - searchesBefore,
            nodes = searcher.nodeCount - nodesBefore,
            coachLine = root.result.best?.takeIf {
                root.result.complete && it.move == root.result.bestMove && it.move == quality.bestMove.uci
            }?.pv?.take(COMPARISON_PLIES).orEmpty(),
            reply = if (mistake) tellingReply(position, move, lines) else null,
            principle = if (mistake) Principles.of(position, move, quality.bestMove) else null,
        )
    }

    /**
     * The best move and the played one, each with a score that is fair to the
     * other. The lines of the root search share its nodes, which is enough to
     * call a move good. One that looks weak there gets a search of its own
     * first, like any move that is not listed. That search sees it more deeply
     * than the best move was seen, so if it finds the move good after all,
     * both moves get a longer search each.
     */
    private suspend fun compare(parent: Game, root: GameSearch, move: Move): Comparison {
        val side = parent.current.sideToMove
        fun GameSearch.scored(line: CandidateLine) = ScoredLine(score(line, side), line.pv.map(Move::parseUci))
        suspend fun alone(only: Move, nodes: Long): ScoredLine? {
            val search = searcher.search(parent, nodes, searchMoves = listOf(only))
            return search.result.best?.let { search.scored(it) }
        }

        val best = root.scored(root.result.lines.first())
        fun looksWeak(line: ScoredLine) = categorize(best.score, line.score) > QualityCategory.GOOD

        val listed = root.lineFor(move)?.let { root.scored(it) }
        if (listed != null && !looksWeak(listed)) return Comparison(best, listed, separate = false)

        val alone = alone(move, budgets.assessNodes)
            ?: return Comparison(best, listed ?: ScoredLine(best.score, listOf(move)), separate = listed == null)
        // A move that is not listed is no better than the last one that is.
        val shared = listed ?: root.scored(root.result.lines.last())
        val once = Comparison(best, alone, separate = true)
        if (!looksWeak(shared) || looksWeak(alone)) return once

        return Comparison(
            best = alone(best.pv.first(), budgets.doubtNodes) ?: return once,
            played = alone(move, budgets.doubtNodes) ?: return once,
            separate = true,
        )
    }

    /**
     * The search can stop just as its line changes, leaving a move or two:
     * too little to show what a mistake costs. Then the search goes on from
     * where the line stops.
     */
    private suspend fun longEnough(parent: Game, line: List<Move>): List<Move> {
        if (line.size >= SHORT_LINE_PLIES) return line
        val end = line.fold(parent) { game, move -> if (game.outcome() == null) game.play(move) else game }
        if (end.outcome() != null) return line
        val next = searcher.search(end, budgets.assessNodes).result.best ?: return line
        return line + next.pv.map(Move::parseUci)
    }

    /** The strong reply to [move]. One that is expected after the best move as well, and works there too, is no reason against this one. */
    private fun tellingReply(before: Position, move: Move, lines: Variations): Reply? {
        val reply = Replies.read(before.play(move), lines.played.drop(1)) ?: return null
        val strike = reply.line.first()
        val better = lines.best.first()
        val isSharedByBest = lines.best.getOrNull(1) == strike &&
            before.play(better).capturedPiece(strike)?.type == before.play(move).capturedPiece(strike)?.type &&
            Replies.fate(before, move, better, reply) == null && Reasons.cause(before, move, reply) == null
        return reply.takeUnless { isSharedByBest }
    }

    /** What is expected after the played move and after the best one; both include the move itself. */
    private data class Variations(val played: List<Move>, val best: List<Move>)

    /** A line and its score for the player. */
    private data class ScoredLine(val score: Score, val pv: List<Move>)

    /** [separate]: the two lines come from different searches. */
    private data class Comparison(val best: ScoredLine, val played: ScoredLine, val separate: Boolean)

    private fun quality(position: Position, move: Move, compared: Comparison): QualityAssessment {
        val bestMove = compared.best.pv.first()
        val bestScore = compared.best.score
        val playedScore = compared.played.score

        // A separate search that rates the move above the best one contradicts it: no loss, lower confidence.
        val contradicts = compared.separate && playedScore.rank() > bestScore.rank()
        val category = if (move == bestMove || contradicts) QualityCategory.BEST else categorize(bestScore, playedScore)
        val loss = if (contradicts) 0 else ScoreMath.lossCp(bestScore, playedScore)

        return QualityAssessment(
            category = category,
            lossCp = loss,
            playedScore = playedScore,
            bestScore = bestScore,
            bestMove = bestMove,
            bestSan = position.san(bestMove),
            confidence = if (contradicts) Confidence.REDUCED else Confidence.FULL,
        )
    }

    /** The best line that starts like [tactic] when the player passes instead of moving. Empty when the rules settle whether it was a threat. */
    private suspend fun earlierThreat(before: Position, played: Move, tactic: Tactic): List<Move> {
        val strike = Reasons.earlierStrike(before, played, tactic) ?: return emptyList()
        return bestLine(Game.new(before.passTurn()!!.fen()), strike)
    }

    /** The best line for both sides that starts with [strike], long enough to see what comes of it. */
    suspend fun bestLine(game: Game, strike: Move): List<Move> {
        val best = searcher.search(game, budgets.threatNodes, searchMoves = listOf(strike)).result.best ?: return emptyList()
        return longEnough(game, best.pv.map(Move::parseUci)).take(Tactics.MAX_PLIES)
    }

    private suspend fun tactics(
        parent: Game,
        after: Game,
        move: Move,
        quality: QualityAssessment,
        lines: Variations,
        prior: DecisionRecord?,
    ): List<TacticalFinding> {
        val position = parent.current
        val side = position.sideToMove
        val next = after.current
        val findings = mutableListOf<TacticalFinding>()

        if (next.isCheckmate()) return listOf(TacticalFinding.DeliversMate(position.san(move)))
        suspend fun reason(tactic: Tactic) = Reasons.of(position, move, quality.bestMove, tactic, earlierThreat(position, move, tactic))

        // Rule-verified: an immediate mate for the opponent.
        Facts.mateInOneMoves(next).firstOrNull()?.let { mate ->
            val matingPiece = next.pieceAt(mate.from)!!
            val supporters = next.attackers(mate.to, side.opposite).filter { it != mate.from }
            // When every move gets mated, this one is not to blame.
            val unavoidable = ScoreMath.isLosingMate(quality.bestScore)
            val why = if (unavoidable) null else Tactics.find(next, listOf(mate))?.let { reason(it) }
            findings += TacticalFinding.AllowsMateInOne(mate, next.san(mate), matingPiece, supporters, why, unavoidable)
        }

        // Analysis-supported: a longer forced mate, unless it only finishes a lost game.
        val played = quality.playedScore
        val decisive = quality.category > QualityCategory.INACCURACY
        if (findings.isEmpty() && decisive && played is Score.Mate && played.moves < 0 && !ScoreMath.isLosingMate(quality.bestScore)) {
            val line = lines.played
            val mate = Tactics.find(next, line.drop(1))?.takeIf { it.isMate }
            findings += TacticalFinding.AllowsForcedMate(-played.moves, line, sanLine(position, line), mate?.let { reason(it) })
        }

        // A loose piece worth the whole loss explains it better than the sequence the loss is part of.
        val allowed = allowedTactic(parent, after, quality, lines)
        val exposed = exposedPiece(parent, after, lines, quality)?.takeIf { allowed == null || allowed.isDirect || it.piece.type.value >= allowed.gain }
        if (exposed != null) {
            val given = if (exposed.square == move.to) position.capturedPiece(move)?.type else null
            findings += exposed.copy(reason = Tactics.find(next, listOf(exposed.capture), given)?.let { reason(it) })
        } else if (allowed != null) {
            findings += TacticalFinding.AllowsTactic(reason(allowed))
        }
        missedWin(parent, quality, lines, allowed)?.let { findings += it }
        // Winning something is no success when a forced mate follows.
        val succeeds = quality.category <= QualityCategory.GOOD && !ScoreMath.isLosingMate(played)
        Tactics.find(position, lines.played)
            ?.takeIf { succeeds && !it.isMate && !it.isDirect && it.key == 0 }
            ?.let { findings += TacticalFinding.PlaysTactic(it) }

        // Taking back completes a trade; it only wins what goes beyond that. Half of it has to last.
        val regained = parent.moves.lastOrNull()?.takeIf { it.to == move.to }?.let { parent.positions[parent.ply - 1].capturedPiece(it) }
        val won = if (position.isCapture(move)) position.see(move) - Facts.pieceValue(regained) else 0
        if (succeeds && won >= PieceType.PAWN.value && Tactics.balance(position, lines.played, regained?.type) * 2 >= won) {
            val captured = position.capturedPiece(move)!!
            findings += TacticalFinding.WinsMaterial(captured, position.capturedSquare(move)!!, position.see(move))
        }

        val threats = Facts.threatenedMates(position, side.opposite)
        if (threats.isNotEmpty() && Facts.mateInOneMoves(next).isEmpty()) {
            val threat = threats.first()
            val passed = position.passTurn()
            findings += TacticalFinding.StopsMateThreat(threat, passed?.san(threat) ?: threat.uci)
        }

        oversight(parent, move, quality, prior)?.let { findings += it }
        return findings
    }

    /**
     * What the opponent's best reply wins, when the better move would have
     * lost clearly less. What the move itself captured counts against it, so
     * an even trade is never called a loss.
     */
    private fun allowedTactic(parent: Game, after: Game, quality: QualityAssessment, lines: Variations): Tactic? {
        if (quality.category < QualityCategory.INACCURACY) return null
        val position = parent.current
        val move = lines.played.first()
        val unavoidable = answering(position, lines.best, Tactics::find)?.gain ?: 0
        val difference = materialCost(position, lines)
        // The best line may give up material too, for something in return. Then the engine's loss shows that this one costs more.
        val loss = materialLoss(quality) ?: 0
        fun explains(tactic: Tactic?) = tactic?.takeIf {
            val costsMore = maxOf(it.gain - unavoidable, difference) >= PieceType.PAWN.value || loss >= it.gain
            !it.isMate && costsMore && accountsFor(quality, it) && !fallsAnyway(position, lines.best, victimOf(it), move) &&
                // In a race the pawn walks on either way. What a move gives up there is time.
                !(it.isPawnRun && promotesAnyway(position, lines.best, it))
        }
        explains(answering(position, lines.played, Tactics::find))?.let { return it }

        // Material can come out even while the reply still wins something back elsewhere, at the cost of the better chances.
        return explains(Tactics.find(after.current, lines.played.drop(1)))?.takeIf { it.line[it.payoff].to != move.to }
    }

    /** Reads [line] from the opponent's side, after its first move. What that one took is owed. */
    private fun <T> answering(position: Position, line: List<Move>, read: (Position, List<Move>, PieceType?) -> T): T =
        read(position.play(line.first()), line.drop(1), position.capturedPiece(line.first())?.type)

    /** How much more material the opponent has at the end of the played line than at the end of the best one. */
    private fun materialCost(position: Position, lines: Variations): Int =
        answering(position, lines.played, Tactics::balance) - answering(position, lines.best, Tactics::balance)

    /** Where the piece that [tactic] wins stood at its start. */
    private fun victimOf(tactic: Tactic): Square = originOf(tactic, tactic.line[tactic.payoff].to)

    /** Where the piece that stands on [square] when [tactic] collects stood at its start. */
    private fun originOf(tactic: Tactic, square: Square): Square =
        tactic.line.take(tactic.payoff).foldRight(square) { earlier, at -> if (earlier.to == at) earlier.from else at }

    /** The pawn that [tactic] is about promotes along [other] as well, so that is not what separates the two moves. */
    private fun promotesAnyway(before: Position, other: List<Move>, tactic: Tactic): Boolean =
        tactic.motif == Motif.PROMOTION && Tactics.promotes(before, other, originOf(tactic, tactic.line[tactic.payoff].from))

    /**
     * The piece on [square] is lost in the best line too, so losing it is no
     * reason against [move]. A piece that [move] itself put in danger is the
     * player's own doing either way.
     */
    private fun fallsAnyway(before: Position, best: List<Move>, square: Square, move: Move) =
        square != move.to && Tactics.falls(before, best, square)

    /**
     * The engine sees a loss of about this size. A gain with full compensation
     * is not why a move is worse, and neither is a pawn that falls later on
     * when the move cost a rook. A piece for a pawn is reason enough for any loss.
     */
    private fun accountsFor(quality: QualityAssessment, tactic: Tactic): Boolean {
        val loss = quality.lossCp ?: return true
        return materialLoss(quality)!! >= minOf(EXPOSED_LOSS_CP, tactic.gain / 2) &&
            (tactic.isDirect || tactic.gain >= PIECE_FOR_A_PAWN || tactic.gain * MAX_LOSS_RATIO >= loss)
    }

    /** The loss on the scale of piece values. Scores flatten out in a decided game, so a loss there counts double. */
    private fun materialLoss(quality: QualityAssessment): Int? {
        return quality.lossCp?.let { if (quality.isDecided) it * 2 else it }
    }

    /** The engine's expected reply captures a piece the move left exposed, or failed to save, or gets to it soon after. */
    private fun exposedPiece(parent: Game, after: Game, lines: Variations, quality: QualityAssessment): TacticalFinding.LeavesPieceExposed? {
        if (quality.category < QualityCategory.INACCURACY) return null
        // Beside a mate a loose piece is not the point, unless the mate is too distant to mention.
        val loss = materialLoss(quality) ?: if (quality.category == QualityCategory.INACCURACY) Int.MAX_VALUE else return null
        val next = after.current
        val reply = looseCapture(next, lines.played.drop(1)) ?: return null
        val captured = next.capturedPiece(reply) ?: return null
        if (loss < minOf(EXPOSED_LOSS_CP, captured.type.value)) return null

        // An even trade on one square leaves nothing exposed, and a piece the best move loses too is no reason against this one.
        val move = after.moves.last()
        val square = next.capturedSquare(reply)!!
        val taken = Facts.pieceValue(parent.current.capturedPiece(move))
        val traded = if (square == move.to) taken else 0
        val worth = next.see(reply) - traded
        if (worth < PieceType.PAWN.value || fallsAnyway(parent.current, lines.best, square, move)) return null
        if (comesBack(parent.current, lines, worth, taken - traded, quality)) return null

        val undefended = Facts.defenders(next, square).isEmpty()
        return TacticalFinding.LeavesPieceExposed(
            square, captured, reply, next.san(reply), undefended,
            alreadyExposed = alreadyExposed(parent.current, reply, captured),
            recaptureLine = recaptureDefense(parent.current, quality.bestMove, reply, captured, square),
        )
    }

    /**
     * Whether most of what a loose piece is [worth] comes back later in the
     * played line, so that losing it is not why the move is worse. What the
     * move itself had [taken] on another square does not count as coming back.
     */
    private fun comesBack(before: Position, lines: Variations, worth: Int, taken: Int, quality: QualityAssessment): Boolean {
        fun isMost(material: Int) = material >= worth - SMALL_RETURN
        val cost = answering(before, lines.played, Tactics::balance) + taken
        if (isMost(cost)) return false

        // When the engine sees all of it as lost, the line only has to show some loss, or a better line without it.
        val loss = materialLoss(quality) ?: 0
        return loss < worth || cost <= 0 && !isMost(materialCost(before, lines))
    }

    /**
     * A capture that wins something by itself and that [line] makes first, or
     * makes later on the same square. In the second case the piece has been
     * loose all along, even if the engine sees something better to do before.
     */
    private fun looseCapture(position: Position, line: List<Move>): Move? {
        val first = line.firstOrNull()?.takeIf(position::isLegal) ?: return null
        if (position.isCapture(first)) return first.takeIf { position.see(it) > 0 }

        val wins = position.legalMoves().filter { position.isCapture(it) && position.see(it) > 0 }
        var current = position
        line.take(SHORT_LINE_PLIES).forEachIndexed { ply, move ->
            if (!current.isLegal(move)) return null
            val square = current.capturedSquare(move)
            if (ply % 2 == 0 && square != null && current.pieceAt(square) == position.pieceAt(square)) {
                wins.filter { position.capturedSquare(it) == square }.maxByOrNull(position::see)?.let { return it }
            }
            current = current.play(move)
        }
        return null
    }

    /** Explain one concrete benefit of the stronger move, without claiming the opponent must capture. */
    private fun recaptureDefense(before: Position, best: Move, capture: Move, victim: Piece, square: Square): List<Move> {
        val defended = before.play(best)
        if (!defended.isLegal(capture) || defended.capturedSquare(capture) != square || defended.capturedPiece(capture) != victim) return emptyList()
        if (defended.see(capture) > 0) return emptyList()

        val afterCapture = defended.play(capture)
        val recapture = afterCapture.legalMoves().firstOrNull {
            afterCapture.capturedSquare(it) == capture.to && afterCapture.see(it) >= 0
        } ?: return emptyList()
        return listOf(best, capture, recapture)
    }

    /** The same winning capture was there before the move: the move did not cause it, it only failed to prevent it. */
    private fun alreadyExposed(position: Position, capture: Move, piece: Piece): Boolean {
        val passed = position.passTurn() ?: return false
        return passed.isLegal(capture) && passed.capturedPiece(capture) == piece && passed.see(capture) > 0
    }

    /** The better move mates or wins material that the played one does not. */
    private fun missedWin(parent: Game, quality: QualityAssessment, lines: Variations, allowed: Tactic?): TacticalFinding.MissedWin? {
        if (quality.category < QualityCategory.INACCURACY) return null
        val position = parent.current
        val best = quality.bestMove
        val tactic = Tactics.find(position, lines.best)

        if (ScoreMath.isWinningMate(quality.bestScore)) {
            if (ScoreMath.isWinningMate(quality.playedScore) || quality.category <= QualityCategory.INACCURACY) return null
            return TacticalFinding.MissedWin(best, quality.bestSan, mate = true, captured = null, line = lines.best, tactic = tactic?.takeIf { it.isMate })
        }
        if (tactic == null || tactic.isMate) return null
        // Both moves take the same piece: what separates them is what the played one allowed.
        val target = position.capturedSquare(best)
        if (allowed != null && target != null && target == position.capturedSquare(lines.played.first())) return null
        val alreadyWon = Tactics.find(position, lines.played)?.gain ?: 0
        if (tactic.gain - alreadyWon < PieceType.PAWN.value || !accountsFor(quality, tactic)) return null
        if (promotesAnyway(position, lines.played, tactic)) return null
        val captured = tactic.won.firstOrNull().takeUnless { tactic.motif == Motif.PROMOTION }?.let { Piece(position.sideToMove.opposite, it) }
        return TacticalFinding.MissedWin(best, quality.bestSan, mate = false, captured = captured, line = tactic.line, tactic = tactic)
    }

    /**
     * The opponent's last decision expected far more than it now gets: its
     * own (difficulty-limited) search did not see this move. Concessions are
     * excluded: those were deliberate, and are disclosed in the review.
     */
    private fun oversight(parent: Game, move: Move, quality: QualityAssessment, prior: DecisionRecord?): TacticalFinding.OpponentOversight? {
        if (prior == null || prior.selectionBasis == SelectionBasis.DIFFICULTY_CONCESSION) return null
        if (quality.category > QualityCategory.GOOD) return null

        val position = parent.current
        val strikes = position.play(move).isCheckmate() || (position.isCapture(move) && position.see(move) >= PieceType.KNIGHT.value)
        if (!strikes) return null

        val expected = prior.candidates.firstOrNull { it.move == prior.move }?.score ?: return null
        val actual = quality.bestScore.negate()
        val drop = ScoreMath.clampedCp(expected) - ScoreMath.clampedCp(actual)
        return if (drop >= OVERSIGHT_DROP_CP) TacticalFinding.OpponentOversight(prior.id, expected, actual) else null
    }

    private fun sanLine(position: Position, moves: List<Move>): List<String> {
        var current = position
        return moves.map { move ->
            val san = current.san(move)
            current = current.play(move)
            san
        }
    }

    internal companion object {
        // Uncalibrated starting bands (concept Section 10.1).
        private const val COMPARISON_PLIES = 3
        const val BEST_CP = 15
        const val GOOD_CP = 50
        const val INACCURACY_CP = 120
        const val MISTAKE_CP = 300

        const val EXPOSED_LOSS_CP = 120

        /** How much bigger than the material the engine's loss may be before something else must be the reason. */
        private const val MAX_LOSS_RATIO = 4
        private const val PIECE_FOR_A_PAWN = 200

        /** What can come back for a lost piece without making up for it. */
        private const val SMALL_RETURN = 200
        private const val SHORT_LINE_PLIES = 6
        const val OVERSIGHT_DROP_CP = 200
        const val MATE_SLACK_MOVES = 3

        /** A mate further off than this is no lesson once the game is decided. */
        const val NEAR_MATE_MOVES = 3

        fun categorize(best: Score, played: Score): QualityCategory {
            val bestMate = ScoreMath.isWinningMate(best)
            val playedMate = ScoreMath.isWinningMate(played)
            val playedLosing = ScoreMath.isLosingMate(played)
            val bestLosing = ScoreMath.isLosingMate(best)

            return when {
                bestMate && playedMate ->
                    if ((played as Score.Mate).moves > (best as Score.Mate).moves + MATE_SLACK_MOVES) QualityCategory.GOOD else QualityCategory.BEST
                bestMate -> when {
                    !ScoreMath.isDecided(best, played) -> QualityCategory.BLUNDER
                    (best as Score.Mate).moves > NEAR_MATE_MOVES -> QualityCategory.INACCURACY
                    else -> QualityCategory.MISTAKE
                }
                // Only a search of its own can rate the played move above the best one.
                playedMate -> QualityCategory.BEST
                // Lost either way: lasting nearly as long as the best defense counts as best.
                bestLosing && playedLosing ->
                    if (-(played as Score.Mate).moves < -(best as Score.Mate).moves - MATE_SLACK_MOVES) QualityCategory.GOOD else QualityCategory.BEST
                bestLosing -> QualityCategory.BEST
                playedLosing -> {
                    val distant = -(played as Score.Mate).moves > NEAR_MATE_MOVES
                    if (distant && ScoreMath.isDecided(best, played)) QualityCategory.INACCURACY else QualityCategory.BLUNDER
                }
                else -> byLoss(best as Score.Centipawns, played as Score.Centipawns)
            }
        }

        private fun byLoss(best: Score.Centipawns, played: Score.Centipawns): QualityCategory {
            val loss = best.cp - played.cp
            val raw = when {
                loss <= BEST_CP -> QualityCategory.BEST
                loss <= GOOD_CP -> QualityCategory.GOOD
                loss <= INACCURACY_CP -> QualityCategory.INACCURACY
                loss <= MISTAKE_CP -> QualityCategory.MISTAKE
                else -> QualityCategory.BLUNDER
            }
            return if (ScoreMath.isDecided(best, played) && raw > QualityCategory.INACCURACY) QualityCategory.INACCURACY else raw
        }
    }
}
