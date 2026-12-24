// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import ch.lkmc.chessandcocoa.R
import ch.lkmc.chessandcocoa.chess.OutcomeReason
import ch.lkmc.chessandcocoa.chess.Piece
import ch.lkmc.chessandcocoa.chess.Side
import ch.lkmc.chessandcocoa.chess.Square
import ch.lkmc.chessandcocoa.coach.evidence.MarkedSquare
import ch.lkmc.chessandcocoa.coach.evidence.SquareRole
import ch.lkmc.chessandcocoa.coach.teach.CommentaryLevel
import ch.lkmc.chessandcocoa.coach.teach.Hint
import ch.lkmc.chessandcocoa.coach.teach.MoveComparison
import ch.lkmc.chessandcocoa.coach.teach.MoveExample
import ch.lkmc.chessandcocoa.coach.teach.OpponentIntent
import ch.lkmc.chessandcocoa.coach.teach.PracticeResult
import ch.lkmc.chessandcocoa.coach.teach.TeachingEvent
import ch.lkmc.chessandcocoa.session.EvidenceFrame
import ch.lkmc.chessandcocoa.session.EvidenceLine
import ch.lkmc.chessandcocoa.session.Phase
import ch.lkmc.chessandcocoa.session.PracticeState
import ch.lkmc.chessandcocoa.session.SessionState
import ch.lkmc.chessandcocoa.ui.board.ChoiceGlyph
import ch.lkmc.chessandcocoa.ui.board.MarkGlyph
import ch.lkmc.chessandcocoa.ui.board.pieceName
import ch.lkmc.chessandcocoa.ui.board.roleLabel
import ch.lkmc.chessandcocoa.ui.common.IdeaMeaning
import ch.lkmc.chessandcocoa.ui.common.MoveHeading
import ch.lkmc.chessandcocoa.ui.theme.CocoaTheme
import ch.lkmc.chessandcocoa.ui.theme.Space
import ch.lkmc.chessandcocoa.ui.theme.TABULAR_FIGURES

