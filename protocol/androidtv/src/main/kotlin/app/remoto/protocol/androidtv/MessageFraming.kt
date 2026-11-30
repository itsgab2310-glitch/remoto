package app.remoto.protocol.androidtv

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Both Android TV channels carry protobuf messages, each prefixed by its length as a varint.
 * All functions block.
 */
internal object MessageFraming {
    /** Upper bound for an inbound message; real messages are a few hundred bytes. */
    private const val MAX_MESSAGE_SIZE = 1 shl 20

    /**
     * Reads one message.
     * @throws EOFException when the peer closed the stream.
     * @throws IOException on a corrupt length prefix or a network failure.
     */
    fun read(input: InputStream): ByteArray {
        val length = readVarint(input)
        if (length !in 0..MAX_MESSAGE_SIZE) throw IOException("Message too large: $length bytes")
        val bytes = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val n = input.read(bytes, offset, length - offset)
            if (n < 0) throw EOFException("Stream closed inside a message")
            offset += n
        }
        return bytes
    }

    /** Writes [message] with its length prefix as a single write, then flushes. */
    fun write(output: OutputStream, message: ByteArray) {
        val frame = ByteArray(varintSize(message.size) + message.size)
        var pos = 0
        var value = message.size
        while (value >= 0x80) {
            frame[pos++] = ((value and 0x7F) or 0x80).toByte()
            value = value ushr 7
        }
        frame[pos++] = value.toByte()
        message.copyInto(frame, pos)
        output.write(frame)
        output.flush()
    }

    private fun readVarint(input: InputStream): Int {
        var result = 0
        var shift = 0
        while (shift < 32) {
            val b = input.read()
            if (b < 0) throw EOFException("Stream closed")
            result = result or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
        }
        throw IOException("Malformed length prefix")
    }

    private fun varintSize(value: Int): Int {
        var size = 1
        var v = value ushr 7
        while (v != 0) {
            size++
            v = v ushr 7
        }
        return size
    }
}
