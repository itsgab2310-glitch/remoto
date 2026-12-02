package app.remoto.protocol.samsung

import app.remoto.core.model.KnownApp

/**
 * Tizen app ids for [KnownApp], most recent first. Samsung re-published several apps under new ids over the years
 * (2016–2018 TVs often still have the old one), so the controller picks the first id the TV reports as installed,
 * then falls back to matching the installed app's name, then to trying the ids in order.
 *
 * Sources: community lists used by Home Assistant / samsungtvws users (Netflix `11101200001`, Prime Video
 * `3201512006785`, Spotify `3201606009684` are documented in ha-samsungtv-smart's app list). RaiPlay's id is not
 * publicly documented: it is matched by name only ([names]).
 */
internal object SamsungApps {

    val ids: Map<KnownApp, List<String>> = mapOf(
        KnownApp.NETFLIX to listOf("3201907018807", "11101200001"),
        KnownApp.YOUTUBE to listOf("111299001912"),
        KnownApp.PRIME_VIDEO to listOf("3201910019365", "3201512006785"),
        KnownApp.DISNEY_PLUS to listOf("3201901017640"),
        KnownApp.SPOTIFY to listOf("3201606009684"),
        KnownApp.RAIPLAY to emptyList(),
    )

    /** Names the app may have in the TV's installed-app list (normalized with [normalizeName]). */
    val names: Map<KnownApp, List<String>> = mapOf(
        KnownApp.NETFLIX to listOf("netflix"),
        KnownApp.YOUTUBE to listOf("youtube"),
        KnownApp.PRIME_VIDEO to listOf("primevideo", "amazonprimevideo", "prime video"),
        KnownApp.DISNEY_PLUS to listOf("disney+", "disneyplus"),
        KnownApp.SPOTIFY to listOf("spotify"),
        KnownApp.RAIPLAY to listOf("raiplay"),
    ).mapValues { (_, list) -> list.map(::normalizeName) }

    fun idsFor(app: KnownApp): List<String> = ids[app].orEmpty()

    /** Picks the installed entry for [app]: by id (in [ids] order), then by exact name, then by name prefix. */
    fun findInstalled(app: KnownApp, installed: List<InstalledApp>): InstalledApp? {
        idsFor(app).forEach { id -> installed.firstOrNull { it.appId == id }?.let { return it } }
        val wanted = names[app].orEmpty()
        return installed.firstOrNull { normalizeName(it.name) in wanted }
            ?: installed.firstOrNull { entry -> wanted.any { normalizeName(entry.name).startsWith(it) } }
    }

    fun normalizeName(name: String): String = name.lowercase().filter { it.isLetterOrDigit() || it == '+' }
}

/** An entry of the `ed.installedApp.get` answer. [appType] 2 = web/deep-link app, 4 = native app. */
data class InstalledApp(val appId: String, val name: String, val appType: Int?) {
    /** `action_type` to use with `ed.apps.launch`. */
    val actionType: String get() = if (appType == APP_TYPE_NATIVE) ACTION_NATIVE_LAUNCH else ACTION_DEEP_LINK

    companion object {
        const val APP_TYPE_NATIVE = 4
        const val ACTION_DEEP_LINK = "DEEP_LINK"
        const val ACTION_NATIVE_LAUNCH = "NATIVE_LAUNCH"
    }
}
