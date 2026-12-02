package com.tamimarafat.ferngeist.di

import com.tamimarafat.ferngeist.acp.bridge.catalog.SessionCatalog
import com.tamimarafat.ferngeist.acp.bridge.connection.gateway.LaunchRepositories
import com.tamimarafat.ferngeist.acp.bridge.hub.ChatConnectionHub
import com.tamimarafat.ferngeist.cleanup.retryCleanup
import com.tamimarafat.ferngeist.core.model.repository.ChatCatalog
import com.tamimarafat.ferngeist.core.model.store.AuthEnvValueStore
import com.tamimarafat.ferngeist.feature.chat.ChatScrollStateStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wires the session list's [SessionCatalog] to the shared hub, gateway client
 * and session storage.
 *
 * Kept out of [AppModule] so the session list's ACP seam is wired in one place.
 */
@Module
@InstallIn(SingletonComponent::class)
object SessionCatalogModule {
    /** The catalog that owns every listing transport and session-table listing write. */
    @Provides
    @Singleton
    fun provideSessionCatalog(
        hub: ChatConnectionHub,
        repositories: LaunchRepositories,
        stores: SessionCatalogStores,
        applicationScope: CoroutineScope,
    ): SessionCatalog =
        SessionCatalog(
            hub = hub,
            repositories = repositories,
            sessionRepository = stores.sessions,
            authEnvValueStore = stores.authEnv,
            scope = applicationScope,
            clearScrollState = { serverId, sessionId ->
                try {
                    stores.scroll.clear(serverId, sessionId)
                } catch (error: IOException) {
                    applicationScope.launch {
                        retryCleanup("session scroll state", error)
                        flow { emit(stores.scroll.clear(serverId, sessionId)) }
                            .retryWhen { failure, _ -> retryCleanup("session scroll state", failure) }
                            .collect()
                    }
                }
            },
        )
}

class SessionCatalogStores
    @Inject
    constructor(
        val sessions: ChatCatalog,
        val authEnv: AuthEnvValueStore,
        val scroll: ChatScrollStateStore,
    )
