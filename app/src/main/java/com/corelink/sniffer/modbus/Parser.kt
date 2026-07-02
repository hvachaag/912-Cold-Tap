package com.corelink.sniffer.modbus

import com.corelink.sniffer.model.Direction
import com.corelink.sniffer.model.ParsedFrame

/**
 * Turns a raw RTU frame into a [ParsedFrame]. Uses the direction hint when the
 * capture layer knows it (Mode A), and falls back to shape inference from length
 * and byte-count when it does not (Mode B passive).
 */
object ModbusParser {

    fun parse(
        raw: ByteArray,
        directionHint: Direction,
        timestampMillis: Long,
        monotonicNanos: Long,
        note: String? = null,
    ): ParsedFrame {
        val crcOk = Crc.isValid(raw)
        val hex = toHex(raw)

        // Runt buffers (< slave + fc + CRC) cannot be indexed safely; surface
        // them as malformed instead of throwing (ColdTap D1).
        if (raw.size < 4) {
            return ParsedFrame(
                raw = raw, direction = directionHint, timestampMillis = timestampMillis,
                monotonicNanos = monotonicNanos,
                slaveAddress = if (raw.isNotEmpty()) raw[0].toInt() and 0xFF else 0,
                functionCode = if (raw.size >= 2) raw[1].toInt() and 0x7F else 0,
                isException = false, exceptionCode = null, isRequest = false,
                startAddress = null, quantity = null, byteCount = null,
                payloadRegisters = null, singleValue = null, crcOk = false,
                rawHex = hex, note = (note?.plus("; ") ?: "") + "malformed",
            )
        }

        val slave = raw[0].toInt() and 0xFF
        val functionRaw = raw[1].toInt() and 0xFF

        // Exception response: high bit set on the function code.
        if (functionRaw and 0x80 != 0) {
            val fc = functionRaw and 0x7F
            val exCode = if (raw.size >= 3) raw[2].toInt() and 0xFF else null
            return ParsedFrame(
                raw = raw, direction = directionHint, timestampMillis = timestampMillis,
                monotonicNanos = monotonicNanos, slaveAddress = slave, functionCode = fc,
                isException = true, exceptionCode = exCode, isRequest = false,
                startAddress = null, quantity = null, byteCount = null,
                payloadRegisters = null, singleValue = null, crcOk = crcOk,
                rawHex = hex, note = note,
            )
        }

        val fc = functionRaw
        val len = raw.size
        val isRequest = inferIsRequest(fc, len, raw, directionHint)

        var startAddress: Int? = null
        var quantity: Int? = null
        var byteCount: Int? = null
        var payload: IntArray? = null
        var singleValue: Int? = null

        try {
            when (fc) {
                1, 2, 3, 4 -> {
                    if (isRequest) {
                        startAddress = u16(raw, 2)
                        quantity = u16(raw, 4)
                    } else {
                        byteCount = raw[2].toInt() and 0xFF
                        if (fc == 3 || fc == 4) {
                            val regCount = byteCount / 2
                            payload = IntArray(regCount) { i -> u16(raw, 3 + i * 2) }
                            quantity = regCount
                        }
                    }
                }
                5 -> { // Write Single Coil (request and echo share this shape)
                    startAddress = u16(raw, 2)
                    singleValue = u16(raw, 4)
                    quantity = 1
                }
                6 -> { // Write Single Register
                    startAddress = u16(raw, 2)
                    singleValue = u16(raw, 4)
                    payload = intArrayOf(singleValue)
                    quantity = 1
                }
                15 -> { // Write Multiple Coils
                    startAddress = u16(raw, 2)
                    quantity = u16(raw, 4)
                    if (isRequest && len > 8) byteCount = raw[6].toInt() and 0xFF
                }
                16 -> { // Write Multiple Registers
                    startAddress = u16(raw, 2)
                    quantity = u16(raw, 4)
                    if (isRequest && len > 8) {
                        byteCount = raw[6].toInt() and 0xFF
                        val regCount = byteCount / 2
                        payload = IntArray(regCount) { i -> u16(raw, 7 + i * 2) }
                    }
                }
                22 -> { // Mask Write Register
                    startAddress = u16(raw, 2)
                }
                23 -> { // Read/Write Multiple Registers (response carries read data)
                    if (!isRequest && len >= 5) {
                        byteCount = raw[2].toInt() and 0xFF
                        val regCount = byteCount / 2
                        payload = IntArray(regCount) { i -> u16(raw, 3 + i * 2) }
                        quantity = regCount
                    } else if (len >= 10) {
                        startAddress = u16(raw, 2)
                        quantity = u16(raw, 4)
                    }
                }
            }
        } catch (_: IndexOutOfBoundsException) {
            // Truncated/garbled frame; surface what we have with a note.
            return ParsedFrame(
                raw = raw, direction = directionHint, timestampMillis = timestampMillis,
                monotonicNanos = monotonicNanos, slaveAddress = slave, functionCode = fc,
                isException = false, exceptionCode = null, isRequest = isRequest,
                startAddress = null, quantity = null, byteCount = null,
                payloadRegisters = null, singleValue = null, crcOk = crcOk,
                rawHex = hex, note = (note?.plus("; ") ?: "") + "malformed",
            )
        }

        return ParsedFrame(
            raw = raw, direction = directionHint, timestampMillis = timestampMillis,
            monotonicNanos = monotonicNanos, slaveAddress = slave, functionCode = fc,
            isException = false, exceptionCode = null, isRequest = isRequest,
            startAddress = startAddress, quantity = quantity, byteCount = byteCount,
            payloadRegisters = payload, singleValue = singleValue, crcOk = crcOk,
            rawHex = hex, note = note,
        )
    }

    /** Best-effort request/response classification. */
    private fun inferIsRequest(fc: Int, len: Int, raw: ByteArray, hint: Direction): Boolean {
        when (hint) {
            Direction.TX, Direction.TX_ECHO -> return true
            Direction.RX -> return false
            Direction.UNKNOWN -> { /* fall through to shape inference */ }
        }
        return when (fc) {
            1, 2, 3, 4 -> {
                // A read request is always 8 bytes; a read response is 3 + byteCount + 2.
                if (len == 8) {
                    // Ambiguous only if byteCount==3; register reads use even counts, so
                    // an 8-byte FC3/FC4 frame is a request unless byteCount is even & fits.
                    val bc = raw[2].toInt() and 0xFF
                    !(len == 3 + bc + 2 && bc % 2 == 0 && bc in 2..250)
                } else {
                    len != 3 + (raw[2].toInt() and 0xFF) + 2
                }
            }
            15, 16 -> len > 8 // request carries a byte-count + data; response is 8 bytes
            5, 6, 22 -> true // request and echo are byte-identical; treat as the action
            else -> true
        }
    }

    private fun u16(b: ByteArray, i: Int): Int = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)

    fun toHex(b: ByteArray, len: Int = b.size): String =
        (0 until len).joinToString(" ") { "%02X".format(b[it].toInt() and 0xFF) }
}
