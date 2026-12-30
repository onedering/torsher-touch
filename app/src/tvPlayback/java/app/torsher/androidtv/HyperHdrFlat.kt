package app.torsher.androidtv

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal const val HYPERHDR_FLAT_PORT = 19400

/** HyperHDR 22 uses a big-endian TCP length followed by a little-endian FlatBuffer. */
internal class HyperHdrFlat(
    private val input: InputStream,
    private val output: OutputStream,
    private val replyTimeoutMs: Int,
    origin: String = TV_ORIGIN,
) {
    private val originBytes = origin.encodeToByteArray()
    private val request = ByteBuffer.allocate(RGB_BYTES + 128).order(ByteOrder.LITTLE_ENDIAN)
    private val reply = ByteBuffer.allocate(MAX_REPLY_BYTES).order(ByteOrder.LITTLE_ENDIAN)

    fun register() = exchange(REGISTER, PRIORITY) {
        val register = table(2)
        putOffset(register + 4, position())
        putInt(register + 8, PRIORITY)
        putInt(originBytes.size)
        put(originBytes)
        put(0) // FlatBuffers strings have an extra NUL after the contents.
        alignToWord()
        register
    }

    fun image(frame: HyperHdrFrame) {
        require(frame.rgb.size == RGB_BYTES)
        exchange(IMAGE, PRIORITY) {
            val image = table(3)
            putInt(image + 4, RAW_IMAGE)
            putInt(image + 12, FRAME_LEASE_MS)
            val rawImage = table(3)
            putOffset(image + 8, rawImage)
            putOffset(rawImage + 4, position())
            putInt(rawImage + 8, HDR_WIDTH)
            putInt(rawImage + 12, HDR_HEIGHT)
            putInt(frame.rgb.size)
            put(frame.rgb)
            alignToWord()
            image
        }
    }

    fun clear() = exchange(CLEAR, -1) {
        val clear = table(1)
        putInt(clear + 4, PRIORITY)
        clear
    }

    private fun exchange(command: Int, expectedPriority: Int, buildCommand: ByteBuffer.() -> Int) {
        request.position(8) // Leave space for the TCP length and FlatBuffers root offset.
        val root = request.table(2)
        request.putOffset(4, root)
        request.putInt(root + 4, command)
        request.putOffset(root + 8, request.buildCommand())
        val end = request.position()
        request.putInt(0, Integer.reverseBytes(end - 4))
        output.write(request.array(), 0, end)
        output.flush()
        expectReply(expectedPriority)
    }

    // Schema fields are 32-bit scalars/offsets or byte union tags. A word per field
    // keeps every slot aligned, with zero padding after each union tag.
    private fun ByteBuffer.table(fieldCount: Int): Int {
        val vtable = position()
        val objectBytes = 4 * (fieldCount + 1)
        putShort((4 + 2 * fieldCount).toShort())
        putShort(objectBytes.toShort())
        for (field in 1..fieldCount) putShort((4 * field).toShort())
        alignToWord()
        val table = position()
        putInt(table - vtable)
        position(table + objectBytes)
        return table
    }

    private fun ByteBuffer.alignToWord() {
        while (position() % 4 != 0) put(0)
    }

    private fun ByteBuffer.putOffset(field: Int, target: Int) {
        putInt(field, target - field)
    }

    private fun expectReply(expectedPriority: Int) {
        val deadline = System.nanoTime() + replyTimeoutMs * 1_000_000L
        readReplyBytes(4, deadline)
        val size = Integer.reverseBytes(reply.getInt(0))
        if (size !in 12..MAX_REPLY_BYTES) invalidReply()
        readReplyBytes(size, deadline)

        val table = reply.getInt(0)
        if (table !in 4..size - 4 || table % 4 != 0) invalidReply()
        val vtableOffset = table.toLong() - reply.getInt(table)
        if (vtableOffset !in 4L..(size - 4L) || vtableOffset % 2L != 0L) invalidReply()
        val vtable = vtableOffset.toInt()
        val vtableSize = reply.unsignedShort(vtable)
        val objectSize = reply.unsignedShort(vtable + 2)
        if (vtableSize !in 4..size - vtable || vtableSize % 2 != 0 || objectSize !in 4..size - table ||
            (vtable < table && vtable + vtableSize > table) || (vtable >= table && table + objectSize > vtable)) {
            invalidReply()
        }

        var registered = -1
        // Reply fields, in schema order: error string offset, video ID, registered priority.
        for (field in 0..2) {
            val entry = 4 + 2 * field
            if (entry >= vtableSize) break
            val offset = reply.unsignedShort(vtable + entry)
            if (offset == 0) continue
            if (offset !in 4..objectSize - 4 || offset % 4 != 0) invalidReply()
            if (field == 0) throw IOException("HyperHDR rejected FlatBuffers request")
            if (field == 2) registered = reply.getInt(table + offset)
        }
        if (registered != expectedPriority) throw IOException("Unexpected HyperHDR FlatBuffers reply")
    }

    private fun readReplyBytes(length: Int, deadline: Long) {
        var received = 0
        while (received < length) {
            if (System.nanoTime() - deadline >= 0) throw SocketTimeoutException("HyperHDR FlatBuffers reply timeout")
            val count = input.read(reply.array(), received, length - received)
            if (count <= 0) throw EOFException()
            received += count
        }
        if (System.nanoTime() - deadline >= 0) throw SocketTimeoutException("HyperHDR FlatBuffers reply timeout")
    }

    private fun ByteBuffer.unsignedShort(index: Int): Int = getShort(index).toInt() and 0xffff

    private fun invalidReply(): Nothing = throw IOException("Invalid HyperHDR FlatBuffers reply")

    private companion object {
        const val RGB_BYTES = HDR_WIDTH * HDR_HEIGHT * 3
        const val MAX_REPLY_BYTES = 4096

        // Union tags follow hyperhdr_request.fbs. The union's type precedes its table offset.
        const val IMAGE = 2
        const val CLEAR = 3
        const val REGISTER = 4
        const val RAW_IMAGE = 1
    }
}
