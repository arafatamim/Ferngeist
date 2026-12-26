package com.tamimarafat.ferngeist.gateway

import com.agentclientprotocol.model.ToolCallContent
import com.tamimarafat.ferngeist.core.model.AgentInstallProgress
import com.tamimarafat.ferngeist.core.model.ChatFileContents
import com.tamimarafat.ferngeist.core.model.GatewayAgentBinding
import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.GatewayWorkspaceConnection
import com.tamimarafat.ferngeist.core.model.artifact.ChatArtifactMetadata
import com.tamimarafat.ferngeist.core.model.git.ProjectGitTarget
import com.tamimarafat.ferngeist.gateway.workspace.GatewayDiffQuery
import com.tamimarafat.ferngeist.gateway.workspace.GatewayLogQuery
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.io.OutputStream

/** Pairing and initial status operations. */
interface GatewayPairingRepository {
    suspend fun fetchStatus(
        scheme: String,
        host: String,
    ): GatewayStatus

    /**
     * Fails unless the gateway speaks a supported protocol. Launch paths call this on every
     * connect; an implementation may remember a pass, where [fetchStatus] always costs a round trip.
     */
    suspend fun verifyProtocol(
        scheme: String,
        host: String,
    ) {
        fetchStatus(scheme, host).requireSupportedProtocol()
    }

    suspend fun startPairing(
        scheme: String,
        host: String,
    ): GatewayPairStartResponse

    suspend fun completePairing(
        scheme: String,
        host: String,
        challengeId: String,
        code: String,
        deviceName: String,
    ): GatewayPairingResult

    /**
     * Pairs this phone without a code through the gateway's admin listener at [adminHost]. Each
     * call mints another device. The gateway answers 403 unless it is reachable from loopback only.
     */
    suspend fun provisionDevice(
        scheme: String,
        adminHost: String,
        adminToken: String,
        deviceName: String,
    ): GatewayPairingResult
}

/** Credential / token authentication operations. */
interface GatewayAuthRepository {
    suspend fun refreshCredential(
        scheme: String,
        host: String,
        gatewayCredential: String,
    ): GatewayPairingResult
}

/** Agent runtime lifecycle operations. */
interface GatewayRuntimeRepository {
    /** Installing agents keyed by the local launchable target id. */
    val agentInstallations: Flow<Map<String, AgentInstallProgress>>
        get() = flowOf(emptyMap())

    suspend fun fetchAgents(
        scheme: String,
        host: String,
        gatewayCredential: String,
    ): List<GatewayAgent>

    /**
     * Connects the agent in [binding] on the gateway: one call that launches a fresh agent process
     * and returns the session handoff plus the ACP WebSocket URL to attach to.
     */
    suspend fun connectAgent(
        gatewaySource: GatewaySource,
        binding: GatewayAgentBinding,
    ): GatewayConnectResponse

    /**
     * Relaunches the agent behind [runtimeId] with [envVars]. The gateway closes the old
     * session only after the new one starts, and the handoff names a **new** runtime.
     */
    suspend fun restartRuntime(
        gatewaySource: GatewaySource,
        runtimeId: String,
        envVars: Map<String, String>,
        installTargetId: String,
    ): GatewayConnectResponse

    suspend fun fetchRuntimeLogs(
        scheme: String,
        host: String,
        gatewayCredential: String,
        runtimeId: String,
    ): List<GatewayLogEntry>
}

/** Gateway session lifecycle operations. */
interface GatewaySessionRepository {
    /**
     * Reattaches [binding]'s chat [acpSessionId] in one call (`POST /v1/sessions/attach`):
     * the gateway session holding it, taken over, or a fresh runtime that needs a load. A
     * blank [acpSessionId] starts a new chat. Fails with a 404 on a gateway that predates it.
     */
    suspend fun attachSession(
        gatewaySource: GatewaySource,
        binding: GatewayAgentBinding,
        acpSessionId: String,
    ): GatewaySessionAttachResponse

