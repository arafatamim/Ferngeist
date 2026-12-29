package com.tamimarafat.ferngeist.acp.bridge.connection

/** What an [AcpTransportClient] reports back to the [AcpConnection] that owns it. */
internal interface AcpTransportListener {
    fun updateConnectionState(state: AcpConnectionState)

    suspend fun emitManagerEvent(event: AcpManagerEvent)

    /** A complete `auth/status_update` snapshot, mapped for the app; store synchronously to keep wire order. */
    fun onAuthStatusUpdate(status: AcpAuthStatus) {}

    /** Marks the start of an `auth/status` query; a notification or clear after it wins over the reply. */
    fun beginAuthStatusQuery(): Long = 0L

    /** Stores an `auth/status` reply unless [baseline] was invalidated while it was in flight. */
    fun onAuthStatusResult(
        baseline: Long,
        status: AcpAuthStatus,
    ) {}

    /** Clears stale status after a failed query unless [baseline] was invalidated. */
    fun onAuthStatusQueryFailed(baseline: Long) {}

    /** Runs after a background reconnect's handshake, before Connected is announced. */
    suspend fun onReconnected(result: AcpInitializeResult) {}

    suspend fun onRemoteTurnEnded(
        sessionId: String,
        stopReason: String,
        durationMs: Long?,
    ) {}

    /** Runs when the gateway reports it restored a session itself; see [RemoteResumed]. */
    suspend fun onRemoteResumed(
        sessionId: String,
        replayedFrames: Int,
    ) {}
}
