package com.tamimarafat.ferngeist.feature.chat.genui.findings

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.adamglin.compose.markdown.core.model.BlockNode
import com.tamimarafat.ferngeist.core.common.ui.handCursor
import com.tamimarafat.ferngeist.feature.chat.IncrementalMarkdown
import com.tamimarafat.ferngeist.feature.chat.R
import com.tamimarafat.ferngeist.feature.chat.artifact.reference.fileEvidence
import com.tamimarafat.ferngeist.feature.chat.artifact.reference.fileLink
import com.tamimarafat.ferngeist.feature.chat.artifact.ui.ArtifactAccess
import com.tamimarafat.ferngeist.feature.chat.artifact.ui.LocalTurnPaths
import com.tamimarafat.ferngeist.feature.chat.genui.fencePlacement
import com.tamimarafat.ferngeist.feature.chat.markdown.CodeBlock
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownBlockStyles
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownBlocks
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownInlineStyles
import com.tamimarafat.ferngeist.feature.chat.markdown.toAnnotatedString
import com.tamimarafat.ferngeist.feature.chat.ui.LocalWorkspaceFiles
import com.tamimarafat.ferngeist.feature.chat.ui.LocalWorkspaceRoot

private const val COLLAPSED_DETAIL_LINES = 3

// The checkbox and the gap after it, so everything under a title lines up with it.
private val textInset = 36.dp

/**
 * A `findings` fence draws as a list to choose from. One it cannot read stays a code block, as does
 * any fence where there is no composer to take the choice.
 */
@Composable
internal fun FindingsFenceBlock(
    block: BlockNode.FencedCodeBlock,
    styles: MarkdownBlockStyles,
    host: MarkdownHost,
    growing: Boolean,
    modifier: Modifier = Modifier,
) {
    val open = growing && !block.isClosed
    val findings = remember(block, open) { readFindings(block.literal, open) }
    if (findings != null && host.reply != null) {
        FindingsList(
            findings = findings,
            styles = styles.inline,
            onOpenFile = host.artifacts?.openFile,
            onFix = host.reply.takeUnless { open },
            modifier = modifier,
        )
    } else if (!open) {
        CodeBlock(
            literal = block.literal,
            languageHint = block.languageHint,
            infoString = block.infoString,
            isClosed = block.isClosed,
            styles = styles,
            modifier = modifier,
        )
    }
}

/**
 * [onFix] takes the message for the ticked findings; it fills the composer's draft and never sends.
 * It is null while the list is still being written, when nothing can be ticked yet.
 */
@Composable
private fun FindingsList(
    findings: List<Finding>,
    styles: MarkdownInlineStyles,
    onOpenFile: ((List<String>, Int?) -> Unit)?,
    onFix: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var ticked by rememberTicked(findings)
    // A long press on a row would select its text instead of ticking it.
    DisableSelection {
        Column(modifier = modifier.fillMaxWidth()) {
            FindingsHeader(
                total = findings.size,
                ticked = ticked.size,
                enabled = onFix != null,
                onTickAll = { all -> ticked = if (all) findings.indices.toSet() else emptySet() },
            )
            findings.forEachIndexed { index, finding ->
                HorizontalDivider()
                FindingRow(
                    finding = finding,
                    styles = styles,
                    ticked = index in ticked,
                    onTick = { on -> ticked = if (on) ticked + index else ticked - index },
                    enabled = onFix != null,
                    onOpenFile = onOpenFile,
                )
            }
            HorizontalDivider()
            FixButton(
                findings = findings.filterIndexed { index, _ -> index in ticked },
                onFix = onFix,
                modifier = Modifier.align(Alignment.End).padding(top = 12.dp),
            )
        }
    }
}

/**
 * Saved with the findings it belongs to: rememberSaveable restores by position alone, so ticks made
 * on one list would otherwise land on whatever list holds the slot after a reload. The key is text,
 * as an enum's own hash changes with the process.
 */
