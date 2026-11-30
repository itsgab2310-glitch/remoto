package app.remoto.protocol.androidtv

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Tunables of the Android TV Remote protocol v2 adapter.
 *
 * The defaults match real Android TV / Google TV devices; tests override ports and timeouts.
 *
 * @property remotePort control channel port, used when [app.remoto.core.model.TvDevice.port] is `null`.
 * @property pairingPort pairing ("polo") channel port.
 * @property clientName name the TV shows for this remote in its paired-devices list.
 * @property connectTimeout TCP connect timeout.
 * @property handshakeTimeout limit for the TLS handshake and for each request/response step of
 *   pairing and of the remote session set-up.
 * @property idleTimeout the TV pings every ~5 s while connected; no inbound message for this long
 *   means the connection is dead.
 */
data class AndroidTvRemoteConfig(
    val remotePort: Int = DEFAULT_REMOTE_PORT,
    val pairingPort: Int = DEFAULT_PAIRING_PORT,
    val clientName: String = "Remoto",
    val connectTimeout: Duration = 5.seconds,
    val handshakeTimeout: Duration = 10.seconds,
    val idleTimeout: Duration = 16.seconds,
) {
    companion object {
        const val DEFAULT_REMOTE_PORT: Int = 6466
        const val DEFAULT_PAIRING_PORT: Int = 6467
    }
}
