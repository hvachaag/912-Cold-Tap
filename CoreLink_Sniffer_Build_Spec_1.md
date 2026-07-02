# CoreLink Modbus RTU Sniffer — Android APK Build Spec

**Target:** A native Android application (APK) that reads Modbus RTU traffic over a USB-to-RS485 OTG adapter, displays TX and RX frames in a live scrolling log, and lets the user tap any frame to expand it into a fully human-readable breakdown: slave address, function, register range, the CoreLink point name being read or written, the decoded value with units, CRC status, and timestamp.

**Primary use:** Refrigeration field and bench work on Hussmann CoreLink (Dixell iPRO IPG208D) case controllers, with a bundled decode profile that turns raw registers into named points.

**Audience for this doc:** an AI coding agent implementing the app, plus the project owner reviewing it. Build the sections in order. Each section has acceptance criteria at the end.

---

## 0. Architecture decision (read first)

Build this as a **native Kotlin Android app** using Android Studio / Gradle.

Reasons:
1. USB host serial access on Android is native regardless of framework. Everything sits on the `usb-serial-for-android` library (Java/Kotlin).
2. The hardest part of a sniffer is **frame-boundary detection by timing** (Modbus RTU has no length prefix at the front of a frame; boundaries are found by a silent gap on the wire). A JavaScript-to-native bridge (React Native) adds latency and jitter exactly where timing precision matters most, which makes framing less reliable.
3. An APK is the direct output of a Gradle build. No extra toolchain.

**If the owner prefers React Native / Expo instead:** the decode engine (Section 10), data model (Section 11), function/exception tables (Sections 12-13), and UI field layout (Sections 14-15) are all platform-agnostic and transfer directly. Only the USB serial layer (Section 6) and frame capture (Section 7) would change, using `react-native-usb-serialport-for-android` and moving the framing timer into a small native module. Native Kotlin remains the recommended path for reliability.

---

## 1. Two capture modes

The app supports two capture sources that share one decode engine and one UI. This matters because CoreLink data is reachable two different ways.

### Mode A: Active reader (poller)
The app acts as the Modbus **master**. The user configures a poll list (slave address, function, register, count), the app sends read requests, and displays both the request it sent (TX) and the response it received (RX), fully decoded. This is the bench workflow: connect directly to one controller and read it.

- Writes are supported but **off by default** and gated behind an explicit confirmation (see Section 18).
- The app knows the request/response pairing because it sent the request, so decoding responses is unambiguous (it knows which registers a response corresponds to).

### Mode B: Passive sniffer (listen-only)
The app **never transmits**. It listens to an existing bus where another master (for example an Emerson E2) is already polling CoreLink controllers, and decodes every frame it sees. This is the field workflow for watching a live store bus without disturbing it.

- No transmit path is active in this mode. Do not open the port for writing.
- The app must infer request/response pairing from the byte stream and timing (see Section 7.5), because it did not send the requests.
- Wiring for a passive tap: parallel across A/B on the existing bus, no added termination, common ground, never transmit.

**The user picks the mode at connect time.** Default to Mode A on the bench (a controller is directly attached) and offer Mode B as a clearly labeled option.

Acceptance: app launches with a mode selector; both modes reach the same log screen; Mode B has no code path that can transmit.

---

## 2. High-level module map

```
app/
  usb/            USB device discovery, permission, port open/config (Section 6)
  capture/        Raw byte read loop + frame boundary detector (Section 7)
  modbus/
    crc.kt        CRC-16/Modbus (Section 8)
    parser.kt     Frame -> ParsedFrame (Section 9)
    functions.kt  Function code + exception code tables (Sections 12-13)
  decode/
    profile.kt    Load + index the CoreLink JSON profile (Section 10)
    engine.kt     ParsedFrame + profile -> DecodedFrame (Section 10)
  model/          DecodedFrame and supporting data classes (Section 11)
  ui/
    log/          Live scrolling log screen (Section 14)
    detail/       Tap-to-expand frame detail screen (Section 15)
    settings/     Serial + capture config (Section 16)
  export/         Session log persistence + CSV export (Section 17)
  assets/
    corelink_5270551_profile.json   Bundled decode profile (Section 21)
```

---

## 3. Tech stack and dependencies

- Language: Kotlin
- Min SDK: 24 (Android 7.0, matches the serial library and covers virtually all phones with USB-OTG)
- Target SDK: current
- UI: Jetpack Compose (preferred) or Views. Compose is assumed below.
- USB serial: `com.github.mik3y:usb-serial-for-android` (latest release). This is the maintained library that supports FTDI FT232R / FT230X / FT231X and CDC/CP210x/CH34x chips.
- JSON: `kotlinx.serialization` (or Moshi) for loading the profile.
- Coroutines: `kotlinx-coroutines` for the read loop and UI updates.

