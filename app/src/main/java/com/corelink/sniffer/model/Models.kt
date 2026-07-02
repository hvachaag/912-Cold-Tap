package com.corelink.sniffer.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Which way a frame travelled on the wire. */
enum class Direction { TX, RX, TX_ECHO, UNKNOWN }

/** Active poller (this app is master) vs passive listen-only sniffer. */
enum class CaptureMode { ACTIVE, PASSIVE }

/** Serial parity options exposed in settings. */
enum class Parity { NONE, EVEN, ODD }

/** High-level connection lifecycle reported to the UI. */
enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED, ERROR }

/** Serial line parameters. Data bits are fixed at 8 for Modbus RTU. */
@Serializable
data class SerialConfig(
    val baud: Int = 9600,
    val parity: Parity = Parity.NONE,
    val stopBits: Int = 1,
) {
    val dataBits: Int get() = 8

    /** Compact "9600 8N1" style label used in summaries and snackbars. */
    val label: String get() = "$baud 8${parity.name.first()}$stopBits"
}

/** Advanced framing/capture tuning (Section 7 / 16). */
@Serializable
data class CaptureConfig(
    val mode: CaptureMode = CaptureMode.ACTIVE,
    val gapFloorMs: Int = 3,
    val crcWalkFallback: Boolean = true,
    val hideEcho: Boolean = false,
    val showMalformed: Boolean = false,
    val writesEnabled: Boolean = false,
)

/** A saved one-tap read on the Quick Poll screen (ColdTap Section 3.1). */
@Serializable
data class PollShortcut(
    val id: String,
    val label: String,
    val slaveAddress: Int = 8,
    val register: Int,
    val order: Int = 0,
)

/** One row of the Mode A poll list. Stable [id] keys UI rows and persistence. */
@Serializable
data class PollItem(
    val id: String = newId(),
    val slave: Int = 8,
    val function: Int = 3,
    val startRegister: Int = 36868,
    val count: Int = 1,
    val intervalMs: Long = 1000L,
    val enabled: Boolean = true,
) {
    companion object {
        fun newId(): String = "poll-${System.nanoTime()}"
    }
}

// ---------------------------------------------------------------------------
// Decode profile (bundled asset schema, Section 10.1)
// ---------------------------------------------------------------------------

@Serializable
data class Profile(
    @SerialName("profile_name") val profileName: String = "",
    @SerialName("description_file") val descriptionFile: String = "",
    @SerialName("application_program") val applicationProgram: String = "",
    val serial: SerialDefaults = SerialDefaults(),
    @SerialName("function_code") val functionCode: Int = 3,
    val sentinels: Sentinels = Sentinels(),
    @SerialName("register_count") val registerCount: Int = 0,
    val registers: List<RegisterDef> = emptyList(),
)

@Serializable
data class SerialDefaults(
    val baud: Int = 9600,
    @SerialName("data_bits") val dataBits: Int = 8,
    val parity: String = "none",
    @SerialName("stop_bits") val stopBits: Int = 1,
)

@Serializable
data class Sentinels(
    @SerialName("no_sensor") val noSensor: Int = 32767,
    val note: String = "",
)

@Serializable
data class RegisterDef(
    val name: String,
    val group: String = "",
    val register: Int,
    @SerialName("console_input") val consoleInput: Int = 0,
    val type: String = "",
    val scale: String = "raw",
    val units: String? = null,
    val description: String = "",
    val range: List<Double> = emptyList(),
    val default: Double = 0.0,
)

// ---------------------------------------------------------------------------
// Protocol + decode output (Sections 9, 11)
// ---------------------------------------------------------------------------

/** Protocol-level view of a raw frame, before CoreLink point decoding. */
data class ParsedFrame(
    val raw: ByteArray,
    val direction: Direction,
    val timestampMillis: Long,
    val monotonicNanos: Long,
    val slaveAddress: Int,
    val functionCode: Int,
    val isException: Boolean,
    val exceptionCode: Int?,
    val isRequest: Boolean,
    val startAddress: Int?,
    val quantity: Int?,
    val byteCount: Int?,
    val payloadRegisters: IntArray?,
    val singleValue: Int?,
    val crcOk: Boolean,
    val rawHex: String,
    val note: String? = null,
) {
    // ByteArray/IntArray break generated equals/hashCode; identity is fine here.
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)
}

/** One decoded named point (register -> value with units). */
data class DecodedPoint(
    val register: Int,
    val name: String,
    val rawValue: Int,
    val decoded: String,
    val units: String?,
    val description: String,
)

/** Fully decoded frame rendered by the log and detail screens. */
data class DecodedFrame(
    val id: Long,
    val timestamp: Long,
    val monotonicNanos: Long,
    val direction: Direction,
    val slaveAddress: Int,
    val functionCode: Int,
    val functionName: String,
    val isRequest: Boolean,
    val isException: Boolean,
    val exceptionCode: Int?,
    val exceptionName: String?,
    val startAddress: Int?,
    val quantity: Int?,
    val points: List<DecodedPoint>,
    val crcOk: Boolean,
    val computedCrc: Int?,
    val receivedCrc: Int?,
    val rawHex: String,
    val note: String?,
    /** True when the bytes never formed a valid frame; only raw hex is meaningful. */
    val malformed: Boolean = false,
) {
    val isWrite: Boolean
        get() = functionCode in intArrayOf(5, 6, 15, 16, 22)
}
