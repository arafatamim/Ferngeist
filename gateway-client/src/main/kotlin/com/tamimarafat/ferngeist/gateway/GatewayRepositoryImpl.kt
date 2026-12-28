package com.tamimarafat.ferngeist.gateway

import com.agentclientprotocol.model.ToolCallContent
import com.tamimarafat.ferngeist.core.model.ChatFileContents
import com.tamimarafat.ferngeist.core.model.GatewayAgentBinding
import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.GatewayWorkspaceConnection
import com.tamimarafat.ferngeist.core.model.artifact.ChatArtifactMetadata
import com.tamimarafat.ferngeist.core.model.git.ProjectGitTarget
import com.tamimarafat.ferngeist.core.model.repository.CodexBarNotFoundException
import com.tamimarafat.ferngeist.gateway.files.isEmptyFileRange
import com.tamimarafat.ferngeist.gateway.files.previewRange
import com.tamimarafat.ferngeist.gateway.files.toPreview
import com.tamimarafat.ferngeist.gateway.files.wholeFile
import com.tamimarafat.ferngeist.gateway.files.writeWholeFile
import com.tamimarafat.ferngeist.gateway.launch.GatewayAgentInstalls
import com.tamimarafat.ferngeist.gateway.workspace.GatewayDiffQuery
import com.tamimarafat.ferngeist.gateway.workspace.GatewayLogQuery
import io.ktor.client.HttpClient
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject

private val protocolVerifiedNanos = TimeUnit.MINUTES.toNanos(5)

private const val PROJECTS_SEGMENT = "projects"
private const val AGENTS_SEGMENT = "agents"
private const val RUNTIMES_SEGMENT = "runtimes"
private const val WORKTREES_SEGMENT = "worktrees"
private const val SESSIONS_SEGMENT = "sessions"
private const val FILES_SEGMENT = "files"
private const val STAT_BATCH = 64

