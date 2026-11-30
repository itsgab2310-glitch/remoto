package app.remoto.discovery.di

import app.remoto.core.connection.NetworkMonitor
import app.remoto.discovery.NetworkTvDiscovery
import app.remoto.discovery.TvDiscovery
import app.remoto.discovery.net.AndroidNetworkMonitor
import app.remoto.discovery.net.LocalHttpClient
import app.remoto.discovery.net.PortProber
import app.remoto.discovery.net.SocketPortProber
import app.remoto.discovery.net.UrlConnectionHttpClient
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class DiscoveryModule {
    @Binds
    abstract fun tvDiscovery(impl: NetworkTvDiscovery): TvDiscovery

    @Binds
    abstract fun networkMonitor(impl: AndroidNetworkMonitor): NetworkMonitor

    @Binds
    abstract fun httpClient(impl: UrlConnectionHttpClient): LocalHttpClient

    @Binds
    abstract fun portProber(impl: SocketPortProber): PortProber
}
