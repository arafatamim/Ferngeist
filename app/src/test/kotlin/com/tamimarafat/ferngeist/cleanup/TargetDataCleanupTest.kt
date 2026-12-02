package com.tamimarafat.ferngeist.cleanup

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.tamimarafat.ferngeist.acp.bridge.catalog.project.ProjectCatalog
import com.tamimarafat.ferngeist.acp.bridge.catalog.project.ProjectCatalogGateway
import com.tamimarafat.ferngeist.acp.bridge.catalog.project.ProjectSnapshotStore
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpNetwork
import com.tamimarafat.ferngeist.acp.bridge.connection.gateway.LaunchRepositories
import com.tamimarafat.ferngeist.acp.bridge.hub.ChatConnectionHub
import com.tamimarafat.ferngeist.acp.bridge.hub.HubPersistence
import com.tamimarafat.ferngeist.acp.bridge.session.SessionLoadState
import com.tamimarafat.ferngeist.acp.bridge.session.SessionSnapshot
import com.tamimarafat.ferngeist.acp.bridge.session.persist.SessionStateStore
import com.tamimarafat.ferngeist.core.model.LaunchableTarget
import com.tamimarafat.ferngeist.core.model.QueuedPromptRecord
import com.tamimarafat.ferngeist.core.model.SessionSummary
import com.tamimarafat.ferngeist.core.model.TurnKey
import com.tamimarafat.ferngeist.core.model.TurnTiming
import com.tamimarafat.ferngeist.core.model.chatIdFor
import com.tamimarafat.ferngeist.core.model.repository.LaunchableTargetRepository
import com.tamimarafat.ferngeist.core.model.store.TargetDataLock
import com.tamimarafat.ferngeist.data.database.FerngeistDatabase
import com.tamimarafat.ferngeist.data.database.crypto.CredentialEncryptor
import com.tamimarafat.ferngeist.data.database.entity.GatewayAgentBindingEntity
import com.tamimarafat.ferngeist.data.database.entity.GatewaySourceEntity
import com.tamimarafat.ferngeist.data.database.entity.ServerEntity
import com.tamimarafat.ferngeist.data.database.repository.GatewayAgentBindingRepositoryImpl
import com.tamimarafat.ferngeist.data.database.repository.GatewaySourceRepositoryImpl
import com.tamimarafat.ferngeist.data.database.repository.LaunchableTargetRepositoryImpl
import com.tamimarafat.ferngeist.data.database.repository.LaunchableTargetSessionSettingsRepositoryImpl
import com.tamimarafat.ferngeist.data.database.repository.ServerRepositoryImpl
import com.tamimarafat.ferngeist.data.database.repository.TurnTimingRepositoryImpl
import com.tamimarafat.ferngeist.di.RepositoryModule
import com.tamimarafat.ferngeist.feature.chat.ChatScrollSnapshot
import com.tamimarafat.ferngeist.feature.chat.DataStoreChatScrollStateStore
import com.tamimarafat.ferngeist.feature.chat.DataStoreRecentSelectionStore
import com.tamimarafat.ferngeist.feature.chat.activity.PhoneTurnClock
import com.tamimarafat.ferngeist.feature.chat.queue.DataStorePendingPromptStore
import com.tamimarafat.ferngeist.feature.serverlist.auth.EncryptedAuthEnvValueStore
import com.tamimarafat.ferngeist.feature.serverlist.consent.AgentLaunchConsentStoreImpl
import com.tamimarafat.ferngeist.feature.sessionlist.cwd.DataStoreRecentCwdStore
import com.tamimarafat.ferngeist.gateway.GatewayRepository
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TargetDataCleanupTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun repositoryDelete_removesOnlyTheDeletedTargetsData() =
        runBlocking {
            val application = ApplicationProvider.getApplicationContext<Application>()
            val database = Room.inMemoryDatabaseBuilder(application, FerngeistDatabase::class.java).build()
            val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
            val scope = CoroutineScope(Job() + dispatcher)
            try {
                val fixture = Fixture(application, database, temp.newFolder(), scope, dispatcher)
                fixture.seed(database)
                scope.launch { fixture.cleanup.observe() }
                fixture.awaitScrollRemoval(ORPHAN)
                fixture.assertPreserved(REMOVED)

                fixture.targets.deleteTarget(REMOVED)
                fixture.assertRemoved(REMOVED)
                fixture.assertPreserved(KEPT)

                fixture.gateways.deleteGateway(GATEWAY)
                fixture.assertRemoved(BINDING)
                fixture.awaitConsentRemoval()
                fixture.assertPreserved(KEPT)

                fixture.targets.deleteTarget(KEPT)
                fixture.assertRemoved(KEPT)
            } finally {
                scope.coroutineContext[Job]?.cancelAndJoin()
                dispatcher.close()
                database.close()
            }
        }

    private class Fixture(
        application: Application,
        database: FerngeistDatabase,
        directory: File,
        private val scope: CoroutineScope,
        private val dispatcher: CoroutineDispatcher,
    ) {
        private val gateway = mockk<GatewayRepository>()
        private val encryptor = CredentialEncryptor(application)
        private val dataLock = TargetDataLock()
        val gateways = GatewaySourceRepositoryImpl(database.gatewaySourceDao(), encryptor, targetDataLock = dataLock)
        val targets =
            LaunchableTargetRepositoryImpl(
                ServerRepositoryImpl(database.serverDao(), encryptor, targetDataLock = dataLock),
                gateways,
                GatewayAgentBindingRepositoryImpl(database.gatewayAgentBindingDao(), dataLock),
            )
        private val targetData = RepositoryModule.provideTargetDataAccess(dataLock, targets)
        private val originalTargets = mutableMapOf<String, LaunchableTarget>()
        private val projectFiles = File(directory, "projects")
        private val chatFiles = File(directory, "chats")
        private val foreground = MutableStateFlow(true)
        private val hub =
            ChatConnectionHub(
                AcpNetwork(mockk(), mockk { every { isConnected } returns flowOf(false) }),
                gateway,
                scope,
                persistence = HubPersistence(chatFiles, foreground),
            )
        val consent = AgentLaunchConsentStoreImpl(application, dispatcher, targetData)
        private val catalog =
            ProjectCatalog(
                ProjectCatalogGateway(mockk(), mockk()),
                LaunchRepositories(gateway, gateways, targets),
                ProjectSnapshotStore(projectFiles, Json),
                scope,
                hub,
                consent.consentedKeys,
            )
        private val savedStates = SessionStateStore(chatFiles)
        private val scroll = DataStoreChatScrollStateStore(application, dispatcher, targetData)
        private val cwds = DataStoreRecentCwdStore(application, Json, targetData)
        private val selections = DataStoreRecentSelectionStore(application, Json, targetData)
        private val settings =
            LaunchableTargetSessionSettingsRepositoryImpl(database.launchableTargetSessionSettingsDao(), targetData)
        private val pending = DataStorePendingPromptStore(application, Json, dispatcher, targetData)
        private val phone = PhoneTurnClock(application, Json, targetData)
        private val timings = TurnTimingRepositoryImpl(database.turnTimingDao(), targetData) { TIMING.finishedAt }
        private val authFile = application.preferencesDataStoreFile("auth_env_values")
        val cleanup =
            TargetDataCleanup(
                TargetRegistry(targets, gateways, dataLock),
                hub,
                catalog,
                TargetPreferences(
                    EncryptedAuthEnvValueStore(application, Json, dispatcher, targetData),
                    consent,
                    cwds,
                    selections,
                    ChatTargetStores(scroll, pending, phone),
                ),
                settings,
                timings,
            )

        suspend fun seed(database: FerngeistDatabase) {
            listOf(REMOVED, KEPT).forEach { id ->
                database.serverDao().insertServer(ServerEntity(id, id, "ws", "localhost", "token", null))
            }
            val orphan = ServerEntity(ORPHAN, ORPHAN, "ws", "localhost", "token", null)
            database.serverDao().insertServer(orphan)
            scroll.save(ORPHAN, SESSION, SCROLL)
            database.serverDao().updateServer(
                orphan.copy(token = CredentialEncryptor.ENCRYPTED_PREFIX + CredentialEncryptor.serverTokenKey(ORPHAN)),
            )
            database.gatewaySourceDao().insertGateway(
                GatewaySourceEntity(GATEWAY, GATEWAY, "http", "localhost", "token", null, null),
            )
            database.gatewayAgentBindingDao().insertBinding(
                GatewayAgentBindingEntity(BINDING, BINDING, GATEWAY, "agent", null, null),
            )
            consent.setConsent("$GATEWAY:agent", true)
            seedAuthValues()

            listOf(REMOVED, KEPT, BINDING).forEach { id ->
                cwds.addCwd(id, CWD)
                settings.updateCwd(id, CWD)
                selections.addSelection(commandKey(id), "help")
                selections.addSelection(optionKey(id), "default")
                scroll.save(id, SESSION, SCROLL)
                originalTargets[id] = checkNotNull(targets.getTarget(id))
                catalog.recordListing(id, listOf(SessionSummary(id = SESSION)))
                pending.save(id, SESSION, listOf(QUEUED))
                phone.record(id, SESSION, TIMING.finishedAt, emptySet())
                timings.record(id, SESSION, TURN, TIMING)
                seedSavedState(id)
            }
        }

        private suspend fun seedAuthValues() {
            // The old ciphertext is opaque to cleanup, so the test can seed it without Android Keystore.
            val writer = CoroutineScope(Job() + dispatcher)
            try {
                PreferenceDataStoreFactory.create(scope = writer) { authFile }.edit { prefs ->
                    listOf(REMOVED, KEPT, BINDING).forEach { prefs[stringPreferencesKey("server:$it")] = "ciphertext" }
                }
            } finally {
                writer.coroutineContext[Job]?.cancelAndJoin()
            }
        }

        private suspend fun seedSavedState(id: String) {
            val chatId = chatIdFor(id, SESSION)
            val ready = MutableStateFlow(SessionSnapshot(chatId, loadState = SessionLoadState.READY))
            val persisted = CompletableDeferred<Unit>()
            val job =
                scope.launch {
                    savedStates.keepSaved(chatId, ready, foreground) {
                        { stream ->
                            stream.write(byteArrayOf(42))
                            persisted.complete(Unit)
                        }
                    }
                }
            withTimeout(TIMEOUT_MS) {
                persisted.await()
                while (savedStates.read(chatId) == null) delay(10)
            }
            job.cancelAndJoin()
        }

        suspend fun awaitScrollRemoval(id: String) {
            withTimeout(TIMEOUT_MS) {
                while (scroll.restore(id, SESSION) != null) delay(10)
            }
        }

        suspend fun awaitConsentRemoval() {
            withTimeout(TIMEOUT_MS) { consent.consentedKeys.first { it.isEmpty() } }
        }

        suspend fun assertRemoved(id: String) {
            awaitRemoval("recent directories") { cwds.getRecentCwds(id).first().isEmpty() }
            awaitRemoval("session settings") { settings.getSettings(id).first().cwd == null }
            awaitRemoval("command recents") { selections.getRecentSelections(commandKey(id)).first().isEmpty() }
            awaitRemoval("option recents") { selections.getRecentSelections(optionKey(id)).first().isEmpty() }
            awaitRemoval("saved chat") { savedStates.read(chatIdFor(id, SESSION)) == null }
            awaitRemoval("catalog listings") { persistedSessions(id).isEmpty() }
            awaitRemoval("auth values") { readAuthValue(id) == null }
            awaitRemoval("queued prompts") { pending.restore(id, SESSION).isEmpty() }
            awaitRemoval("phone turns") { phone.lastTurn(id, SESSION) == null }
            awaitRemoval("turn timings") { timings.getTimings(id, SESSION).isEmpty() }
            awaitScrollRemoval(id)

            // Model a final write from a screen that still held this target when it disappeared.
            cwds.addCwd(id, CWD)
            settings.updateCwd(id, CWD)
            pending.save(id, SESSION, listOf(QUEUED))
            scroll.save(id, SESSION, SCROLL)
            assertTrue(cwds.getRecentCwds(id).first().isEmpty())
            assertNull(settings.getSettings(id).first().cwd)
            assertTrue(pending.restore(id, SESSION).isEmpty())
            assertNull(scroll.restore(id, SESSION))
        }

        suspend fun assertPreserved(id: String) {
            assertEquals(listOf(CWD), cwds.getRecentCwds(id).first())
            assertEquals(CWD, settings.getSettings(id).first().cwd)
            assertEquals(listOf("help"), selections.getRecentSelections(commandKey(id)).first())
            assertEquals(listOf("default"), selections.getRecentSelections(optionKey(id)).first())
            assertEquals(SCROLL, scroll.restore(id, SESSION))
            assertEquals("*", savedStates.read(chatIdFor(id, SESSION)))
            assertEquals(listOf(SESSION), persistedSessions(id).map { it.id })
            assertEquals("ciphertext", readAuthValue(id))
            assertEquals(listOf(QUEUED), pending.restore(id, SESSION))
            assertEquals(TIMING.finishedAt, phone.lastTurn(id, SESSION))
            assertEquals(mapOf(TURN to TIMING), timings.getTimings(id, SESSION))
        }

        private suspend fun persistedSessions(id: String): List<SessionSummary> {
            // Reopen the catalog with the old target still visible so filtering cannot hide a retained listing.
            val original = originalTargets.getValue(id)
            val probeTargets =
                mockk<LaunchableTargetRepository> {
                    every { getTargets() } returns
                        flowOf(listOf(original))
                }
            val probeScope = CoroutineScope(Job() + dispatcher)
            try {
                val reopened =
                    ProjectCatalog(
                        ProjectCatalogGateway(mockk(), mockk()),
                        LaunchRepositories(gateway, gateways, probeTargets),
                        ProjectSnapshotStore(projectFiles, Json),
                        probeScope,
                        hub,
                        flowOf(setOf("$GATEWAY:agent")),
                    )
                reopened.consentedTargets.first { it.isNotEmpty() }
                return reopened.getSessions(id).first()
            } finally {
                probeScope.coroutineContext[Job]?.cancelAndJoin()
            }
        }

        private suspend fun awaitRemoval(
            store: String,
            removed: suspend () -> Boolean,
        ) {
            val cleaned =
                kotlinx.coroutines.withTimeoutOrNull(TIMEOUT_MS) {
                    while (!removed()) delay(10)
                    true
                }
            assertEquals(store, true, cleaned)
        }

        private suspend fun readAuthValue(id: String): String? {
            val copy = authFile.copyTo(File(authFile.parentFile, "assert.preferences_pb"), overwrite = true)
            val reader = CoroutineScope(Job() + dispatcher)
            return try {
                PreferenceDataStoreFactory
                    .create(
                        scope = reader,
                    ) { copy }
                    .data
                    .first()[stringPreferencesKey("server:$id")]
            } finally {
                reader.coroutineContext[Job]?.cancelAndJoin()
            }
        }
    }

    private companion object {
        const val REMOVED = "server"
        const val KEPT = "server-kept"
        const val ORPHAN = "orphan"
        const val GATEWAY = "gateway"
        const val BINDING = "gateway-agent"
        const val CWD = "/repo"
        const val SESSION = "session"
        const val TIMEOUT_MS = 10_000L
        val QUEUED = QueuedPromptRecord("queued", "save this for later")
        val TURN = TurnKey(1, 42)
        val TIMING = TurnTiming(System.currentTimeMillis() - 1_000, System.currentTimeMillis())
        val SCROLL = ChatScrollSnapshot("anchor", 1, 12, false, 123)

        fun commandKey(id: String) = "commands:$id:"

        fun optionKey(id: String) = "config_option:$id:opt"
    }
}
