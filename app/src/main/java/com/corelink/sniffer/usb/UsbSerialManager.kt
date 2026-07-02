package com.corelink.sniffer.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import com.corelink.sniffer.model.Parity
import com.corelink.sniffer.model.SerialConfig
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Owns USB device discovery, runtime permission, and the open serial port.
 * Exposes a thin read/write surface for the capture layer (Section 6).
 */
class UsbSerialManager(private val context: Context) {

    private val usbManager: UsbManager =
        context.getSystemService(Context.USB_SERVICE) as UsbManager

    @Volatile private var port: UsbSerialPort? = null

    val isOpen: Boolean get() = port != null

    /**
     * The parameters last applied to the real open port ("9600 8N1"), or null
     * when closed. This is the confirmation surface for ColdTap B1: it changes
     * only after a successful setParameters call, never from UI selection.
     */
    private val _activeParams = MutableStateFlow<String?>(null)
    val activeParams = _activeParams.asStateFlow()

    fun listDrivers(): List<UsbSerialDriver> =
        UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)

    /** Human-readable descriptor for the first attached serial adapter, if any. */
    fun describeAdapter(): String? {
        val d = listDrivers().firstOrNull()?.device ?: return null
        return "VID %04X / PID %04X".format(d.vendorId, d.productId)
    }

    class OpenException(message: String) : Exception(message)

    /** Find the first adapter, ensure permission, open and configure the port. */
    suspend fun open(config: SerialConfig) {
        val driver = listDrivers().firstOrNull()
            ?: throw OpenException("No USB serial adapter found. Attach the FTDI adapter.")
        val device = driver.device

        if (!usbManager.hasPermission(device) && !requestPermission(device)) {
            throw OpenException("USB permission denied for ${describeAdapter()}.")
        }

        val connection = usbManager.openDevice(device)
            ?: throw OpenException("Could not open the USB device (in use or no permission).")

        val p = driver.ports.firstOrNull()
            ?: throw OpenException("Adapter exposes no serial port.")
        try {
            p.open(connection)
            p.setParameters(config.baud, config.dataBits, stopBits(config.stopBits), parity(config.parity))
        } catch (e: Exception) {
            runCatching { p.close() }
            throw OpenException("Failed to configure port: ${e.message}")
        }
        port = p
        _activeParams.value = config.label
    }

    /**
     * Re-apply line parameters to the already open port (ColdTap B1). Returns
     * false when the port is closed or the driver refused the change, in which
     * case the caller should close and reopen instead.
     */
    fun reconfigure(config: SerialConfig): Boolean {
        val p = port ?: return false
        return try {
            p.setParameters(config.baud, config.dataBits, stopBits(config.stopBits), parity(config.parity))
            _activeParams.value = config.label
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Read up to [dest].size bytes; returns count (0 on timeout). */
    fun read(dest: ByteArray, timeoutMs: Int): Int =
        port?.read(dest, timeoutMs) ?: 0

    /** Transmit [bytes]. Never called in passive mode. */
    fun write(bytes: ByteArray, timeoutMs: Int) {
        port?.write(bytes, timeoutMs)
    }

    fun close() {
        runCatching { port?.close() }
        port = null
        _activeParams.value = null
    }

    private suspend fun requestPermission(device: UsbDevice): Boolean =
        suspendCancellableCoroutine { cont ->
            val action = "${context.packageName}.USB_PERMISSION"
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    if (intent.action != action) return
                    runCatching { context.unregisterReceiver(this) }
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (cont.isActive) cont.resume(granted)
                }
            }
            ContextCompat.registerReceiver(
                context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED
            )
            val flags = PendingIntent.FLAG_MUTABLE
            val pi = PendingIntent.getBroadcast(
                context, 0, Intent(action).setPackage(context.packageName), flags
            )
            cont.invokeOnCancellation { runCatching { context.unregisterReceiver(receiver) } }
            usbManager.requestPermission(device, pi)
        }

    private fun stopBits(bits: Int): Int =
        if (bits == 2) UsbSerialPort.STOPBITS_2 else UsbSerialPort.STOPBITS_1

    private fun parity(parity: Parity): Int = when (parity) {
        Parity.NONE -> UsbSerialPort.PARITY_NONE
        Parity.EVEN -> UsbSerialPort.PARITY_EVEN
        Parity.ODD -> UsbSerialPort.PARITY_ODD
    }
}