/** Whose turn it is, in calm words; announced to screen readers when it changes. */
@Composable
fun StatusRow(state: SessionState, modifier: Modifier = Modifier) {
    val record = state.record ?: return
    val outcome = record.outcome
    val practice = state.practice
    val text = when (state.phase) {
        Phase.HUMAN_TURN -> when {
            practice != null -> stringResource(R.string.practice_find, practice.playedSan)
            state.board?.checkSquare != null -> stringResource(R.string.status_your_move_check)
            else -> stringResource(R.string.status_your_move)
        }
        Phase.ASSESSING -> stringResource(R.string.status_assessing)
        Phase.OPPONENT_THINKING -> stringResource(R.string.status_thinking)
        Phase.HINTING -> stringResource(R.string.status_hinting)
        Phase.GAME_OVER -> {
            val result = stringResource(
                when (outcome?.winner) {
                    null -> R.string.status_draw
                    record.humanSide -> R.string.status_you_won
                    else -> R.string.status_you_lost
                },
            )
            outcome?.let { stringResource(R.string.status_result, stringResource(reasonLabel(it.reason)), result) } ?: result
        }
        Phase.JUDGED -> practice?.let { verdict(it, state.comparison) }.orEmpty()
        Phase.NO_GAME -> ""
    }
    val busy = state.phase == Phase.ASSESSING || state.phase == Phase.OPPONENT_THINKING || state.phase == Phase.HINTING

    Row(modifier.fillMaxWidth().heightIn(min = STATUS_HEIGHT), verticalAlignment = Alignment.CenterVertically) {
        if (state.phase != Phase.GAME_OVER && state.phase != Phase.JUDGED) {
            state.board?.let { TurnDot(it.sideToMove) }
            Spacer(Modifier.size(Space.m))
        }
        Text(
            text,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            modifier = Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (busy) {
            Spacer(Modifier.size(Space.m))
            CircularProgressIndicator(Modifier.size(PROGRESS_SIZE), color = MaterialTheme.colorScheme.secondary, strokeWidth = 2.dp)
        }
    }
}

/** How a try at a practice position went. */
@Composable
private fun verdict(practice: PracticeState, comparison: MoveComparison?): String = when {
    practice.result == PracticeResult.SOLVED -> stringResource(R.string.practice_solved)
    practice.answerShown && comparison != null -> stringResource(R.string.practice_answer, comparison.choiceSan)
    practice.result == PracticeResult.BETTER -> stringResource(R.string.practice_better, practice.playedSan)
    practice.result == PracticeResult.REPEATED -> stringResource(if (practice.card.isOwn) R.string.practice_repeated else R.string.practice_repeated_new)
    else -> stringResource(R.string.practice_missed)
}

/** A small disc in the colour of the side to move, described for screen readers. */
@Composable
private fun TurnDot(side: Side) {
    val description = stringResource(if (side == Side.WHITE) R.string.turn_white else R.string.turn_black)
    val fill = if (side == Side.WHITE) CocoaTheme.colors.turnWhite else CocoaTheme.colors.turnBlack
    val edge = MaterialTheme.colorScheme.outline
    Canvas(Modifier.size(TURN_DOT).semantics { contentDescription = description }) {
        drawCircle(fill)
        drawCircle(edge, style = Stroke(1.dp.toPx()))
    }
}

/** Replaces the status line while "Show me why" is on the board, so the two can never be confused. */
@Composable
fun EvidenceBanner(modifier: Modifier = Modifier) {
    val title = stringResource(R.string.evidence_title)
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.medium,
        // A pane title makes screen readers announce the replay as it appears.
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) { paneTitle = title },
    ) {
        Row(Modifier.padding(horizontal = Space.m, vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_visibility), contentDescription = null)
            Column(Modifier.padding(start = Space.m)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.evidence_live_untouched), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** The selected piece and both sides of the pressure on its square. */
data class Protection(
    val square: Square,
    val piece: Piece,
    val defenders: List<Pair<Square, Piece>>,
    val attackers: List<Pair<Square, Piece>>,
    val replies: List<String>,
)

/**
 * The coaching panel: how a selected piece is protected, the teaching points
 * for this turn, any hint, and the legend for the marks on the board. One
 * point per event (Section 4.3).
 */
@Composable
fun CoachPanel(
    state: SessionState,
    marks: List<MarkedSquare>,
    protection: Protection?,
    comparison: MoveComparison?,
    onCompare: () -> Unit,
    feedbackHidden: Boolean,
    onToggleFeedback: () -> Unit,
    onShowWhy: (TeachingEvent) -> Unit,
    history: HistoryPlacement,
) {
    val scroll = key(state.record?.gameId, state.record?.revision, state.hint?.level, protection?.square) { rememberScrollState() }
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = Space.gutter, vertical = Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        protection?.let { ProtectionNote(it) }
        state.hint?.let { HintNote(it) }
        val explained = comparison != null && state.events.any(comparison::belongsTo)
        if (comparison != null && !explained) LastChoice(comparison, onCompare)
        if (marks.isNotEmpty() && protection == null) MarkLegend(marks.map { it.role }.toSet())
        state.opponentIntent?.let { IntentNote(it) }
        val practice = state.practice
        if (state.events.isNotEmpty()) {
            // In practice the explanation is the point, so there is nothing to hide.
            Notes(state.events, feedbackHidden, onToggleFeedback.takeIf { practice == null }, onShowWhy, comparison, onCompare, practice?.advice)
        } else if (practice?.advice != null) {
            Advice(stringResource(R.string.practice_remember), practice.advice, Modifier.widthIn(max = Space.readingWidth))
        }
        val reading = state.reading
        if (reading != null && state.preferences.commentary != CommentaryLevel.QUIET && !feedbackHidden && state.hint == null && protection == null) {
            Column(Modifier.widthIn(max = Space.readingWidth), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                // Seeing what my last move did is half of a practice position, so there it takes a hint to be told.
                if (practice == null) {
                    Text(reading.question, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    reading.changes.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
                Text(reading.material, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                if (practice != null || reading.changes.isEmpty()) Text(stringResource(R.string.inspect_piece), style = MaterialTheme.typography.bodySmall)
            }
        }

        if (history == HistoryPlacement.IN_PANEL) MoveHistory(state.moves, HistoryLayout.FLOW)
    }
}

@Composable
private fun LastChoice(comparison: MoveComparison, onCompare: () -> Unit) {
    val same = comparison.alternative == null
    val summary = when {
        same -> stringResource(R.string.choice_same, comparison.playedSan)
        comparison.similarScores -> stringResource(R.string.choice_close, comparison.choiceSan, comparison.playedSan)
        else -> stringResource(R.string.choice_pair, comparison.playedSan, comparison.choiceSan)
    }
    Surface(
        onClick = onCompare,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth().heightIn(min = Space.touchTarget),
    ) {
        Row(
            Modifier.padding(horizontal = Space.m, vertical = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            ChoiceGlyph()
            Text(summary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(stringResource(if (same) R.string.choice_replay else R.string.choice_compare), style = MaterialTheme.typography.labelLarge)
            Icon(painterResource(R.drawable.ic_chevron_right), null, modifier = Modifier.size(16.dp))
        }
    }
}

/** A board fact the player could count themselves, so it is not a hint and marks nothing as assisted. */
@Composable
private fun ProtectionNote(protection: Protection) {
    val count = protection.defenders.size
    val summary = if (count == 0) stringResource(R.string.protection_none) else pluralStringResource(R.plurals.protection_count, count, count)
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.widthIn(max = Space.readingWidth)) {
        Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Text(
                stringResource(R.string.piece_on_square, pieceName(protection.piece), protection.square.name).replaceFirstChar(Char::titlecase),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() },
            )
            // Announce the attackers and defenders together on each tap.
            Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                if (protection.attackers.isNotEmpty()) {
                    Text(stringResource(R.string.attacked_by), style = MaterialTheme.typography.bodyLarge)
                    Participants(protection.attackers, SquareRole.ATTACKER)
                }
                Text(summary, style = MaterialTheme.typography.bodyLarge)
                Participants(protection.defenders, SquareRole.DEFENDER)
                if (protection.replies.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MarkGlyph(SquareRole.THREAT)
                        Text(stringResource(R.string.capture_possible), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = Space.s))
                    }
                    protection.replies.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
    }
}

@Composable
private fun Participants(pieces: List<Pair<Square, Piece>>, role: SquareRole) {
    pieces.forEach { (square, piece) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            MarkGlyph(role)
            Text(stringResource(R.string.piece_on_square, pieceName(piece), square.name), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = Space.s))
        }
    }
}

