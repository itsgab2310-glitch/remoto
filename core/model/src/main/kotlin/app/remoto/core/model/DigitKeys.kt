package app.remoto.core.model

/** The ten digit keys, index = digit. */
val DigitKeys: List<RemoteKey> = listOf(
    RemoteKey.DIGIT_0, RemoteKey.DIGIT_1, RemoteKey.DIGIT_2, RemoteKey.DIGIT_3, RemoteKey.DIGIT_4,
    RemoteKey.DIGIT_5, RemoteKey.DIGIT_6, RemoteKey.DIGIT_7, RemoteKey.DIGIT_8, RemoteKey.DIGIT_9,
)


/**
 * Whether a TV speaking this protocol accepts the digit keys (numeric keypad, channel favorites).
 * Kept in sync with each adapter's key map, checked by the adapters' own tests:
 * Android TV / Fire TV `KEYCODE_0..9`, Bravia IRCC `Num0..9`, Samsung `KEY_0..9`, LG pointer buttons `0..9`,
 * Roku `Lit_0..9`, Sky Q codes 48..57.
 */
fun TvProtocol.supportsDigitKeys(): Boolean = when (this) {
    TvProtocol.SAMSUNG_TIZEN,
    TvProtocol.LG_WEBOS,
    TvProtocol.ANDROID_TV_REMOTE_V2,
    TvProtocol.ROKU_ECP,
    TvProtocol.SONY_BRAVIA,
    TvProtocol.FIRE_TV,
    TvProtocol.SKY_Q,
    -> true
}

/** Digit support of a TV reachable through [primary] and [secondaries] (any of them is enough). */
fun supportsDigitKeys(primary: TvProtocol, secondaries: List<TvProtocol> = emptyList()): Boolean =
    (listOf(primary) + secondaries).any { it.supportsDigitKeys() }