@Suppress("TooManyFunctions") // one override per gateway endpoint
class GatewayRepositoryImpl
    @Inject
    constructor(
        httpClient: HttpClient,
        private val json: Json,
        private val gatewayClock: GatewayClock = GatewayClock(),
    ) : GatewayRepository,
        GatewayPairingRepository,
        GatewayAuthRepository,
        GatewayRuntimeRepository,
        GatewaySessionRepository,
        GatewayPushRepository,
        GatewayWorkspaceRepository,
        GatewayCustomAgentRepository,
        GatewayWorktreeRepository {
        /** Every JSON call, along with its signed send and retry recovery, in one pipeline. */
        private val http = GatewayHttpPipeline(httpClient, json, gatewayClock)

        private val installs = GatewayAgentInstalls()

        override val agentInstallations = installs.progress

        suspend fun fetchQuotas(
            scheme: String,
            host: String,
            credential: String,
        ): List<com.tamimarafat.ferngeist.core.model.AgentQuota> =
            try {
                http.getJson<GatewayQuotaResponse>(scheme, host, credential, "v1", "quotas").toQuotas()
            } catch (error: GatewayRequestException) {
                if (error.statusCode == HttpStatusCode.ServiceUnavailable.value && error.code == "codexbar_not_found") {
                    throw CodexBarNotFoundException()
                }
                throw error
            }

        override suspend fun fetchStatus(
            scheme: String,
            host: String,
        ): GatewayStatus {
            val response =
                http.getJson<GatewayStatus>(
                    scheme = scheme,
                    host = host,
                    credential = null,
                    "v1",
                    "status",
                )
            // The status endpoint is the unauthenticated handshake every flow goes
            // through (pairing, opening a gateway, reconnect); gate on protocol
            // compatibility here so mismatches surface clearly instead of as 404/422s.
            response.requireSupportedProtocol()
            // The handshake is the first place the app sees the gateway's clock; seed
            // the offset up front so the first signed request is already correct.
            parseGatewayServerTimeEpochSeconds(response.serverTime)?.let { serverSeconds ->
                gatewayClock.recordServerTime(host, serverSeconds)
            }
            return response
        }

        /** Hosts whose protocol check passed, with the [System.nanoTime] it stays good until. */
        private val protocolVerifiedUntil = ConcurrentHashMap<String, Long>()

        // A gateway upgrade inside the window surfaces as the gateway's own error on connect
        // instead of the clear mismatch message; the window bounds how long that can last.
        override suspend fun verifyProtocol(
            scheme: String,
            host: String,
        ) {
            val key = "$scheme://$host"
            val now = System.nanoTime()
            protocolVerifiedUntil[key]?.let { until -> if (until - now > 0) return }
            fetchStatus(scheme, host)
            protocolVerifiedUntil[key] = now + protocolVerifiedNanos
        }

        override suspend fun startPairing(
            scheme: String,
            host: String,
        ): GatewayPairStartResponse =
            http.postJson(
                scheme = scheme,
                host = host,
                credential = null,
                "v1",
                "pair",
                "start",
            )

        override suspend fun fetchAgents(
            scheme: String,
            host: String,
            gatewayCredential: String,
        ): List<GatewayAgent> {
            val response =
                http.getJson<GatewayAgentsResponse>(
                    scheme,
                    host,
                    gatewayCredential,
                    "v1",
                    AGENTS_SEGMENT,
                )
            return response.agents
        }

        override suspend fun connectAgent(
            gatewaySource: GatewaySource,
            binding: GatewayAgentBinding,
        ): GatewayConnectResponse =
            installs.poll(binding.id) {
                http.postJson(
                    scheme = gatewaySource.scheme,
                    host = gatewaySource.host,
                    credential = gatewaySource.gatewayCredential,
                    "v1",
                    AGENTS_SEGMENT,
                    binding.agentId,
                    "connect",
                )
            }

        override suspend fun createCustomAgent(
            scheme: String,
            host: String,
            gatewayCredential: String,
            request: GatewayCustomAgentRequest,
        ): GatewayAgent =
            http.postJson(
                scheme = scheme,
                host = host,
                credential = gatewayCredential,
                "v1",
                AGENTS_SEGMENT,
                "custom",
                body =
                    buildCustomAgentRequestBody(
                        request.displayName,
                        request.command,
                        request.args,
                        request.hint,
                    ),
            )

        override suspend fun deleteCustomAgent(
            scheme: String,
            host: String,
            gatewayCredential: String,
            agentId: String,
        ) {
            http.deleteJsonUnit(
                scheme = scheme,
                host = host,
                credential = gatewayCredential,
                "v1",
                AGENTS_SEGMENT,
                "custom",
                agentId,
            )
        }

        override suspend fun stopAgent(
            scheme: String,
            host: String,
            gatewayCredential: String,
            agentId: String,
        ) {
            http.postJsonUnit(
                scheme = scheme,
                host = host,
                credential = gatewayCredential,
                "v1",
                AGENTS_SEGMENT,
                agentId,
                "stop",
            )
        }

        override suspend fun createWorktree(
            scheme: String,
            host: String,
            gatewayCredential: String,
            request: GatewayCreateWorktreeRequest,
        ): GatewayWorktree =
            http.postJson(
                scheme = scheme,
                host = host,
                credential = gatewayCredential,
                "v1",
                WORKTREES_SEGMENT,
                body = buildCreateWorktreeRequestBody(request.repo, request.base, request.branch),
            )

        override suspend fun listWorktrees(
            scheme: String,
            host: String,
            gatewayCredential: String,
            repo: String?,
        ): List<GatewayWorktree> =
            http.getJson(
                scheme = scheme,
                host = host,
                credential = gatewayCredential,
                "v1",
                WORKTREES_SEGMENT,
                query = repo?.let { mapOf("repo" to it) }.orEmpty(),
            )

        override suspend fun findMissingPaths(
            scheme: String,
            host: String,
            gatewayCredential: String,
            paths: List<String>,
        ): List<String> =
            http
                .postJson<GatewayMissingPaths>(
                    scheme = scheme,
                    host = host,
                    credential = gatewayCredential,
                    "v1",
                    "paths",
                    "missing",
                    body = requestBodyJson.encodeToString(GatewayPathsRequest(paths)),
                ).missing

        override suspend fun fetchRepoRefs(
            scheme: String,
            host: String,
            gatewayCredential: String,
            repo: String,
        ): GatewayGitRefs =
            http.getJson(
                scheme = scheme,
                host = host,
                credential = gatewayCredential,
                "v1",
                WORKTREES_SEGMENT,
                "refs",
                query = mapOf("repo" to repo),
            )

        override suspend fun deleteWorktree(
            scheme: String,
            host: String,
            gatewayCredential: String,
            worktreeId: String,
            force: Boolean,
        ) {
            // The response's `branchDeleted` is deliberately dropped: the branch surviving
            // removal is the normal case, and the next list call shows what is left.
            http.deleteJsonUnit(
                scheme = scheme,
                host = host,
                credential = gatewayCredential,
                "v1",
                WORKTREES_SEGMENT,
                worktreeId,
                query = if (force) mapOf("force" to "true") else emptyMap(),
            )
        }

        override suspend fun attachSession(
            gatewaySource: GatewaySource,
            binding: GatewayAgentBinding,
            acpSessionId: String,
        ): GatewaySessionAttachResponse =
            installs.poll(binding.id) {
                http.postJson(
                    scheme = gatewaySource.scheme,
                    host = gatewaySource.host,
                    credential = gatewaySource.gatewayCredential,
                    "v1",
                    SESSIONS_SEGMENT,
                    "attach",
                    body = json.encodeToString(GatewaySessionAttachRequest(binding.agentId, acpSessionId)),
                )
            }

        override suspend fun resumeSession(
            scheme: String,
            host: String,
            gatewayCredential: String,
            sessionId: String,
        ): GatewaySessionResumeResponse =
            http.postJson(
                scheme = scheme,
                host = host,
                credential = gatewayCredential,
                "v1",
                SESSIONS_SEGMENT,
                sessionId,
                "resume",
            )

        override suspend fun listGatewaySessions(
            scheme: String,
            host: String,
            gatewayCredential: String,
        ): List<GatewaySessionSummary> {
            val response =
                http.getJson<GatewaySessionListResponse>(
                    scheme = scheme,
                    host = host,
                    credential = gatewayCredential,
                    "v1",
                    SESSIONS_SEGMENT,
                )
            // A session this client is deleting still reads "disconnected" until the DELETE lands;
            // resuming it would attach to an agent that is about to be stopped.
            return response.sessions.filterNot { it.sessionId in closingSessionIds }
        }

        /** Sessions with a DELETE in flight from this client. */
        private val closingSessionIds = ConcurrentHashMap.newKeySet<String>()

        override suspend fun closeSession(
            scheme: String,
            host: String,
            gatewayCredential: String,
            sessionId: String,
        ) {
            closingSessionIds += sessionId
            try {
                http.deleteJsonUnit(
                    scheme = scheme,
                    host = host,
                    credential = gatewayCredential,
                    "v1",
                    SESSIONS_SEGMENT,
                    sessionId,
                )
            } finally {
                closingSessionIds -= sessionId
            }
        }

        override suspend fun getPushConfig(
            scheme: String,
            host: String,
            gatewayCredential: String,
        ): GatewayPushConfig =
            http.getJson(
                scheme = scheme,
                host = host,
                credential = gatewayCredential,
                "v1",
                "devices",
                "push-config",
            )

        override suspend fun registerPushSubscription(
            scheme: String,
            host: String,
            gatewayCredential: String,
            subscription: GatewayPushSubscription,
        ) {
            http.postJsonUnit(
                scheme = scheme,
                host = host,
                credential = gatewayCredential,
                "v1",
                "devices",
                "push-token",
                body = json.encodeToString(GatewayPushSubscriptionRequest(subscription)),
            )
        }

        override suspend fun restartRuntime(
            gatewaySource: GatewaySource,
            runtimeId: String,
            envVars: Map<String, String>,
            installTargetId: String,
        ): GatewayConnectResponse =
            installs.poll(installTargetId) {
                http.postJson(
                    scheme = gatewaySource.scheme,
                    host = gatewaySource.host,
                    credential = gatewaySource.gatewayCredential,
                    "v1",
                    RUNTIMES_SEGMENT,
                    runtimeId,
                    "restart",
                    body = json.encodeToString(GatewayRestartRequest(env = envVars)),
                )
            }

        override suspend fun fetchRuntimeLogs(
            scheme: String,
            host: String,
            gatewayCredential: String,
            runtimeId: String,
        ): List<GatewayLogEntry> {
            val response =
                http.getJson<GatewayRuntimeLogsResponse>(
                    scheme = scheme,
                    host = host,
                    credential = gatewayCredential,
                    "v1",
                    RUNTIMES_SEGMENT,
                    runtimeId,
                    "logs",
                )
            return response.logs
        }

        override suspend fun fetchGitStatus(
            connection: ProjectGitTarget,
            compare: String?,
        ): GatewayGitStatus =
            http.getJson(
                scheme = connection.scheme,
                host = connection.host,
                credential = connection.gatewayCredential,
                segments = arrayOf("v1", PROJECTS_SEGMENT, "git", "status"),
                query = compareQuery(compare) + mapOf("cwd" to connection.cwd),
            )

        override suspend fun fetchGitDiff(
            connection: ProjectGitTarget,
            query: GatewayDiffQuery,
        ): List<ToolCallContent.Diff> {
            val segments = arrayOf("v1", PROJECTS_SEGMENT, "git", "diff")
            val pathQuery =
                query.path
                    ?.takeIf { it.isNotBlank() }
                    ?.let { mapOf("path" to it) }
                    .orEmpty()
            val commitQuery =
                listOfNotNull(query.commit?.let { "commit" to it }, query.oldPath?.let { "oldPath" to it }).toMap()
            val httpQuery = pathQuery + commitQuery + compareQuery(query.compare) + mapOf("cwd" to connection.cwd)
            return if (pathQuery.isEmpty()) {
                // Whole-tree: gateway returns a JSON array of ToolCallContentDiff objects.
                http.getJson(
                    scheme = connection.scheme,
                    host = connection.host,
                    credential = connection.gatewayCredential,
                    segments = segments,
                    query = httpQuery,
                )
            } else {
                // Single file: gateway returns one ToolCallContentDiff object.
                val single =
                    http.getJson<ToolCallContent.Diff>(
                        scheme = connection.scheme,
                        host = connection.host,
                        credential = connection.gatewayCredential,
                        segments = segments,
                        query = httpQuery,
                    )
                listOf(single)
            }
        }

        override suspend fun fetchGitLog(
            connection: ProjectGitTarget,
            query: GatewayLogQuery,
        ): GatewayGitLog =
            http.getJson(
                scheme = connection.scheme,
                host = connection.host,
                credential = connection.gatewayCredential,
                segments = arrayOf("v1", PROJECTS_SEGMENT, "git", "log"),
                query =
                    listOfNotNull(
                        query.head?.let { "head" to it },
                        "skip" to query.skip.toString(),
                        "limit" to query.limit.toString(),
                    ).toMap() + compareQuery(query.compare) + beyondQuery(query.beyond) +
                        mapOf("cwd" to connection.cwd),
            )

        override suspend fun fetchGitRefs(connection: ProjectGitTarget): GatewayGitRefs =
            http.getJson(
                scheme = connection.scheme,
                host = connection.host,
                credential = connection.gatewayCredential,
                segments = arrayOf("v1", PROJECTS_SEGMENT, "git", "refs"),
                query = mapOf("cwd" to connection.cwd),
            )

        override suspend fun fetchGitCommit(
            connection: ProjectGitTarget,
            sha: String,
        ): GatewayGitCommitFiles =
            http.getJson(
                scheme = connection.scheme,
                host = connection.host,
                credential = connection.gatewayCredential,
                segments = arrayOf("v1", PROJECTS_SEGMENT, "git", "commits", sha),
                query = mapOf("cwd" to connection.cwd),
            )

        override suspend fun fetchFile(
            scheme: String,
            host: String,
            gatewayCredential: String,
            path: String,
        ): ChatFileContents =
            http.getOpen(
                credential = gatewayCredential,
                endpoint = fileEndpoint(scheme, host, path),
                configure = { previewRange() },
                acceptResponse = { it.isEmptyFileRange() },
            ) { it.toPreview() }

        override suspend fun downloadFile(
            connection: ProjectGitTarget,
            path: String,
            destination: OutputStream,
            ifNoneMatch: String?,
        ): ChatArtifactMetadata? {
            val endpoint = fileEndpoint(connection.scheme, connection.host, path)
            return http.getOpen(
                credential = connection.gatewayCredential,
                endpoint = endpoint,
                configure = { wholeFile(ifNoneMatch) },
            ) { it.writeWholeFile(destination) }
        }

        override suspend fun statFiles(
            connection: ProjectGitTarget,
            paths: List<String>,
        ): List<GatewayFileStat> =
            // The gateway takes at most STAT_BATCH paths a request.
            paths.chunked(STAT_BATCH).flatMap { batch ->
                http
                    .postJson<GatewayFileStats>(
                        scheme = connection.scheme,
                        host = connection.host,
                        credential = connection.gatewayCredential,
                        "v1",
                        FILES_SEGMENT,
                        "stat",
                        body = requestBodyJson.encodeToString(GatewayPathsRequest(batch)),
                    ).files
            }

        private fun fileEndpoint(
            scheme: String,
            host: String,
            path: String,
        ): String = http.buildGatewayEndpoint(scheme, host, "v1", FILES_SEGMENT, query = mapOf("path" to path))

        override suspend fun fetchFileList(
            connection: GatewayWorkspaceConnection,
            acpSessionId: String?,
        ): GatewayFileList =
            http.getJson(
                scheme = connection.scheme,
                host = connection.host,
                credential = connection.gatewayCredential,
                segments = arrayOf("v1", RUNTIMES_SEGMENT, connection.runtimeId, FILES_SEGMENT, "list"),
                query = acpSessionQuery(acpSessionId),
            )

        override suspend fun completePairing(
            scheme: String,
            host: String,
            challengeId: String,
            code: String,
            deviceName: String,
        ): GatewayPairingResult {
            val proofKey = GatewayProofAuth.generateProofKey()
            val response =
                http.postJson<GatewayPairCompleteResponse>(
                    scheme = scheme,
                    host = host,
                    credential = null,
                    "v1",
                    "pair",
                    "complete",
                    body =
                        json.encodeToString(
                            GatewayPairCompleteRequest(
                                challengeId = challengeId,
                                code = code,
                                deviceName = deviceName,
                                proofPublicKey = proofKey.publicKey,
                            ),
                        ),
                )
            return response.toPairingResult(proofKey)
        }

        override suspend fun provisionDevice(
            scheme: String,
            adminHost: String,
            adminToken: String,
            deviceName: String,
        ): GatewayPairingResult {
            val proofKey = GatewayProofAuth.generateProofKey()
            val response =
                http.postJson<GatewayPairCompleteResponse>(
                    scheme = scheme,
                    host = adminHost,
                    credential = adminToken,
                    "admin",
                    "v1",
                    "devices",
                    "provision",
                    body = json.encodeToString(GatewayProvisionRequest(deviceName, proofKey.publicKey)),
                )
            return response.toPairingResult(proofKey)
        }

        private fun GatewayPairCompleteResponse.toPairingResult(proofKey: GatewayGeneratedProofKey) =
            GatewayPairingResult(
                deviceId = deviceId,
                deviceName = deviceName,
                gatewayCredential = GatewayProofAuth.encodeStoredCredential(token, proofKey.privateKey),
                expiresAt = expiresAt,
                gatewayId = gatewayId,
            )

        override suspend fun refreshCredential(
            scheme: String,
            host: String,
            gatewayCredential: String,
        ): GatewayPairingResult {
            val endpoint =
                http.buildGatewayEndpoint(
                    scheme,
                    host,
                    segments = arrayOf("v1", "auth", "refresh"),
                )
            val response =
                try {
                    http.postJson<GatewayPairCompleteResponse>(
                        scheme = scheme,
                        host = host,
                        credential = gatewayCredential,
                        "v1",
                        "auth",
                        "refresh",
                    )
                } catch (error: GatewayRequestException) {
                    // A stale proof (phone clock skew, replayed nonce) is also a 401 but says
                    // nothing about the credential; deleting the pairing over it would force a re-pair.
                    if (error.statusCode == 401 && !error.isTransientProofRejection()) {
                        // The gateway refused to refresh the credential: it has
                        // expired and is past the grace window (or legacy bearer
                        // credentials are disabled). The stored credential is
                        // dead — surface a typed error so callers can clear it
                        // and prompt re-pairing instead of failing opaquely later.
                        throw GatewayCredentialExpiredException(
                            endpoint = endpoint,
                            gatewayResponse = error.message,
                            cause = error,
                        )
                    }
                    throw error
                }
            return GatewayPairingResult(
                deviceId = response.deviceId,
                deviceName = response.deviceName,
                gatewayCredential = GatewayProofAuth.rotateStoredCredential(gatewayCredential, response.token),
                expiresAt = response.expiresAt,
                gatewayId = response.gatewayId,
            )
        }
    }

