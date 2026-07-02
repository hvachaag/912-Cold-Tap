package com.corelink.sniffer.modbus

/** CRC-16/Modbus (poly 0xA001, init 0xFFFF), transmitted low byte first. */
object Crc {

    /** Compute the CRC over the first [len] bytes of [data]. */
    fun crc16(data: ByteArray, len: Int = data.size): Int {
        var crc = 0xFFFF
        for (i in 0 until len) {
            crc = crc xor (data[i].toInt() and 0xFF)
            repeat(8) {
                crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1
            }
        }
        return crc and 0xFFFF
    }

    /**
     * Validate a full frame: CRC is computed over every byte except the trailing
     * two, then compared little-endian (low byte first) against them.
     */
    fun isValid(frame: ByteArray, len: Int = frame.size): Boolean {
        if (len < 4) return false
        val computed = crc16(frame, len - 2)
        val lo = frame[len - 2].toInt() and 0xFF
        val hi = frame[len - 1].toInt() and 0xFF
        return (computed and 0xFF) == lo && ((computed ushr 8) and 0xFF) == hi
    }

    /** The CRC value carried in the last two bytes (little-endian), or null if too short. */
    fun received(frame: ByteArray, len: Int = frame.size): Int? {
        if (len < 4) return null
        val lo = frame[len - 2].toInt() and 0xFF
        val hi = frame[len - 1].toInt() and 0xFF
        return (hi shl 8) or lo
    }

    /** Append the two CRC bytes (low, high) to [payload], returning the full frame. */
    fun appendTo(payload: ByteArray): ByteArray {
        val crc = crc16(payload, payload.size)
        return payload + byteArrayOf((crc and 0xFF).toByte(), ((crc ushr 8) and 0xFF).toByte())
    }
}
