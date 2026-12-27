package com.tamimarafat.ferngeist.feature.chat.genui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Modifier
import com.openui.annotations.OpenUIComponent
import com.openui.lang.OpenUIValue
import com.tamimarafat.ferngeist.feature.chat.genui.map.ArchMapBlock
import com.tamimarafat.ferngeist.feature.chat.genui.replies.ReplyChips

/*
 * The components a `openui` fence may draw. Function names are the OpenUI wire names; parameters in
 * order are the positional props the model writes, and the KDoc summary is the prop description the
 * generated spec carries. `modifier` is the only parameter that is not a prop. Nested lists
 * (`nodes`, `edges`, `options`) arrive raw: the generated decoder drops a malformed
 * item, and the component would draw without it.
 *
 * The hint taught the agent this exact catalogue before the switch, so the names and prop order are
 * a wire contract: renaming one breaks every transcript that used it.
 */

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
