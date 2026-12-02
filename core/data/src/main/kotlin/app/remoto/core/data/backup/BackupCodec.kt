package app.remoto.core.data.backup

import app.remoto.core.data.json.MacroDto
import app.remoto.core.data.json.RemotoJson
import app.remoto.core.data.json.toDto
import app.remoto.core.data.json.toFavorite
import app.remoto.core.data.json.toMacro
import app.remoto.core.data.json.FavoriteDto
import app.remoto.core.data.settings.AppSettings
import app.remoto.core.data.settings.ThemeSkin
import app.remoto.core.model.Favorite
import app.remoto.core.model.Macro
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** What a backup file holds. */
enum class BackupKind(val wire: String) {
    /** TVs, settings, scenes and favorites. */
    FULL("full"),
    /** Only scenes ("Esporta scene"). */
    SCENES("scenes"),
}

/**
 * Decoded, validated backup. TVs never carry credentials: paired TVs must be paired again on a new phone.
 *
 * @property skipped items dropped because they were invalid or unknown to this app version.
 */
data class BackupContents(
    val kind: BackupKind,
    val exportedAt: Long,
    val tvs: List<TvDevice> = emptyList(),
    val settings: AppSettings? = null,
    val macros: List<Macro> = emptyList(),
    val favorites: List<Favorite> = emptyList(),
    val skipped: Int = 0,
) {
    val isEmpty: Boolean get() = tvs.isEmpty() && settings == null && macros.isEmpty() && favorites.isEmpty()
}

/** Why a file cannot be imported. */
enum class BackupError {
    /** Not JSON at all (or truncated). */
    UNREADABLE,
    /** JSON, but not a Remoto backup. */
    NOT_A_BACKUP,
    /** Written by a newer Remoto that uses a format this version cannot read. */
    NEWER_VERSION,
    /** A valid backup with nothing usable inside. */
    EMPTY,
    /** Larger than [BackupCodec.MAX_BYTES]. */
    TOO_LARGE,
}

sealed interface BackupParseResult {
    data class Ok(val contents: BackupContents) : BackupParseResult
    data class Invalid(val error: BackupError) : BackupParseResult
}

/**
 * Encodes and validates Remoto backup files (JSON). The format is versioned ([VERSION]) and self-describing
 * ([FORMAT]); unknown fields are ignored so older apps can read newer files of the same major version.
 *
 * Security: the file only ever contains what [encode] is given — TVs ([TvDevice] has no secret fields), plain
 * settings, scenes and favorites. Nothing from the `CredentialStore` (tokens, PSKs, keys, certificates) is part of
 * any input type, so it cannot leak into a backup.
 */
object BackupCodec {
    const val FORMAT = "remoto-backup"
    const val VERSION = 1
    /** Refuse anything bigger: a real backup is a few KB. */
    const val MAX_BYTES = 1_000_000
    const val MAX_TVS = 100
    const val MAX_MACROS = 500

    fun encode(
        kind: BackupKind,
        exportedAt: Long,
        tvs: List<TvDevice> = emptyList(),
        settings: AppSettings? = null,
        macros: List<Macro> = emptyList(),
        favorites: List<Favorite> = emptyList(),
    ): String {
        val file = BackupFile(
            format = FORMAT,
            version = VERSION,
            kind = kind.wire,
            exportedAt = exportedAt,
            tvs = if (kind == BackupKind.FULL) tvs.map { it.toBackup() } else emptyList(),
            settings = if (kind == BackupKind.FULL) settings?.toBackup() else null,
            macros = macros.map { it.toDto() },
            favorites = if (kind == BackupKind.FULL) favorites.map { RemotoJson.json.encodeToJsonElement(FavoriteDto.serializer(), it.toDto()) } else emptyList(),
        )
        return prettyJson.encodeToString(BackupFile.serializer(), file)
    }