@Composable
private fun rememberTicked(findings: List<Finding>) =
    findings.toString().hashCode().let { key ->
        val saver =
            listSaver<Set<Int>, Int>(
                save = { ticked -> listOf(key) + ticked },
                restore = { saved -> if (saved.first() == key) saved.drop(1).toSet() else emptySet() },
            )
        rememberSaveable(findings, stateSaver = saver) { mutableStateOf(emptySet<Int>()) }
    }

@Composable
private fun FindingsHeader(
    total: Int,
    ticked: Int,
    enabled: Boolean,
    onTickAll: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text =
                if (ticked == 0) {
                    pluralStringResource(R.plurals.findings_count, total, total)
                } else {
                    stringResource(R.string.findings_selected, ticked, total)
                },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        val all = ticked == total
        TextButton(onClick = { onTickAll(!all) }, enabled = enabled) {
            Text(stringResource(if (all) R.string.findings_clear else R.string.findings_select_all))
        }
    }
}

@Composable
private fun FindingRow(
    finding: Finding,
    styles: MarkdownInlineStyles,
    ticked: Boolean,
    onTick: (Boolean) -> Unit,
    enabled: Boolean,
    onOpenFile: ((List<String>, Int?) -> Unit)?,
) {
    var expanded by rememberSaveable(finding) { mutableStateOf(false) }
    var cut by remember(finding) { mutableStateOf(false) }
    val tint = if (ticked) MaterialTheme.colorScheme.primary.copy(alpha = 0.1f) else Color.Transparent
    Column(modifier = Modifier.fillMaxWidth().background(tint).padding(horizontal = 8.dp)) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = ticked, enabled = enabled, role = Role.Checkbox, onValueChange = onTick)
                    .handCursor(enabled)
                    .padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Checkbox(checked = ticked, onCheckedChange = null, enabled = enabled)
            FindingText(finding, styles, expanded = expanded, onCut = { cut = it }, modifier = Modifier.weight(1f))
        }
        Row(
            modifier = Modifier.heightIn(min = 48.dp).padding(start = textInset),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SeverityLabel(finding.severity)
            finding.location?.let { FileLink(it, onOpenFile, Modifier.weight(1f, fill = false)) }
            if (cut || expanded) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.findings_less else R.string.findings_more))
                }
            }
        }
    }
}

/** [onCut] learns whether the collapsed detail lost text; an expanded one says nothing about that. */
@Composable
private fun FindingText(
    finding: Finding,
    styles: MarkdownInlineStyles,
    expanded: Boolean,
    onCut: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(rememberInline(finding.title, styles), style = MaterialTheme.typography.titleMedium)
        if (finding.detail.isNotEmpty()) {
            Text(
                text = rememberInline(finding.detail, styles),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (expanded) Int.MAX_VALUE else COLLAPSED_DETAIL_LINES,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!expanded) onCut(it.hasVisualOverflow) },
            )
        }
    }
}

@Composable
private fun SeverityLabel(severity: Severity) {
    val colors = MaterialTheme.colorScheme
    // The theme has no warning color.
    val warning = if (colors.surface.luminance() < 0.5f) Color(0xFFF0C048) else Color(0xFF7A5900)
    val (label, color) =
        when (severity) {
            Severity.HIGH -> R.string.findings_high to colors.error
            Severity.MEDIUM -> R.string.findings_medium to warning
            Severity.LOW -> R.string.findings_low to colors.onSurfaceVariant
        }
    Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = color)
}

