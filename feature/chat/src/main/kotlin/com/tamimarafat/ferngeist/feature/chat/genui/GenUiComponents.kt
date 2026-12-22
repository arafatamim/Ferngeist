package com.tamimarafat.ferngeist.feature.chat.genui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.openui.annotations.OpenUIComponent
import com.openui.compose.OpenUIChildren
import com.openui.lang.OpenUIValue
import com.tamimarafat.ferngeist.feature.chat.genui.chart.ChartBlock
import com.tamimarafat.ferngeist.feature.chat.genui.chart.ChartKind
import com.tamimarafat.ferngeist.feature.chat.genui.map.ArchMapBlock
import com.tamimarafat.ferngeist.feature.chat.genui.replies.ReplyChips
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownTheme
import androidx.compose.material3.Text as MaterialText

/*
 * The components a `openui` fence may draw. Function names are the OpenUI wire names; parameters in
 * order are the positional props the model writes, and the KDoc summary is the prop description the
 * generated spec carries. `modifier` is the only parameter that is not a prop. Nested lists
 * (`series`, `nodes`, `edges`, `options`) arrive raw: the generated decoder drops a malformed
 * item, and the component would draw without it.
 *
 * The hint taught the agent this exact catalogue before the switch, so the names and prop order are
 * a wire contract: renaming one breaks every transcript that used it.
 */

/** A titled container. */
@OpenUIComponent
@Composable
internal fun Card(
    title: String,
    children: OpenUIChildren,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(
                    color = MarkdownTheme.colors.surfaceMuted.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(14.dp),
                ).border(
                    width = 1.dp,
                    color = MarkdownTheme.colors.borderMuted.copy(alpha = 0.75f),
                    shape = RoundedCornerShape(14.dp),
                ).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        MaterialText(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
        )
        children()
    }
}

/** A run of text. */
@OpenUIComponent
@Composable
internal fun Text(
    text: String,
    modifier: Modifier = Modifier,
    variant: String? = null,
) {
    MaterialText(
        text = text,
        modifier = modifier,
        style =
            if (variant == "heading") {
                MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
            } else {
                MaterialTheme.typography.bodyLarge
            },
        color = MaterialTheme.colorScheme.onSurface,
    )
}

/** A chart of one or more series. */
@OpenUIComponent
@Composable
@NonRestartableComposable
internal fun Chart(
    kind: ChartKind,
    title: String,
    series: List<OpenUIValue>,
    modifier: Modifier = Modifier,
    unit: String? = null,
) {
    ChartBlock(
        kind = kind,
        title = title,
        series = series,
        unit = unit,
        modifier = modifier,
    )
}

/** An architecture map of modules and the relations between them. */
@OpenUIComponent
@Composable
internal fun ArchMap(
    title: String,
    nodes: List<OpenUIValue>,
    modifier: Modifier = Modifier,
    edges: List<OpenUIValue>? = null,
) {
    ArchMapBlock(
        title = title,
        nodes = nodes,
        edges = edges.orEmpty(),
        modifier = modifier,
    )
}

/** Options the user can put in the composer. Only a fence that ends the reply may draw them. */
@OpenUIComponent
@Composable
@NonRestartableComposable
internal fun SuggestedReplies(
    options: List<OpenUIValue>,
    modifier: Modifier = Modifier,
) {
    ReplyChips(options = options, modifier = modifier)
}
