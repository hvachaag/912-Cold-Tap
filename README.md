<div align="center">

# Cold Tap

### RS485 Protocol Analyzer for Android

[![Platform](https://img.shields.io/badge/platform-Android-3ddc84?logo=android&logoColor=white)](https://developer.android.com)
[![Language](https://img.shields.io/badge/language-Kotlin-7f52ff?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![UI](https://img.shields.io/badge/UI-Jetpack%20Compose-4285f4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)
[![Min SDK](https://img.shields.io/badge/minSdk-24-blue)](https://developer.android.com/studio/releases/platforms)
[![Build](https://img.shields.io/badge/build-passing-brightgreen)](#build)
[![Tests](https://img.shields.io/badge/tests-17%20passing-success)](#testing)
[![License](https://img.shields.io/badge/license-MIT-blue)](#license)

**Plug in a USB-OTG RS485 adapter. Watch every byte decoded in real time.**  
A native Android protocol analyzer for RS485 buses — starting with Modbus RTU, with IONet and additional protocols on the roadmap.

</div>

---

## What It Does

Cold Tap turns an Android phone + a $15 USB-OTG RS485 dongle into a full RS485 protocol analyzer. Every TX and RX frame appears in a live scrolling log. Tap any frame to expand it into a fully annotated breakdown — slave address, function code, register name, decoded value with units, CRC result, and timestamp. Bring your own JSON decode profile to map raw registers to human-readable point names.

```
TX  08 03 9E 21 00 01 FB 71   →   SETPOINT1   slave=8   FC3   reg=40481   CRC ✓
RX  08 03 02 01 0C 48 6B      →   SETPOINT1 = 26.8 F            2 bytes   CRC ✓
```

---

## Features

### Live Frame Log
- Real-time TX/RX frame display with timestamps and direction indicators
- Tap any row to expand into a byte-annotated detail view
- Slave address, function code, register range, point name, decoded value, CRC pass/fail — all at a glance
- Monospace hex + human-readable decode side by side

### Two Capture Modes

| Mode | Role | Use Case |
|------|------|----------|
| **Active** | App acts as Modbus master | Bench work — direct connection to one device |
| **Passive** | Listen-only, no TX | Field work — tap a live bus without disturbing it |

Passive mode has **zero transmit code path** — it is not possible to accidentally put bytes on the wire.

### Read a Point
- Searchable, filterable list of all registers in the loaded decode profile
- Tap any point to read it live; decoded value appears inline
- Multi-select + "Read Selected" to pull an entire group in one action
- All reads are FC3 only — this screen cannot write anything

### Quick Poll Dashboard
- A configurable grid of one-tap shortcut buttons
- Each button face shows the point label + its latest decoded live value
- **Poll All** reads every shortcut in sequence
- **5-second auto-repeat** turns the grid into a live device dashboard
- Add, reorder, and delete shortcuts; list persists across restarts

### Decode Profiles
- JSON-based, loadable decode profiles map raw Modbus registers to named points
- Profile fields: `name`, `register`, `group`, `type`, `units`, `description`
- Supported decode types: `temp_f` (signed ÷10 °F), `integer`, `flag`, `enum`
- Sentinel value `32767` (`0x7FFF`) decodes as `"no sensor"` on analog points
- Bring your own profile for any Modbus RTU device

### CSV Export
- Export the current session log to a timestamped `.csv`
- Columns: timestamp, direction, raw hex, decoded point name, value, units, CRC status

### Accessibility
- **Color-vision-safe throughout.** Status is always conveyed by text label + icon/shape + position. The palette is blue (good/info) vs amber (attention) — never red vs green as the sole signal.
- Typeface target: IBM Plex Mono for hex/registers/values, IBM Plex Sans for labels (see [Fonts](#fonts))

---

## Architecture

```mermaid
graph TD
    USB[USB-OTG RS485 Adapter\nFTDI FT232 / CP210x / CH34x]
    USBMgr[usb/\nUsbSerialManager]
    Capture[capture/\nCaptureController + Framer]
    Modbus[modbus/\nCrc · Parser · Functions]
    Decode[decode/\nProfile · Engine]
    Model[model/\nParsedFrame · DecodedFrame]
    UI[ui/\nLogScreen · DetailScreen\nReadPointScreen · QuickPollScreen\nSettingsScreen]
    Export[export/\nExporter → CSV]
    Profile[(assets/\ndecode profile\n.json)]

    USB --> USBMgr
    USBMgr --> Capture
    Capture --> Modbus
    Modbus --> Model
    Profile --> Decode
    Model --> Decode
    Decode --> UI
    UI --> Export
```

### Module Breakdown

```
app/src/main/java/com/corelink/sniffer/
├── capture/
│   ├── CaptureController.kt   # raw byte read loop, mode switching
│   └── Framer.kt              # inter-frame gap detector → byte[]
├── data/
│   ├── SettingsStore.kt       # serial/capture config (SharedPreferences)
│   └── ShortcutStore.kt       # Quick Poll shortcuts (SharedPreferences + JSON)
├── decode/
│   ├── Engine.kt              # ParsedFrame + profile → DecodedFrame
│   └── Profile.kt             # load + index the JSON decode profile
├── export/
│   └── Exporter.kt            # session log → timestamped CSV
├── modbus/
│   ├── Crc.kt                 # CRC-16/Modbus (standard, verified)
│   ├── Functions.kt           # FC + exception code tables
│   └── Parser.kt              # byte[] → ParsedFrame
├── model/
│   └── Models.kt              # ParsedFrame, DecodedFrame, PollShortcut
└── ui/
    ├── components/Fields.kt   # shared Compose components
    ├── detail/DetailScreen.kt # byte-annotated frame detail
    ├── log/LogScreen.kt       # live scrolling frame log
    ├── quickpoll/             # Quick Poll dashboard
    ├── readpoint/             # Read a Point picker
    ├── settings/              # serial + capture config
    ├── theme/Theme.kt         # Material3 color scheme
    ├── Format.kt              # value display helpers
    ├── MainActivity.kt
    └── SnifferViewModel.kt    # shared state + coroutine scope
```

---

## Roadmap

| Protocol | Status | Notes |
|----------|--------|-------|
| **Modbus RTU** | ✅ Done | Active + passive modes, full decode, Quick Poll |
| **IONet** | 🔬 Research | 9-bit RS485, master/slave I/O bus — bench capture phase |
| **Additional RS485** | 📋 Planned | BACnet MS/TP, custom proprietary protocols |

### IONet
IONet is a 9-bit RS485 master/slave protocol used by Emerson site controllers to communicate with I/O expansion boards. It runs on the same physical layer as Modbus so no hardware changes are needed. The 9th address bit distinguishes address bytes from data bytes and requires FTDI MARK/SPACE parity mode or a logic analyzer with 9-bit UART decode to capture correctly.

Implementation is blocked on a completed bench capture and protocol analysis. The app architecture already separates capture from decode, so IONet will slot in as a second decoder module alongside the existing Modbus stack. IONet support will be passive listen-only by default.

---

## Hardware

### What You Need

| Item | Notes |
|------|-------|
| Android phone (API 24+) | Any phone with USB-OTG host support |
| USB-OTG adapter | Micro-B or USB-C to USB-A host cable/adapter |
| USB-to-RS485 dongle | FTDI FT232, CP2102, or CH340-based; DSDTech SH-U11C confirmed |
| RS485 wiring | Parallel tap across A/B on the existing bus + common GND |

### Passive Tap Wiring

```
RS485 Bus                      Android Phone
  ┌─────┐                      ┌──────────┐
  │ A + ├──────────────────────┤ A        │
  │ B - ├──────────────────────┤ B        │  USB-to-RS485
  │ GND ├──────────────────────┤ GND      │  dongle
  └─────┘                      └──────────┘
                                    │ USB-OTG
                               ┌────┴─────┐
                               │  Phone   │
                               └──────────┘
```

No added termination on a passive tap. Never transmit on a live bus you do not control.

---

## Build

### Requirements

- Android Studio Hedgehog or newer (or command-line tools)
- JDK 17+ (JDK bundled with Android Studio works)
- Android SDK platforms 34–36
- Gradle 8.13 (wrapper already cached, no install needed)

### Commands

```powershell
# Point JAVA_HOME at JDK 17+ (Android Studio's bundled JDK works)
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"

# Debug APK — sideload this
.\gradlew.bat :app:assembleDebug

# Run unit tests
.\gradlew.bat :app:testDebugUnitTest

# Release APK (requires signing config — see Release Signing below)
.\gradlew.bat :app:assembleRelease
```

Output: `app/build/outputs/apk/debug/app-debug.apk`

Or just open the folder in **Android Studio** and hit Run.

---

## Install / Sideload

```powershell
# Install over ADB (phone must have USB debugging enabled)
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r `
    app\build\outputs\apk\debug\app-debug.apk
```

**On the device:**
1. Settings → Developer Options → enable "Install via USB" / "Unknown sources"
2. Attach the RS485 adapter via USB-OTG
3. Android will prompt for USB permission on first connection — tap Allow and check "always allow"

---

## Release Signing

Generate a keystore (one time):

```powershell
keytool -genkey -v -keystore release.jks -keyalg RSA `
    -keysize 2048 -validity 10000 -alias coldtap
```

Add the signing config to `app/build.gradle.kts`:

```kotlin
android {
    signingConfigs {
        create("release") {
            storeFile = file("../release.jks")
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = "coldtap"
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }
    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
        }
    }
}
```

---

## Testing

17 unit tests passing. No device required.

```powershell
.\gradlew.bat :app:testDebugUnitTest
```

| Suite | Coverage |
|-------|----------|
| CRC | CRC-16/Modbus over multiple known vectors |
| Framer | Frame boundary detection, CRC-walk split |
| Parser | FC3 request/response parse, exception frames |
| Decode Engine | Temp, SH, integer, enum, flag, sentinel (32767 = no sensor) |

---

## Fonts

The design targets **IBM Plex Mono** for hex/registers/values and **IBM Plex Sans** for labels. The build ships `FontFamily.Monospace` + system sans as stand-ins.

To enable the target fonts:
1. Download IBM Plex Mono and IBM Plex Sans (SIL OFL 1.1, free)
2. Place the `.ttf` files in `app/src/main/res/font/`
3. Update `MonoFamily` and `typography` in `ui/theme/Theme.kt`

A helper script is included:

```powershell
.\scripts\get_fonts.ps1
```

---

## License

MIT License — see [LICENSE](LICENSE) for details.

---

<div align="center">

Built for field techs who want to see what's actually on the wire.

</div>
