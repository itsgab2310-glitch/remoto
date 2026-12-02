package app.remoto.core.ui

import androidx.annotation.StringRes
import app.remoto.R
import app.remoto.core.model.TvError
import app.remoto.protocol.firetv.FireTvController
import app.remoto.protocol.roku.ECP_LIMITED

/** Every failure the UI can show. ViewModels expose these; screens render [messageRes]. */
enum class UiError(@param:StringRes @get:StringRes val messageRes: Int) {
    /** TV off, unplugged or on another network. */
    TV_UNREACHABLE(R.string.error_tv_unreachable),
    TIMEOUT(R.string.error_timeout),
    /** The TV forgot us: pair again. */
    PAIRING_REQUIRED(R.string.error_pairing_required),
    /** Wrong code or refused on the TV. */
    PAIRING_REJECTED(R.string.error_pairing_rejected),
    /** This TV cannot do that (e.g. set an exact volume). */
    UNSUPPORTED(R.string.error_unsupported),
    /** Unexpected answer from the TV. */
    PROTOCOL(R.string.error_protocol),
    /** The phone is not on Wi-Fi / Ethernet. */
    NO_NETWORK(R.string.error_no_network),
    /** Fire TV: "ADB debugging" is off (port closed). Offer the Fire TV setup guide. */
    ADB_DISABLED(R.string.error_adb_disabled),
    /** Roku answers but refuses commands: "Control by mobile apps" is set to Limited/Disabled. */
    ROKU_LIMITED(R.string.error_roku_limited),
    /** Accept-on-TV pairing: the user denied the prompt, or did not answer in time. */
    NOT_CONFIRMED_ON_TV(R.string.error_not_confirmed_on_tv),
    /** A scene or the sleep timer has no TV to work on (none saved / selected). */
    NO_TV(R.string.error_no_tv),
    /** A scene asked by id or by voice does not exist (any more). */
    MACRO_NOT_FOUND(R.string.error_macro_not_found),
    ;

    /** The Fire TV setup guide helps with this error. */
    val showsFireTvGuide: Boolean get() = this == ADB_DISABLED
}

/** Maps a domain [TvError] to what the user is told. */
fun TvError.toUiError(): UiError = when (this) {
    TvError.Unreachable -> UiError.TV_UNREACHABLE
    TvError.Timeout -> UiError.TIMEOUT
    TvError.PairingRequired -> UiError.PAIRING_REQUIRED
    TvError.PairingRejected -> UiError.PAIRING_REJECTED
    is TvError.Unsupported -> UiError.UNSUPPORTED
    is TvError.Protocol -> when (detail) {
        FireTvController.ERROR_ADB_DISABLED -> UiError.ADB_DISABLED
        ECP_LIMITED -> UiError.ROKU_LIMITED
        else -> UiError.PROTOCOL
    }
}
