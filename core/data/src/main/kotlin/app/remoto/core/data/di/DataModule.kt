package app.remoto.core.data.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import app.remoto.core.data.RoomTvRepository
import app.remoto.core.data.TvRepository
import app.remoto.core.data.credentials.AesGcmCipher
import app.remoto.core.data.credentials.AndroidKeystoreKeyProvider
import app.remoto.core.data.credentials.CredentialCipher
import app.remoto.core.data.credentials.KeystoreCredentialStore
import app.remoto.core.data.db.RemotoDatabase
import app.remoto.core.data.db.ALL_MIGRATIONS
import app.remoto.core.data.db.MacroDao
import app.remoto.core.data.db.TvDeviceDao
import app.remoto.core.data.macro.MacroRepository
import app.remoto.core.data.macro.RoomMacroRepository
import app.remoto.core.model.CredentialStore
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton

/** DataStore holding [app.remoto.core.data.settings.SettingsRepository] preferences. */
@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class SettingsDataStore

/** DataStore holding encrypted credentials for [KeystoreCredentialStore]. */
@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class CredentialsDataStore

@Module
@InstallIn(SingletonComponent::class)
object DataProvidesModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): RemotoDatabase =
        Room.databaseBuilder(context, RemotoDatabase::class.java, RemotoDatabase.NAME)
            .addMigrations(*ALL_MIGRATIONS)
            .build()

    @Provides
    fun tvDeviceDao(db: RemotoDatabase): TvDeviceDao = db.tvDeviceDao()

    @Provides
    fun macroDao(db: RemotoDatabase): MacroDao = db.macroDao()

    @Provides
    @Singleton
    @SettingsDataStore
    fun settingsDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("remoto_settings") }

    @Provides
    @Singleton
    @CredentialsDataStore
    fun credentialsDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("remoto_credentials") }

    @Provides
    @Singleton
    fun credentialCipher(keyProvider: AndroidKeystoreKeyProvider): CredentialCipher = AesGcmCipher(keyProvider)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DataBindsModule {
    @Binds
    @Singleton
    abstract fun tvRepository(impl: RoomTvRepository): TvRepository

    @Binds
    @Singleton
    abstract fun macroRepository(impl: RoomMacroRepository): MacroRepository

    @Binds
    abstract fun credentialStore(impl: KeystoreCredentialStore): CredentialStore
}
