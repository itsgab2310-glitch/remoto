package app.remoto.feature.voice

import app.remoto.core.model.KnownApp
import app.remoto.core.model.RemoteKey
import java.text.Normalizer
import java.util.Locale

/** What a spoken phrase asks the TV to do. */
sealed interface VoiceCommand {
    data class LaunchApp(val app: KnownApp) : VoiceCommand

    /** Press [key] [times] times. */
    data class Key(val key: RemoteKey, val times: Int = 1) : VoiceCommand

    data class SetVolume(val level: Int) : VoiceCommand

    data object PowerOn : VoiceCommand

    data object PowerOff : VoiceCommand

    /** Type [number] digit by digit (then OK). */
    data class Channel(val number: String) : VoiceCommand

    /** Open the TV search and type [query]. */
    data class Search(val query: String) : VoiceCommand

    /** Run the scene called (roughly) [name]. */
    data class RunMacro(val name: String) : VoiceCommand

    /** Not understood; [text] is what was heard. */
    data class Unknown(val text: String) : VoiceCommand
}

/**
 * Turns a recognized phrase (Italian or English) into a [VoiceCommand]. Pure and stateless.
 *
 * Grammar (case, accents and filler words like "la", "il", "per favore", "the", "please" are ignored):
 * - apps: "apri / avvia / metti / lancia YouTube", "open / launch / start Netflix", or just "Netflix";
 * - volume: "volume su / giù", "alza / abbassa il volume (di 5)", "più / meno forte", "volume 20", "volume up / down",
 *   "turn the volume up", "louder / quieter", "set volume to 20";
 * - "muto / togli l'audio / mute / unmute";
 * - power: "accendi / spegni (la tv)", "turn on / off (the tv)", "power on / off";
 * - channels: "canale 5", "metti il canale cinque", "channel 105", "canale su / giù / successivo / precedente",
 *   "next / previous channel", "channel up / down";
 * - playback: "pausa / pause / stop", "play / riproduci / riprendi / continua / resume";
 * - navigation: "indietro / torna indietro / back / go back", "home / casa / schermata principale",
 *   "su / giù / sinistra / destra / ok", "up / down / left / right / select";
 * - search: "cerca <testo>", "search (for) <text>", "find <text>";
 * - scenes: "avvia / esegui / scena <nome>", "run / start / scene <name>"; a phrase equal to a scene name in
 *   [macroNames] also runs it.
 *
 * Numbers may be spoken as digits ("20") or words ("venti", "ventitré", "twenty one").
 */
object VoiceCommandParser {

    /** Volume steps for a plain "volume up" (the TV usually moves 1 per press). */
    const val DEFAULT_VOLUME_STEPS = 3
    private const val MAX_VOLUME_STEPS = 20

    fun parse(text: String, macroNames: List<String> = emptyList()): VoiceCommand {
        val raw = text.trim()
        val normalized = normalize(raw)
        if (normalized.isEmpty()) return VoiceCommand.Unknown(raw)

        // A phrase that is exactly a scene name wins (users name scenes freely, e.g. "Buonanotte").
        matchMacro(normalized, macroNames)?.let { return VoiceCommand.RunMacro(it) }

        search(raw, normalized)?.let { return it }
        macroCommand(normalized, macroNames)?.let { return it }
        appCommand(normalized)?.let { return it }
        mute(normalized)?.let { return it }
        power(normalized)?.let { return it }
        volume(normalized)?.let { return it }
        channel(normalized)?.let { return it }
        simpleKey(normalized)?.let { return it }
        return VoiceCommand.Unknown(raw)
    }

    // ---- Search ------------------------------------------------------------------------------------------------

    private val SEARCH_VERBS = listOf("cerca", "ricerca", "search for", "search", "find", "look for", "trova")

    private fun search(raw: String, normalized: String): VoiceCommand? {
        if (normalized in SEARCH_VERBS) return VoiceCommand.Key(RemoteKey.SEARCH)
        val verb = SEARCH_VERBS.firstOrNull { normalized.startsWith("$it ") } ?: return null
        // Keep the user's original casing/accents for the query: drop as many leading words as the verb has.
        val verbWords = verb.split(' ').size
        val originalWords = raw.split(Regex("\\s+"))
        val query = originalWords.drop(verbWords).joinToString(" ").trim().trim('.', '!', '?', ',')
            .removePrefixIgnoreCase("su youtube ").trim()
        return if (query.isBlank()) VoiceCommand.Key(RemoteKey.SEARCH) else VoiceCommand.Search(query)
    }

    // ---- Scenes ------------------------------------------------------------------------------------------------

