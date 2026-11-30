package app.remoto.protocol.androidtv

import app.remoto.core.model.PowerState
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import app.remoto.core.model.VolumeState
import app.remoto.protocol.androidtv.proto.remote.RemoteAppLinkLaunchRequest
import app.remoto.protocol.androidtv.proto.remote.RemoteConfigure
import app.remoto.protocol.androidtv.proto.remote.RemoteDeviceInfo
import app.remoto.protocol.androidtv.proto.remote.RemoteDirection
import app.remoto.protocol.androidtv.proto.remote.RemoteEditInfo
import app.remoto.protocol.androidtv.proto.remote.RemoteImeBatchEdit
import app.remoto.protocol.androidtv.proto.remote.RemoteImeObject
import app.remoto.protocol.androidtv.proto.remote.RemoteKeyInject
import app.remoto.protocol.androidtv.proto.remote.RemoteMessage
import app.remoto.protocol.androidtv.proto.remote.RemotePingResponse
import app.remoto.protocol.androidtv.proto.remote.RemoteSetActive
import app.remoto.protocol.androidtv.proto.remote.RemoteSetVolumeLevel
import com.google.protobuf.InvalidProtocolBufferException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocket
import kotlin.time.Duration

/**
 * One control session on port 6466.
 *
 * A single reader coroutine consumes the TV's messages and answers the protocol's own requests
 * (configure, set-active, ping); all writes are serialized by a [Mutex]. The session is single-use:
 * once it fails or is closed, a new one must be opened.
 */