    fun decode(text: String): BackupParseResult {
        if (text.length > MAX_BYTES) return BackupParseResult.Invalid(BackupError.TOO_LARGE)
        val root = runCatching { RemotoJson.json.parseToJsonElement(text) }.getOrNull() as? JsonObject
            ?: return BackupParseResult.Invalid(BackupError.UNREADABLE)
        val file = runCatching { RemotoJson.json.decodeFromJsonElement(BackupFile.serializer(), root) }.getOrNull()
        if (file == null || file.format != FORMAT) return BackupParseResult.Invalid(BackupError.NOT_A_BACKUP)
        if (file.version > VERSION) return BackupParseResult.Invalid(BackupError.NEWER_VERSION)
        if (file.version < 1) return BackupParseResult.Invalid(BackupError.NOT_A_BACKUP)
        val kind = BackupKind.entries.firstOrNull { it.wire == file.kind } ?: BackupKind.FULL

        var skipped = 0
        val tvs = file.tvs.take(MAX_TVS).mapNotNull { it.toDevice() ?: run { skipped++; null } }.distinctBy { it.id }
        val macros = file.macros.take(MAX_MACROS).mapNotNull { it.toMacro() ?: run { skipped++; null } }.distinctBy { it.id }
        val favorites = file.favorites.take(Favorite.MAX_FAVORITES).mapNotNull { element ->
            RemotoJson.decodeOrNull(element, FavoriteDto.serializer())?.toFavorite() ?: run { skipped++; null }
        }.distinctBy { it.id }
        skipped += (file.tvs.size - MAX_TVS).coerceAtLeast(0) + (file.macros.size - MAX_MACROS).coerceAtLeast(0)
        val contents = BackupContents(
            kind = kind,
            exportedAt = file.exportedAt,
            tvs = if (kind == BackupKind.FULL) tvs else emptyList(),
            settings = if (kind == BackupKind.FULL) file.settings?.toSettings() else null,
            macros = macros,
            favorites = if (kind == BackupKind.FULL) favorites else emptyList(),
            skipped = skipped,
        )
        return if (contents.isEmpty) BackupParseResult.Invalid(BackupError.EMPTY) else BackupParseResult.Ok(contents)
    }

    private val prettyJson = kotlinx.serialization.json.Json(RemotoJson.json) { prettyPrint = true }

    private val HOST = Regex("^[A-Za-z0-9]([A-Za-z0-9.:\\-]{0,252})$")

    private fun TvDevice.toBackup() = TvBackup(
        id = id,
        name = name,
        host = host,
        protocol = protocol.name,
        brand = brand.name,
        port = port,
        mac = macAddress,
        model = model,
        icon = iconKey,
        secondaryProtocols = secondaryProtocols.map { it.name },
    )

    private fun TvBackup.toDevice(): TvDevice? {
        if (id.isBlank() || name.isBlank() || !HOST.matches(host.trim())) return null
        val proto = TvProtocol.entries.firstOrNull { it.name == protocol } ?: return null
        if (port != null && port !in 1..65_535) return null
        return TvDevice(
            id = id,
            name = name.trim().take(60),
            host = host.trim(),
            protocol = proto,
            brand = TvBrand.entries.firstOrNull { it.name == brand } ?: TvBrand.OTHER,
            port = port,
            macAddress = mac?.takeIf { MAC.matches(it) },
            model = model,
            iconKey = icon ?: "tv",
            secondaryProtocols = secondaryProtocols.mapNotNull { n -> TvProtocol.entries.firstOrNull { it.name == n } }.filter { it != proto },
        )
    }

    private val MAC = Regex("^[0-9A-Fa-f]{2}([:-][0-9A-Fa-f]{2}){5}$")

    private fun AppSettings.toBackup() = SettingsBackup(
        hapticIntensity = hapticIntensity,
        volumeKeysControlTv = volumeKeysControlTv,
        leftHandedMode = leftHandedMode,
        oneHandedMode = oneHandedMode,
        themeSkin = themeSkin.name,
        accentColor = accentColor,
    )

    private fun SettingsBackup.toSettings() = AppSettings(
        hapticIntensity = (hapticIntensity ?: AppSettings.DEFAULT_HAPTIC_INTENSITY).coerceIn(AppSettings.HAPTIC_RANGE),
        volumeKeysControlTv = volumeKeysControlTv ?: true,
        leftHandedMode = leftHandedMode ?: false,
        oneHandedMode = oneHandedMode ?: false,
        themeSkin = ThemeSkin.fromName(themeSkin),
        accentColor = accentColor,
    )
}

@Serializable
internal data class BackupFile(
    val format: String = "",
    val version: Int = 0,
    val kind: String = BackupKind.FULL.wire,
    val exportedAt: Long = 0,
    val tvs: List<TvBackup> = emptyList(),
    val settings: SettingsBackup? = null,
    val macros: List<MacroDto> = emptyList(),
    val favorites: List<JsonElement> = emptyList(),
)

/** A saved TV in a backup: address and identity only, never credentials. */
@Serializable
internal data class TvBackup(
    val id: String,
    val name: String,
    val host: String,
    val protocol: String,
    val brand: String = TvBrand.OTHER.name,
    val port: Int? = null,
    val mac: String? = null,
    val model: String? = null,
    val icon: String? = null,
    val secondaryProtocols: List<String> = emptyList(),
)

@Serializable
internal data class SettingsBackup(
    val hapticIntensity: Int? = null,
    val volumeKeysControlTv: Boolean? = null,
    val leftHandedMode: Boolean? = null,
    val oneHandedMode: Boolean? = null,
    val themeSkin: String? = null,
    val accentColor: Long? = null,
)

