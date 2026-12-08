package app.remoto.feature.backup

import app.remoto.core.data.TvRepository
import app.remoto.core.data.backup.BackupCodec
import app.remoto.core.data.backup.BackupContents
import app.remoto.core.data.backup.BackupKind
import app.remoto.core.data.backup.BackupParseResult
import app.remoto.core.data.favorites.FavoritesRepository
import app.remoto.core.data.macro.MacroRepository
import app.remoto.core.data.settings.AppSettings
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.core.model.Favorite
import app.remoto.feature.devices.ForgetTvs
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/** How an imported backup is applied. */
enum class RestoreMode {
    /** Adds what is missing (TVs, scenes, favorites); keeps everything else, settings included. */
    MERGE,
    /** Makes the app match the file: TVs not in it are forgotten, scenes / favorites / settings replaced. */
    REPLACE,
}

/**
 * Builds and restores backups. Reads only repositories that hold no secrets: the `CredentialStore` is never touched
 * on export, and on restore it is only used (through [ForgetTvs]) to delete the secrets of TVs being removed.
 * Restored TVs therefore need to be paired again on a new phone.
 */
class BackupManager @Inject constructor(
    private val tvRepository: TvRepository,
    private val macros: MacroRepository,
    private val favorites: FavoritesRepository,
    private val settings: SettingsRepository,
    private val forgetTvs: ForgetTvs,
) {
    /** Everything: TVs, settings, scenes, favorites. */
    suspend fun exportAll(now: Long = System.currentTimeMillis()): String = BackupCodec.encode(
        kind = BackupKind.FULL,
        exportedAt = now,
        tvs = tvRepository.devices.first(),
        settings = settings.settings.first(),
        macros = macros.getAll(),
        favorites = favorites.current(),
    )

    /** Only the scenes ("Esporta scene"). */
    suspend fun exportScenes(now: Long = System.currentTimeMillis()): String =
        BackupCodec.encode(kind = BackupKind.SCENES, exportedAt = now, macros = macros.getAll())

    fun parse(text: String): BackupParseResult = BackupCodec.decode(text)

    suspend fun restore(contents: BackupContents, mode: RestoreMode) {
        if (contents.kind == BackupKind.FULL) {
            restoreTvs(contents, mode)
            restoreFavorites(contents.favorites, mode)
            if (mode == RestoreMode.REPLACE) contents.settings?.let { applySettings(it) }
        }
        restoreMacros(contents, mode)
    }

    private suspend fun restoreTvs(contents: BackupContents, mode: RestoreMode) {
        val existing = tvRepository.devices.first()
        if (mode == RestoreMode.REPLACE) {
            val keep = contents.tvs.map { it.id }.toSet()
            val removed = existing.filter { it.id !in keep }
            removed.forEach { forgetTvs.forget(it.id, pruneSharedIdentities = false) }
            contents.tvs.forEach { tv ->
                val current = existing.firstOrNull { it.id == tv.id }
                if (current != null && (current.host != tv.host || current.protocol != tv.protocol)) {
                    forgetTvs.forgetCredentials(tv.id)
                }
                tvRepository.upsert(tv.copy(lastConnectedAt = current?.lastConnectedAt))
            }
            // Only now: a Fire TV replaced by another Fire TV keeps the shared ADB key.
            forgetTvs.pruneSharedIdentities(removed)
        } else {
            contents.tvs
                .filter { tv -> existing.none { it.id == tv.id || (it.host == tv.host && it.protocol == tv.protocol) } }
                .forEach { tvRepository.upsert(it) }
        }
    }

    private suspend fun restoreMacros(contents: BackupContents, mode: RestoreMode) {
        if (mode == RestoreMode.REPLACE) {
            macros.replaceAll(contents.macros)
        } else {
            val ids = macros.getAll().map { it.id }.toSet()
            contents.macros.filter { it.id !in ids }.forEach { macros.save(it) }
        }
    }

    private suspend fun restoreFavorites(incoming: List<Favorite>, mode: RestoreMode) {
        if (mode == RestoreMode.REPLACE) {
            favorites.replaceAll(incoming)
            return
        }
        val current = favorites.current()
        incoming
            .filter { fav ->
                current.none { it.id == fav.id } &&
                    !(fav is Favorite.App && current.any { it is Favorite.App && it.app == fav.app }) &&
                    !(fav is Favorite.Channel && current.any { it is Favorite.Channel && it.number == fav.number })
            }
            .forEach { favorites.add(it) }
    }

    private suspend fun applySettings(s: AppSettings) {
        settings.setHapticIntensity(s.hapticIntensity)
        settings.setVolumeKeysControlTv(s.volumeKeysControlTv)
        settings.setLeftHandedMode(s.leftHandedMode)
        settings.setOneHandedMode(s.oneHandedMode)
        settings.setThemeSkin(s.themeSkin)
        settings.setAccentColor(s.accentColor)
    }
}