    suspend fun resumeSession(
        scheme: String,
        host: String,
        gatewayCredential: String,
        sessionId: String,
    ): GatewaySessionResumeResponse

    suspend fun listGatewaySessions(
        scheme: String,
        host: String,
        gatewayCredential: String,
    ): List<GatewaySessionSummary>

    suspend fun closeSession(
        scheme: String,
        host: String,
        gatewayCredential: String,
        sessionId: String,
    )
}

/** Web Push registration operations. */
interface GatewayPushRepository {
    /** Fetches the gateway's VAPID public key, which a subscription must be created with. */
    suspend fun getPushConfig(
        scheme: String,
        host: String,
        gatewayCredential: String,
    ): GatewayPushConfig

    /**
     * Registers (or refreshes) this device's Web Push subscription with the gateway so it
     * can deliver background notifications. The gateway identifies the device from the
     * proof-authed [gatewayCredential]; the body carries only the subscription.
     */
    suspend fun registerPushSubscription(
        scheme: String,
        host: String,
        gatewayCredential: String,
        subscription: GatewayPushSubscription,
    )
}

/** Workspace file and git operations. */
interface GatewayWorkspaceRepository {
    /**
     * Returns the git branch, ahead/behind, and changed files for a runtime's project directory.
     * With [compare] (a fully-qualified ref) the files are the working tree against that ref's tip,
     * and the response echoes it; a gateway that ignores the parameter omits the echo.
     */
    suspend fun fetchGitStatus(
        connection: ProjectGitTarget,
        compare: String? = null,
    ): GatewayGitStatus

    /**
     * Returns the diff entries for a runtime's project directory as the ACP SDK's
     * [com.agentclientprotocol.model.ToolCallContent.Diff] shape. With [path] set the gateway
     * returns a single object (wrapped here as a one-element list); with [path] null it returns
     * the whole-tree array. [oldText] is null for new/untracked files.
     *
     * With [commit] set, [path] is diffed in that commit against its first parent; pass
     * [oldPath] for a rename or the old side is missing. With [compare] the old side is that ref's
     * tip instead of `HEAD`.
     */
    suspend fun fetchGitDiff(
        connection: ProjectGitTarget,
        query: GatewayDiffQuery = GatewayDiffQuery(),
    ): List<ToolCallContent.Diff>

    /**
     * One page of history reachable from [head] (`HEAD` when null), newest first. Send the
     * returned head back on later pages so new commits do not shift [skip].
     *
     * Throws [GatewayRequestException] with a 404 status and no `{"error"}` envelope on gateways
     * that predate history, and 400 when a pinned [head] no longer names a commit. With [compare]
     * the page is the commits `HEAD` has that the qualified ref does not; [beyond] > 0 also returns that
     * many commits of the ref's own history from its tip in [GatewayGitLog.target], so 1 is just the tip.
     */
    suspend fun fetchGitLog(
        connection: ProjectGitTarget,
        query: GatewayLogQuery,
    ): GatewayGitLog

    /**
     * The refs a compare can target. Throws [GatewayRequestException] with a 404 status and no
     * `{"error"}` envelope on gateways that predate branch comparison.
     */
    suspend fun fetchGitRefs(connection: ProjectGitTarget): GatewayGitRefs

    /** The files [sha] changed under the project directory, against its first parent. */
    suspend fun fetchGitCommit(
        connection: ProjectGitTarget,
        sha: String,
    ): GatewayGitCommitFiles

    /**
     * `GET /v1/files`: the first 8 MiB of the host file at absolute [path], inside a workspace or
     * not, [ChatFileContents.truncated] past that.
     */
    suspend fun fetchFile(
        scheme: String,
        host: String,
        gatewayCredential: String,
        path: String,
    ): ChatFileContents

