@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.tamimarafat.ferngeist.feature.chat.ui.details

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.ToolCallContent
import com.agentclientprotocol.model.ToolKind
import com.tamimarafat.ferngeist.core.common.ui.dismissSheet
import com.tamimarafat.ferngeist.core.common.ui.handCursor
import com.tamimarafat.ferngeist.core.common.ui.onEscapeKey
import com.tamimarafat.ferngeist.core.common.ui.rememberEscapeFocusAnchor
import com.tamimarafat.ferngeist.core.git.ui.DiffRenderer
import com.tamimarafat.ferngeist.core.git.ui.git.GitTooltip
import com.tamimarafat.ferngeist.core.model.ChatImageData
import com.tamimarafat.ferngeist.core.model.ToolCallDisplay
import com.tamimarafat.ferngeist.feature.chat.IncrementalMarkdown
import com.tamimarafat.ferngeist.feature.chat.R
import com.tamimarafat.ferngeist.feature.chat.artifact.ui.ArtifactHost
import com.tamimarafat.ferngeist.feature.chat.markdown.image.TranscriptImageLoader
import com.tamimarafat.ferngeist.feature.chat.ui.AGENT_TEXT_MAX_LINES
import com.tamimarafat.ferngeist.feature.chat.ui.ImageFullscreenViewer
import com.tamimarafat.ferngeist.feature.chat.ui.RenderedMarkdown
import com.tamimarafat.ferngeist.feature.chat.ui.TerminalRenderer
import com.tamimarafat.ferngeist.feature.chat.ui.audio.AudioPlaybackController
import com.tamimarafat.ferngeist.feature.chat.ui.content.ContentBlockRenderer
import com.tamimarafat.ferngeist.feature.chat.ui.files.diffs
import com.tamimarafat.ferngeist.feature.chat.ui.files.displayLabel
import com.tamimarafat.ferngeist.feature.chat.ui.files.fileLocation
import com.tamimarafat.ferngeist.feature.chat.ui.files.gitFallbackDiffs
import com.tamimarafat.ferngeist.feature.chat.ui.files.titleWithFile
import com.tamimarafat.ferngeist.feature.chat.ui.toolCallStatusLabel
import com.tamimarafat.ferngeist.feature.chat.ui.toolKindLabel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import com.tamimarafat.ferngeist.core.git.R as GitR

@Composable
internal fun ToolCallDetailsSheet(
    toolCall: ToolCallDisplay,
    onDismiss: () -> Unit,
    artifactHost: ArtifactHost?,
    audioPlaybackController: AudioPlaybackController?,
    fileOpener: ((List<String>, Int?) -> Unit)?,
) {
    // A diff can outrun the screen, and the git fallback that fills one lands after the sheet
    // opens, so the sheet's content grows under the reader. PartiallyExpanded is anchored at half
    // the screen, so a sheet that opens on a still-empty body settles there once the diff arrives:
    // leaving it out leaves only positions the growing content cannot drop the sheet to.
    val sheetState =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
    val scope = rememberCoroutineScope()
    val escapeFocus = rememberEscapeFocusAnchor()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 12.dp)
                    .verticalScroll(rememberScrollState())
                    // Key events reach the active focus target and its ancestors only, and this
                    // sheet needs an escape target even when its content has no focusable item.
                    .focusRequester(escapeFocus)
                    .focusTarget()
                    .onEscapeKey { scope.dismissSheet(sheetState, onDismiss) },
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ToolCallDetailsHeader(toolCall, fileOpener)
            ToolCallDetailsBody(toolCall, artifactHost, audioPlaybackController)
        }
    }
}

