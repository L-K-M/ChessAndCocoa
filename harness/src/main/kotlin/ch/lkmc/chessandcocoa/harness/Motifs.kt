// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.harness

import ch.lkmc.chessandcocoa.chess.Move
import ch.lkmc.chessandcocoa.chess.Position
import ch.lkmc.chessandcocoa.coach.tactics.Motif
import ch.lkmc.chessandcocoa.coach.tactics.Tactics
import java.io.File

private val THEMES = mapOf(
    Motif.BACK_RANK_MATE to setOf("backRankMate"),
    Motif.SMOTHERED_MATE to setOf("smotheredMate"),
    Motif.MATE to setOf("mate"),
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

/**
 * How well [Tactics] names the idea in puzzles that Lichess has already
 * labelled. Reads tab-separated id, FEN, moves, rating and themes; the first
 * move is the mistake that sets the puzzle up. A puzzle can carry several
 * themes and gets one motif, so only the share that agrees is meaningful.
 */
internal fun motifs(puzzles: File) {
    val results = puzzles.readLines().filter { it.isNotBlank() }.map { line ->
        val (id, fen, moves, _, themes) = line.split('\t')
        val line = moves.split(' ').map(Move::parseUci)
        val start = Position.fromFen(fen).play(line.first())
        Labelled(id, start, line.drop(1), themes.split(' ').toSet())
    }

    println("| Named | Puzzles | Lichess agrees | Share |")
    println("|---|---|---|---|")
    results.groupBy { it.motif }.entries.sortedByDescending { it.value.size }.forEach { (motif, group) ->
        val themes = THEMES[motif]
        val agree = themes?.let { group.count { puzzle -> puzzle.themes.any(it::contains) } }
        println("| ${motif ?: "nothing"} | ${group.size} | ${agree ?: "n/a"} | ${agree?.let { "${100 * it / group.size}%" } ?: "n/a"} |")
    }
    THEMES.entries.filter { it.key != Motif.MATE }.forEach { (motif, themes) ->
        val group = results.filter { puzzle -> puzzle.themes.any(themes::contains) }
        val named = group.groupingBy { it.motif }.eachCount().entries.sortedByDescending { it.value }.take(6)
        System.err.println("${themes.first()} (${group.size}): ${named.joinToString { "${it.key} ${it.value}" }}")
        group.filter { it.motif != motif }.take(14).forEach { System.err.println("   ${it.describe()}") }
        results.filter { it.motif == motif && it.themes.none(themes::contains) }.take(14).forEach { System.err.println(" ! ${it.describe()}") }
    }
}

private class Labelled(val id: String, val start: Position, val line: List<Move>, val themes: Set<String>) {
    val tactic = Tactics.find(start, line)
    val motif = tactic?.motif

    fun describe(): String {
        var position = start
        val sans = line.map { move -> position.san(move).also { position = position.play(move) } }
        return "$id ${start.fen()} | ${sans.joinToString(" ")} | $motif ${tactic?.attacker}->${tactic?.targets} via ${tactic?.via} won ${tactic?.won} paid ${tactic?.paid} | $themes"
    }
}
