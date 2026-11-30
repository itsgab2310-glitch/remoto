package app.remoto.core.connection

import javax.inject.Qualifier

/**
 * Qualifies the application-lifetime `CoroutineScope` that [TvSessionManager] runs its connection loops in.
 *
 * The app must provide it, e.g. `CoroutineScope(SupervisorJob() + Dispatchers.Default)`.
 */
@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class ConnectionScope