/** Request bodies must omit null/false fields regardless of the injected shared [Json] config. */
private val requestBodyJson =
    Json {
        encodeDefaults = false
        ignoreUnknownKeys = true
    }

/**
 * Serializes the custom agent body. Uses the same `encodeDefaults = false` instance
 * as the other request bodies, so empty args and a blank hint are omitted rather
 * than sent as explicit empties.
 */
internal fun buildCustomAgentRequestBody(
    displayName: String,
    command: String,
    args: List<String>,
    hint: String,
): String =
    requestBodyJson.encodeToString(
        GatewayCustomAgentRequest(
            displayName = displayName,
            command = command,
            args = args,
            hint = hint,
        ),
    )

/**
 * Serializes the worktree create body. A blank [base] or [branch] is sent as absent so
 * the gateway applies its own default (`HEAD` / `ferngeist/<id>`) rather than rejecting
 * an empty commit-ish or branch name.
 */
internal fun buildCreateWorktreeRequestBody(
    repo: String,
    base: String?,
    branch: String?,
): String =
    requestBodyJson.encodeToString(
        GatewayCreateWorktreeRequest(
            repo = repo,
            base = base?.trim()?.ifBlank { null },
            branch = branch?.trim()?.ifBlank { null },
        ),
    )

/**
 * Thrown when a gateway refresh fails because the stored credential has expired
 * and is no longer recoverable (past the gateway's grace window, or legacy
 * bearer credentials disabled). The credential is dead; the caller should clear
 * it and prompt the user to re-pair.
 */