Example `build.gradle` (app) additions:
```gradle
dependencies {
    implementation "com.github.mik3y:usb-serial-for-android:3.7.0" // use latest
    implementation "org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3"
    implementation "org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0"
    // Compose BOM + material3 as per current Android setup
}
```
(Pin to the newest stable versions at build time; the numbers above are indicative.)

Acceptance: project builds an empty APK with these dependencies resolved.

---

## 4. USB permissions and manifest

Add USB host feature and an intent filter so the app can be launched when a device is attached, plus a device filter for common serial chips.

`AndroidManifest.xml`:
```xml
<uses-feature android:name="android.hardware.usb.host" />

<activity android:name=".ui.MainActivity" android:exported="true">
    <intent-filter>
        <action android:name="android.hardware.usb.action.USB_DEVICE_ATTACHED" />
    </intent-filter>
    <meta-data
        android:name="android.hardware.usb.action.USB_DEVICE_ATTACHED"
        android:resource="@xml/usb_device_filter" />
</activity>
```

`res/xml/usb_device_filter.xml` (FTDI plus common clones):
```xml
<resources>
    <!-- FTDI (FT232R etc), the confirmed adapter is 0403:6001 -->
    <usb-device vendor-id="1027" />           <!-- 0x0403 FTDI -->
    <usb-device vendor-id="4292" />           <!-- 0x10C4 Silicon Labs CP210x -->
    <usb-device vendor-id="6790" />           <!-- 0x1A86 QinHeng CH34x -->
    <usb-device vendor-id="1659" />           <!-- 0x067B Prolific -->
</resources>
```

Runtime USB permission is still required and is requested per-device (Section 6). The confirmed working adapter enumerates as **VID 0x0403 / PID 0x6001 (FTDI FT232)**.

Acceptance: attaching the FTDI adapter prompts to open the app (or notifies it); the app can see the device in the USB manager.

---

## 5. Serial defaults (from confirmed hardware)

Default the serial config to the values proven against a real CoreLink:

- Baud: **9600** (bench). Provide a picker; a store bus may run **19200**.
- Data bits: **8** (fixed for Modbus RTU; do not expose 7).
- Parity: **None** (provide None / Even / Odd).
- Stop bits: **1** (provide 1 / 2).
- Default slave address for Mode A polling: **8** (provide 1-247).

Note in the settings UI: "Data bits are 8 for Modbus RTU. Match baud, parity, and stop bits to the bus."

---

## 6. USB serial layer

Responsibilities: find the adapter, request permission, open the port, apply serial parameters, expose a byte stream to the capture layer, and clean up.

Flow:
1. `UsbManager` -> `UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)`.
2. If a driver is found, take its first port. Request permission via `usbManager.requestPermission(device, pendingIntent)` if not already granted. Handle the permission broadcast.
3. Open: `driver.device` -> `usbManager.openDevice(...)` -> `port.open(connection)`.
4. Configure: `port.setParameters(baud, dataBits, stopBits, parity)` using the values from Section 5. Map parity to the library constants (`UsbSerialPort.PARITY_NONE` etc).
5. **RS-485 note:** with an auto-direction FTDI RS485 adapter, the transceiver stays in receive until the app writes. In **Mode B (passive)** the app must never call `port.write(...)`, which keeps it listen-only. In **Mode A**, disable local echo handling: on a 2-wire half-duplex bus the app may see its own transmission echoed back, so the parser must tolerate seeing the request bytes it just sent (see Section 7.6).
6. Read: use a dedicated coroutine (Dispatchers.IO) running a tight loop calling `port.read(buffer, timeoutMs)` and forwarding received bytes to the capture layer with a **monotonic timestamp** (`System.nanoTime()`), because the framing logic needs inter-byte timing.
7. **Latency timer:** FTDI defaults to a 16 ms USB latency timer, which smears the inter-frame gaps the framer relies on. If the library exposes a way to set the latency timer or read buffer parameters, set the smallest read timeout practical and read in small chunks. Document that on a busy bus this is the main risk to frame integrity (see Section 7.4 and Section 22).

Report connection state to the UI: Disconnected, Connecting, Connected, Error (with reason).

Acceptance: app opens the FTDI adapter at 9600 8N1, and a raw hex view (temporary debug) shows bytes arriving when the bus is active.

---

## 7. Frame capture and boundary detection (the critical section)

This is the part that determines whether the app works. Modbus RTU frames have **no start byte and no length field at the front**. A frame is delimited by silence on the bus: at least **3.5 character times** of idle before and after. The parser cannot know how many bytes are coming; it must detect the end of a frame by a gap.

### 7.1 Character time math
One character = 11 bit-times (1 start + 8 data + 1 parity-or-none + 1 stop; use 11 as the standard worst case). At baud B:
- 1 char time = 11 / B seconds.
- 3.5 char times = 38.5 / B seconds.

