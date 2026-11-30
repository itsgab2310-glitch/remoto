package app.remoto.core.model

/**
 * Popular streaming apps offered as quick-launch buttons.
 * [androidPackage] / [deepLink] are used by Android-based TVs; other adapters map [id] themselves.
 */
enum class KnownApp(
    val id: String,
    val displayName: String,
    val androidPackage: String,
    val deepLink: String,
) {
    NETFLIX("netflix", "Netflix", "com.netflix.ninja", "https://www.netflix.com/title"),
    YOUTUBE("youtube", "YouTube", "com.google.android.youtube.tv", "https://www.youtube.com"),
    PRIME_VIDEO("prime_video", "Prime Video", "com.amazon.amazonvideo.livingroom", "https://app.primevideo.com"),
    DISNEY_PLUS("disney_plus", "Disney+", "com.disney.disneyplus", "https://www.disneyplus.com"),
    RAIPLAY("raiplay", "RaiPlay", "it.rainet.androidtv", "https://www.raiplay.it"),
    SPOTIFY("spotify", "Spotify", "com.spotify.tv.android", "spotify://"),
    ;

    companion object {
        fun fromId(id: String): KnownApp? = entries.firstOrNull { it.id == id }
    }
}
