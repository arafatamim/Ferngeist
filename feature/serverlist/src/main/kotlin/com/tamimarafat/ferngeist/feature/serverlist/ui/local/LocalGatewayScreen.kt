package com.tamimarafat.ferngeist.feature.serverlist.ui.local

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.core.common.ui.formContentMaxWidth
import com.tamimarafat.ferngeist.core.common.ui.handCursor
import com.tamimarafat.ferngeist.core.common.ui.loading.ContainedLoadingIndicator
import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.feature.serverlist.R
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayFailure
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayPhase
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayStep
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayUiState
import com.tamimarafat.ferngeist.gateway.porthole.GatewayInstallPart
import com.tamimarafat.ferngeist.core.common.R as CommonR

// One hero size for every phase so the header holds still while setup moves on.
private val heroSize = 96.dp
private val heroIconSize = 40.dp

/** Sets up, or repairs, the gateway that runs on this phone in Porthole. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LocalGatewayScreen(
    state: LocalGatewayUiState,
    onNavigateBack: () -> Unit,
    onSetUp: (name: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val defaultName = stringResource(R.string.serverlist_local_gateway_default_name)
    var name by rememberSaveable { mutableStateOf(defaultName) }
    val motion = MaterialTheme.motionScheme
    val onBack = confirmLeaving(state.phase, onNavigateBack)

    Scaffold(modifier = modifier) { padding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier.formContentMaxWidth().fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                LocalGatewayTopBar(
                    title = stringResource(CommonR.string.common_on_this_device),
                    onNavigateBack = onBack,
                )
                Card(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    shape = MaterialTheme.shapes.extraLarge,
                ) {
                    AnimatedContent(
                        targetState = state.phase,
                        // One key for all of the work: the checklist moves on in place.
                        contentKey = { if (it is LocalGatewayPhase.Working) LocalGatewayPhase.Working::class else it },
                        transitionSpec = {
                            fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec())
                        },
                        label = "LocalGatewayPhase",
                    ) { phase ->
                        PhaseContent(phase, configured = state.existing != null) {
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it },
                                label = { Text(stringResource(R.string.serverlist_add_gateway_name_label)) },
                                placeholder = { Text(defaultName) },
                                singleLine = true,
                                keyboardOptions =
                                    KeyboardOptions(
                                        capitalization = KeyboardCapitalization.Sentences,
                                        imeAction = ImeAction.Done,
                                    ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                PhaseActions(
                    phase = state.phase,
                    configured = state.existing != null,
                    onSetUp = { onSetUp(name.ifBlank { defaultName }) },
                )
            }
        }
    }
}

/** Leaving ends setup, so once it installs or starts something, back asks first. */
@Composable
private fun confirmLeaving(
    phase: LocalGatewayPhase,
    onLeave: () -> Unit,
): () -> Unit {
    var asking by rememberSaveable { mutableStateOf(false) }
    val busy = phase is LocalGatewayPhase.Working && phase.step != LocalGatewayStep.ACCESS
    BackHandler(enabled = busy) { asking = true }
    if (busy && asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.serverlist_local_gateway_leave_title)) },
            text = { Text(stringResource(R.string.serverlist_local_gateway_leave_body)) },
            confirmButton = {
                TextButton(onClick = onLeave, modifier = Modifier.handCursor()) {
                    Text(stringResource(R.string.serverlist_local_gateway_leave_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { asking = false }, modifier = Modifier.handCursor()) {
                    Text(stringResource(R.string.serverlist_local_gateway_leave_dismiss))
                }
            },
        )
    }
    return { if (busy) asking = true else onLeave() }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LocalGatewayTopBar(
    title: String,
    onNavigateBack: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FilledTonalIconButton(onClick = onNavigateBack, modifier = Modifier.handCursor()) {
            Icon(
                Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(R.string.serverlist_back_desc),
            )
        }
        Text(text = title, style = MaterialTheme.typography.titleLargeEmphasized)
    }
}

/** The end of a failed command's output, selectable so it can go into a bug report. */
@Composable
internal fun LocalGatewayFailureDetail(
    detail: String,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth(),
    ) {
        SelectionContainer {
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(12.dp),
            )
        }
    }
}

