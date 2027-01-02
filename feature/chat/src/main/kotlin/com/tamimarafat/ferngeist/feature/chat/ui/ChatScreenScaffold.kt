package com.tamimarafat.ferngeist.feature.chat.ui

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.blur.BlurRadiusSpec
import androidx.compose.ui.graphics.blur.BlurStop
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tamimarafat.ferngeist.core.common.ui.SessionSharedBoundsKey
import com.tamimarafat.ferngeist.core.common.ui.motion.rememberReduceMotion
import com.tamimarafat.ferngeist.core.git.ui.FilePickerSheet
import com.tamimarafat.ferngeist.core.git.ui.FileSheet
import com.tamimarafat.ferngeist.core.git.ui.git.GitCompareUi
import com.tamimarafat.ferngeist.core.git.ui.git.GitStatusSheet
import com.tamimarafat.ferngeist.core.model.isSeam
import com.tamimarafat.ferngeist.feature.chat.ChatIntent
import com.tamimarafat.ferngeist.feature.chat.ChatViewModel
import com.tamimarafat.ferngeist.feature.chat.OnSwitchSession
import com.tamimarafat.ferngeist.feature.chat.R
import com.tamimarafat.ferngeist.feature.chat.SwitcherUiState
import com.tamimarafat.ferngeist.feature.chat.artifact.ui.rememberArtifactAccess
import com.tamimarafat.ferngeist.feature.chat.localizeChatError
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost
import com.tamimarafat.ferngeist.feature.chat.markdown.files.ChatFileMarkdownRenderer
import com.tamimarafat.ferngeist.feature.chat.ui.audio.AudioPlaybackController
import com.tamimarafat.ferngeist.feature.chat.ui.composer.fullscreen.ComposerMode
import com.tamimarafat.ferngeist.feature.chat.ui.flight.PromptFlightOverlay
import com.tamimarafat.ferngeist.feature.chat.ui.transcript.seam.NoticeAnnouncer
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalSharedTransitionApi::class,
)
@Composable
internal fun ChatScreenScaffold(
    screenState: ChatScreenState,
    sessionId: String,
    fallbackTitle: String,
    viewModel: ChatViewModel,
    onNavigateBack: () -> Unit,
    onSwitchSession: OnSwitchSession,
    sharedTransitionScope: SharedTransitionScope,
    animatedContentScope: AnimatedContentScope,
    audioPlaybackController: AudioPlaybackController?,
    quoteSelection: ((String) -> Unit)?,
    replyDraft: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    showBackButton: Boolean = true,
    sharedBoundsEnabled: Boolean = true,
) {
    val coroutineScope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    // Hover of a drag over this pane, reported by the content receiver below and read by the
    // composer's button: while it is true the button shows what the drop would do.
    var dropTargetActive by remember { mutableStateOf(false) }
    val nothingToAttachMessage = stringResource(R.string.chat_attach_nothing_found)

    // Suppressed while the workspace shows the session list beside this chat. The list's
    // session card registers both of these keys for the same session, so two nodes claiming
    // one key made the shell animate to nothing: the chat pane's top bar rendered with no
    // title, no model subtitle and no cwd, visible only in semantics. One claimant restores it.
    val transitionModifier =
        if (sharedBoundsEnabled) {
            with(sharedTransitionScope) {
                Modifier.sharedBounds(
                    sharedContentState =
                        rememberSharedContentState(
                            key = SessionSharedBoundsKey(sessionId),
                        ),
                    animatedVisibilityScope = animatedContentScope,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(),
                )
            }
        } else {
            Modifier
        }

    Box(
        modifier =
            transitionModifier
                .fillMaxSize()
                .then(modifier)
                .background(MaterialTheme.colorScheme.surface)
                // The pane, not the composer: a drag anywhere over the conversation is a drop
                // onto the composer's attachments, and the field below still finds this
                // receiver on its ancestors for paste.
                .composerContentReceiver(
                    canSendImages = screenState.state.canSendImages,
                    canSendFiles = screenState.state.supportsEmbeddedContext,
                    canSendAudio = screenState.state.canSendAudio,
                    onUris = screenState.actions.attachUris,
                    onDragHoverChange = { dropTargetActive = it },
                    onNothingToAttach = {
                        coroutineScope.launch {
                            screenState.mutations.snackbarHostState.showSnackbar(nothingToAttachMessage)
                        }
                    },
                ),
    ) {
        val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
        // Chrome-style switch: the whole chat rides the bubble drag 1:1 in the
        // layout phase (no recomposition per frame), springs back or flies off
        // on release. The surface behind is the plain background.
        val chatOffset = remember { Animatable(0f) }

        val switcherState by viewModel.switcherUiState.collectAsStateWithLifecycle()
        val flights = screenState.mutations.promptFlights
        val reduceMotion = rememberReduceMotion()
        SideEffect { flights.enabled = !reduceMotion }

        Box(
            modifier = Modifier.fillMaxSize().offset { IntOffset(chatOffset.value.roundToInt(), 0) },
        ) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = Color.Transparent,
                topBar = {
                    ChatScreenTopBar(
                        screenState = screenState,
                        sessionId = sessionId,
                        fallbackTitle = fallbackTitle,
                        scrollBehavior = scrollBehavior,
                        coroutineScope = coroutineScope,
                        viewModel = viewModel,
                        onNavigateBack = onNavigateBack,
                        sharedTransitionScope = sharedTransitionScope,
                        animatedContentScope = animatedContentScope,
                        showBackButton = showBackButton,
                        sharedBoundsEnabled = sharedBoundsEnabled,
                    )
                },
            ) { innerPadding ->
                Box(Modifier.fillMaxSize()) {
                    ChatScreenContentOverlays(
                        screenState = screenState,
                        innerPadding = innerPadding,
                        viewModel = viewModel,
                        switcherState = switcherState,
                        onSwitchSession = onSwitchSession,
                        appBarScrollConnection = scrollBehavior.nestedScrollConnection,
                        audioPlaybackController = audioPlaybackController,
                        quoteSelection = quoteSelection,
                        replyDraft = replyDraft,
                    )
                }
            }
            // Outside the scaffold so the growing composer can cover its top bar.
            if (screenState.insets.showComposerToolbar) {
                ChatComposerHost(
                    screenState = screenState,
                    coroutineScope = coroutineScope,
                    focusManager = focusManager,
                    viewModel = viewModel,
                    switcherState = switcherState,
                    chatOffset = chatOffset,
                    onSwitchSession = onSwitchSession,
                    onSwitcherClick = { screenState.mutations.showSwitcherSheet.value = true },
                    dropTargetActive = dropTargetActive,
                    audioPlaybackController = audioPlaybackController,
                    quoteSelection = quoteSelection,
                )
            }
            PromptFlightOverlay(flights, Modifier.matchParentSize().zIndex(PROMPT_FLIGHT_Z))
            ChatScreenSnackbar(screenState)
            // Last, so nothing covers it: accessibility skips what is hidden behind a sibling.
            NoticeAnnouncer(screenState.state)
        }
    }
}

