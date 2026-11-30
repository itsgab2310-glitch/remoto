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

/** One authenticated ADB connection. Commands run one at a time, in call order. */
internal interface AdbSession : Closeable {
    /**
     * Runs [command] through `sh -c` on the TV (the `shell:` service, stdout and stderr merged) and returns its output.
     *
     * @throws TvException [TvError.Unreachable] when the connection is lost or times out; the session is closed.
     */
    suspend fun shell(command: String): String

    /** Closes the connection; a [shell] in progress fails. Idempotent. */
    override fun close()
}
