package app.remoto.core.model

/** How the user proves to the TV that the phone is allowed to control it. */
enum class PairingMethod {
    /** TV shows a code (e.g. 6 hex chars on Android TV, 4 digits on Sony) the user types in the app. */
    CODE_ON_TV,
    /** User types a pre-shared key configured in the TV settings (Sony "IP control"). */
    PRE_SHARED_KEY,
    /** User accepts a prompt on the TV with the physical remote (Samsung, LG). */
    ACCEPT_ON_TV,
    /** No pairing needed (Roku). */
    NONE,
}

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data object Connecting : ConnectionState
    data class PairingRequired(val method: PairingMethod) : ConnectionState
    data object Connected : ConnectionState
    /** [willRetry] is true while the connection manager is silently reconnecting. */
    data class Failed(val error: TvError, val willRetry: Boolean = false) : ConnectionState
}

data class VolumeState(val level: Int, val max: Int, val muted: Boolean)

enum class PowerState { ON, STANDBY, UNKNOWN }
