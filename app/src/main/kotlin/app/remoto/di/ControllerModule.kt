package app.remoto.di

import app.remoto.core.connection.ConnectionScope
import app.remoto.core.model.TvControllerFactory
import app.remoto.core.model.TvProtocol
import app.remoto.protocol.androidtv.AndroidTvRemoteControllerFactory
import app.remoto.protocol.bravia.BraviaControllerFactory
import app.remoto.protocol.firetv.FireTvControllerFactory
import dagger.Binds
import dagger.MapKey
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoMap
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Map key for the per-protocol [TvControllerFactory] multibinding consumed by `TvSessionManager`. */
@MapKey
annotation class TvProtocolKey(val value: TvProtocol)

/**
 * Registers one adapter per protocol. Adding a brand = adding its module dependency and one `@Binds` here.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class ControllerModule {

    @Binds
    @IntoMap
    @TvProtocolKey(TvProtocol.ANDROID_TV_REMOTE_V2)
    @Singleton
    abstract fun androidTv(factory: AndroidTvRemoteControllerFactory): TvControllerFactory

    @Binds
    @IntoMap
    @TvProtocolKey(TvProtocol.SONY_BRAVIA)
    abstract fun bravia(factory: BraviaControllerFactory): TvControllerFactory

    @Binds
    @IntoMap
    @TvProtocolKey(TvProtocol.FIRE_TV)
    abstract fun fireTv(factory: FireTvControllerFactory): TvControllerFactory

    companion object {
        @Provides
        @Singleton
        @ConnectionScope
        fun connectionScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
