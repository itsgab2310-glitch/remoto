package app.remoto.protocol.firetv

import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import java.io.Closeable
import kotlin.time.Duration

/**
 * Opens authenticated ADB connections. The seam between [FireTvController] and the wire: production uses
 * [TcpAdbConnector], tests a fake.
 */
internal interface AdbConnector {
    /**
     * Connects to adbd at [host]:[port] and authenticates with [key].
     *
     * If the TV does not know [key] yet: with [promptTimeout] `null` it fails at once with [TvError.PairingRequired]
     * (no prompt appears on the TV); otherwise it sends the public key — the TV shows "Allow USB debugging?" —
     * calls [onPrompt], and waits up to [promptTimeout] for the user to accept, failing with
     * [TvError.PairingRejected] on denial or timeout.
     *
     * @throws TvException [TvError.Unreachable] (no route / timeout), [TvError.Protocol] with
     *   [FireTvController.ERROR_ADB_DISABLED] (port closed) or another detail, [TvError.Timeout] (handshake stalled),
     *   [TvError.PairingRequired], [TvError.PairingRejected].
     */
    suspend fun connect(
        host: String,
        port: Int,
        key: AdbKey,
        promptTimeout: Duration?,
        onPrompt: () -> Unit = {},
    ): AdbSession
}

/**
 * One authenticated ADB connection. Several streams may be open at once (ADB multiplexes them); [shell] calls are
 * independent one-shot streams, [openStream] a long-lived one.
 */
internal interface AdbSession : Closeable {
    /**
     * Runs [command] through `sh -c` on the TV (the `shell:` service, stdout and stderr merged) and returns its output.
     *
     * @throws TvException [TvError.Unreachable] when the connection is lost or times out; the session is closed.
     */
    suspend fun shell(command: String): String

    /**
     * Opens a long-lived stream to [service] (e.g. `shell:sh`, a shell reading commands from the stream).
     * Everything the remote side prints is passed to [onOutput] — called on the connection's reader thread, so it
     * must be quick and must not block — and acknowledged at once, so unread output never stalls the stream.
     *
     * @throws TvException [TvError.Unreachable] (connection lost or timed out; the session is closed), or
     *   [TvError.Protocol] when the TV refuses the service.
     */
    suspend fun openStream(service: String, onOutput: (ByteArray) -> Unit): AdbStream

    /** Closes the connection; a [shell] in progress fails. Idempotent. */
    override fun close()
}

/** A long-lived ADB stream (see [AdbSession.openStream]). */
internal interface AdbStream : Closeable {
    /** False once the remote side closed the stream, [close] was called or the connection was lost. */
    val isOpen: Boolean

    /**
     * Sends [data] and waits until adbd acknowledged it (ADB flow control: one `WRTE` in flight per stream).
     * Concurrent writes are serialized.
     *
     * @throws TvException [TvError.Unreachable] when the connection is lost or times out (the session is closed);
     *   `TvError.Protocol(`[STREAM_CLOSED]`)` when only this stream ended (e.g. the remote shell exited): the
     *   connection is still usable and a new stream can be opened.
     */
    suspend fun write(data: ByteArray)

    /** Closes the stream (the remote shell gets EOF/SIGHUP). Idempotent; never throws. */
    override fun close()

    companion object {
        /** [TvError.Protocol] detail of [write] on a stream that is no longer open. */
        const val STREAM_CLOSED = "adb_stream_closed"
    }
}
