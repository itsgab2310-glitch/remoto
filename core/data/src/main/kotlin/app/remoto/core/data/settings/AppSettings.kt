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

    companion object {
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
    /** Persistent "mini remote" notification (opt-in; needs POST_NOTIFICATIONS on API 33+). */
    val remoteNotification: Boolean = false,
    /** The remote notification is public on the lock screen (else only its existence shows while locked). */
    val notificationOnLockScreen: Boolean = true,
    /** Scenes most recently run, newest first (≤ [MAX_RECENT_MACROS]); feeds the dynamic launcher shortcuts. */
    val recentMacroIds: List<String> = emptyList(),
) {
    companion object {
        const val MAX_RECENT_MACROS = 5
        const val DEFAULT_HAPTIC_INTENSITY = 60
        val HAPTIC_RANGE = 0..100
    }
}
