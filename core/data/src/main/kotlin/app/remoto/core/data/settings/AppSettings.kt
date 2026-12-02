package app.remoto.core.data.settings

/** Visual style of the remote. Persisted by [name]; unknown values fall back to [DEFAULT]. */
enum class ThemeSkin {
    /** Material You, follows the system light/dark setting. */
    SYSTEM,
    /** Pure black for OLED phones. */
    AMOLED,
    /** Skeuomorphic, physical-remote look. */
    CLASSIC,
    /** Flat, minimal buttons. */
    MINIMAL,
    /** Dark with saturated accent outlines and glows. */
    NEON,
    ;

    /**
     * Monetization hook: a future "Pro" tier could gate some skins. Every skin is free today; a gated skin would
     * return `true` here and the UI would ask [isAvailable] before applying it. No billing exists.
     */
    val isProCandidate: Boolean get() = this == NEON || this == CLASSIC

    /** Whether the user may pick this skin. [proUnlocked] is always `true` while everything is free. */
    fun isAvailable(proUnlocked: Boolean = true): Boolean = !isProCandidate || proUnlocked || !PRO_GATING_ENABLED

    companion object {
        /** Kept `false`: all skins are free. Flipping it is the only switch a future paywall would need here. */
        const val PRO_GATING_ENABLED = false

        val DEFAULT = SYSTEM

        fun fromName(name: String?): ThemeSkin = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/** Snapshot of all user preferences. */
data class AppSettings(
    val selectedDeviceId: String? = null,
    /** Haptic feedback strength, 0 (off) to 100. */
    val hapticIntensity: Int = DEFAULT_HAPTIC_INTENSITY,
    /** Phone volume keys control the TV while the remote is open. */
    val volumeKeysControlTv: Boolean = true,
    val leftHandedMode: Boolean = false,
    val oneHandedMode: Boolean = false,
    val themeSkin: ThemeSkin = ThemeSkin.DEFAULT,
    /** ARGB accent override; `null` uses the theme / dynamic color. */
    val accentColor: Long? = null,
    val onboardingDone: Boolean = false,
) {
    companion object {
        const val DEFAULT_HAPTIC_INTENSITY = 60
        val HAPTIC_RANGE = 0..100
    }
}
