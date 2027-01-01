package com.tamimarafat.ferngeist.feature.chat.markdown

import androidx.compose.runtime.Immutable
import com.tamimarafat.ferngeist.feature.chat.artifact.ui.ArtifactAccess
import com.tamimarafat.ferngeist.feature.chat.genui.FencePlacement
import com.tamimarafat.ferngeist.feature.chat.markdown.image.ChatImageLoader
import com.tamimarafat.ferngeist.feature.chat.ui.audio.AudioPlaybackController
import com.tamimarafat.ferngeist.feature.chat.ui.flight.PromptFlights

/**
 * The chat's services a rendered message draws on, built once per chat screen and handed down as
 * one value. Each is null where the surface has none: no [artifacts] without a gateway workspace,
 * no [quote] where selected text cannot become a draft, no [reply] where there is no composer to
 * take a suggested reply or the findings to fix, no [send] where a tapped suggested reply cannot go
 * out, no [flights] where a prompt has nowhere to fly. [chips] is set per reply, from the files its turn touched, and is null everywhere else.
 * [fences] is set on the transcript's prose alone; everywhere else a `replies`, `chart` or
 * `findings` fence stays source. [latestPlanId] is the transcript's newest plan segment, set by
 * the transcript alone; where it is null every plan draws whole.
 */
@Immutable
internal data class MarkdownHost(
    val artifacts: ArtifactAccess?,
    val images: ChatImageLoader?,
    val audio: AudioPlaybackController?,
    val quote: ((String) -> Unit)?,
    val reply: ((String) -> Unit)?,
    val chips: InlineChips?,
    val fences: FencePlacement? = null,
    val send: ((String) -> Unit)? = null,
    val flights: PromptFlights? = null,
    val latestPlanId: String? = null,
)