At 9600 baud: 3.5 chars = 38.5 / 9600 = **~4.01 ms**.
At 19200 baud: **~2.0 ms**.

Above 19200, the spec fixes the gap at a constant 1.75 ms, but CoreLink buses run 9600 or 19200, so compute the gap from baud: `t35 = 3.5 * 11 / baud`.

### 7.2 Framing state machine
Maintain a growing byte buffer and a timer:
- On each received byte, record its arrival timestamp and append to the current frame buffer.
- If the time since the **previous** byte exceeds `t35`, the previous frame is complete: close it, emit it to the parser, and start a new frame buffer with the current byte.
- A hard idle timer also fires: if no byte arrives for `> t35` after the last byte, close and emit the current frame.

Because Android/USB timing is coarse (see 7.4), use a tolerance: treat a gap as a frame boundary if it exceeds `max(t35, floor_ms)` where `floor_ms` is a small configurable floor (start at 3 ms). Expose this as an advanced setting so the user can tune it if frames merge or split.

### 7.3 Minimum and maximum frame length
- Shortest valid RTU frame is 4 bytes (address + function + 2 CRC), e.g. a short exception is 5 bytes. Discard buffers shorter than 4 bytes as noise, but still surface them in a debug view if the user enables "show malformed."
- Longest standard frame is 256 bytes. Cap the buffer; if it exceeds 256 without a gap, flush it as malformed (bus garbage or merged frames).

### 7.4 Timing reality on Android USB (be honest in the UI)
USB transfers arrive in batches, so multiple frames can land in one `read()` and the OS may deliver a whole burst with near-zero inter-byte gaps, defeating pure gap detection. Mitigations, in order:
1. Read in the smallest chunks the library allows, as often as possible.
2. If a single `read()` returns bytes with no internal gaps but the total length is longer than one plausible frame, attempt **CRC-walk fallback** (7.5).
3. Surface a "capture health" indicator so the user knows if frames are being merged (e.g. show count of CRC failures per minute).

### 7.5 CRC-walk fallback (for merged bursts and passive mode)
When gap detection is unreliable (a burst arrives glued together), fall back to structural parsing: slide through the buffer and, at each candidate start, compute how long a frame would be **if** it were a valid request or response of a known function code, check the CRC at that end position, and if it validates, accept that slice as a frame and continue from the next byte.

- For **requests**, the length is fixed per function code (e.g. FC3 request is always 8 bytes: addr, func, addr-hi, addr-lo, qty-hi, qty-lo, crc-lo, crc-hi).
- For **responses**, byte 3 is a byte-count, so response length = 3 + byteCount + 2. Validate CRC at that end.
- Accept the interpretation whose CRC checks out. This disambiguates request vs response in passive mode and recovers merged frames.

This CRC-walk is the same technique the open-source ModbusSniffer uses; it is the reliable path when timing is coarse. Implement both gap detection (primary) and CRC-walk (fallback), and prefer whichever yields valid CRCs.

### 7.6 Half-duplex echo (Mode A)
On a 2-wire bus in Mode A, the app may receive an exact copy of the bytes it just transmitted before the slave replies. Detect this: if a received frame is byte-identical to the request just sent, tag it as `ECHO` (direction TX-echo) and still show it, but pair the following frame as the real response. Provide a setting to hide echoes.

Acceptance:
- Feed the parser the known bench request `08 03 9E 21 00 01 15 5F` and its response `08 03 02 7F FF 04 35` as one merged buffer; the framer must split them into two frames and both must pass CRC.
- On a live poll at 9600, frames appear as discrete rows without merging under normal (not saturated) bus load.

---

## 8. CRC-16/Modbus

Every frame ends in a 2-byte CRC, transmitted **low byte first**. Validate on every frame; a failed CRC marks the frame invalid (but still display it, tagged).

Algorithm (polynomial 0xA001, init 0xFFFF):
```kotlin
fun crc16Modbus(data: ByteArray, len: Int): Int {
    var crc = 0xFFFF
    for (i in 0 until len) {
        crc = crc xor (data[i].toInt() and 0xFF)
        repeat(8) {
            crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1
        }
    }
    return crc and 0xFFFF   // low byte is transmitted first
}
```
To validate a frame: compute CRC over all bytes except the last two, then compare low byte to `frame[n-2]` and high byte to `frame[n-1]`.

Acceptance: `crc16Modbus` of `08 03 9E 21 00 01` returns `0x5F15` so the frame's trailing `15 5F` validates.

---

## 9. Modbus frame parser

Input: a raw frame (ByteArray) plus a direction hint (TX / RX / unknown) and timestamp. Output: a `ParsedFrame` (pre-decode, protocol-level).

