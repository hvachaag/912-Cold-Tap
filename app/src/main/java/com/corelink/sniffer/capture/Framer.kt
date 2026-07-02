package com.corelink.sniffer.capture

import com.corelink.sniffer.modbus.Crc
import java.io.ByteArrayOutputStream
import kotlin.math.max

/** A raw candidate frame handed from the capture layer to the parser. */
data class RawCapture(val bytes: ByteArray, val note: String?) {
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)
}

/** Timing helpers for Modbus RTU 3.5-character inter-frame gaps (Section 7.1). */
object FrameTiming {
    /** Inter-frame gap in nanoseconds, floored for coarse Android/USB timing. */
    fun gapNanos(baud: Int, floorMs: Int): Long {
        val t35Ms = 3.5 * 11.0 / baud * 1000.0
        val ms = max(t35Ms, floorMs.toDouble())
        return (ms * 1_000_000.0).toLong()
    }
}

/**
 * Structural splitter (Section 7.5). Given a closed buffer, recover one or more
 * CRC-valid frames by trying the plausible length for each known function code
 * at every candidate start and accepting slices whose CRC checks out.
 */
object FrameSplitter {

    const val MIN_FRAME = 4
    const val MAX_FRAME = 256

    fun split(buffer: ByteArray, crcWalk: Boolean, showMalformed: Boolean): List<RawCapture> {
        if (buffer.size < MIN_FRAME) {
            return if (showMalformed) listOf(RawCapture(buffer, "runt")) else emptyList()
        }
        // Fast path: the whole buffer is exactly one valid frame.
        if (buffer.size <= MAX_FRAME && Crc.isValid(buffer)) {
            return listOf(RawCapture(buffer, null))
        }
        if (!crcWalk) {
            return if (showMalformed) listOf(RawCapture(buffer, "malformed")) else emptyList()
        }

        val out = ArrayList<RawCapture>()
        var i = 0
        var malformedStart = -1
        var recovered = false
        while (i <= buffer.size - MIN_FRAME) {
            val len = matchAt(buffer, i)
            if (len > 0) {
                if (malformedStart >= 0) {
                    if (showMalformed) {
                        out.add(RawCapture(buffer.copyOfRange(malformedStart, i), "malformed"))
                    }
                    malformedStart = -1
                }
                val slice = buffer.copyOfRange(i, i + len)
                out.add(RawCapture(slice, if (recovered || i > 0) "merged-recovered" else null))
                recovered = true
                i += len
            } else {
                if (malformedStart < 0) malformedStart = i
                i += 1
            }
        }
        // Trailing unmatched bytes.
        if (malformedStart >= 0 && showMalformed) {
            out.add(RawCapture(buffer.copyOfRange(malformedStart, buffer.size), "malformed"))
        } else if (malformedStart < 0 && i < buffer.size && showMalformed) {
            out.add(RawCapture(buffer.copyOfRange(i, buffer.size), "malformed"))
        }

        if (out.none { it.note != "malformed" }) {
            return if (showMalformed) listOf(RawCapture(buffer, "malformed")) else emptyList()
        }
        return out
    }

    /** Return the length of a CRC-valid frame starting at [i], or -1 if none. */
    private fun matchAt(buf: ByteArray, i: Int): Int {
        for (len in candidateLengths(buf, i)) {
            if (Crc.isValid(buf.copyOfRange(i, i + len))) return len
        }
        return -1
    }

    private fun candidateLengths(buf: ByteArray, i: Int): List<Int> {
        val fc = buf[i + 1].toInt() and 0xFF
        val base = fc and 0x7F
        val list = ArrayList<Int>(3)
        if (fc and 0x80 != 0) list.add(5) // exception response
        when (base) {
            1, 2, 3, 4 -> {
                list.add(8) // read request
                if (i + 2 < buf.size) list.add(3 + (buf[i + 2].toInt() and 0xFF) + 2) // read response
            }
            5, 6 -> list.add(8) // write single (request and echo)
            15, 16 -> {
                list.add(8) // write multiple response
                if (i + 6 < buf.size) list.add(7 + (buf[i + 6].toInt() and 0xFF) + 2) // request
            }
            22 -> list.add(10) // mask write
            23 -> {
                list.add(8)
                if (i + 2 < buf.size) list.add(3 + (buf[i + 2].toInt() and 0xFF) + 2)
            }
        }
        return list.filter { it in MIN_FRAME..MAX_FRAME && i + it <= buf.size }.distinct()
    }
}

/**
 * Live gap-based framer for the read loop. Bytes accumulate until a silent gap
 * (or overflow) closes the buffer, then [FrameSplitter] recovers frames from it.
 */
class RtuFramer(
    private val gapNanos: () -> Long,
    private val crcWalk: () -> Boolean,
    private val showMalformed: () -> Boolean,
    private val emit: (RawCapture) -> Unit,
) {
    private val buffer = ByteArrayOutputStream(MAX)
    private var lastRxNanos = 0L

    fun onBytes(data: ByteArray, length: Int, nowNanos: Long) {
        if (buffer.size() > 0 && nowNanos - lastRxNanos > gapNanos()) flush()
        buffer.write(data, 0, length)
        lastRxNanos = nowNanos
        if (buffer.size() >= MAX) flush()
    }

    /** Call on a read timeout with no data; flushes after inter-frame silence. */
    fun onIdle(nowNanos: Long) {
        if (buffer.size() > 0 && nowNanos - lastRxNanos > gapNanos()) flush()
    }

    fun reset() {
        buffer.reset()
        lastRxNanos = 0L
    }

    private fun flush() {
        val bytes = buffer.toByteArray()
        buffer.reset()
        if (bytes.isEmpty()) return
        for (cap in FrameSplitter.split(bytes, crcWalk(), showMalformed())) emit(cap)
    }

    private companion object {
        const val MAX = FrameSplitter.MAX_FRAME
    }
}