    /**
     * `GET /v1/files`: streams the whole host file at absolute [path] into [destination], or
     * returns null when its etag still matches [ifNoneMatch]. Throws on any failure, a short body
     * or a redirect off the gateway included.
     */
    suspend fun downloadFile(
        connection: ProjectGitTarget,
        path: String,
        destination: OutputStream,
        ifNoneMatch: String?,
    ): ChatArtifactMetadata?

    /** `POST /v1/files/stat`: describes the host files at absolute [paths] without reading them, in order. */
    suspend fun statFiles(
        connection: ProjectGitTarget,
        paths: List<String>,
    ): List<GatewayFileStat>

    /** `GET /files/list`: every file of the project directory git doesn't ignore. */
    suspend fun fetchFileList(
        connection: GatewayWorkspaceConnection,
        acpSessionId: String? = null,
    ): GatewayFileList
}

/** Client-registered custom agent operations. */
interface GatewayCustomAgentRepository {
    suspend fun createCustomAgent(
        scheme: String,
        host: String,
        gatewayCredential: String,
        request: GatewayCustomAgentRequest,
    ): GatewayAgent

    suspend fun deleteCustomAgent(
        scheme: String,
        host: String,
        gatewayCredential: String,
        agentId: String,
    )

    /** Stops every runtime for the agent; required before deleting a used agent. */
    suspend fun stopAgent(
        scheme: String,
        host: String,
        gatewayCredential: String,
        agentId: String,
    )
}

/** Gateway-managed git worktree operations. */
interface GatewayWorktreeRepository {
    /**
     * Creates a worktree for the git repo in `request.repo` on a new branch, returning the
     * directory to open the chat in. `request.base` and `request.branch` use gateway defaults when null.
     */
    suspend fun createWorktree(
        scheme: String,
        host: String,
        gatewayCredential: String,
        request: GatewayCreateWorktreeRequest,
    ): GatewayWorktree

    /**
     * Lists every git worktree of the repos the gateway knows, whoever made it, with
     * `ahead`/`dirty` when git could compute them; [repo] narrows it to one repo, known or not,
     * which the gateway then remembers.
     *
     * Throws [GatewayRequestException] with a 404 status on gateways that predate the worktree
     * API (callers use that to hide the worktree UI), 400 for a relative [repo] and 422 when
     * [repo] is not a git repository.
     */
    suspend fun listWorktrees(
        scheme: String,
        host: String,
        gatewayCredential: String,
        repo: String? = null,
    ): List<GatewayWorktree>

    /**
     * The absolute [paths] that no longer exist on the gateway's disk (`POST /v1/paths/missing`);
     * a path the gateway cannot check counts as present. Throws [GatewayRequestException] with 404
     * on a gateway that predates the route and 400 when a path is not absolute.
     */
    suspend fun findMissingPaths(
        scheme: String,
        host: String,
        gatewayCredential: String,
        paths: List<String>,
    ): List<String>

    /**
     * A repository's refs and default branch before any chat exists in it (`/v1/worktrees/refs`).
     * Throws [GatewayRequestException] with 404 on a gateway that predates the route.
     */
    suspend fun fetchRepoRefs(
        scheme: String,
        host: String,
        gatewayCredential: String,
        repo: String,
    ): GatewayGitRefs

    /**
     * Removes a managed worktree. [force] discards uncommitted changes instead of failing with 409.
     * The branch outlives the worktree unless git considers it merged, so callers must not assume
     * it is gone.
     */
    suspend fun deleteWorktree(
        scheme: String,
        host: String,
        gatewayCredential: String,
        worktreeId: String,
        force: Boolean = false,
    )
}

/**
 * Composite gateway API — extends all sub-interfaces so callers depend on a single
 * type while each concern stays under the function-count threshold.
 */
interface GatewayRepository :
    GatewayPairingRepository,
    GatewayAuthRepository,
    GatewayRuntimeRepository,
    GatewaySessionRepository,
    GatewayPushRepository,
    GatewayWorkspaceRepository,
    GatewayCustomAgentRepository,
    GatewayWorktreeRepository