    private val MACRO_VERBS = listOf("avvia la scena", "avvia scena", "esegui la scena", "esegui scena", "attiva la scena", "attiva scena",
        "scena", "avvia", "esegui", "attiva", "run scene", "start scene", "run the scene", "start the scene", "scene", "run", "start", "activate")

    private fun macroCommand(normalized: String, macroNames: List<String>): VoiceCommand? {
        val verb = MACRO_VERBS.firstOrNull { normalized.startsWith("$it ") } ?: return null
        val rest = normalized.removePrefix("$verb ").trim()
        if (rest.isEmpty()) return null
        matchMacro(rest, macroNames)?.let { return VoiceCommand.RunMacro(it) }
        // "avvia netflix" opens the app (unless a scene has that name, handled above); "avvia la scena netflix" does not.
        if (findApp(rest) != null && !verb.contains("scen")) return null
        // Neither an app nor a known scene: still a scene request, the caller reports it as not found.
        return VoiceCommand.RunMacro(rest)
    }

    /** Best scene name in [macroNames] for [spoken], comparing normalized text; `null` when none matches well. */
    fun matchMacro(spoken: String, macroNames: List<String>): String? {
        val target = normalize(spoken).removeArticles()
        if (target.isEmpty()) return null
        return macroNames.firstOrNull { normalize(it).removeArticles() == target }
            ?: macroNames.firstOrNull { name ->
                val n = normalize(name).removeArticles()
                n.isNotEmpty() && (n.replace(" ", "") == target.replace(" ", ""))
            }
    }

    // ---- Apps --------------------------------------------------------------------------------------------------

    private val APP_VERBS = listOf("apri", "avvia", "lancia", "metti", "vai su", "fammi vedere", "open", "launch", "start", "go to", "play", "show")

    private val APP_ALIASES: Map<KnownApp, List<String>> = mapOf(
        KnownApp.NETFLIX to listOf("netflix", "net flix"),
        KnownApp.YOUTUBE to listOf("youtube", "you tube", "yt"),
        KnownApp.PRIME_VIDEO to listOf("prime video", "amazon prime video", "amazon prime", "prime", "primevideo"),
        KnownApp.DISNEY_PLUS to listOf("disney plus", "disney+", "disney piu", "disneyplus", "disney"),
        KnownApp.RAIPLAY to listOf("raiplay", "rai play", "rai"),
        KnownApp.SPOTIFY to listOf("spotify", "spoti fy"),
    )

    private val APP_NOISE = setOf("app", "applicazione", "application", "di", "the", "l", "la", "il", "lo", "su", "on", "per", "favore", "please")

    private fun findApp(phrase: String): KnownApp? {
        val p = phrase.removeArticles()
        val stripped = phrase.split(' ').filterNot { it in APP_NOISE }.joinToString(" ")
        return APP_ALIASES.entries.firstOrNull { (_, aliases) -> aliases.any { it == p || it == stripped } }?.key
    }

    private fun appCommand(normalized: String): VoiceCommand? {
        val verb = APP_VERBS.firstOrNull { normalized.startsWith("$it ") }
        val rest = if (verb != null) normalized.removePrefix("$verb ").trim() else normalized
        return findApp(rest)?.let { VoiceCommand.LaunchApp(it) }
    }

    // ---- Mute --------------------------------------------------------------------------------------------------

    private val MUTE_PHRASES = setOf(
        "muto", "mute", "unmute", "silenzio", "zitto", "togli audio", "togli volume", "metti muto", "metti in muto", "rimetti audio",
        "attiva audio", "disattiva audio", "spegni audio", "spegni volume", "riattiva audio", "audio off", "audio on", "sound off",
        "sound on", "mute sound", "mute audio", "unmute audio", "turn off sound", "turn on sound", "togli muto",
    )

    private fun mute(n: String): VoiceCommand? {
        val p = n.split(' ').filterNot { it in FILLER }.joinToString(" ")
        return if (p in MUTE_PHRASES) VoiceCommand.Key(RemoteKey.MUTE) else null
    }

    // ---- Power -------------------------------------------------------------------------------------------------

    private fun power(n: String): VoiceCommand? {
        val p = n.removeTvWords()
        return when {
            p in setOf("accendi", "accendere", "accensione", "turn on", "switch on", "power on", "on", "wake up", "sveglia") -> VoiceCommand.PowerOn
            p in setOf("spegni", "spegnere", "spegnimento", "turn off", "switch off", "power off", "off", "shut down", "shutdown") -> VoiceCommand.PowerOff
            p.startsWith("accendi") || p.startsWith("turn on") || p.startsWith("switch on") -> VoiceCommand.PowerOn
            p.startsWith("spegni") || p.startsWith("turn off") || p.startsWith("switch off") -> VoiceCommand.PowerOff
            else -> null
        }
    }

