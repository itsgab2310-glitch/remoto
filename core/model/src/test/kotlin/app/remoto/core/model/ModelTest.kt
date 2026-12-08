package app.remoto.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ModelTest {
    @Test fun knownAppLookupById() {
        assertThat(KnownApp.fromId("netflix")).isEqualTo(KnownApp.NETFLIX)
        assertThat(KnownApp.fromId("nope")).isNull()
    }

    @Test fun transientErrors() {
        assertThat(TvError.Unreachable.isTransient).isTrue()
        assertThat(TvError.PairingRequired.isTransient).isFalse()
    }

    @Test fun digitKeysInOrder() {
        assertThat(DigitKeys).hasSize(10)
        assertThat(DigitKeys.first()).isEqualTo(RemoteKey.DIGIT_0)
        assertThat(DigitKeys.last()).isEqualTo(RemoteKey.DIGIT_9)
    }

    @Test fun digitSupportCoversEveryProtocol() {
        TvProtocol.entries.forEach { assertThat(it.supportsDigitKeys()).isTrue() }
        assertThat(supportsDigitKeys(TvProtocol.ANDROID_TV_REMOTE_V2, listOf(TvProtocol.SONY_BRAVIA))).isTrue()
    }

    @Test fun pointerDefaultsAreUnsupported() = kotlinx.coroutines.runBlocking {
        val controller = object : TvController {
            override val device = TvDevice("id", "TV", "10.0.0.2", TvProtocol.ROKU_ECP)
            override val capabilities = emptySet<TvCapability>()
            override val connectionState = kotlinx.coroutines.flow.MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
            override val volume = kotlinx.coroutines.flow.MutableStateFlow<VolumeState?>(null)
            override val powerState = kotlinx.coroutines.flow.MutableStateFlow(PowerState.UNKNOWN)
            override suspend fun connect() = Unit
            override suspend fun startPairing(): PairingMethod = error("unused")
            override suspend fun finishPairing(code: String) = Unit
            override suspend fun disconnect() = Unit
            override suspend fun sendKey(key: RemoteKey, action: KeyAction) = Unit
            override suspend fun sendText(text: String) = Unit
            override suspend fun launchApp(app: KnownApp) = Unit
        }
        val error = runCatching { controller.movePointer(1, 1) }.exceptionOrNull() as TvException
        assertThat(error.error).isEqualTo(TvError.Unsupported(TvCapability.POINTER))
        assertThat((runCatching { controller.pointerClick() }.exceptionOrNull() as TvException).error)
            .isEqualTo(TvError.Unsupported(TvCapability.POINTER))
        assertThat((runCatching { controller.scroll(0, 1) }.exceptionOrNull() as TvException).error)
            .isEqualTo(TvError.Unsupported(TvCapability.POINTER))
    }
}
