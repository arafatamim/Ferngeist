package com.tamimarafat.ferngeist.acp.bridge.session

import kotlinx.serialization.Serializable

/** Where a saved state left off in the gateway's update numbering for one agent process. */
data class CatchUpCursor(
    val epoch: String,
    val afterSeq: Long,
)

/**
 * Where a transcript loaded from its newest turns starts: [before] is the gateway's paging position
 * under [epoch]. Saved with the transcript, which is partial for as long as it is set.
 */
@Serializable
data class HistoryCursor(
    val epoch: String,
    val before: Long,
)
