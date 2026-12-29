package com.tamimarafat.ferngeist.feature.chat.ui.transcript.seam

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.tamimarafat.ferngeist.feature.chat.ui.BubbleReveals
import com.tamimarafat.ferngeist.feature.chat.ui.FoldBody
import com.tamimarafat.ferngeist.feature.chat.ui.scroll.ActiveRails

/**
 * A seam with [detail] folded under it, closed until tapped; without any it is a plain seam.
 * [seam] draws the seam itself from the disclosure state it is given.
 */
@Composable
internal fun FoldingSeam(
    key: String,
    rails: ActiveRails?,
    detail: (@Composable () -> Unit)?,
    seam: @Composable (expanded: Boolean?, onToggle: () -> Unit) -> Unit,
) {
    var opened by rememberSaveable(key) { mutableStateOf(false) }
    // Details that are cleared take the disclosure with them, closed.
    SideEffect(detail == null) { if (detail == null) opened = false }
    Column(modifier = Modifier.fillMaxWidth()) {
        seam(opened.takeIf { detail != null }) { opened = !opened }
        FoldBody(open = opened && detail != null, reveals = remember { BubbleReveals(emptyMap(), rails) }) {
            detail?.invoke()
        }
    }
}
