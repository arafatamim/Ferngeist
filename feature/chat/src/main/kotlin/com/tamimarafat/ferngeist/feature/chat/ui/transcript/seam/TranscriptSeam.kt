package com.tamimarafat.ferngeist.feature.chat.ui.transcript.seam

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.core.common.ui.handCursor
import com.tamimarafat.ferngeist.feature.chat.R

/**
 * Perforated seam across the transcript. A rewind marker on a tear line reads as "the
 * conversation's earlier part is off-screen": at the top of a transcript reattached without
 * history replay (`session/resume`), so an empty one does not look like a fresh chat. Compactions
 * and agent notices sit on the same seam, each under its own [icon].
 *
 * A non-null [expanded] makes the centre a disclosure for what the caller draws below.
 */
@Composable
internal fun TranscriptSeam(
    label: String,
    modifier: Modifier = Modifier,
    expanded: Boolean? = null,
    onToggle: () -> Unit = {},
    icon: ImageVector = Icons.Rounded.History,
    iconLabel: String? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SeamRule()
        Row(
            modifier = if (expanded == null) Modifier else seamDisclosure(expanded, onToggle),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = iconLabel,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                // Announces a status change on screen; a label first composed says nothing.
                modifier = Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (expanded != null) {
                Icon(
                    imageVector =
                        when (expanded) {
                            true -> Icons.Rounded.KeyboardArrowDown
                            false -> Icons.AutoMirrored.Rounded.KeyboardArrowRight
                        },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        SeamRule()
    }
}

/** No minimum height, so every seam is spaced alike: Compose widens the tap target to 48dp itself. */
@Composable
private fun seamDisclosure(
    expanded: Boolean,
    onToggle: () -> Unit,
): Modifier {
    val state = stringResource(if (expanded) R.string.chat_seam_expanded else R.string.chat_seam_collapsed)
    return Modifier
        .clip(MaterialTheme.shapes.small)
        .handCursor()
        .clickable(role = Role.Button, onClick = onToggle)
        .semantics { stateDescription = state }
        .padding(horizontal = 4.dp)
}

/** Dashed rule drawn inline; `RowScope` receiver so both sides share one weight. */
@Composable
private fun RowScope.SeamRule() {
    val seamColor = MaterialTheme.colorScheme.outlineVariant
    Spacer(
        modifier =
            Modifier
                .weight(1f)
                .height(1.dp)
                .drawBehind {
                    drawLine(
                        color = seamColor,
                        start = Offset.Zero,
                        end = Offset(size.width, 0f),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
                    )
                },
    )
}