/** The phase's hero, headline and explanation, centered in the card. A first setup adds [nameField]. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PhaseContent(
    phase: LocalGatewayPhase,
    configured: Boolean,
    nameField: @Composable ColumnScope.() -> Unit,
) {
    val copy = phase.describe(configured)
    val firstSetup = phase == LocalGatewayPhase.Ready && !configured
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (copy == null) return@Box
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            PhaseHero(copy.icon)
            Text(
                text = stringResource(copy.title),
                style = MaterialTheme.typography.headlineMediumEmphasized,
                textAlign = TextAlign.Center,
                // Setup moves on by itself, so a screen reader has to hear each phase.
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            copy.body?.let {
                Text(
                    text = stringResource(it),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            if (phase == LocalGatewayPhase.Ready) BetaNote()
            if (firstSetup || phase is LocalGatewayPhase.Working) {
                LocalGatewayChecklist(
                    working = phase as? LocalGatewayPhase.Working,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            (phase as? LocalGatewayPhase.Failed)?.detail?.let { LocalGatewayFailureDetail(it) }
            if (firstSetup) nameField()
        }
    }
}

/** Says what to expect of agents on a phone, and where to report or fix what goes wrong. */
@Composable
private fun BetaNote() {
    val colors = MaterialTheme.colorScheme
    val body = stringResource(R.string.serverlist_local_gateway_beta_body)
    val linkLabel = stringResource(R.string.serverlist_local_gateway_beta_link)
    val issuesUrl = stringResource(R.string.github_repo_url)
    val linkStyles = TextLinkStyles(SpanStyle(color = colors.primary, textDecoration = TextDecoration.Underline))
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainerHighest,
        contentColor = colors.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text =
                buildAnnotatedString {
                    append(body)
                    append(' ')
                    withLink(LinkAnnotation.Url(issuesUrl, linkStyles)) { append(linkLabel) }
                },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(12.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PhaseHero(icon: ImageVector?) {
    if (icon == null) {
        ContainedLoadingIndicator(modifier = Modifier.size(heroSize).keepScreenOn())
        return
    }
    Box(
        modifier =
            Modifier
                .size(heroSize)
                .clip(MaterialShapes.Cookie9Sided.toShape())
                .background(MaterialTheme.colorScheme.tertiaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.size(heroIconSize),
        )
    }
}

/** The phase's main action and, when a retry alone may not help, the way into Porthole. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ColumnScope.PhaseActions(
    phase: LocalGatewayPhase,
    configured: Boolean,
    onSetUp: () -> Unit,
) {
    if (phase == LocalGatewayPhase.Checking || phase is LocalGatewayPhase.Working) return
    val openPorthole = rememberPortholeOpener()
    val link = phase.describe(configured)?.link
    val missing = phase == LocalGatewayPhase.PortholeMissing
    val height = ButtonDefaults.MediumContainerHeight
    val label =
        when {
            missing -> R.string.serverlist_local_gateway_get_porthole
            phase is LocalGatewayPhase.Failed -> R.string.serverlist_local_gateway_try_again
            configured -> R.string.serverlist_local_gateway_check
            else -> R.string.serverlist_local_gateway_set_up
        }
    Button(
        onClick = { if (missing) openPorthole(PortholeLink.DOWNLOAD) else onSetUp() },
        shapes = ButtonDefaults.shapesFor(height),
        contentPadding = ButtonDefaults.contentPaddingFor(height),
        modifier = Modifier.fillMaxWidth().heightIn(min = height).handCursor(),
    ) {
        Text(stringResource(label), style = ButtonDefaults.textStyleFor(height))
    }
    if (link != null && !missing) {
        TextButton(
            onClick = { openPorthole(link) },
            modifier = Modifier.align(Alignment.CenterHorizontally).handCursor(),
        ) {
            Text(stringResource(link.label))
        }
    }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 892)
@Composable
private fun LocalGatewayReadyPreview() {
    MaterialExpressiveTheme {
        LocalGatewayScreen(LocalGatewayUiState(LocalGatewayPhase.Ready), onNavigateBack = {}, onSetUp = {})
    }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 892)
@Composable
private fun LocalGatewayConfiguredPreview() {
    MaterialExpressiveTheme {
        LocalGatewayScreen(
            LocalGatewayUiState(
                LocalGatewayPhase.Ready,
                existing = GatewaySource(name = "This phone", host = "porthole.invalid", gatewayCredential = ""),
            ),
            onNavigateBack = {},
            onSetUp = {},
        )
    }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 892)
@Composable
private fun LocalGatewayInstallingPreview() {
    MaterialExpressiveTheme {
        LocalGatewayScreen(
            LocalGatewayUiState(LocalGatewayPhase.Working(LocalGatewayStep.INSTALL, GatewayInstallPart.NODE)),
            onNavigateBack = {},
            onSetUp = {},
        )
    }
}

@Preview(showBackground = true, widthDp = 412, heightDp = 892)
@Composable
private fun LocalGatewayFailedPreview() {
    MaterialExpressiveTheme {
        LocalGatewayScreen(
            LocalGatewayUiState(
                LocalGatewayPhase.Failed(LocalGatewayFailure.START_FAILED, "listen tcp: address already in use"),
            ),
            onNavigateBack = {},
            onSetUp = {},
        )
    }
}
