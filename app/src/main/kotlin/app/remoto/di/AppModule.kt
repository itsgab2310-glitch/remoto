package app.remoto.di

import app.remoto.feature.homedetect.AndroidNetworkFingerprint
import app.remoto.feature.homedetect.NetworkFingerprintProvider
import app.remoto.feature.homedetect.ReachabilityProbe
import app.remoto.feature.homedetect.TcpReachabilityProbe
import app.remoto.feature.pairing.BraviaMacAddressFetcher
import app.remoto.feature.sleep.SleepTimerScheduler
import app.remoto.feature.sleep.WorkManagerSleepScheduler
import app.remoto.feature.pairing.MacAddressFetcher
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Application-lifetime scope for app-level background work (settings caches, delayed disconnects). */
@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
abstract class AppModule {

    @Binds
    abstract fun macAddressFetcher(impl: BraviaMacAddressFetcher): MacAddressFetcher

    @Binds
    abstract fun sleepTimerScheduler(impl: WorkManagerSleepScheduler): SleepTimerScheduler

    @Binds
    abstract fun reachabilityProbe(impl: TcpReachabilityProbe): ReachabilityProbe

    @Binds
    abstract fun networkFingerprint(impl: AndroidNetworkFingerprint): NetworkFingerprintProvider

    companion object {
        @Provides
        @Singleton
        @ApplicationScope
        fun applicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
}
