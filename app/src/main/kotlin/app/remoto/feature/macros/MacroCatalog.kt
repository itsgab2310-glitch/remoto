package app.remoto.feature.macros

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.ChildCare
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.SportsSoccer
import androidx.compose.material.icons.rounded.Star
import androidx.compose.ui.graphics.vector.ImageVector
import app.remoto.R
import app.remoto.core.model.KnownApp
import app.remoto.core.model.Macro
import app.remoto.core.model.MacroStep
import app.remoto.core.model.RemoteKey
import java.util.UUID

/** Icons a scene can have, persisted as [key] in [Macro.iconKey]. */
enum class MacroIcon(val key: String, val vector: ImageVector, @param:StringRes @get:StringRes val labelRes: Int) {
    PLAY(Macro.DEFAULT_ICON, Icons.Rounded.PlayArrow, R.string.macro_icon_play),
    MOVIE("movie", Icons.Rounded.Movie, R.string.macro_icon_movie),
    NEWS("news", Icons.Rounded.Newspaper, R.string.macro_icon_news),
    NIGHT("night", Icons.Rounded.Bedtime, R.string.macro_icon_night),
    SPORT("sport", Icons.Rounded.SportsSoccer, R.string.macro_icon_sport),
    MUSIC("music", Icons.Rounded.MusicNote, R.string.macro_icon_music),
    KIDS("kids", Icons.Rounded.ChildCare, R.string.macro_icon_kids),
    GAMES("games", Icons.Rounded.SportsEsports, R.string.macro_icon_games),
    COFFEE("coffee", Icons.Rounded.LocalCafe, R.string.macro_icon_coffee),
    STAR("star", Icons.Rounded.Star, R.string.macro_icon_star),
    ;

    companion object {
        fun fromKey(key: String?): MacroIcon = entries.firstOrNull { it.key == key } ?: PLAY
    }
}

/** Ready-made scenes the user adds in one tap (then edits like any other). */
enum class MacroTemplate(
    @param:StringRes @get:StringRes val nameRes: Int,
    @param:StringRes @get:StringRes val descriptionRes: Int,
    val icon: MacroIcon,
    val steps: List<MacroStep>,
) {
    /** "Serata film": turn on, wait for the launcher, open Netflix, volume 20. */
    MOVIE_NIGHT(
        R.string.template_movie_night,
        R.string.template_movie_night_desc,
        MacroIcon.MOVIE,
        listOf(MacroStep.PowerOn, MacroStep.Wait(3_000), MacroStep.LaunchApp(KnownApp.NETFLIX), MacroStep.SetVolume(20)),
    ),

    /** "Notiziario": turn on, then channel 1. */
    NEWS(
        R.string.template_news,
        R.string.template_news_desc,
        MacroIcon.NEWS,
        listOf(MacroStep.PowerOn, MacroStep.Wait(3_000), MacroStep.Key(RemoteKey.DIGIT_1)),
    ),

    /** "Buonanotte": turn off. */
    GOOD_NIGHT(
        R.string.template_good_night,
        R.string.template_good_night_desc,
        MacroIcon.NIGHT,
        listOf(MacroStep.PowerOff),
    ),
    ;

    /** A new macro from this template, named [name] (the localized template name). */
    fun toMacro(name: String, id: String = UUID.randomUUID().toString()): Macro =
        Macro(id = id, name = name, iconKey = icon.key, deviceId = null, steps = steps)
}
