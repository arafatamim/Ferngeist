package com.tamimarafat.ferngeist.gateway.porthole

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import javax.net.SocketFactory

@Module
@InstallIn(SingletonComponent::class)
object PortholeModule {
    @Provides
    @Singleton
    fun provideLocalGatewayHost(
        @ApplicationContext context: Context,
    ): LocalGatewayHost = PortholeGatewayHost(context, PortholeWorkspace(context.contentResolver))

    /** The only [SocketFactory] in the graph: how the HTTP client reaches the local gateway. */
    @Provides
    @Singleton
    fun provideLocalGatewaySockets(
        @ApplicationContext context: Context,
    ): SocketFactory = PortholeSocketFactory(context, PortholeWorkspace(context.contentResolver))
}
