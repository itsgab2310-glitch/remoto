package app.remoto.feature.pairing

import app.remoto.core.model.PairingMethod
import app.remoto.core.model.TvProtocol

/** What the user must type during pairing, with input sanitizing for the code field. */
enum class CodeFormat(
    /** Exact length, or `null` when free-form. */
    val length: Int?,
    private val allowed: (Char) -> Boolean,
) {
    /** Android TV Remote v2: 6 hexadecimal characters shown on the TV. */
    HEX_6(6, { it in '0'..'9' || it in 'A'..'F' }),
    /** Sony Bravia PIN: 4 digits shown on the TV. */
    DIGITS_4(4, { it in '0'..'9' }),
    /** Sony "IP control" pre-shared key: whatever the user configured. */
    PRE_SHARED_KEY(null, { !it.isWhitespace() }),
    ;

    /** Normalizes typed text: upper-cases, drops disallowed characters and truncates to [length]. */
    fun sanitize(input: String): String {
        val upper = if (this == HEX_6) input.uppercase() else input
        val kept = upper.filter(allowed)
        return length?.let(kept::take) ?: kept
    }

    /** `true` when [code] (already sanitized) can be submitted. */
    fun isComplete(code: String): Boolean = length?.let { code.length == it } ?: code.isNotEmpty()

    companion object {
        /** Format for [method] on a TV whose primary protocol is [protocol]; `null` when nothing is typed. */
        fun of(method: PairingMethod, protocol: TvProtocol): CodeFormat? = when (method) {
            PairingMethod.CODE_ON_TV -> if (protocol == TvProtocol.SONY_BRAVIA) DIGITS_4 else HEX_6
            PairingMethod.PRE_SHARED_KEY -> PRE_SHARED_KEY
            PairingMethod.ACCEPT_ON_TV, PairingMethod.NONE -> null
        }
    }
}
