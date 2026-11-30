package app.remoto.core.model

/** User-meaningful failure categories; the UI maps each to a friendly message. */
sealed interface TvError {
    /** No answer: TV off, unplugged, or on a different network. */
    data object Unreachable : TvError
    data object Timeout : TvError
    /** The TV no longer recognizes us (pairing expired / revoked / never done). */
    data object PairingRequired : TvError
    /** Wrong code, user denied on TV, or pairing window closed. */
    data object PairingRejected : TvError
    data class Unsupported(val capability: TvCapability) : TvError
    data class Protocol(val detail: String) : TvError

    /** True when retrying later may help (used by the reconnection logic). */
    val isTransient: Boolean
        get() = this is Unreachable || this is Timeout || this is Protocol
}

class TvException(val error: TvError, message: String? = null, cause: Throwable? = null) :
    Exception(message ?: error.toString(), cause)