    private fun String.removeTvWords(): String = split(' ')
        .filterNot { it in setOf("la", "il", "lo", "the", "tv", "televisione", "televisore", "tivu", "tivvu", "television", "please", "per", "favore") }
        .joinToString(" ")

    // ---- Volume ------------------------------------------------------------------------------------------------

    private fun volume(n: String): VoiceCommand? {
        val p = n.split(' ').filterNot { it in FILLER }.joinToString(" ")
        val number = trailingNumber(p)
        val mentionsVolume = p.contains("volume") || p.contains("audio")
        val up = listOf("alza", "aumenta", "piu forte", "volume su", "volume piu", "volume up", "turn up", "louder", "increase", "raise", "su il volume", "turn it up")
            .any { p.contains(it) }
        val down = listOf("abbassa", "diminuisci", "riduci", "meno forte", "volume giu", "volume meno", "volume down", "turn down", "quieter", "softer",
            "decrease", "lower", "giu il volume", "turn it down")
            .any { p.contains(it) }
        if (up || down) {
            if (!mentionsVolume && !p.contains("forte") && !p.contains("louder") && !p.contains("quieter") && !p.contains("softer") &&
                !p.contains("turn it")
            ) return null
            // "alza il volume a 30" sets it; "alza il volume di 5" steps by 5.
            if (number != null && Regex("\\b(a|al|to)\\s+\\d+$").containsMatchIn(p.withDigits())) return VoiceCommand.SetVolume(number.coerceIn(0, 100))
            val steps = (number ?: DEFAULT_VOLUME_STEPS).coerceIn(1, MAX_VOLUME_STEPS)
            return VoiceCommand.Key(if (up) RemoteKey.VOLUME_UP else RemoteKey.VOLUME_DOWN, steps)
        }
        if (mentionsVolume && number != null) return VoiceCommand.SetVolume(number.coerceIn(0, 100))
        return null
    }

    // ---- Channels ----------------------------------------------------------------------------------------------

    private fun channel(n: String): VoiceCommand? {
        val p = n.split(' ').filterNot { it in FILLER || it == "metti" || it == "vai" || it == "go" || it == "switch" || it == "change" }.joinToString(" ")
        val mentions = p.contains("canale") || p.contains("channel") || p.contains("canali")
        if (!mentions) return null
        val up = listOf("canale su", "canale successivo", "prossimo canale", "canale avanti", "channel up", "next channel", "canale piu", "canale dopo")
        val down = listOf("canale giu", "canale precedente", "canale indietro", "channel down", "previous channel", "canale meno", "canale prima", "last channel")
        if (up.any { p.contains(it) }) return VoiceCommand.Key(RemoteKey.CHANNEL_UP)
        if (down.any { p.contains(it) }) return VoiceCommand.Key(RemoteKey.CHANNEL_DOWN)
        val number = trailingNumber(p) ?: return null
        if (number !in 0..9999) return null
        return VoiceCommand.Channel(number.toString())
    }

    // ---- Simple keys -------------------------------------------------------------------------------------------

    private val SIMPLE_KEYS: List<Pair<Set<String>, RemoteKey>> = listOf(
        setOf("pausa", "metti in pausa", "pause", "stop", "fermati", "ferma", "aspetta") to RemoteKey.PAUSE,
        setOf("play", "riproduci", "riprendi", "continua", "vai avanti", "resume", "continue", "start playing", "fai partire", "parti") to RemoteKey.PLAY,
        setOf("indietro", "torna indietro", "back", "go back", "torna", "annulla", "esci") to RemoteKey.BACK,
        setOf("home", "casa", "schermata principale", "menu principale", "go home", "home screen", "torna alla home", "vai alla home") to RemoteKey.HOME,
        setOf("su", "sopra", "up", "move up") to RemoteKey.UP,
        setOf("giu", "sotto", "down", "move down") to RemoteKey.DOWN,
        setOf("sinistra", "a sinistra", "left", "move left") to RemoteKey.LEFT,
        setOf("destra", "a destra", "right", "move right") to RemoteKey.RIGHT,
        setOf("ok", "okay", "conferma", "seleziona", "invio", "select", "enter", "confirm") to RemoteKey.OK,
        setOf("menu", "impostazioni", "settings") to RemoteKey.MENU,
        setOf("avanti veloce", "fast forward", "forward") to RemoteKey.FAST_FORWARD,
        setOf("riavvolgi", "indietro veloce", "rewind") to RemoteKey.REWIND,
        setOf("sorgente", "ingresso", "input", "source") to RemoteKey.INPUT,
        setOf("guida", "guida tv", "epg", "guide", "tv guide") to RemoteKey.GUIDE,
        setOf("sottotitoli", "subtitles", "captions") to RemoteKey.CAPTIONS,
    )