@Composable
private fun IntentNote(intent: OpponentIntent) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.widthIn(max = Space.readingWidth),
    ) {
        Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.intent_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).semantics { heading() })
                Text(intent.moveLabel, style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TABULAR_FIGURES), modifier = Modifier.padding(start = Space.s))
            }
            Text(intent.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            Text(stringResource(R.string.intent_assisted_note), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Teaching events as one quiet surface: the move, then what it means, then the way to see why. */
@Composable
private fun Notes(
    events: List<TeachingEvent>,
    hidden: Boolean,
    onToggle: (() -> Unit)?,
    onShowWhy: (TeachingEvent) -> Unit,
    comparison: MoveComparison?,
    onCompare: () -> Unit,
    remember: String?,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.widthIn(max = Space.readingWidth)) {
        Column(Modifier.padding(start = Space.l, end = Space.s, top = Space.s, bottom = Space.m)) {
            events.forEachIndexed { index, event ->
                if (index > 0) HorizontalDivider(Modifier.padding(vertical = Space.s, horizontal = Space.xs), color = MaterialTheme.colorScheme.outlineVariant)
                Note(
                    event,
                    hidden,
                    onShowWhy = { onShowWhy(event) },
                    toggle = if (index == 0) onToggle else null,
                    comparison = comparison?.takeIf { it.belongsTo(event) },
                    onCompare = onCompare,
                    remember = remember,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Note(
    event: TeachingEvent,
    hidden: Boolean,
    onShowWhy: () -> Unit,
    toggle: (() -> Unit)?,
    comparison: MoveComparison?,
    onCompare: () -> Unit,
    remember: String?,
) {
    var explained by rememberSaveable(event.id) { mutableStateOf(false) }
    // The touch target of "Hide" already sets the heading apart from the text under it.
    Column {
        Row(Modifier.heightIn(min = Space.touchTarget), verticalAlignment = Alignment.CenterVertically) {
            // The name of the idea would give away what "Hide" is meant to hide.
            MoveHeading(event.moveLabel, event.idea.takeUnless { hidden }, event.tone, explained, { explained = !explained }, Modifier.weight(1f))
            toggle?.let {
                TextButton(onClick = it) {
                    Icon(painterResource(if (hidden) R.drawable.ic_visibility else R.drawable.ic_visibility_off), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Text(stringResource(if (hidden) R.string.feedback_show else R.string.feedback_hide), modifier = Modifier.padding(start = ButtonDefaults.IconSpacing))
                }
            }
        }
        if (hidden) return@Column

        if (explained) IdeaMeaning(event.idea, Modifier.padding(end = Space.s, bottom = Space.m))
        val canShowWhy = event.expanded.isNotEmpty() || event.evidence != null || event.marks.isNotEmpty()
        val showWhyLabel = stringResource(R.string.feedback_show_why)
        Text(
            event.brief,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier
                .heightIn(min = Space.touchTarget)
                .then(if (canShowWhy) Modifier.clickable(onClickLabel = showWhyLabel, role = Role.Button, onClick = onShowWhy) else Modifier)
                .padding(end = Space.s)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        val takeaway = Modifier.padding(top = Space.s, end = Space.s)
        event.nextTime?.let { Advice(stringResource(R.string.feedback_next_time), it, takeaway) }
        remember?.let { Advice(stringResource(R.string.practice_remember), it, takeaway) }
        if (!canShowWhy && comparison == null) return@Column

        FlowRow(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            if (canShowWhy) {
                FilledTonalButton(onClick = onShowWhy, contentPadding = NOTE_BUTTON_PADDING, modifier = Modifier.heightIn(min = Space.touchTarget)) {
                    Text(stringResource(R.string.feedback_show_why))
                    Icon(painterResource(R.drawable.ic_arrow_forward), contentDescription = null, modifier = Modifier.padding(start = ButtonDefaults.IconSpacing).size(ButtonDefaults.IconSize))
                }
            }
            comparison?.let {
                // The dashed arrow is the one on the board, so it says which move this is.
                TextButton(onClick = onCompare, contentPadding = NOTE_BUTTON_PADDING, modifier = Modifier.heightIn(min = Space.touchTarget)) {
                    ChoiceGlyph()
                    Text(stringResource(R.string.choice_compare_with, it.choiceSan), modifier = Modifier.padding(start = Space.s))
                }
            }
        }
    }
}

/** The habit that would have prevented the mistake, set apart from what happened in this position. */
@Composable
private fun Advice(label: String, advice: String, modifier: Modifier = Modifier) {
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(label) }
            append(" ")
            append(advice)
        },
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier,
    )
}

@Composable
private fun HintNote(hint: Hint) {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.widthIn(max = Space.readingWidth)) {
        Row(Modifier.padding(Space.l)) {
            Icon(painterResource(R.drawable.ic_lightbulb), contentDescription = null, modifier = Modifier.padding(top = Space.xxs))
            Column(Modifier.padding(start = Space.m), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(hint.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                hint.examples.drop(1).forEach { example ->
                    Text(stringResource(R.string.hint_compare, example.annotations.first()), style = MaterialTheme.typography.bodyMedium)
                }
                Text(stringResource(R.string.hint_assisted_note), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** The marks on the board and what they mean, in the board's own shapes and colours. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MarkLegend(roles: Set<SquareRole>, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(Space.l), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        SquareRole.entries.filter { it in roles }.forEach { role ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                MarkGlyph(role)
                Text(
                    stringResource(roleLabel(role)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = Space.xs),
                )
            }
        }
    }
}

/**
 * The words that go with "Show me why": the move, its point, the line as
 * steps to jump between, and the further explanation.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EvidencePanel(event: TeachingEvent, frames: List<EvidenceFrame>, step: Int, line: EvidenceLine, onStep: (Int) -> Unit, onLine: (EvidenceLine) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.gutter, vertical = Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Column(Modifier.widthIn(max = Space.readingWidth), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            var explained by rememberSaveable(event.id) { mutableStateOf(false) }
            MoveHeading(event.moveLabel, event.idea, event.tone, explained, { explained = !explained })
            if (explained) IdeaMeaning(event.idea)
            Text(event.brief, style = MaterialTheme.typography.bodyLarge)
        }

        if (event.alternative != null) {
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                StepChip(stringResource(R.string.evidence_your_move), line == EvidenceLine.MAIN) { onLine(EvidenceLine.MAIN) }
                StepChip(stringResource(R.string.evidence_alternative), line == EvidenceLine.ALTERNATIVE) { onLine(EvidenceLine.ALTERNATIVE) }
            }
            if (line == EvidenceLine.ALTERNATIVE) Text(stringResource(R.string.evidence_recapture_example), style = MaterialTheme.typography.bodyMedium)
        }

        if (frames.size > 1) {
            val continuation = if (line == EvidenceLine.ALTERNATIVE) event.alternative else event.evidence
            val start = stringResource(if (continuation?.fromPly == event.ply) R.string.evidence_start_after else R.string.evidence_start_before)
            Text(
                stringResource(R.string.evidence_line_step, step + 1, frames.size),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.secondary,
            )
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                frames.forEachIndexed { index, frame ->
                    StepChip(label = frame.san ?: start, selected = index == step, onClick = { onStep(index) })
                }
            }
        }
        val frame = frames.getOrNull(step)
        val next = frames.getOrNull(step + 1)
        next?.board?.lastMove?.let { move ->
            // Name the pre-move piece, including pawns about to promote.
            val piece = frame?.board?.pieces?.get(move.from) ?: return@let
            Text(
                stringResource(R.string.evidence_next_move, pieceName(piece), move.from.name, move.to.name, next.san.orEmpty()),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        val marks = frame?.marks.orEmpty()
        if (marks.isNotEmpty()) MarkLegend(marks.map { it.role }.toSet())

        event.expanded.forEach { line ->
            Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.widthIn(max = Space.readingWidth))
        }
        event.nextTime?.let { Advice(stringResource(R.string.feedback_next_time), it, Modifier.widthIn(max = Space.readingWidth)) }
    }
}

/** Switch examples at their common root. The toolbar walks the illustrated line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PreviewPanel(source: ExampleSource, examples: List<MoveExample>, index: Int, step: Int, onSelect: (Int) -> Unit) {
    val example = examples[index]
    val scroll = key(index, step) { rememberScrollState() }
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = Space.gutter, vertical = Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        if (examples.size > 1) {
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                examples.forEachIndexed { i, option ->
                    val san = option.line.sans.first()
                    val label = when {
                        source == ExampleSource.HINT -> san
                        i == 0 -> stringResource(R.string.choice_you, san)
                        else -> stringResource(R.string.choice_coach, san)
                    }
                    StepChip(label, i == index) { onSelect(i) }
                }
            }
        }
        val actual = source == ExampleSource.LAST_MOVE && index == 0
        val lineLabel = if (actual) R.string.choice_actual else R.string.hint_line
        Text(stringResource(lineLabel, example.line.sans.joinToString("  ")), style = MaterialTheme.typography.titleSmall)
        val annotation = when {
            step == 0 && source == ExampleSource.LAST_MOVE -> R.string.choice_before
            step == 0 -> R.string.hint_try
            step % 2 == 1 -> R.string.hint_you
            else -> R.string.hint_reply
        }
        Text(
            stringResource(annotation, example.annotations[maxOf(0, step - 1)]),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (source == ExampleSource.LAST_MOVE && step == 0 && examples.size == 2) {
            val other = examples[1 - index].annotations.first()
            Text(stringResource(if (index == 0) R.string.choice_coach else R.string.choice_you, other), style = MaterialTheme.typography.bodyMedium)
        }
        if (step > 0 && step < example.annotations.size) {
            Text(stringResource(R.string.choice_next, example.annotations[step]), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** One position of the replayed line; selecting it shows that position on the board. */
@Composable
private fun StepChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = if (selected) colors.secondary else colors.surfaceContainerHigh,
        contentColor = if (selected) colors.onSecondary else colors.onSurface,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier
            .heightIn(min = Space.touchTarget)
            .clip(MaterialTheme.shapes.small)
            .selectable(selected = selected, onClick = onClick, role = Role.Tab),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TABULAR_FIGURES),
            modifier = Modifier.padding(horizontal = Space.m, vertical = Space.m),
        )
    }
}

fun reasonLabel(reason: OutcomeReason): Int = when (reason) {
    OutcomeReason.CHECKMATE -> R.string.result_checkmate
    OutcomeReason.STALEMATE -> R.string.result_stalemate
    OutcomeReason.INSUFFICIENT_MATERIAL -> R.string.result_insufficient
    OutcomeReason.FIFTY_MOVE_RULE -> R.string.result_fifty_moves
    OutcomeReason.THREEFOLD_REPETITION -> R.string.result_repetition
    OutcomeReason.RESIGNATION -> R.string.result_resignation
}

private val STATUS_HEIGHT = 40.dp
private val PROGRESS_SIZE = 18.dp
private val TURN_DOT = 14.dp

/** Narrower than the default, so that both actions of a note share a line on a phone. */
private val NOTE_BUTTON_PADDING = PaddingValues(horizontal = Space.l, vertical = Space.s)
