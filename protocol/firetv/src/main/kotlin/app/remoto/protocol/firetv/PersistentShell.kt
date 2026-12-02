package app.remoto.protocol.firetv

import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration

/**
 * One long-lived `shell:sh` stream on the TV to which command lines are written, instead of opening an ADB stream
 * (and forking `sh -c`) per command. A write returns as soon as adbd acknowledged the bytes; `sh` then runs the
 * lines in order. Nothing is read back except marker lines (`remoto:…`): the output is drained as it arrives.
 *
 * `shell:<command>` with a non-empty command runs without a PTY, so there is no echo, no prompt and no line
 * discipline (no 4 KiB canonical-line limit, no control-character interpretation): `sh` reads exactly the bytes sent.
 *
 * If the stream dies (the shell exited) it is reopened once per write. If the TV refuses the service, the lines run
 * one by one through one-shot [AdbSession.shell] calls instead — as slow as before, but working.
 */
internal class PersistentShell(
    private val adb: AdbSession,
    /** Called (on the ADB reader thread) with each marker line other than sync markers. Must not block. */
    private val onMarker: (String) -> Unit = {},
) {
    private val mutex = Mutex()
    @Volatile private var stream: AdbStream? = null
    @Volatile private var closed = false
    private val nextSync = AtomicInteger(1)
    private val syncWaiters = ConcurrentHashMap<Int, CompletableDeferred<Unit>>()
    private val pendingLine = StringBuilder()

    /** Number of streams opened so far (diagnostics, tests). */
    @Volatile var streamsOpened = 0
        private set

    /** True once the TV refused the stream: [write] falls back to one-shot shells. */
    @Volatile var unavailable = false
        private set

    /** Opens the stream now (so the first key press does not pay for it). */
    suspend fun open() {
        mutex.withLock { ensureOpen() }
    }

    /**
     * Writes [lines], each a complete command line (no line breaks), in one go.
     *
     * @throws TvException [TvError.Unreachable] when the connection is lost; the session must be dropped.
     */
    suspend fun write(lines: List<String>) {
        if (lines.isEmpty()) return
        lines.forEach { line -> require(line.none { it == '\n' || it == '\r' }) { "Line breaks in a command line" } }
        val data = lines.joinToString("") { "$it\n" }.encodeToByteArray()
        mutex.withLock {
            val current = ensureOpen() ?: return runOneShot(lines)
            try {
                current.write(data)
            } catch (e: TvException) {
                if (e.error == TvError.Unreachable) throw e
                // Only the shell died (e.g. killed on the TV): start a new one and retry once.
                current.close()
                stream = null
                val reopened = ensureOpen() ?: return runOneShot(lines)
                reopened.write(data)
            }
        }
    }

    /**
     * Waits until the shell has run everything written so far (it echoes a marker), up to [timeout].
     * Returns false on timeout. Immediate when running one-shot (those complete synchronously).
     */
    suspend fun sync(timeout: Duration): Boolean {
        if (unavailable) return true
        val id = nextSync.getAndIncrement()
        val waiter = CompletableDeferred<Unit>()
        syncWaiters[id] = waiter
        try {
            write(listOf("echo $SYNC_PREFIX$id"))
            if (unavailable) return true
            return withTimeoutOrNull(timeout) { waiter.await() } != null
        } finally {
            syncWaiters.remove(id)
        }
    }

    /** Closes the stream (the shell on the TV gets EOF and exits). */
    fun close() {
        closed = true
        stream?.close()
        stream = null
    }

    /** Call under [mutex]. Returns null when the persistent shell is unavailable. */
    private suspend fun ensureOpen(): AdbStream? {
        if (closed) throw TvException(TvError.Unreachable, "Shell closed")
        if (unavailable) return null
        stream?.takeIf { it.isOpen }?.let { return it }
        return try {
            synchronized(pendingLine) { pendingLine.clear() }
            adb.openStream(SERVICE, ::onOutput).also {
                stream = it
                streamsOpened++
            }
        } catch (e: TvException) {
            if (e.error == TvError.Unreachable) throw e
            unavailable = true
            null
        }
    }

    private suspend fun runOneShot(lines: List<String>) {
        for (line in lines) adb.shell(line)
    }

    /** Splits the output into lines and dispatches marker lines; everything else is discarded. */
    private fun onOutput(chunk: ByteArray) {
        val markers = mutableListOf<String>()
        synchronized(pendingLine) {
            // Markers are ASCII: decoding byte by byte cannot split one, whatever the chunk boundaries.
            for (byte in chunk) {
                val char = (byte.toInt() and 0xFF).toChar()
                if (char == '\n') {
                    val line = pendingLine.toString().trim()
                    pendingLine.clear()
                    if (line.startsWith(MARKER_PREFIX)) markers += line
                } else if (pendingLine.length < MAX_LINE) {
                    pendingLine.append(char)
                }
            }
        }
        for (marker in markers) {
            if (marker.startsWith(SYNC_PREFIX)) {
                marker.removePrefix(SYNC_PREFIX).toIntOrNull()?.let { syncWaiters[it]?.complete(Unit) }
            } else {
                onMarker(marker)
            }
        }
    }

    companion object {
        /** A shell reading commands from the stream (raw mode: no PTY). */
        const val SERVICE = "shell:sh"
        const val MARKER_PREFIX = "remoto:"
        const val SYNC_PREFIX = "remoto:sync:"
        private const val MAX_LINE = 4096
    }
}
