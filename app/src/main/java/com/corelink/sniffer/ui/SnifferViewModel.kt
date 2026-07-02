package com.corelink.sniffer.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.corelink.sniffer.capture.CaptureController
import com.corelink.sniffer.data.SettingsStore
import com.corelink.sniffer.data.ShortcutStore
import com.corelink.sniffer.decode.CoreLinkProfile
import com.corelink.sniffer.decode.DecodeEngine
import com.corelink.sniffer.decode.ProfileLoader
import com.corelink.sniffer.model.CaptureConfig
import com.corelink.sniffer.model.CaptureMode
import com.corelink.sniffer.model.DecodedFrame
import com.corelink.sniffer.model.PollItem
import com.corelink.sniffer.model.PollShortcut
import com.corelink.sniffer.model.Profile
import com.corelink.sniffer.model.SerialConfig
import com.corelink.sniffer.usb.UsbSerialManager
import java.util.ArrayDeque
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class Screen { LOG, SETTINGS, DETAIL, READ_POINT, QUICK_POLL }

enum class FamilyFilter { ALL, READS, WRITES, EXCEPTIONS }

data class Filters(
    val slave: Int? = null,
    val family: FamilyFilter = FamilyFilter.ALL,
    val hideCrcFail: Boolean = false,
    val text: String = "",
)

class SnifferViewModel(app: Application) : AndroidViewModel(app) {

    private val usb = UsbSerialManager(app)
    private val settingsStore = SettingsStore(app)

    val profileAsset: String = settingsStore.loadProfileAsset(ProfileLoader.DEFAULT_ASSET)

    val profile: CoreLinkProfile = runCatching { ProfileLoader.fromAssets(app, profileAsset) }
        .getOrElse { CoreLinkProfile(Profile()) }

    private val engine = DecodeEngine(profile)
    private val controller = CaptureController(usb, engine, viewModelScope)

    val connectionState = controller.state
    val error = controller.error
    val health = controller.health

    /** Parameters really applied to the open port ("9600 8N1"), null when closed. */
    val portStatus = controller.portStatus

    private val _frames = MutableStateFlow<List<DecodedFrame>>(emptyList())
    val frames = _frames.asStateFlow()

    // Persisted state (ColdTap A1): restored on launch, written as it changes.
    private val _serial = MutableStateFlow(settingsStore.loadSerial())
    val serial = _serial.asStateFlow()

    private val _capture = MutableStateFlow(settingsStore.loadCapture())
    val capture = _capture.asStateFlow()

    private val _pollList = MutableStateFlow(settingsStore.loadPollList())
    val pollList = _pollList.asStateFlow()

    private val _screen = MutableStateFlow(Screen.LOG)
    val screen = _screen.asStateFlow()

    private val _selected = MutableStateFlow<DecodedFrame?>(null)
    val selected = _selected.asStateFlow()

    private val _paused = MutableStateFlow(false)
    val paused = _paused.asStateFlow()

    private val _autoScroll = MutableStateFlow(true)
    val autoScroll = _autoScroll.asStateFlow()

    private val _filters = MutableStateFlow(Filters())
    val filters = _filters.asStateFlow()

    // ColdTap feature state ---------------------------------------------------
    private val shortcutStore = ShortcutStore(app)

    private val _shortcuts = MutableStateFlow(shortcutStore.load())
    val shortcuts = _shortcuts.asStateFlow()

    /** Latest response frame per literal register, for inline value display. */
    private val _readings = MutableStateFlow<Map<Int, DecodedFrame>>(emptyMap())
    val readings = _readings.asStateFlow()

    private val _slaveAddress = MutableStateFlow(settingsStore.loadSlave())
    val slaveAddress = _slaveAddress.asStateFlow()

    private val _repeating = MutableStateFlow(false)
    val repeating = _repeating.asStateFlow()

    private val backStack = ArrayDeque<Screen>()
    private var repeatJob: Job? = null

    val adapterInfo: String get() = usb.describeAdapter() ?: "No adapter detected"

    /** True when a read can actually be transmitted right now. */
    val canRead: Boolean get() = _capture.value.mode == CaptureMode.ACTIVE &&
        connectionState.value == com.corelink.sniffer.model.ConnectionState.CONNECTED

    init {
        viewModelScope.launch {
            controller.frames.collect { frame ->
                val current = _frames.value
                val next = if (current.size >= MAX_FRAMES) {
                    current.subList(current.size - MAX_FRAMES + 1, current.size) + frame
                } else current + frame
                _frames.value = next
                updateReadings(frame)
            }
        }
    }

    private fun updateReadings(frame: DecodedFrame) {
        if (frame.isRequest || frame.malformed) return
        val map = _readings.value.toMutableMap()
        if (frame.points.isNotEmpty()) {
            frame.points.forEach { if (it.register >= 0) map[it.register] = frame }
        } else {
            frame.startAddress?.let { map[it] = frame }
        }
        _readings.value = map
    }

    fun connect() {
        controller.updateConfig(_serial.value, _capture.value, _pollList.value)
        controller.start(_serial.value, _capture.value, _pollList.value)
    }

    fun disconnect() = controller.stop()

    fun togglePause() {
        val p = !_paused.value
        _paused.value = p
        controller.paused = p
    }

    fun toggleAutoScroll() { _autoScroll.value = !_autoScroll.value }

    fun clearLog() { _frames.value = emptyList() }

    private fun navigate(screen: Screen) {
        backStack.addLast(_screen.value)
        _screen.value = screen
    }