internal class RemoteSession(
    private val socket: SSLSocket,
    private val idleTimeout: Duration,
    private val ioDispatcher: CoroutineDispatcher,
    private val listener: Listener,
) {
    /** Callbacks invoked from the reader coroutine. */
    interface Listener {
        fun onVolume(volume: VolumeState)
        fun onPowerState(state: PowerState)

        /** The session died after it had started; it is already closed. Not called after [close]. */
        fun onFailure(session: RemoteSession, error: TvError)
    }

    /** Fingerprint of the certificate the TV presented on this channel. */
    val serverFingerprint: String = socket.peerFingerprint()

    private val input = socket.inputStream.buffered()
    private val output = socket.outputStream
    private val writeMutex = Mutex()
    private val started = CompletableDeferred<Unit>()
    private val closed = AtomicBoolean(false)

    @Volatile private var activeFeatures = CLIENT_FEATURES
    @Volatile private var imeCounter = 0
    @Volatile private var fieldCounter = 0
    @Volatile private var imeCountersFromInject = false
    @Volatile private var lastVolume: RemoteSetVolumeLevel? = null

    /** Starts the reader coroutine in [scope]. */
    fun start(scope: CoroutineScope) {
        scope.launch(ioDispatcher) { readLoop() }
    }

    /**
     * Suspends until the TV sent `remote_start`, i.e. it accepts commands.
     * @throws TvException if set-up fails or takes longer than [timeout]; the session is closed then.
     */
    suspend fun awaitStarted(timeout: Duration) {
        val result = withContext(ioDispatcher) { withTimeoutOrNull(timeout) { started.await() } }
        if (result == null) {
            fail(TvError.Timeout)
            throw TvException(TvError.Timeout, "TV did not start the remote session")
        }
    }

    suspend fun sendKey(keyCode: Int, direction: RemoteDirection) = send {
        setRemoteKeyInject(RemoteKeyInject.newBuilder().setKeyCode(keyCode).setDirection(direction))
    }

    /** Inserts [text] into the focused field via an IME batch edit, cursor after the text. */
    suspend fun sendText(text: String) = send {
        val edit = RemoteEditInfo.newBuilder()
            .setInsert(1)
            .setTextFieldStatus(RemoteImeObject.newBuilder().setStart(text.length).setEnd(text.length).setValue(text))
        setRemoteImeBatchEdit(
            RemoteImeBatchEdit.newBuilder().setImeCounter(imeCounter).setFieldCounter(fieldCounter).addEditInfo(edit),
        )
    }

    suspend fun launchAppLink(link: String) = send {
        setRemoteAppLinkLaunchRequest(RemoteAppLinkLaunchRequest.newBuilder().setAppLink(link))
    }

    /** Asks the TV to set an absolute volume, echoing the player fields of the last volume report. */
    suspend fun setVolume(level: Int) = send {
        val base = lastVolume?.toBuilder() ?: RemoteSetVolumeLevel.newBuilder()
        val max = lastVolume?.volumeMax?.takeIf { it > 0 } ?: Int.MAX_VALUE
        setRemoteSetVolumeLevel(base.setVolumeLevel(level.coerceIn(0, max)))
    }

    /** Closes the socket; no callback follows. Safe to call repeatedly. */
    fun close() {
        if (closed.compareAndSet(false, true)) {
            socket.closeQuietly()
            started.completeExceptionally(TvException(TvError.Unreachable, "Session closed"))
        }
    }

    private suspend fun readLoop() {
        try {
            socket.soTimeout = idleTimeout.inWholeMilliseconds.toInt()
            while (true) {
                val bytes = MessageFraming.read(input)
                val message = try {
                    RemoteMessage.parseFrom(bytes)
                } catch (_: InvalidProtocolBufferException) {
                    continue // An unknown/garbled message does not invalidate the stream framing.
                }
                handle(message)
            }
        } catch (e: TvException) {
            fail(e.error)
        } catch (e: IOException) {
            fail(classifyReadFailure(e))
        }
    }

    /**
     * Before `remote_start`, a TLS alert or a closed/reset connection is how the TV refuses a
     * certificate it does not know (with TLS 1.3 the refusal only surfaces on the first read).
     */
    private fun classifyReadFailure(e: IOException): TvError = when {
        e is SocketTimeoutException -> TvError.Timeout
        started.isCompleted -> TvError.Unreachable
        else -> TvError.PairingRequired
    }

    private suspend fun handle(message: RemoteMessage) {
        when {
            message.hasRemotePingRequest() -> send {
                setRemotePingResponse(RemotePingResponse.newBuilder().setVal1(message.remotePingRequest.val1))
            }
            message.hasRemoteConfigure() -> {
                activeFeatures = CLIENT_FEATURES and message.remoteConfigure.code1
                send { setRemoteConfigure(RemoteConfigure.newBuilder().setCode1(activeFeatures).setDeviceInfo(DEVICE_INFO)) }
            }
            message.hasRemoteSetActive() -> send { setRemoteSetActive(RemoteSetActive.newBuilder().setActive(activeFeatures)) }
            message.hasRemoteStart() -> {
                listener.onPowerState(if (message.remoteStart.started) PowerState.ON else PowerState.STANDBY)
                started.complete(Unit)
            }
            message.hasRemoteSetVolumeLevel() -> {
                val volume = message.remoteSetVolumeLevel
                lastVolume = volume
                listener.onVolume(VolumeState(volume.volumeLevel, volume.volumeMax, volume.volumeMuted))
            }
            message.hasRemoteImeKeyInject() -> {
                imeCounter = message.remoteImeKeyInject.appInfo.counter
                fieldCounter = message.remoteImeKeyInject.textFieldStatus.counterField
                imeCountersFromInject = imeCounter != 0 || fieldCounter != 0
            }
            message.hasRemoteImeShowRequest() -> if (message.remoteImeShowRequest.hasRemoteTextFieldStatus()) {
                fieldCounter = message.remoteImeShowRequest.remoteTextFieldStatus.counterField
            }
            message.hasRemoteImeBatchEdit() -> if (!imeCountersFromInject) {
                imeCounter = message.remoteImeBatchEdit.imeCounter
                fieldCounter = message.remoteImeBatchEdit.fieldCounter
            }
            // Once running, errors only concern a single command and the TV keeps the session open.
            message.hasRemoteError() -> if (!started.isCompleted) {
                throw TvException(TvError.Protocol("TV reported an error while setting up the session"))
            }
        }
    }

    private suspend inline fun send(crossinline build: RemoteMessage.Builder.() -> Unit) {
        if (closed.get()) throw TvException(TvError.Unreachable, "Not connected")
        val bytes = RemoteMessage.newBuilder().apply(build).build().toByteArray()
        withContext(ioDispatcher) {
            writeMutex.withLock {
                try {
                    MessageFraming.write(output, bytes)
                } catch (e: IOException) {
                    val error = e.toTvError(TvError.Unreachable)
                    fail(error)
                    throw TvException(error, "Sending to the TV failed", e)
                }
            }
        }
    }

    /** Closes the session because of [error] and reports it exactly once. */
    private fun fail(error: TvError) {
        if (!closed.compareAndSet(false, true)) return
        socket.closeQuietly()
        if (!started.completeExceptionally(TvException(error))) listener.onFailure(this, error)
    }

    private companion object {
        // Feature bits of RemoteConfigure.code1 (see androidtvremote2).
        const val FEATURE_PING = 1 shl 0
        const val FEATURE_KEY = 1 shl 1
        const val FEATURE_IME = 1 shl 2
        const val FEATURE_POWER = 1 shl 5
        const val FEATURE_VOLUME = 1 shl 6
        const val FEATURE_APP_LINK = 1 shl 9
        const val CLIENT_FEATURES =
            FEATURE_PING or FEATURE_KEY or FEATURE_IME or FEATURE_POWER or FEATURE_VOLUME or FEATURE_APP_LINK

        val DEVICE_INFO: RemoteDeviceInfo = RemoteDeviceInfo.newBuilder()
            .setModel("Remoto")
            .setVendor("Remoto")
            .setUnknown1(1)
            .setUnknown2("1")
            .setPackageName("app.remoto")
            .setAppVersion("1.0.0")
            .build()
    }
}