/** Over the composer (1), which a prompt lifts out of, and under the snackbar (2). */
private const val PROMPT_FLIGHT_Z = 1.5f

/** Opens a file in one step, or asks the reader to pick among the [candidates] a shared name could mean. */
@Composable
private fun rememberOpenFile(
    viewModel: ChatViewModel,
    fileCandidates: MutableState<List<String>?>,
): (List<String>, Int?) -> Unit =
    remember(viewModel) {
        { candidates, line ->
            val only = candidates.singleOrNull()
            if (only != null) {
                viewModel.dispatch(ChatIntent.OpenFile(only, line = line))
            } else {
                fileCandidates.value = candidates
            }
        }
    }

// The whole file is read at the revision of the diff it was opened from, so the git sheet says
// what that file is rather than always asking for the working tree.
@Composable
private fun rememberOpenFileAt(
    viewModel: ChatViewModel,
    hasWorkspace: Boolean,
): ((String, String?, String?, String?) -> Unit)? =
    remember(viewModel, hasWorkspace) {
        if (hasWorkspace) {
            { path, commit, compare, oldPath ->
                viewModel.dispatch(ChatIntent.OpenFile(path, commit, compare, oldPath))
            }
        } else {
            null
        }
    }

@Composable
private fun BoxScope.ChatScreenContentOverlays(
    screenState: ChatScreenState,
    innerPadding: PaddingValues,
    viewModel: ChatViewModel,
    switcherState: SwitcherUiState,
    onSwitchSession: OnSwitchSession,
    appBarScrollConnection: NestedScrollConnection,
    audioPlaybackController: AudioPlaybackController?,
    quoteSelection: ((String) -> Unit)?,
    replyDraft: ((String) -> Unit)?,
) {
    // The tool call sheet reads the working tree's diff for an edit with none of its own, but only in
    // the newest turn: the tree holds everything since, so an older call's diff would be wrong.
    val selected =
        screenState.mutations.selectedToolCallSegmentId.value
            ?.selectedSegmentId()
    val inNewestTurn =
        screenState.state.messages
            .lastOrNull { !it.isSeam }
            ?.segments
            ?.any { it.id == selected } == true
    // The files a chip's shared name could mean, while the reader picks one.
    val fileCandidates = remember { mutableStateOf<List<String>?>(null) }
    // Reading preferences, not per-file: each keeps its choice for the next file. Markdown opens
    // rendered; the toggle is the way back to its source.
    var softWrapFile by rememberSaveable { mutableStateOf(false) }
    var markdownPreview by rememberSaveable { mutableStateOf(true) }
    // Opening a file needs a workspace to read it from; without a gateway there is none.
    val hasWorkspace = screenState.state.gatewayWorkspaceConnection != null
    val openFileAt = rememberOpenFileAt(viewModel, hasWorkspace)
    val artifacts =
        rememberArtifactAccess(
            reader = viewModel.artifactReader,
            cache = viewModel.artifactCache,
            io = viewModel.artifactIo,
            snackbar = screenState.mutations.snackbarHostState,
            enabled = hasWorkspace,
            openFile = rememberOpenFile(viewModel, fileCandidates),
        )
    val flights = screenState.mutations.promptFlights
    // A new lambda on every recomposition; the host must not be rebuilt for it.
    val sendReply by rememberUpdatedState(screenState.actions.sendReply)
    val host =
        remember(artifacts, viewModel, audioPlaybackController, quoteSelection, replyDraft, flights) {
            MarkdownHost(
                artifacts,
                viewModel.images,
                audioPlaybackController,
                quoteSelection,
                replyDraft,
                chips = null,
                send = { sendReply(it) },
                flights = flights,
            )
        }
    CompositionLocalProvider(
        LocalWorkingTreeChanges provides
            if (inNewestTurn) screenState.state.git.turnWorkingTree() else emptyList(),
        LocalTurnGitFallback provides
            TurnGitFallback(
                diffs = screenState.state.git.turnDiffs,
                loading = screenState.state.git.turnDiffsLoading,
                errors =
                    screenState.state.git.turnDiffsErrors.mapValues { (_, message) ->
                        localizeChatError(LocalContext.current, message)
                    },
                onRequest = { path, oldPath, revision ->
                    viewModel.dispatch(ChatIntent.LoadTurnFileDiff(path, oldPath, revision))
                },
                onRefresh = { if (inNewestTurn) viewModel.dispatch(ChatIntent.RefreshGitStatus) },
            ),
        LocalWorkspaceFiles provides screenState.state.workspaceFiles,
        LocalWorkspaceRoot provides viewModel.cwd,
    ) {
        // The tool call sheet's open-full-file button wants the same opener the transcript chips use.
        ChatScreenDialogsHost(screenState = screenState, viewModel = viewModel, host = host)
    }
    fileCandidates.value?.let { candidates ->
        FilePickerSheet(
            candidates = candidates,
            onPick = { path ->
                fileCandidates.value = null
                viewModel.dispatch(ChatIntent.OpenFile(path))
            },
            onDismiss = { fileCandidates.value = null },
        )
    }
    if (screenState.mutations.showGitStatusSheet.value) {
        // The sheet is where the reader asks what the tree looks like, so every open re-reads the
        // status rather than showing whatever the last turn boundary or resume left in state.
        SideEffect(Unit) { viewModel.dispatch(ChatIntent.RefreshGitStatus) }
        screenState.state.git.status?.let { status ->
            GitStatusSheet(
                status = status,
                history = screenState.state.git.history,
                gitFileDiff = screenState.state.git.fileDiff,
                gitFileDiffPath = screenState.state.git.fileDiffPath,
                gitFileDiffCommit = screenState.state.git.fileDiffCommit,
                gitFileDiffCompare = screenState.state.git.fileDiffCompare,
                isGitFileDiffLoading = screenState.state.git.isFileDiffLoading,
                gitFileDiffError = screenState.state.git.fileDiffError,
                compare =
                    GitCompareUi(
                        ref = screenState.state.git.compareRef,
                        refs = screenState.state.git.refs,
                        status = screenState.state.git.compareStatus,
                        error = screenState.state.git.compareStatusError,
                        onSelect = { ref -> viewModel.dispatch(ChatIntent.SelectCompareRef(ref)) },
                        onRetry = { viewModel.dispatch(ChatIntent.RefreshGitStatus) },
                    ),
                onLoadGitDiff = { path, commit, oldPath ->
                    viewModel.dispatch(ChatIntent.LoadGitDiff(path, commit, oldPath))
                },
                onLoadGitLog = { more -> viewModel.dispatch(ChatIntent.LoadGitLog(more)) },
                onLoadGitCommit = { sha -> viewModel.dispatch(ChatIntent.LoadGitCommit(sha)) },
                onOpenFile = openFileAt,
                onOpen = {
                    viewModel.dispatch(ChatIntent.LoadGitRefs)
                    viewModel.dispatch(ChatIntent.RefreshGitStatus)
                },
                onDismiss = { screenState.mutations.showGitStatusSheet.value = false },
            )
        }
    }
    if (screenState.mutations.showSwitcherSheet.value) {
        SessionSwitcherSheet(
            uiState = switcherState,
            onSwitch = { session ->
                screenState.mutations.showSwitcherSheet.value = false
                onSwitchSession(session, null)
            },
            onClose = { session, onFailure ->
                // The row disappears when the hub drops the session; a refusal lands
                // in the snackbar behind the sheet.
                viewModel.dispatch(ChatIntent.CloseSession(session.serverId, session.sessionId, onFailure))
            },
            onDismiss = { screenState.mutations.showSwitcherSheet.value = false },
        )
    }
    // Last of the sheets so it stacks over whichever one opened it; the transcript chip opens it
    // over the chat, the tool call and git sheets open it over themselves.
    screenState.state.openFile?.let { file ->
        FileSheet(
            file = file,
            softWrap = softWrapFile,
            onSoftWrapChange = { softWrapFile = it },
            markdownPreview = markdownPreview,
            onMarkdownPreviewChange = { markdownPreview = it },
            onDismiss = { viewModel.dispatch(ChatIntent.CloseFile) },
            markdownRenderer = ChatFileMarkdownRenderer,
        )
    }

    CompositionLocalProvider(
        LocalWorkspaceFiles provides screenState.state.workspaceFiles,
        LocalWorkspaceRoot provides viewModel.cwd,
    ) {
        val context = LocalContext.current
        val blursEdges = remember(context) { canBlurEdges(context) }
        val edgeBlur =
            if (blursEdges) {
                Modifier.chatEdgeBlur(
                    topBand = innerPadding.calculateTopPadding(),
                    bottomBand = { screenState.insets.bottomFadeBandHeight.value },
                )
            } else {
                Modifier
            }
        Box(Modifier.fillMaxSize().then(edgeBlur)) {
            ChatScreenBody(
                state = screenState.state,
                installProgress = viewModel.agentInstallProgress.collectAsStateWithLifecycle(initialValue = null).value,
                scroll = screenState.derived.scrollHandle,
                appBarScrollConnection = appBarScrollConnection,
                renderedLastMessageId = screenState.derived.renderedLastMessageId,
                listTopPadding = innerPadding.calculateTopPadding(),
                listBottomPadding = { screenState.insets.listBottomPadding.value },
                onRetryLoad = { viewModel.dispatch(ChatIntent.RetryLoad) },
                onThoughtClick = { segmentId ->
                    screenState.mutations.selectedThoughtSegmentId.value = segmentId
                },
                onToolCallClick = { segmentId ->
                    screenState.mutations.selectedToolCallSegmentId.value = segmentId
                },
                onRetryMessage = { clientId ->
                    viewModel.dispatch(ChatIntent.RetryMessage(clientId))
                },
                onLoadOlderHistory = { viewModel.dispatch(ChatIntent.LoadOlderHistory) },
                host = host,
            )
        }
    }

    ChatBottomFade(band = { screenState.insets.bottomFadeBandHeight.value })
}