    fun openDetail(frame: DecodedFrame) {
        _selected.value = frame
        navigate(Screen.DETAIL)
    }

    fun openSettings() = navigate(Screen.SETTINGS)

    fun openReadPoint() = navigate(Screen.READ_POINT)

    fun openQuickPoll() = navigate(Screen.QUICK_POLL)

    fun back() {
        val previous = backStack.pollLast() ?: Screen.LOG
        if (_screen.value == Screen.DETAIL) _selected.value = null
        _screen.value = previous
    }

    /**
     * Save serial line parameters (ColdTap A2/B1): persist, apply to the live
     * port if connected, and return the confirmation text for the snackbar.
     */
    fun saveSerial(config: SerialConfig): String {
        _serial.value = config
        settingsStore.saveSerial(config)
        controller.applySerial(config)
        return "Settings saved. Baud ${config.baud}, 8${config.parity.name.first()}${config.stopBits}."
    }

    fun setCapture(config: CaptureConfig) {
        _capture.value = config
        settingsStore.saveCapture(config)
        syncController()
    }

    fun setFilters(f: Filters) { _filters.value = f }

    fun setMode(mode: CaptureMode) = setCapture(_capture.value.copy(mode = mode))

    fun updatePollItem(item: PollItem) {
        setPollList(_pollList.value.map { if (it.id == item.id) item else it })
    }

    fun addPollItem(item: PollItem) = setPollList(_pollList.value + item)

    fun removePollItem(id: String) = setPollList(_pollList.value.filterNot { it.id == id })

    private fun setPollList(list: List<PollItem>) {
        _pollList.value = list
        settingsStore.savePollList(list)
        syncController()
    }

    /** Keep the live capture session on the current tuning and poll list. */
    private fun syncController() =
        controller.updateConfig(_serial.value, _capture.value, _pollList.value)

    /** Execute a confirmed single-register write (Section 18). */
    fun writeRegister(slave: Int, register: Int, value: Int): Boolean =
        controller.writeSingleRegister(slave, register, value)

    // ColdTap read-only actions ----------------------------------------------
    fun setSlaveAddress(value: Int) {
        _slaveAddress.value = value.coerceIn(1, 247)
        settingsStore.saveSlave(_slaveAddress.value)
    }

    /** Send one FC3 read for a point (ColdTap 2.3 / 3.3). */
    fun readPoint(register: Int, slave: Int = _slaveAddress.value): Boolean =
        controller.sendRead(slave, register)

    /** Read several points in sequence with an inter-read delay (ColdTap 2.3). */
    fun readPoints(registers: List<Int>, slave: Int = _slaveAddress.value) {
        viewModelScope.launch {
            registers.forEach { controller.sendRead(slave, it); delay(INTER_READ_MS) }
        }
    }

    fun addShortcut(label: String, slave: Int, register: Int) {
        val list = _shortcuts.value
        val item = PollShortcut(
            id = "sc-${System.currentTimeMillis()}",
            label = label.ifBlank { "R$register" },
            slaveAddress = slave,
            register = register,
            order = list.size,
        )
        persistShortcuts(list + item)
    }

    fun deleteShortcut(id: String) {
        persistShortcuts(_shortcuts.value.filterNot { it.id == id })
    }

    fun moveShortcut(id: String, up: Boolean) {
        val list = _shortcuts.value.sortedBy { it.order }.toMutableList()
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        val j = if (up) i - 1 else i + 1
        if (j !in list.indices) return
        val tmp = list[i]; list[i] = list[j]; list[j] = tmp
        persistShortcuts(list)
    }

    private fun persistShortcuts(list: List<PollShortcut>) {
        val reindexed = list.mapIndexed { i, s -> s.copy(order = i) }
        _shortcuts.value = reindexed
        shortcutStore.save(reindexed)
    }

    /** Fire every shortcut in sequence, updating faces as results arrive (3.3). */
    fun pollAll() { viewModelScope.launch { pollAllOnce() } }

    private suspend fun pollAllOnce() {
        _shortcuts.value.sortedBy { it.order }.forEach {
            controller.sendRead(it.slaveAddress, it.register)
            delay(INTER_READ_MS)
        }
    }

    /** Toggle read-only auto-repeat of Poll All (ColdTap 3.3). */
    fun toggleRepeat(intervalSeconds: Int = 5) {
        if (repeatJob?.isActive == true) {
            repeatJob?.cancel()
            _repeating.value = false
        } else {
            _repeating.value = true
            repeatJob = viewModelScope.launch {
                while (isActive) {
                    pollAllOnce()
                    delay(intervalSeconds.coerceAtLeast(1) * 1000L)
                }
            }
        }
    }

    fun exportCsv() = com.corelink.sniffer.export.Exporter.writeAndShare(
        getApplication(), "corelink_${System.currentTimeMillis()}.csv",
        com.corelink.sniffer.export.Exporter.toCsv(_frames.value), "text/csv",
    )

    fun exportHex() = com.corelink.sniffer.export.Exporter.writeAndShare(
        getApplication(), "corelink_${System.currentTimeMillis()}.txt",
        com.corelink.sniffer.export.Exporter.toRawHexLog(_frames.value), "text/plain",
    )

    override fun onCleared() {
        repeatJob?.cancel()
        controller.stop()
        super.onCleared()
    }

    private companion object {
        const val MAX_FRAMES = 5000
        const val INTER_READ_MS = 150L
    }
}
