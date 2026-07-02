package com.corelink.sniffer.capture

import com.corelink.sniffer.decode.DecodeEngine
import com.corelink.sniffer.model.CaptureConfig
import com.corelink.sniffer.model.CaptureMode
import com.corelink.sniffer.model.ConnectionState
import com.corelink.sniffer.model.DecodedFrame
import com.corelink.sniffer.model.Direction
import com.corelink.sniffer.model.ParsedFrame
import com.corelink.sniffer.model.PollItem
import com.corelink.sniffer.model.SerialConfig
import com.corelink.sniffer.modbus.Crc
import com.corelink.sniffer.modbus.ModbusParser
import com.corelink.sniffer.usb.UsbSerialManager
import java.util.ArrayDeque
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CaptureHealth(val framesPerSec: Int = 0, val crcFailPerMin: Int = 0)

/**
 * Orchestrates USB read/write, framing, parsing, and decoding into a stream of
 * [DecodedFrame]s. Mode A polls and pairs by what it sent; Mode B listens only
 * and never transmits (Sections 1, 6, 7, 10.3).
 */
class CaptureController(
    private val usb: UsbSerialManager,
    private val engine: DecodeEngine,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(ConnectionState.DISCONNECTED)
    val state = _state.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    private val _health = MutableStateFlow(CaptureHealth())
    val health = _health.asStateFlow()

    /** "9600 8N1" for the parameters really applied to the port, null when closed. */
    val portStatus = usb.activeParams

    val frames = MutableSharedFlow<DecodedFrame>(extraBufferCapacity = 512)

    @Volatile var paused = false

    private var job: Job? = null
    private var serial = SerialConfig()
    private var capture = CaptureConfig()
    private var pollList: List<PollItem> = emptyList()

    // Request/response pairing + echo detection state.
    private val lastRequestBySlave = HashMap<Int, ParsedFrame>()
    @Volatile private var lastTxBytes: ByteArray? = null

    // Health counters.
    private var framesInWindow = 0
    private val crcFailTimes = ArrayDeque<Long>()

    fun updateConfig(serial: SerialConfig, capture: CaptureConfig, pollList: List<PollItem>) {
        this.serial = serial
        this.capture = capture
        this.pollList = pollList
    }

    /**
     * Apply new line parameters (ColdTap B1). Disconnected: stored and used on
     * the next Connect. Connected: re-applied to the live port; if the driver
     * cannot change parameters in place, the session is cleanly restarted with
     * the new settings.
     */
    fun applySerial(newSerial: SerialConfig) {
        serial = newSerial
        if (job?.isActive != true || !usb.isOpen) return
        if (!usb.reconfigure(newSerial)) {
            stop()
            start(newSerial, capture, pollList)
        }
    }

    fun start(serial: SerialConfig, capture: CaptureConfig, pollList: List<PollItem>) {
        if (job?.isActive == true) return
        updateConfig(serial, capture, pollList)
        _error.value = null
        job = scope.launch(Dispatchers.IO) { runSession() }
    }

    fun stop() {
        job?.cancel()
        job = null
        usb.close()
        lastRequestBySlave.clear()
        lastTxBytes = null
        _state.value = ConnectionState.DISCONNECTED
    }

    private suspend fun runSession() {
        _state.value = ConnectionState.CONNECTING
        try {
            usb.open(serial)
        } catch (e: Exception) {
            _error.value = e.message
            _state.value = ConnectionState.ERROR
            return
        }
        _state.value = ConnectionState.CONNECTED

        val framer = RtuFramer(
            gapNanos = { FrameTiming.gapNanos(serial.baud, capture.gapFloorMs) },
            crcWalk = { capture.crcWalkFallback },
            showMalformed = { capture.showMalformed },
            emit = { cap -> handleRaw(cap) },
        )

        val healthJob = scope.launch { healthTicker() }
        val pollJob = if (capture.mode == CaptureMode.ACTIVE) {
            scope.launch(Dispatchers.IO) { pollLoop() }
        } else null

        val buf = ByteArray(4096)
        try {
            while (coroutineActive()) {
                val n = try {
                    usb.read(buf, READ_TIMEOUT_MS)
                } catch (e: Exception) {
                    _error.value = "Read error: ${e.message}"
                    _state.value = ConnectionState.ERROR
                    break
                }
                val now = System.nanoTime()
                if (n > 0) framer.onBytes(buf, n, now) else framer.onIdle(now)
            }
        } finally {
            pollJob?.cancel()
            healthJob.cancel()
            usb.close()
        }
    }

    private suspend fun coroutineActive(): Boolean =
        withContext(scope.coroutineContext) { isActive } && job?.isActive == true

    private suspend fun pollLoop() {
        // Small settle delay so the port is fully configured before first TX.
        delay(150)
        while (job?.isActive == true) {
            val items = pollList.filter { it.enabled }
            if (items.isEmpty()) { delay(200); continue }
            for (item in items) {
                if (job?.isActive != true) return
                sendReadRequest(item)
                delay(item.intervalMs.coerceAtLeast(50))
            }
        }
    }

    private fun sendReadRequest(item: PollItem) {
        if (capture.mode != CaptureMode.ACTIVE) return
        val start = item.startRegister and 0xFFFF
        val payload = byteArrayOf(
            item.slave.toByte(),
            item.function.toByte(),
            ((start ushr 8) and 0xFF).toByte(),
            (start and 0xFF).toByte(),
            ((item.count ushr 8) and 0xFF).toByte(),
            (item.count and 0xFF).toByte(),
        )
        val frame = Crc.appendTo(payload)
        try {
            usb.write(frame, WRITE_TIMEOUT_MS)
        } catch (e: Exception) {
            _error.value = "Write error: ${e.message}"
            return
        }
        lastTxBytes = frame
        val now = System.currentTimeMillis()
        val parsed = ModbusParser.parse(frame, Direction.TX, now, System.nanoTime())
        lastRequestBySlave[parsed.slaveAddress] = parsed
        emitFrame(engine.decode(parsed, null))
    }

    /**
     * Send a single FC3 read for [register] on [slave]. Read-only, used by the
     * Read a Point picker and Quick Poll (ColdTap Sections 2-3). The response
     * arrives asynchronously on [frames]. Returns false if not connected in
     * Active mode.
     */
    fun sendRead(slave: Int, register: Int, count: Int = 1): Boolean {
        if (capture.mode != CaptureMode.ACTIVE || !usb.isOpen) return false
        val start = register and 0xFFFF
        val payload = byteArrayOf(
            slave.toByte(), 3,
            ((start ushr 8) and 0xFF).toByte(), (start and 0xFF).toByte(),
            ((count ushr 8) and 0xFF).toByte(), (count and 0xFF).toByte(),
        )
        val frame = Crc.appendTo(payload)
        return try {
            usb.write(frame, WRITE_TIMEOUT_MS)
            lastTxBytes = frame
            val parsed = ModbusParser.parse(frame, Direction.TX, System.currentTimeMillis(), System.nanoTime())
            lastRequestBySlave[parsed.slaveAddress] = parsed
            emitFrame(engine.decode(parsed, null))
            true
        } catch (e: Exception) {
            _error.value = "Read error: ${e.message}"
            false
        }
    }

    /** Explicit register write (FC6), gated by writesEnabled (Section 18). */
    fun writeSingleRegister(slave: Int, register: Int, value: Int): Boolean {
        if (capture.mode != CaptureMode.ACTIVE || !capture.writesEnabled || !usb.isOpen) return false
        val reg = register and 0xFFFF
        val v = value and 0xFFFF
        val payload = byteArrayOf(
            slave.toByte(), 6,
            ((reg ushr 8) and 0xFF).toByte(), (reg and 0xFF).toByte(),
            ((v ushr 8) and 0xFF).toByte(), (v and 0xFF).toByte(),
        )
        val frame = Crc.appendTo(payload)
        return try {
            usb.write(frame, WRITE_TIMEOUT_MS)
            lastTxBytes = frame
            val parsed = ModbusParser.parse(frame, Direction.TX, System.currentTimeMillis(), System.nanoTime())
            emitFrame(engine.decode(parsed, null))
            true
        } catch (e: Exception) {
            _error.value = "Write error: ${e.message}"
            false
        }
    }

    /**
     * Capture-to-model boundary (ColdTap D1): buffers flagged malformed skip
     * parsing entirely and become minimal raw-hex rows, and any unexpected
     * exception is converted to a malformed row instead of crashing the app.
     */
    private fun handleRaw(cap: RawCapture) {
        try {
            handleRawInner(cap)
        } catch (t: Throwable) {
            crcFailTimes.addLast(System.nanoTime())
            emitFrame(engine.malformedFrame(cap.bytes, defaultDirection(), "parse error"))
        }
    }

    private fun defaultDirection(): Direction =
        if (capture.mode == CaptureMode.ACTIVE) Direction.RX else Direction.UNKNOWN

    private fun handleRawInner(cap: RawCapture) {
        val bytes = cap.bytes
        val nowMillis = System.currentTimeMillis()
        val nowNanos = System.nanoTime()

        // Malformed/runt buffers never reach the parser: display raw hex only.
        if (cap.note == "malformed" || cap.note == "runt" || bytes.size < FrameSplitter.MIN_FRAME) {
            framesInWindow++
            crcFailTimes.addLast(nowNanos)
            emitFrame(engine.malformedFrame(bytes, defaultDirection(), cap.note))
            return
        }

        val echo = capture.mode == CaptureMode.ACTIVE &&
            lastTxBytes?.let { bytes.contentEquals(it) } == true
        val dir = when {
            echo -> Direction.TX_ECHO
            capture.mode == CaptureMode.ACTIVE -> Direction.RX
            else -> Direction.UNKNOWN
        }

        val parsed = ModbusParser.parse(bytes, dir, nowMillis, nowNanos, cap.note)
        recordHealth(parsed)

        if (echo) {
            if (capture.hideEcho) return
            emitFrame(engine.decode(parsed, null).copy(note = mergeNote(cap.note, "echo of request")))
            return
        }

        val paired = lastRequestBySlave[parsed.slaveAddress]
        when {
            parsed.isException -> emitFrame(engine.decode(parsed, paired))
            parsed.isRequest -> {
                lastRequestBySlave[parsed.slaveAddress] = parsed
                emitFrame(engine.decode(parsed, null))
            }
            else -> emitFrame(engine.decode(parsed, paired))
        }
    }

    private fun mergeNote(a: String?, b: String): String = if (a.isNullOrEmpty()) b else "$a; $b"

    private fun recordHealth(parsed: ParsedFrame) {
        framesInWindow++
        if (!parsed.crcOk) crcFailTimes.addLast(System.nanoTime())
    }

    private fun emitFrame(frame: DecodedFrame) {
        if (paused) return
        frames.tryEmit(frame)
    }

    private suspend fun healthTicker() {
        while (job?.isActive == true) {
            delay(1000)
            val fps = framesInWindow
            framesInWindow = 0
            val cutoff = System.nanoTime() - 60_000_000_000L
            while (true) {
                val first = crcFailTimes.peekFirst() ?: break
                if (first < cutoff) crcFailTimes.pollFirst() else break
            }
            _health.value = CaptureHealth(fps, crcFailTimes.size)
        }
    }

    private companion object {
        const val READ_TIMEOUT_MS = 50
        const val WRITE_TIMEOUT_MS = 300
    }
}