/** The file's name and line; a tap opens it there. Plain text when it names no file of the project. */
@Composable
private fun FileLink(
    location: FindingLocation,
    onOpenFile: ((List<String>, Int?) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val turnPaths = LocalTurnPaths.current
    val workspace = LocalWorkspaceFiles.current
    val cwd = LocalWorkspaceRoot.current
    val files =
        remember(location, turnPaths, workspace, cwd) {
            // Null means several of the turn's files share the name, so no one of them is right.
            fileEvidence(location.path.removePrefix("./"), turnPaths, workspace)
                ?.ifEmpty { listOfNotNull(fileLink(location.path, cwd)?.first) }
                .orEmpty()
        }
    val opener = onOpenFile.takeIf { files.isNotEmpty() }
    Text(
        text = location.text.substringAfterLast('/'),
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
        color = if (opener != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.MiddleEllipsis,
        modifier =
            if (opener == null) {
                modifier
            } else {
                modifier
                    .clickable(role = Role.Button) { opener(files, location.line) }
                    .handCursor()
                    .heightIn(min = 48.dp)
                    .wrapContentHeight()
            },
    )
}

@Composable
private fun FixButton(
    findings: List<Finding>,
    onFix: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val single = findings.size == 1
    val intro = stringResource(if (single) R.string.findings_fix_one_message else R.string.findings_fix_many_message)
    Button(
        onClick = { onFix?.invoke(fixRequest(intro, findings)) },
        enabled = onFix != null && findings.isNotEmpty(),
        modifier = modifier,
    ) {
        Text(
            when {
                findings.isEmpty() -> stringResource(R.string.findings_fix_none)
                single -> stringResource(R.string.findings_fix_one)
                else -> stringResource(R.string.findings_fix_many, findings.size)
            },
        )
    }
}

/** [text] with its inline markdown drawn, since agents write names as code. */
@Composable
private fun rememberInline(
    text: String,
    styles: MarkdownInlineStyles,
): AnnotatedString =
    remember(text, styles) {
        val blocks = IncrementalMarkdown().apply { update(text) }.document.blocks
        val paragraph = blocks.singleOrNull() as? BlockNode.Paragraph
        // Code spans are sized for body text; here they follow the line they sit in.
        val inline = styles.copy(code = styles.code.copy(fontSize = TextUnit.Unspecified))
        paragraph?.children?.toAnnotatedString(inline) ?: AnnotatedString(text)
    }

private const val PREVIEW_FINDINGS = """
I found four problems. The first one can leak a pairing token, so I would fix it before you merge.

```findings
- [high] Pairing token is written to the log (gateway-client/src/main/kotlin/gateway/PairingClient.kt:88)
  A failed pairing logs the whole request, including the token.
- [high] Local approval card stays after a scope switch (app/notification/ChatNotificationPolicy.kt:51)
  A background `NEEDS_ATTENTION` chat posts a `Local` card. If the hub registers the chat again with a `gatewaySourceId`, `reconcileManual` is skipped and nothing cancels that card, so a gateway request posts a second alert and the old one renews forever.
- [medium] Large files are read on the main thread (feature/chat/ui/FileSheet.kt:61)
  Opening a 5 MB file freezes the screen.
- [low] Unused parameter in `SessionMessageReducer` (acp-bridge/session/SessionMessageReducer.kt:27)
  Nothing uses it any more.
```
"""

@Composable
private fun PreviewReply() {
    val blocks = remember { IncrementalMarkdown().apply { update(PREVIEW_FINDINGS) }.document.blocks }
    val fences = fencePlacement(blocks, growing = false, endsReply = true)
    val files = ArtifactAccess({}, { _, _ -> }, { emptyList() }, { _, _ -> error("no thumbnails") }, { _, _ -> })
    val host = MarkdownHost(files, images = null, audio = null, quote = null, reply = {}, chips = null, fences)
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        CompositionLocalProvider(LocalWorkspaceRoot provides "/work") {
            Surface { MarkdownBlocks(blocks = blocks, host = host, modifier = Modifier.padding(16.dp)) }
        }
    }
}

@Preview(widthDp = 380)
@Composable
internal fun FindingsPreview() = PreviewReply()

@Preview(widthDp = 380, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun FindingsDarkPreview() = PreviewReply()