Parse steps:
1. `slaveAddress = frame[0]` (0-247; 0 = broadcast).
2. `functionRaw = frame[1]`.
3. **Exception check:** if `functionRaw and 0x80 != 0`, this is an exception response. `functionCode = functionRaw and 0x7F`, `exceptionCode = frame[2]`. (Example seen on hardware: `08 83 02` = FC3 error, code 02 = Illegal Data Address.)
4. Otherwise decode by function code and by whether this looks like a request or a response:
   - **Request shape** (from a master): after function come the parameters (start address, quantity, or write payload). Fixed lengths per function.
   - **Response shape** (from a slave): for read functions, byte 3 is a byte-count followed by data. For write functions, the response echoes the request.
   - Use direction hint when available (Mode A knows what it sent). When unknown (Mode B), infer from length + CRC-walk (7.5): a request to FC3 is 8 bytes; a response is 3+N+2.
5. Extract fields into `ParsedFrame`:
   - `isRequest: Boolean`
   - `startAddress: Int?` (for reads/writes that carry it)
   - `quantity: Int?` (register/coil count)
   - `byteCount: Int?` (responses)
   - `payloadRegisters: IntArray?` (for responses: parse data as 16-bit big-endian registers, byteCount/2 of them; for multi-register writes, the values being written)
   - `singleValue: Int?` (FC5/FC6 single writes)
   - `crcOk: Boolean`
   - `rawHex: String` (space-separated uppercase)

Register/word parsing: values are **16-bit big-endian** on the wire (high byte first). `value = (hi shl 8) or lo`.

Acceptance: parsing `08 03 02 7F FF 04 35` yields isRequest=false, functionCode=3, byteCount=2, payloadRegisters=[32767], crcOk=true. Parsing `08 83 02 10 F3` yields an exception, functionCode=3, exceptionCode=2.

---

## 10. CoreLink decode engine

This is what turns a `ParsedFrame` into human-readable meaning: which point, what value, what units. It uses the bundled profile.

### 10.1 Profile schema (bundled asset)
The file `corelink_5270551_profile.json` (from the prior session, Section 21) has this shape:
```json
{
  "profile_name": "Hussmann CoreLink (Dixell iPRO IPG208D)",
  "description_file": "5270551",
  "serial": { "baud": 9600, "data_bits": 8, "parity": "none", "stop_bits": 1 },
  "function_code": 3,
  "sentinels": { "no_sensor": 32767 },
  "registers": [
    {
      "name": "CONTROLTEMP",
      "group": "Output-SysD",
      "register": 40481,
      "console_input": 440482,
      "type": "temperature",
      "scale": "signed_div10_f",
      "units": "F",
      "description": "The control temperature for refrigeration",
      "range": [-40, 60],
      "default": 0
    }
    // ... 255 more
  ]
}
```

### 10.2 Load and index
On startup, load the JSON from assets and build a `Map<Int, RegisterDef>` keyed by the **literal register number** (`register`). Also keep the profile metadata (name, description_file, sentinels).

Critical addressing fact confirmed on hardware: **the `register` field is the literal Modbus holding-register address.** It is NOT 4xxxxx notation. Register 40481 is holding register 40481 on the wire. (The `console_input` field is only for a specific third-party app that wants register+400001; the sniffer reads raw addresses and should ignore `console_input` for its own logic.)