    private fun simpleKey(n: String): VoiceCommand? {
        val p = n.split(' ').filterNot { it in FILLER }.joinToString(" ")
        return SIMPLE_KEYS.firstOrNull { (phrases, _) -> p in phrases }?.let { VoiceCommand.Key(it.second) }
    }

    // ---- Text helpers ------------------------------------------------------------------------------------------

    private val FILLER = setOf("il", "lo", "la", "i", "gli", "le", "l", "un", "una", "the", "per", "favore", "please", "ehi", "hey",
        "remoto", "tv", "puoi", "can", "you", "mi", "me", "po", "bit", "di", "by", "of")

    /** Lowercase, no accents, punctuation/apostrophes → spaces, single spaces, "+" kept as " plus". */
    fun normalize(text: String): String {
        val lower = text.lowercase(Locale.ROOT).replace("+", " plus ").replace("’", " ").replace("'", " ")
        val noAccents = Normalizer.normalize(lower, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        return noAccents.replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
    }

    private fun String.removeArticles(): String =
        split(' ').filterNot { it in setOf("il", "lo", "la", "l", "i", "gli", "le", "the", "my", "mia", "mio") }.joinToString(" ").trim()

    private fun String.removePrefixIgnoreCase(prefix: String): String =
        if (startsWith(prefix, ignoreCase = true)) substring(prefix.length) else this

    /** The phrase with number words turned into digits ("volume venti" → "volume 20"). */
    private fun String.withDigits(): String = replaceNumberWords(this)

    /** Last number in [phrase] (digits or words), e.g. "canale cinque" → 5, "volume 20" → 20. */
    internal fun trailingNumber(phrase: String): Int? {
        val withDigits = replaceNumberWords(phrase)
        return Regex("(\\d+)").findAll(withDigits).lastOrNull()?.value?.toIntOrNull()
    }

    private val UNITS_IT = mapOf(
        "zero" to 0, "uno" to 1, "un" to 1, "una" to 1, "due" to 2, "tre" to 3, "quattro" to 4, "cinque" to 5, "sei" to 6, "sette" to 7,
        "otto" to 8, "nove" to 9, "dieci" to 10, "undici" to 11, "dodici" to 12, "tredici" to 13, "quattordici" to 14, "quindici" to 15,
        "sedici" to 16, "diciassette" to 17, "diciotto" to 18, "diciannove" to 19,
    )
    private val TENS_IT = mapOf("venti" to 20, "trenta" to 30, "quaranta" to 40, "cinquanta" to 50, "sessanta" to 60, "settanta" to 70, "ottanta" to 80, "novanta" to 90)
    private val UNITS_EN = mapOf(
        "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9,
        "ten" to 10, "eleven" to 11, "twelve" to 12, "thirteen" to 13, "fourteen" to 14, "fifteen" to 15, "sixteen" to 16,
        "seventeen" to 17, "eighteen" to 18, "nineteen" to 19,
    )
    private val TENS_EN = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90)

    /** One Italian number word up to 100 ("ventitre", "trentotto", "cento"), or `null`. */
    private fun italianWord(word: String): Int? {
        if (word == "cento") return 100
        UNITS_IT[word]?.let { return it }
        TENS_IT[word]?.let { return it }
        for ((tens, value) in TENS_IT) {
            // "ventitre" = venti + tre, "ventuno" / "ventotto" drop the final vowel of the tens.
            val stems = listOf(tens, tens.dropLast(1))
            for (stem in stems) {
                if (word.startsWith(stem) && word.length > stem.length) {
                    val unit = UNITS_IT[word.substring(stem.length)]
                    if (unit != null && unit in 1..9) return value + unit
                }
            }
        }
        return null
    }

    private fun replaceNumberWords(phrase: String): String {
        val words = phrase.split(' ')
        val out = mutableListOf<String>()
        var i = 0
        while (i < words.size) {
            val w = words[i]
            val tensEn = TENS_EN[w]
            when {
                tensEn != null -> {
                    val next = words.getOrNull(i + 1)?.let { UNITS_EN[it] }
                    if (next != null && next in 1..9) {
                        out += (tensEn + next).toString()
                        i += 2
                        continue
                    }
                    out += tensEn.toString()
                }
                w == "hundred" || w == "one hundred" -> out += "100"
                UNITS_EN[w] != null && w != "one" -> out += UNITS_EN.getValue(w).toString()
                w == "one" -> out += "1"
                italianWord(w) != null && w !in setOf("un", "una") -> out += italianWord(w).toString()
                else -> out += w
            }
            i++
        }
        return out.joinToString(" ")
    }
}