private val chatEdgeBlurRadius = 8.dp

/** Android 13 is the first to draw progressive blur, and its two passes per redraw are too much for low RAM. */
internal fun canBlurEdges(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        !context.getSystemService(ActivityManager::class.java).isLowRamDevice

/**
 * Blurs the transcript where it passes under the top bar and the composer, ramping to sharp at each
 * band's inner end. The fades over these bands stay: they carry the contrast, and they are all that
 * shows where [canBlurEdges] is false.
 */
private fun Modifier.chatEdgeBlur(
    topBand: Dp,
    bottomBand: () -> Dp,
): Modifier =
    blur {
        if (size.height <= 0.dp) return@blur
        // Read in the layer block: the bottom band follows the keyboard without recomposing.
        val bottom = bottomBand()
        val topEnd = (topBand / size.height).coerceIn(0f, 1f)
        val bottomStart = (1f - bottom / size.height).coerceIn(topEnd, 1f)
        blurRadiusSpec =
            BlurRadiusSpec.verticalGradient(
                listOf(
                    BlurStop(0f, chatEdgeBlurRadius),
                    BlurStop(topEnd, 0.dp),
                    BlurStop(bottomStart, 0.dp),
                    // No composer, no band: the bottom edge stays sharp.
                    BlurStop(1f, if (bottom > 0.dp) chatEdgeBlurRadius else 0.dp),
                ),
            )
    }

// How much of the surface colour the bottom fade reaches at the very bottom of
// the screen. Short of 1f: content going under the composer stays a faint shape
// rather than vanishing.
private const val BOTTOM_FADE_MAX_ALPHA = 0.9f

/**
 * Mirrors the top bar at the bottom of the chat: content going under the
 * composer is dimmed into the surface instead of being cut off by it.
 *
 * The band starts just above the composer's top edge and runs to the bottom of
 * the screen, so content is only dimmed once it reaches the composer — and, at
 * rest, the last message ends below the band's transparent edge and stays
 * crisp.
 *
 * Unlike the top bar, the band never reaches the surface colour: it bottoms out
 * at [BOTTOM_FADE_MAX_ALPHA].
 */
@Composable
private fun BoxScope.ChatBottomFade(band: () -> Dp) {
    // Read here, not by the caller: the band follows the keyboard frame by frame.
    val bandHeight = band()
    if (bandHeight <= 0.dp) return
    val surface = MaterialTheme.colorScheme.surface
    Box(
        modifier =
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(bandHeight)
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        1f to surface.copy(alpha = BOTTOM_FADE_MAX_ALPHA),
                    ),
                ),
    )
}

@Composable
private fun BoxScope.ChatScreenSnackbar(screenState: ChatScreenState) {
    if (screenState.mutations.composerMode.value == ComposerMode.FULLSCREEN) return
    SnackbarHost(
        hostState = screenState.mutations.snackbarHostState,
        modifier =
            Modifier
                .align(Alignment.BottomCenter)
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = screenState.insets.snackbarBottomPadding.value,
                ).zIndex(2f),
    )
}