### 10.3 Mapping a frame to point names
For a **read response** (Mode A, where the app knows the matching request's start address and count): the response carries N registers starting at the request's `startAddress`. Map each returned register i to `startAddress + i`, look up the RegisterDef, and decode.

For **passive mode**, pair the response with the immediately preceding request from the same slave (matched via 7.5), then apply the same start-address logic.

For a **request** frame: report the function (read/write), the start address, the count, and the point name(s) at `startAddress .. startAddress+count-1`. For a **write** request, also decode the value(s) being written, so the user sees "writing SETPOINT1 = 28.0 F".

### 10.4 Value decoding rules (validated on hardware)
Given a raw 16-bit register value and its RegisterDef:

1. **Sentinel first:** if `raw == profile.sentinels.no_sensor` (32767 / 0x7FFF), display `"--- (no sensor)"` and stop. Do NOT scale. (Confirmed: unconnected probe inputs read 32767.)
2. Also treat `raw == 0x8000` (-32768) as a low/invalid sentinel; display `"--- (invalid)"`.
3. Otherwise apply `scale`:
   - `signed_div10_f`: interpret raw as **signed** 16-bit (if raw >= 32768, raw -= 65536), then `value = raw / 10.0`, unit **F**. (Confirmed: SETPOINT1 raw 280 -> 28.0 F.)
   - `signed_div10_psi`: signed, `raw / 10.0`, unit PSI. (Mark as unverified until checked on a live transducer.)
   - `raw`: use the integer directly:
     - type `flag`: 0 = OFF, 1 = ON. (Confirmed: SH1_HI_ALM raw 0 -> OFF.)
     - type `enum`: show the integer and, where known, the label (e.g. CASE_TYPE 0=Rem Std, 1=Rem Dist, 2=Self Cont, 3=Micro Dist; TEMP_UNITS 0=F, 1=C; PRESS_UNITS 0=PSI, 1=BAR). Keep an enum-label lookup table for the known ones; fall back to the raw integer.
     - type `integer`: show as-is (minutes, steps, percent, etc. per the description).

Signed handling matters because case and superheat temps go negative; an unsigned read of a cold case would misreport (a -10.0 F value arrives as 0xFF9C = 65436 unsigned; signed makes it -100 -> -10.0 F).

### 10.5 Output
Produce a `DecodedFrame` (Section 11) with a list of decoded point rows (name, register, raw, decoded string, units) plus the protocol summary.

Acceptance:
- A response to a read of register 36868 returning raw 280 decodes to `SETPOINT1 = 28.0 F`.
- A response returning 32767 for register 40481 decodes to `CONTROLTEMP = --- (no sensor)`.
- A read of register 8195 returning 0 decodes to `SH1_HI_ALM = OFF`.

---

## 11. Data model

```kotlin
enum class Direction { TX, RX, TX_ECHO, UNKNOWN }

data class DecodedPoint(
    val register: Int,        // literal Modbus register
    val name: String,         // e.g. "SETPOINT1", or "unknown@40999"
    val rawValue: Int,        // 16-bit as read
    val decoded: String,      // "28.0", "OFF", "--- (no sensor)"
    val units: String?,       // "F", "PSI", null
    val description: String    // human help text from profile
)

data class DecodedFrame(
    val timestamp: Long,               // epoch millis for display
    val monotonicNanos: Long,          // for ordering/timing
    val direction: Direction,
    val slaveAddress: Int,
    val functionCode: Int,
    val functionName: String,          // "Read Holding Registers", etc (Section 12)
    val isRequest: Boolean,
    val isException: Boolean,
    val exceptionCode: Int?,           // if exception
    val exceptionName: String?,        // "Illegal Data Address", etc (Section 13)
    val startAddress: Int?,            // reads/writes
    val quantity: Int?,                // register/coil count
    val points: List<DecodedPoint>,    // decoded named values (may be empty)
    val crcOk: Boolean,
    val rawHex: String,                // full frame hex
    val note: String?                  // e.g. "echo of request", "merged-recovered"
)
```

The log list holds `List<DecodedFrame>`. The detail screen renders one `DecodedFrame` in full.

---

## 12. Function code reference (bundle as a table)

Implement `functionName(code: Int): String` from this table. Show the name in both the log row and the detail view.

| Code (dec / hex) | Name |
|---|---|
| 1 / 0x01 | Read Coils |
| 2 / 0x02 | Read Discrete Inputs |
| 3 / 0x03 | Read Holding Registers |
| 4 / 0x04 | Read Input Registers |
| 5 / 0x05 | Write Single Coil |
| 6 / 0x06 | Write Single Register |
| 15 / 0x0F | Write Multiple Coils |
| 16 / 0x10 | Write Multiple Registers |
| 22 / 0x16 | Mask Write Register |
| 23 / 0x17 | Read/Write Multiple Registers |
| >= 0x80 | Exception response (see Section 13); base function = code and 0x7F |

Label reads and writes plainly in the UI: a function-family tag of **READ** or **WRITE** alongside the specific name, so the user instantly sees direction of data. (CoreLink normal traffic is dominated by FC3 reads; writes are configuration or overrides.)

---

## 13. Exception code reference

When a frame is an exception (function high bit set), decode `exceptionCode` from this table and show it prominently (it explains why a read failed).

| Code | Name | Meaning |
|---|---|---|
| 0x01 | Illegal Function | Function not supported by the slave |
| 0x02 | Illegal Data Address | Register/coil address not present in the map |
| 0x03 | Illegal Data Value | Value out of range for the register |
| 0x04 | Slave Device Failure | Unrecoverable error in the slave |
| 0x05 | Acknowledge | Long operation accepted, still processing |
| 0x06 | Slave Device Busy | Retry later |
| 0x08 | Memory Parity Error | |
| 0x0A | Gateway Path Unavailable | |
| 0x0B | Gateway Target No Response | |

(Confirmed on hardware: reading a register the CoreLink does not expose returns exception 0x02, seen as `08 83 02`.)

---

## 14. UI: live log screen

The main screen. A scrolling list of frames as they arrive, one row each, with a fixed header bar and controls.

### 14.1 Row contents (compact, one line where possible, IBM Plex Mono for hex/numbers)
Each row shows, left to right:
1. **Direction chip:** a labeled, shaped chip, not color alone. Use a distinct icon + text: `► TX` (outline arrow, right) and `◄ RX` (filled arrow, left), plus `TX·echo` for echoes. The label text and the arrow shape both encode direction, so it is readable without relying on color. (Owner has a color-vision consideration: never use red/green as the only signal. Direction is carried by icon shape + text label + left position.)
2. **Slave address:** `S8` (mono).
3. **Function tag:** `READ FC3` or `WRITE FC6` or `EXC` for exceptions. Text-based.
4. **Summary:** for a read response, the first decoded point or a count, e.g. `SETPOINT1 = 28.0 F` or `8 regs @40458`. For a request, `read 8 @40481`. For an exception, `Illegal Data Address`.
5. **Validity tag:** a text label with an icon: `OK` (check) or `CRC FAIL` (warning triangle) or `EXC` (info). Never color-only. Color may be added as a secondary cue but must use a color-vision-safe palette (see Section 19) and must never be red-vs-green as the sole distinction.
6. **Timestamp:** `HH:MM:SS.mmm` (mono), right-aligned.

### 14.2 Controls (header/toolbar)
- **Connect / Disconnect** with live state (Disconnected / Connecting / Connected / Error).
- **Mode indicator:** ACTIVE (poller) or PASSIVE (sniffer), clearly labeled.
- **Pause / Resume** capture (freeze the list without disconnecting).
- **Clear** log.
- **Filters:** by slave address, by function family (reads/writes/exceptions), by validity (hide CRC-fail noise), and a text filter on point name. Filters are labeled controls, not color swatches.
- **Capture health:** small readout showing frames/sec and CRC-fail/min, so the user can tell if the bus is saturating the framer (Section 7.4).
- **Auto-scroll toggle** (follow newest vs hold position).

### 14.3 Behavior
- New frames append at the bottom; auto-scroll follows unless the user scrolls up (then hold and show a "jump to latest" affordance).
- Tapping a row opens the detail screen (Section 15).
- Keep the list virtualized/performant; a busy bus can produce many frames per second. Cap in-memory history (e.g. last 5,000 frames) with older ones written to the session log file (Section 17).

Acceptance: with the adapter connected in Mode A polling register 36868, a steady stream of TX/RX row pairs appears, each row shows S8, the function tag, `SETPOINT1 = 28.0 F` on the response, `OK`, and a timestamp; direction is legible in grayscale.

---

## 15. UI: frame detail (tap-to-expand)

The heart of the "click it and read it perfectly" requirement. Tapping any log row opens a full, scrollable, labeled breakdown of that one frame. Every field spelled out, no hex-reading required by the user.

Layout (labeled rows, generous spacing, IBM Plex Mono for raw values, IBM Plex Sans for labels):

**Header**
- Direction: `Transmit (TX)` / `Receive (RX)` / `Echo`.
- Timestamp: full `YYYY-MM-DD HH:MM:SS.mmm`.
- Validity: `CRC OK` or `CRC FAILED` (with the computed vs received CRC shown), or `Exception response`.

**Protocol**
- Slave address: `8`.
- Function: `Read Holding Registers (FC 3)` or `Write Single Register (FC 6)` etc, with a `READ` / `WRITE` family badge.
- If exception: `Exception: Illegal Data Address (0x02)` with the plain-English meaning from Section 13.
- Direction of data: for a read, "Master is requesting values" (request) or "Slave is returning values" (response). For a write, "Master is setting values." State it in words.

**Addressing**
- Start register: `40481` (literal Modbus address).
- Quantity: `8 registers` (for multi reads/writes).
- Register range: `40481 - 40488`.

**Decoded points** (the key part)
A table, one row per register involved:
| Register | Point name | Raw | Decoded | Units | Notes |
|---|---|---|---|---|---|
| 36868 | SETPOINT1 | 280 (0x0118) | 28.0 | F | Case Temp Setpoint 1 |
| 40481 | CONTROLTEMP | 32767 (0x7FFF) | --- no sensor | | open input |
| 8195 | SH1_HI_ALM | 0 | OFF | | Superheat 1 High Alarm |

- Show raw as both decimal and hex.
- Show the decoded value with the scaling applied and units.
- For sentinels, show `--- no sensor` and a note.
- For a write frame, show the value(s) being written and the point being set (e.g. "Writing SETPOINT1 -> 28.0 F"), so the user sees exactly what is being changed on the controller.
- If a register is not in the profile, show `unknown@<addr>` and the raw value, so nothing is hidden.

**Raw frame**
- Full hex, space-separated, mono, e.g. `08 03 02 01 18 D4 5A`.
- A byte-by-byte annotation (expandable): label each byte or field group (`08` = slave, `03` = function, `02` = byte count, `01 18` = register value, `D4 5A` = CRC). This teaches the frame structure and lets the user verify by eye.

**Actions**
- Copy raw hex.
- Copy decoded summary as text.
- "Explain this frame" expander that renders a plain sentence: e.g. "Slave 8 returned 1 holding register starting at 36868. SETPOINT1 = 28.0 F. CRC valid."

Acceptance: tapping a response frame for register 36868 shows every field above with `SETPOINT1`, `280 (0x0118)`, `28.0`, `F`, the byte annotation, and a plain-English explanation. Tapping an exception frame shows `Illegal Data Address (0x02)` with its meaning.

---

## 16. UI: serial and capture settings

A settings screen with:
- Baud (default 9600; options include 19200 for store buses).
- Parity (None default / Even / Odd).
- Stop bits (1 default / 2).
- Data bits shown as fixed 8 with the note from Section 5.
- Capture mode (Active poller / Passive sniffer), with the passive-mode explanation and the "never transmits" assurance.
- For Active mode: a **poll list editor** (rows of slave / function / start register / count / poll interval). Support entering registers as literal addresses. Provide a quick-add from the CoreLink profile: pick a point by name and it fills slave/function/register/count.
- Framing tuning (advanced, collapsed): inter-frame gap floor in ms (default 3), toggle CRC-walk fallback, toggle hide-echo, toggle show-malformed.
- Profile selector: which decode profile is loaded (default the bundled 5270551), with the description-file version shown, so the user knows the map matches the controller's app version.

Acceptance: user can switch to 19200, set a poll list, and quick-add SETPOINT1 by name; the poll list drives Mode A reads.

---

## 17. Persistence and export

- Every captured frame is appended to a rolling session log (in app storage) as structured records, so history beyond the in-memory cap is not lost.
- **Export to CSV:** columns = timestamp, direction, slave, function, function_name, is_request, exception, start_address, quantity, register, point_name, raw_value, decoded, units, crc_ok, raw_hex. One row per decoded point (so a multi-register response expands to several rows), which makes the CSV analyzable in a spreadsheet.
- **Export raw hex log** (one frame per line with timestamp) for replay/debugging.
- Share via the Android share sheet.

Acceptance: a capture session exports a CSV that opens cleanly and shows SETPOINT1 = 28.0 F as a row.

---

## 18. Safety and write guardrails

- **Passive mode has no transmit code path at all.** The write functions are not merely hidden; they are unreachable in that mode.
- In Active mode, **reads are default and writes are off.** Enabling writes requires an explicit toggle with a one-time warning: writes to a live controller can change setpoints or force outputs (defrost, fans, valves, solenoids). On a running rack an unintended write is dangerous.
- Any write action shows a confirmation dialog stating exactly what will be written: target slave, register, point name, and decoded value ("This will set SETPOINT1 to 28.0 F on slave 8. Continue?").
- Never auto-repeat a write. Writes are single, explicit actions.
- The freeform "type any frame" capability (if included at all) must parse the function code and, if it is a write (FC5/FC6/FC15/FC16/FC22), route it through the same confirmation. Do not let a mistyped entry silently transmit a write. (This mirrors a real hazard: a console that misreads input as a write can toggle a coil.)

Acceptance: attempting a write requires enabling writes and confirming a dialog that names the point and value; passive mode offers no write control.

---

## 19. Visual design

- Typeface: **IBM Plex Mono** for all hex, addresses, register numbers, and values; **IBM Plex Sans** for labels and body text. Bundle the fonts.
- **Color-vision-safe by design (required):** the owner has a color perception consideration. Red and green must never be the sole way to distinguish anything. Every status is carried by **text label + icon/shape + position**, with color only as a secondary reinforcement. Do not build a red-fail / green-ok scheme as the only signal.
  - Suggested palette that avoids red/green opposition: neutral/ink for normal, **blue** for informational, **amber** for warnings/CRC-fail, using an icon and label alongside. If a "good/bad" hue pair is wanted, prefer blue (good) vs amber (attention) rather than green vs red, and still always include the text label.
  - Direction (TX/RX) is encoded by arrow shape + label + left placement, never by color alone.
- High-contrast, readable at arm's length in a mechanical room; large enough tap targets; support dark mode (mechanical rooms are often dim, and a dark log is easier on the eyes).
- Keep the log dense but scannable; the detail view roomy and unambiguous.

Acceptance: the entire UI is fully usable in grayscale; no status depends on distinguishing red from green.

---

## 20. Build and deploy (APK)

- Build with Android Studio / Gradle: `./gradlew assembleDebug` produces a debug APK for sideloading; `assembleRelease` (with a signing config) produces a distributable APK.
- Sideload for testing: enable Developer Options / install unknown apps, transfer the APK, install.
- For wider distribution later: Play Store listing (note the USB-host requirement and the niche audience), or direct APK distribution.
- Document the exact commands and the signing setup in a README.

Acceptance: `assembleDebug` yields an installable APK that runs on a phone with USB-OTG and opens the FTDI adapter.

---

## 21. Bundled asset: the CoreLink decode profile

Ship `corelink_5270551_profile.json` (produced in the prior session; place it in `app/src/main/assets/`). It contains 256 named CoreLink registers with literal addresses, type, scale, units, range, and description, plus profile metadata (serial defaults, the 32767 sentinel, scaling rules, and the three hardware-verified reference points).

- Load it at startup (Section 10.2).
- Treat it as **profile version 5270551**. The app should show this version and warn that a controller running a different CoreLink application version may use different addresses.
- Design the profile loader to accept **multiple profiles** in future (a folder of JSON files keyed by description-file version), so new controllers or app versions can be added without code changes. This is the extensibility that makes the app valuable beyond one controller.

Note on trust: the profile's register list is transcribed from the official 5270551 variable list; three points (SETPOINT1, SH1_HI_ALM, CONTROLTEMP) are hardware-verified, and the type/scale classification for the rest is inferred from the units column. Spot-check additional points against live reads as they are encountered, and correct the JSON where needed.

---

## 22. Test plan (use the confirmed bench data)

Automated/unit tests:
1. **CRC:** `crc16Modbus(08 03 9E 21 00 01)` == 0x5F15; frame `08 03 9E 21 00 01 15 5F` validates.
2. **Framer split:** merged buffer `08 03 9E 21 00 01 15 5F 08 03 02 7F FF 04 35` splits into two CRC-valid frames.
3. **Parser exception:** `08 83 02 10 F3` -> exception, FC3, code 0x02 = Illegal Data Address.
4. **Decode temperature:** register 36868, raw 280 -> `SETPOINT1 = 28.0 F`.
5. **Decode sentinel:** register 40481, raw 32767 -> `CONTROLTEMP = --- (no sensor)`.
6. **Decode flag:** register 8195, raw 0 -> `SH1_HI_ALM = OFF`.
7. **Signed temp:** register 40464, raw 0xFF9C (65436) -> `-10.0 F` (signed handling).

On-hardware acceptance (bench CoreLink, slave 8, 9600 8N1, FTDI adapter):
8. Mode A poll of register 36868 shows a TX/RX pair with the response decoding to SETPOINT1 = 28.0 F.
9. Mode A poll of an unexposed register returns an exception row reading Illegal Data Address.
10. Tap-to-expand renders every field in Section 15 including the byte annotation and plain-English explanation.
11. Full UI is legible in grayscale (color-vision check).
12. CSV export opens in a spreadsheet with a SETPOINT1 = 28.0 F row.

---

## 23. Roadmap (post-v1)

- Multi-profile support with a small library of CoreLink app versions and other controller families (the decode engine is generic; only the profiles change).
- Passive-mode request/response pairing improvements and a bus-map view (which slave addresses are seen, poll rates per point).
- A "watch list" that pins chosen points (e.g. Discharge Air, Superheat, Control Temp) to a dashboard that updates live, reading the named values continuously in Mode A. This turns the sniffer into a portable case-monitor.
- Trial/licensing model (per prior discussion): per-session free capture window that freezes (does not wipe) on lockout, with named-point decoding as the paid differentiator, one-time unlock.
- Pressure scaling verification against a live transducer; add per-register scale overrides where a point deviates from the default.
- Optional logging to file with timestamps for long unattended captures.

---

### Appendix A: worked frame examples (for the implementer)

Read request (master -> slave), FC3, read 1 register at 40481:
```
08 03 9E 21 00 01 15 5F
08      slave 8
03      Read Holding Registers
9E 21   start address 0x9E21 = 40481
00 01   quantity = 1
15 5F   CRC (low, high)
```

Read response (slave -> master), 1 register = 280:
```
08 03 02 01 18 D4 5A
08      slave 8
03      Read Holding Registers
02      byte count = 2
01 18   value 0x0118 = 280  -> SETPOINT1 = 28.0 F
D4 5A   CRC
```
(Compute the actual CRC in code; the CRC bytes above are illustrative.)

Exception response:
```
08 83 02 <crc>
08      slave 8
83      0x03 with high bit set = exception on Read Holding Registers
02      Illegal Data Address
<crc>
```

Sentinel response (no probe), register 40481:
```
08 03 02 7F FF 04 35
7F FF   = 32767 -> CONTROLTEMP = --- (no sensor)
```

### Appendix B: decode rule summary (the whole logic in brief)

```
parse frame -> (slave, function, isRequest/response, addresses, raw registers, crcOk)
if function high bit set: exception -> look up exception code name, done
for each raw register value V at register R:
    def = profile[R]  (else "unknown@R")
    if V == 32767: show "--- (no sensor)"
    elif V == 32768: show "--- (invalid)"
    elif def.scale == signed_div10_f:  Vs = signed16(V); show Vs/10 + " F"
    elif def.scale == signed_div10_psi: Vs = signed16(V); show Vs/10 + " PSI"
    elif def.type == flag: show V==1 ? "ON" : "OFF"
    elif def.type == enum: show enumLabel(def.name, V) or V
    else: show V
```