@Composable
private fun ToolCallDetailsHeader(
    toolCall: ToolCallDisplay,
    fileOpener: ((List<String>, Int?) -> Unit)?,
) {
    val defaultToolCallLabel = stringResource(R.string.chat_tool_call)
    val toolCallSheetTitle = toolCall.titleWithFile().ifBlank { defaultToolCallLabel }
    // An edit's diff and a read's slice both show only part of the file.
    val openableLocation =
        toolCall.fileLocation()?.takeIf { toolCall.kind == ToolKind.EDIT || toolCall.kind == ToolKind.READ }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                text = toolCallSheetTitle,
                style = MaterialTheme.typography.bodyLarge,
                // Same reason as the permission sheet: an agent can dump an entire transcript
                // into the tool title, so cap it rather than let it push the body off-screen.
                maxLines = AGENT_TEXT_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (openableLocation != null && fileOpener != null) {
                val label = stringResource(GitR.string.chat_file_open_full)
                GitTooltip(label) {
                    IconButton(
                        onClick = { fileOpener(listOf(openableLocation.path), openableLocation.line?.toInt()) },
                        modifier = Modifier.size(32.dp).handCursor(),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Description,
                            contentDescription = label,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
        val openLocationLabel = stringResource(GitR.string.chat_file_open_full)
        toolCall.locations.orEmpty().forEach { location ->
            Text(
                text = location.displayLabel(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier =
                    fileOpener?.let { open ->
                        Modifier
                            .clickable(onClickLabel = openLocationLabel) {
                                open(listOf(location.path), location.line?.toInt())
                            }.handCursor()
                    } ?: Modifier,
            )
        }
        toolCall.kind?.let { kind ->
            Text(
                text = toolKindLabel(kind),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        toolCall.status?.let { status ->
            Text(
                text = toolCallStatusLabel(status),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ColumnScope.ToolCallDetailsBody(
    toolCall: ToolCallDisplay,
    artifactHost: ArtifactHost?,
    audioPlaybackController: AudioPlaybackController?,
) {
    if (!toolCall.permissionOptions.isNullOrEmpty()) {
        Text(
            text = stringResource(R.string.chat_awaiting_permission),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (toolCall.kind == ToolKind.EXECUTE) {
        val rawInput = toolCall.rawInput
        val displayText = rawInput?.toString()
        if (!displayText.isNullOrBlank()) RawToolText(displayText)
    }

    val reported = toolCall.content.orEmpty()
    val gitDiffs = toolCall.gitFallbackDiffs()
    // No reported diff: git's, when gitFallbackDiffs has one, else the one rebuilt from the call's input.
    val content =
        if (reported.any { it is ToolCallContent.Diff }) reported else reported + gitDiffs.ifEmpty { toolCall.diffs() }
    if (content.isNotEmpty()) {
        content.forEach { tc ->
            when (tc) {
                is ToolCallContent.Content ->
                    ContentBlockRenderer(
                        block = tc.content,
                        artifactHost = artifactHost,
                        audioPlaybackController = audioPlaybackController,
                    )

                is ToolCallContent.Diff -> {
                    // Nested inside the sheet's vertical scroll column,
                    // so render rows eagerly without an inner lazy list.
                    DiffRenderer(tc, scrollable = false)
                }

                is ToolCallContent.Terminal -> TerminalRenderer(tc)
            }
        }
    } else {
        val rawOutput = toolCall.rawOutput
        if (rawOutput != null) {
            RawToolText(rawOutput.toString())
        } else {
            Text(
                text = stringResource(GitR.string.chat_no_tool_output),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A call's raw JSON input or output: code, so monospaced and copyable rather than parsed as markdown. */
@Composable
private fun RawToolText(text: String) {
    SelectionContainer {
        Text(text = text, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
    }
}

@Composable
internal fun ThoughtDetailsSheet(
    thought: List<ContentBlock>,
    onDismiss: () -> Unit,
    artifactHost: ArtifactHost?,
    transcriptImages: TranscriptImageLoader?,
    quoteSelection: ((String) -> Unit)?,
    audioPlaybackController: AudioPlaybackController?,
) {
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
    val scope = rememberCoroutineScope()
    val escapeFocus = rememberEscapeFocusAnchor()
    val contentSize = thought.sumOf { if (it is ContentBlock.Text) it.text.length else 1 }
    var fullscreenImage by remember { mutableStateOf<ChatImageData?>(null) }
    val scroll = rememberScrollState()
    // Growing while open means the thought is live, so the sheet follows it down; settled
    // reasoning never grows and stays at the top. Scrolling up stops the follow, and scrolling
    // back to the end resumes it.
    val openedLength = remember { contentSize }
    var follow by remember { mutableStateOf(false) }
    var touched by remember { mutableStateOf(false) }
    SideEffect(contentSize) { if (contentSize > openedLength && !touched) follow = true }
    LaunchedEffect(scroll) {
        snapshotFlow { scroll.isScrollInProgress }.drop(1).filter { !it }.collect {
            touched = true
            follow = scroll.value >= scroll.maxValue
        }
    }
    LaunchedEffect(scroll) {
        snapshotFlow { if (follow) scroll.maxValue else null }.filterNotNull().collect { scroll.scrollTo(it) }
    }
    fullscreenImage?.let { image -> ImageFullscreenViewer(image = image, onDismiss = { fullscreenImage = null }) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 12.dp)
                    .verticalScroll(scroll)
                    // Key events reach the active focus target and its ancestors only, and this
                    // sheet needs an escape target even when its content has no focusable item.
                    .focusRequester(escapeFocus)
                    .focusTarget()
                    .onEscapeKey { scope.dismissSheet(sheetState, onDismiss) },
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.chat_reasoning),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }

            val blocks = remember(thought) { thought.foldThoughtText() }
            blocks.forEachIndexed { index, block ->
                if (block is ContentBlock.Text) {
                    // Each contiguous text run has its own incremental markdown engine.
                    val markdown = remember(index) { IncrementalMarkdown() }
                    val document = remember(block.text) { markdown.update(block.text).let { markdown.document } }
                    RenderedMarkdown(
                        text = block.text,
                        document = document,
                        artifactHost = artifactHost,
                        transcriptImages = transcriptImages,
                        quoteSelection = quoteSelection,
                        inlineChips = null,
                    )
                } else {
                    ContentBlockRenderer(
                        block = block,
                        onImageClick = { fullscreenImage = it },
                        artifactHost = artifactHost,
                        audioPlaybackController = audioPlaybackController,
                    )
                }
            }
        }
    }
}

private fun List<ContentBlock>.foldThoughtText(): List<ContentBlock> =
    buildList {
        val text = StringBuilder()
        this@foldThoughtText.forEach { block ->
            if (block is ContentBlock.Text) {
                text.append(block.text)
            } else {
                if (text.isNotEmpty()) add(ContentBlock.Text(text.toString()))
                text.clear()
                add(block)
            }
        }
        if (text.isNotEmpty()) add(ContentBlock.Text(text.toString()))
    }