class GatewayCredentialExpiredException(
    val endpoint: String,
    val gatewayResponse: String? = null,
    cause: Throwable? = null,
) : IllegalStateException(
        "The gateway credential has expired and cannot be refreshed. " +
            "Re-pair this gateway to continue. ($endpoint)",
        cause,
    )

private fun GatewayRequestException.isTransientProofRejection(): Boolean =
    parseGatewayErrorBody(responseBody.orEmpty().trim()).isTransientProofRejection(responseBody)

private fun acpSessionQuery(acpSessionId: String?): Map<String, String> =
    acpSessionId?.takeIf { it.isNotBlank() }?.let { mapOf("acpSessionId" to it) }.orEmpty()

private fun compareQuery(compare: String?): Map<String, String> =
    compare?.takeIf { it.isNotBlank() }?.let { mapOf("compare" to it) }.orEmpty()

private fun beyondQuery(beyond: Int): Map<String, String> =
    if (beyond > 0) mapOf("beyond" to beyond.toString()) else emptyMap()

/** Thrown for any non-success gateway API response; carries the HTTP status code. */
class GatewayRequestException(
    val statusCode: Int,
    override val message: String,
    /** The raw response body, so callers can read the gateway's `{"error": "..."}` envelope. */
    val responseBody: String? = null,
    /** Machine-readable gateway error code, when the gateway sent one. */
    val code: String? = null,
    internal val retryAfter: String? = null,
) : IllegalStateException(message)

