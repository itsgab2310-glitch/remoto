package app.remoto.core.data.json

import app.remoto.core.model.Favorite
import app.remoto.core.model.KnownApp
import app.remoto.core.model.Macro
import app.remoto.core.model.MacroStep
import app.remoto.core.model.RemoteKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * JSON shapes shared by Room (macro steps), DataStore (favorites) and backups.
 *
 * Every shape is a flat object with a `type` tag and optional fields: decoding is tolerant, so a step / tile written
 * by a newer app version (unknown type, unknown key or app) is dropped instead of failing the whole list.
 */
object RemotoJson {
    val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    // ---- Macro steps -------------------------------------------------------------------------------------------

    fun encodeSteps(steps: List<MacroStep>): String = json.encodeToString(ListSerializer(StepDto.serializer()), steps.map { it.toDto() })

    /** Tolerant: malformed JSON gives an empty list; unknown / invalid steps are skipped. */
    fun decodeSteps(text: String): List<MacroStep> = decodeEach(text, StepDto.serializer()) { it.toStep() }

    // ---- Favorites ---------------------------------------------------------------------------------------------

    fun encodeFavorites(favorites: List<Favorite>): String =
        json.encodeToString(ListSerializer(FavoriteDto.serializer()), favorites.map { it.toDto() })

    /** Tolerant like [decodeSteps]; duplicate ids keep the first occurrence. */
    fun decodeFavorites(text: String): List<Favorite> =
        decodeEach(text, FavoriteDto.serializer()) { it.toFavorite() }.distinctBy { it.id }

    private inline fun <D, T : Any> decodeEach(
        text: String,
        serializer: kotlinx.serialization.KSerializer<D>,
        convert: (D) -> T?,
    ): List<T> {
        val array = runCatching { json.parseToJsonElement(text) as? JsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { element -> decodeOrNull(element, serializer)?.let(convert) }
    }

    internal fun <D> decodeOrNull(element: JsonElement, serializer: kotlinx.serialization.KSerializer<D>): D? =
        runCatching { json.decodeFromJsonElement(serializer, element) }.getOrNull()
}

/** One [MacroStep] on the wire. */
@Serializable
data class StepDto(
    val type: String,
    val key: String? = null,
    val repeat: Int? = null,
    val app: String? = null,
    val level: Int? = null,
    val ms: Long? = null,
    val text: String? = null,
)

/** One [Macro] on the wire (backups, "export scenes"). */
@Serializable
data class MacroDto(
    val id: String,
    val name: String,
    val icon: String = Macro.DEFAULT_ICON,
    val deviceId: String? = null,
    val steps: List<JsonElement> = emptyList(),
)

/** One [Favorite] on the wire. */
@Serializable
data class FavoriteDto(
    val type: String,
    val id: String,
    val app: String? = null,
    val name: String? = null,
    val number: String? = null,
    @SerialName("sendOk") val sendOk: Boolean? = null,
)

internal object StepType {
    const val POWER_ON = "power_on"
    const val POWER_OFF = "power_off"
    const val KEY = "key"
    const val APP = "app"
    const val VOLUME = "volume"
    const val WAIT = "wait"
    const val TEXT = "text"
}

fun MacroStep.toDto(): StepDto = when (this) {
    MacroStep.PowerOn -> StepDto(StepType.POWER_ON)
    MacroStep.PowerOff -> StepDto(StepType.POWER_OFF)
    is MacroStep.Key -> StepDto(StepType.KEY, key = key.name, repeat = repeat)
    is MacroStep.LaunchApp -> StepDto(StepType.APP, app = app.id)
    is MacroStep.SetVolume -> StepDto(StepType.VOLUME, level = level)
    is MacroStep.Wait -> StepDto(StepType.WAIT, ms = ms)
    is MacroStep.Text -> StepDto(StepType.TEXT, text = text)
}

/** `null` when the step is unknown or its values are out of range. */
fun StepDto.toStep(): MacroStep? = runCatching {
    when (type) {
        StepType.POWER_ON -> MacroStep.PowerOn
        StepType.POWER_OFF -> MacroStep.PowerOff
        StepType.KEY -> MacroStep.Key(RemoteKey.valueOf(checkNotNull(key)), repeat ?: 1)
        StepType.APP -> MacroStep.LaunchApp(checkNotNull(KnownApp.fromId(checkNotNull(app))))
        StepType.VOLUME -> MacroStep.SetVolume(checkNotNull(level))
        StepType.WAIT -> MacroStep.Wait(checkNotNull(ms))
        StepType.TEXT -> MacroStep.Text(checkNotNull(text))
        else -> null
    }
}.getOrNull()

fun Macro.toDto(): MacroDto = MacroDto(
    id = id,
    name = name,
    icon = iconKey,
    deviceId = deviceId,
    steps = steps.map { RemotoJson.json.encodeToJsonElement(StepDto.serializer(), it.toDto()) },
)

/** `null` when the macro is unusable (blank id / name); invalid steps are dropped. */
fun MacroDto.toMacro(): Macro? {
    if (id.isBlank() || name.isBlank()) return null
    val decoded = steps.mapNotNull { RemotoJson.decodeOrNull(it, StepDto.serializer())?.toStep() }.take(Macro.MAX_STEPS)
    return Macro(id = id, name = name.trim().take(Macro.MAX_NAME_LENGTH), iconKey = icon, deviceId = deviceId, steps = decoded)
}

fun Favorite.toDto(): FavoriteDto = when (this) {
    is Favorite.App -> FavoriteDto(type = "app", id = id, app = app.id)
    is Favorite.Channel -> FavoriteDto(type = "channel", id = id, name = name, number = number, sendOk = sendOk)
}

fun FavoriteDto.toFavorite(): Favorite? = runCatching {
    require(id.isNotBlank())
    when (type) {
        "app" -> Favorite.App(id, checkNotNull(KnownApp.fromId(checkNotNull(app))))
        "channel" -> Favorite.Channel(id, name?.trim().orEmpty().ifEmpty { number.orEmpty() }, checkNotNull(number), sendOk ?: true)
        else -> null
    }
}.getOrNull()

/** Decodes [element] with this [Json] or returns `null`. */
internal inline fun <reified T> Json.decodeOrNull(element: JsonElement): T? = runCatching { decodeFromJsonElement<T>(element) }.getOrNull()
