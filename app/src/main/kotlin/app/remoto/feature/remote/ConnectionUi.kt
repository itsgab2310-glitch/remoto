package app.remoto.feature.remote

import androidx.annotation.StringRes
import app.remoto.R
import app.remoto.core.model.ConnectionState

/** Stable, coarse connection status for the status dot / chip; animate on changes of this value. */
enum class ConnectionUi(@param:StringRes @get:StringRes val labelRes: Int) {
    /** First connection attempt (or after an intentional disconnect). */
    CONNECTING(R.string.status_connecting),
    CONNECTED(R.string.status_connected),
    /** Was connected; silently trying to get back. */
    RECONNECTING(R.string.status_reconnecting),
    /** Not connected and not retrying right now: TV off, no network, gave up, or disconnected to save battery. */
    OFFLINE(R.string.status_offline),
    /** The TV wants to be paired again. */
    PAIRING_NEEDED(R.string.status_pairing_needed),
}

/**
 * Maps [state] to a [ConnectionUi]. [wasConnected] tells a reconnection from a first connection;
 * without a local network the remote is [ConnectionUi.OFFLINE] unless still connected.
 */
fun connectionUi(state: ConnectionState, isOnLocalNetwork: Boolean, wasConnected: Boolean): ConnectionUi = when {
    state == ConnectionState.Connected -> ConnectionUi.CONNECTED
    state is ConnectionState.PairingRequired -> ConnectionUi.PAIRING_NEEDED
    !isOnLocalNetwork -> ConnectionUi.OFFLINE
    state == ConnectionState.Connecting -> if (wasConnected) ConnectionUi.RECONNECTING else ConnectionUi.CONNECTING
    state is ConnectionState.Failed && state.willRetry -> if (wasConnected) ConnectionUi.RECONNECTING else ConnectionUi.CONNECTING
    else -> ConnectionUi.OFFLINE
}
