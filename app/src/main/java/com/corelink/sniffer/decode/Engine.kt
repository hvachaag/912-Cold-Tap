package com.corelink.sniffer.decode

import com.corelink.sniffer.model.DecodedFrame
import com.corelink.sniffer.model.DecodedPoint
import com.corelink.sniffer.model.Direction
import com.corelink.sniffer.model.ParsedFrame
import com.corelink.sniffer.model.RegisterDef
import com.corelink.sniffer.modbus.Crc
import com.corelink.sniffer.modbus.Functions
import com.corelink.sniffer.modbus.ModbusParser
import java.util.concurrent.atomic.AtomicLong

/** Turns a [ParsedFrame] into a fully [DecodedFrame] using the CoreLink profile. */
class DecodeEngine(private val profile: CoreLinkProfile) {

    private val ids = AtomicLong(0)

    companion object {
        const val INVALID_SENTINEL = 0x8000 // -32768

        /** Known enum label tables (Section 10.4); fall back to the raw integer. */
        val enumLabels: Map<String, Map<Int, String>> = mapOf(
            "CASE_TYPE" to mapOf(0 to "Rem Std", 1 to "Rem Dist", 2 to "Self Cont", 3 to "Micro Dist"),
            "TEMP_UNITS" to mapOf(0 to "F", 1 to "C"),
            "PRESS_UNITS" to mapOf(0 to "PSI", 1 to "BAR"),
        )
    }

    private data class Decoded(val text: String, val units: String?)

    /**
     * Minimal display object for bytes that never formed a valid frame
     * (ColdTap D1): timestamp, direction, raw hex, and the malformed flag.
     * No slave/function/register decoding is attempted.
     */
    fun malformedFrame(bytes: ByteArray, direction: Direction, note: String?): DecodedFrame =
        DecodedFrame(
            id = ids.incrementAndGet(),
            timestamp = System.currentTimeMillis(),
            monotonicNanos = System.nanoTime(),
            direction = direction,
            slaveAddress = 0,
            functionCode = 0,
            functionName = "Malformed",
            isRequest = false,
            isException = false,
            exceptionCode = null,
            exceptionName = null,
            startAddress = null,
            quantity = null,
            points = emptyList(),
            crcOk = false,
            computedCrc = null,
            receivedCrc = null,
            rawHex = ModbusParser.toHex(bytes),
            note = note ?: "malformed",
            malformed = true,
        )

    fun decode(parsed: ParsedFrame, pairedRequest: ParsedFrame?): DecodedFrame {
        val fc = parsed.functionCode
        val start = parsed.startAddress ?: pairedRequest?.startAddress
        val quantity = parsed.quantity ?: pairedRequest?.quantity
        val points = if (parsed.isException) emptyList() else buildPoints(parsed, start)

        val computed = if (parsed.raw.size >= 4) Crc.crc16(parsed.raw, parsed.raw.size - 2) else null
        val received = Crc.received(parsed.raw)

        return DecodedFrame(
            id = ids.incrementAndGet(),
            timestamp = parsed.timestampMillis,
            monotonicNanos = parsed.monotonicNanos,
            direction = parsed.direction,
            slaveAddress = parsed.slaveAddress,
            functionCode = fc,
            functionName = Functions.name(fc),
            isRequest = parsed.isRequest,
            isException = parsed.isException,
            exceptionCode = parsed.exceptionCode,
            exceptionName = parsed.exceptionCode?.let { Functions.exceptionName(it) },
            startAddress = start,
            quantity = quantity,
            points = points,
            crcOk = parsed.crcOk,
            computedCrc = computed,
            receivedCrc = received,
            rawHex = parsed.rawHex,
            note = parsed.note,
        )
    }

    private fun buildPoints(parsed: ParsedFrame, start: Int?): List<DecodedPoint> {
        val fc = parsed.functionCode
        return when {
            // Read request: list the point names being requested (no values yet).
            parsed.isRequest && Functions.isRead(fc) && fc !in intArrayOf(5, 6, 15, 16, 22) -> {
                val s = start ?: return emptyList()
                val qty = parsed.quantity ?: 1
                (0 until qty).map { i -> requestPoint(s + i) }
            }
            // Write single register: show the value being written.
            parsed.isRequest && fc == 6 -> {
                val reg = parsed.startAddress ?: return emptyList()
                listOf(valuePoint(reg, parsed.singleValue ?: 0))
            }
            // Write single coil: ON/OFF.
            parsed.isRequest && fc == 5 -> {
                val reg = parsed.startAddress ?: return emptyList()
                val v = parsed.singleValue ?: 0
                val text = when (v) { 0xFF00 -> "ON"; 0x0000 -> "OFF"; else -> v.toString() }
                val def = profile.lookup(reg)
                listOf(DecodedPoint(reg, def?.name ?: "coil@$reg", v, text, null, def?.description ?: ""))
            }
            // Write multiple registers: show each written value.
            parsed.isRequest && fc == 16 -> {
                val s = parsed.startAddress ?: return emptyList()
                val payload = parsed.payloadRegisters ?: return emptyList()
                payload.mapIndexed { i, v -> valuePoint(s + i, v) }
            }
            // Read response / read-write response: decode returned registers.
            !parsed.isRequest && fc in intArrayOf(3, 4, 23) -> {
                val payload = parsed.payloadRegisters ?: return emptyList()
                payload.mapIndexed { i, v ->
                    if (start != null) valuePoint(start + i, v)
                    else DecodedPoint(-1, "value[$i]", v, decodeValue(null, v).text, null, "")
                }
            }
            // Echo of a write / write response: show the value(s).
            !parsed.isRequest && fc == 6 -> {
                val reg = parsed.startAddress ?: return emptyList()
                listOf(valuePoint(reg, parsed.singleValue ?: 0))
            }
            else -> emptyList()
        }
    }

    private fun requestPoint(register: Int): DecodedPoint {
        val def = profile.lookup(register)
        return DecodedPoint(
            register = register,
            name = def?.name ?: "unknown@$register",
            rawValue = 0,
            decoded = "(requested)",
            units = def?.units,
            description = def?.description ?: "",
        )
    }

    private fun valuePoint(register: Int, raw: Int): DecodedPoint {
        val def = profile.lookup(register)
        val d = decodeValue(def, raw)
        return DecodedPoint(
            register = register,
            name = def?.name ?: "unknown@$register",
            rawValue = raw,
            decoded = d.text,
            units = d.units,
            description = def?.description ?: "",
        )
    }

    private fun decodeValue(def: RegisterDef?, raw: Int): Decoded {
        // Sentinels take priority over scaling (Section 10.4).
        if (raw == profile.noSensor) return Decoded("--- (no sensor)", null)
        if (raw == INVALID_SENTINEL) return Decoded("--- (invalid)", null)
        if (def == null) return Decoded(raw.toString(), null)

        return when (def.scale) {
            "signed_div10_f" -> Decoded(fmt1(signed16(raw) / 10.0), "F")
            "signed_div10_psi" -> Decoded(fmt1(signed16(raw) / 10.0), "PSI")
            else -> when (def.type) {
                "flag" -> Decoded(when (raw) { 1 -> "ON"; 0 -> "OFF"; else -> raw.toString() }, null)
                "enum" -> Decoded(enumLabels[def.name]?.get(raw) ?: raw.toString(), def.units)
                else -> Decoded(raw.toString(), def.units)
            }
        }
    }

    private fun signed16(v: Int): Int = if (v >= 32768) v - 65536 else v

    private fun fmt1(v: Double): String = "%.1f".format(v)
}