internal fun gatewayRequestException(
    statusCode: Int,
    statusDescription: String,
    endpoint: String,
    responseBody: String,
    retryAfter: String? = null,
): GatewayRequestException {
    val normalizedBody = responseBody.trim()
    val statusLine = "$statusCode ${statusDescription.ifBlank { "unknown" }}".trim()
    val message =
        when (statusCode) {
            404 -> {
                buildString {
                    append("Gateway request failed: ")
                    append(statusLine)
                    append(" at ")
                    append(endpoint)
                    append(". The host is reachable, but this port is not serving the Ferngeist Gateway API.")
                    if (normalizedBody.isNotBlank()) {
                        append(" Response: ")
                        append(normalizedBody)
                    }
                }
            }

            else -> {
                // Prefer the gateway's own error text: a failed connect carries the
                // agent's exit error there, and callers render this message verbatim.
                val detail =
                    gatewayErrorMessage(normalizedBody)
                        ?: normalizedBody.takeIf { it.isNotBlank() }
                buildString {
                    append("Gateway request failed: ")
                    append(statusLine)
                    append(" at ")
                    append(endpoint)
                    if (detail != null) {
                        append(". ")
                        append(detail)
                    }
                }
            }
        }
    return GatewayRequestException(
        statusCode = statusCode,
        message = message,
        responseBody = normalizedBody.takeIf { it.isNotBlank() },
        code = parseGatewayErrorBody(normalizedBody)?.code,
        retryAfter = retryAfter,
    )
}
