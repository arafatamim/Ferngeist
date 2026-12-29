package com.tamimarafat.ferngeist.feature.chat.ui.transcript.seam

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.agentclientprotocol.model.ContentBlock
import com.tamimarafat.ferngeist.core.model.ChatCompaction
import com.tamimarafat.ferngeist.core.model.ChatNotice
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost
import com.tamimarafat.ferngeist.feature.chat.ui.details.ContentBlockRuns

@Preview(name = "Notices and compaction", widthDp = 400, heightDp = 640)
@Preview(name = "Narrow, large font, RTL", widthDp = 280, heightDp = 800, fontScale = 2f, locale = "ar")
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun NoticeAndCompactionPreview() {
    val host = MarkdownHost(null, null, null, null, null, null)
    MaterialExpressiveTheme {
        Surface {
            Column {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    TranscriptSeam("Resumed")
                    NoticeSeam(ChatNotice(ChatNotice.INFO, "Model changed to a smaller one"), rails = null)
                    NoticeSeam(
                        ChatNotice(ChatNotice.ERROR, "Quota nearly exhausted", "Resets at midnight."),
                        rails = null,
                    )
                    CompactionSeam(ChatCompaction("a"), host, rails = null)
                    CompactionSeam(
                        ChatCompaction("b", ChatCompaction.FAILED, error = "Out of memory"),
                        host,
                        rails = null,
                    )
                    TranscriptSeam("Context compacted", expanded = true, icon = Icons.Rounded.Info)
                    ContentBlockRuns(
                        listOf(ContentBlock.Text("**Retained:** the build fix and the open review notes.")),
                        host,
                        onImageClick = {},
                    )
                }
            }
        }
    }
}
