package com.tamimarafat.ferngeist.di

import com.tamimarafat.ferngeist.core.model.LaunchableTarget
import com.tamimarafat.ferngeist.core.model.launchConsentKey
import com.tamimarafat.ferngeist.core.model.repository.GatewayAgentBindingRepository
import com.tamimarafat.ferngeist.core.model.repository.GatewaySourceRepository
import com.tamimarafat.ferngeist.core.model.repository.LaunchableTargetRepository
import com.tamimarafat.ferngeist.core.model.repository.LaunchableTargetSessionSettingsRepository
import com.tamimarafat.ferngeist.core.model.repository.ServerRepository
import com.tamimarafat.ferngeist.core.model.repository.TurnTimingRepository
import com.tamimarafat.ferngeist.core.model.store.TargetDataAccess
import com.tamimarafat.ferngeist.core.model.store.TargetDataLock
import com.tamimarafat.ferngeist.data.database.FerngeistDatabase
import com.tamimarafat.ferngeist.data.database.crypto.CredentialEncryptor
import com.tamimarafat.ferngeist.data.database.repository.GatewayAgentBindingRepositoryImpl
import com.tamimarafat.ferngeist.data.database.repository.GatewaySourceRepositoryImpl
import com.tamimarafat.ferngeist.data.database.repository.LaunchableTargetRepositoryImpl
import com.tamimarafat.ferngeist.data.database.repository.LaunchableTargetSessionSettingsRepositoryImpl
import com.tamimarafat.ferngeist.data.database.repository.ServerRepositoryImpl
import com.tamimarafat.ferngeist.data.database.repository.TurnTimingRepositoryImpl
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import javax.inject.Singleton

/** Binds the Room-backed repositories the app and its registries read through. */
@Module
@InstallIn(SingletonComponent::class)
object RepositoryModule {
    /** Binds the server repository backed by Room. */
    @Provides
    @Singleton
    fun provideServerRepository(
        database: FerngeistDatabase,
        credentialEncryptor: CredentialEncryptor,
        targetDataLock: TargetDataLock,
    ): ServerRepository =
        ServerRepositoryImpl(database.serverDao(), credentialEncryptor, targetDataLock = targetDataLock)

    /** Binds the gateway source repository backed by Room. */
    @Provides
    @Singleton
    fun provideGatewaySourceRepository(
        database: FerngeistDatabase,
        credentialEncryptor: CredentialEncryptor,
        targetDataLock: TargetDataLock,
    ): GatewaySourceRepository =
        GatewaySourceRepositoryImpl(
            database.gatewaySourceDao(),
            credentialEncryptor,
            targetDataLock = targetDataLock,
        )

    /** Binds gateway agent bindings stored in the database. */
    @Provides
    @Singleton
    fun provideGatewayAgentBindingRepository(
        database: FerngeistDatabase,
        targetDataLock: TargetDataLock,
    ): GatewayAgentBindingRepository =
        GatewayAgentBindingRepositoryImpl(database.gatewayAgentBindingDao(), targetDataLock)

    /** Combines server + gateway repositories into a launchable target registry. */
    @Provides
    @Singleton
    fun provideLaunchableTargetRepository(
        serverRepository: ServerRepository,
        gatewaySourceRepository: GatewaySourceRepository,
        gatewayAgentBindingRepository: GatewayAgentBindingRepository,
    ): LaunchableTargetRepository =
        LaunchableTargetRepositoryImpl(
            serverRepository = serverRepository,
            gatewaySourceRepository = gatewaySourceRepository,
            gatewayAgentBindingRepository = gatewayAgentBindingRepository,
        )

    @Provides
    @Singleton
    fun provideTurnTimingRepository(
        database: FerngeistDatabase,
        targetData: TargetDataAccess,
    ): TurnTimingRepository = TurnTimingRepositoryImpl(database.turnTimingDao(), targetData)

    /** Persists per-target session settings (cwd, etc.). */
    @Provides
    @Singleton
    fun provideLaunchableTargetSessionSettingsRepository(
        database: FerngeistDatabase,
        targetData: TargetDataAccess,
    ): LaunchableTargetSessionSettingsRepository =
        LaunchableTargetSessionSettingsRepositoryImpl(database.launchableTargetSessionSettingsDao(), targetData)

    @Provides
    @Singleton
    fun provideTargetDataLock(): TargetDataLock = TargetDataLock()

    @Provides
    @Singleton
    fun provideTargetDataAccess(
        lock: TargetDataLock,
        targets: LaunchableTargetRepository,
    ): TargetDataAccess =
        TargetDataAccess(
            lock,
            isRegistered = { id -> targets.getTarget(id) != null },
            hasConsentBinding = { key ->
                targets.getTargets().first().any {
                    it is LaunchableTarget.GatewayAgent &&
                        it.binding.launchConsentKey == key
                }
            },
        )
}
