// SPDX-License-Identifier: GPL-3.0-or-later
package ch.lkmc.chessandcocoa.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ch.lkmc.chessandcocoa.R
import ch.lkmc.chessandcocoa.coach.teach.Idea
import ch.lkmc.chessandcocoa.coach.teach.Tone
import ch.lkmc.chessandcocoa.ui.theme.Space
import ch.lkmc.chessandcocoa.ui.theme.TABULAR_FIGURES

/** The top bar every screen shares: back, a serif title with an optional line under it, actions. */
@Composable
fun ScreenTopBar(
    title: String,
    onBack: () -> Unit,
    subtitle: String? = null,
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    scrollBehavior: TopAppBarScrollBehavior? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = {
            Column {
                Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                subtitle?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        navigationIcon = { IconAction(R.drawable.ic_arrow_back, stringResource(R.string.action_back), onBack) },
        actions = actions,
        windowInsets = windowInsets,
        scrollBehavior = scrollBehavior,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    )
}

/** A 48 dp icon button with a spoken label. */
@Composable
fun IconAction(@DrawableRes icon: Int, label: String, onClick: () -> Unit, enabled: Boolean = true) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(painterResource(icon), contentDescription = label)
    }
}

/** A quiet section title, announced as a heading. */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.secondary,
        modifier = modifier.padding(top = Space.s, bottom = Space.xs).semantics { heading() },
    )
}

/** A move label such as "3... Nf6", set in tabular figures on a soft tone-coloured pill. */
@Composable
fun NotationChip(text: String, container: Color, content: Color, modifier: Modifier = Modifier) {
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.small, modifier = modifier) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TABULAR_FIGURES),
            modifier = Modifier.padding(horizontal = Space.s, vertical = Space.xxs),
        )
    }
}

/**
 * A move and, when it has one, the usual name of the idea behind it:
 * "14... Bc2" and "Discovered attack". Tapping the name calls [onExplain];
 * [IdeaMeaning] belongs below the heading while [explained].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MoveHeading(label: String, idea: Idea?, tone: Tone, explained: Boolean, onExplain: () -> Unit, modifier: Modifier = Modifier) {
    val (container, content) = toneColors(tone)
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        if (label.isNotEmpty()) NotationChip(label, container, content, Modifier.align(Alignment.CenterVertically))
        idea?.let {
            val centered = Modifier.align(Alignment.CenterVertically)
            if (it.meaning == null) {
                Text(it.name, style = MaterialTheme.typography.titleSmall, modifier = centered.semantics { heading() })
            } else {
                IdeaName(it.name, explained, onExplain, centered)
            }
        }
    }
}

@Composable
private fun IdeaName(name: String, explained: Boolean, onExplain: () -> Unit, modifier: Modifier) {
    val action = if (explained) stringResource(R.string.idea_close) else stringResource(R.string.idea_explain, name)
    Row(
        modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = action, role = Role.Button, onClick = onExplain)
            .heightIn(min = Space.touchTarget)
            .padding(horizontal = Space.xs)
            .semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, style = MaterialTheme.typography.titleSmall)
        Icon(
            painterResource(R.drawable.ic_help),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = Space.xs).size(HELP_ICON),
        )
    }
}

/** What the name in a [MoveHeading] stands for. */
@Composable
fun IdeaMeaning(idea: Idea?, modifier: Modifier = Modifier) {
    val meaning = idea?.meaning ?: return
    Text(
        meaning,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** Pill colours for a teaching point's tone. The tone is a second channel only: the words carry the meaning. */
@Composable
fun toneColors(tone: Tone): Pair<Color, Color> = when (tone) {
    Tone.SERIOUS -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    Tone.ENCOURAGING -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    Tone.CALM -> MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurface
}

private val HELP_ICON = 18.dp
