# South GA 912 Cold Tap — Feature Additions Spec

Add-on spec for the working CoreLink Modbus sniffer app. Covers three additions: the app rename, a searchable "Read a Point" picker, and a one-tap "Quick Poll" shortcut screen. Build on the existing base spec (`CoreLink_Sniffer_Build_Spec.md`) and the bundled profile (`corelink_5270551_profile.json`). Implement in the order below; the Quick Poll screen reuses the point-picker, so build the picker first.

Constraints that apply to everything in this doc:
- **Read-only.** Every feature here sends FC3 reads only. No write path on any of these screens.
- **Color-vision safe (required).** The owner has a color perception consideration. Status and values are carried by text label plus icon/shape plus position. Never use red vs green as the only signal. Color is a secondary cue at most, and must not be a red/green pair as the sole distinction.
- **Typeface:** IBM Plex Mono for registers, addresses, hex, and values; IBM Plex Sans for labels.
- **No em dashes** in any user-facing copy.

---

## 1. Rename: "South GA 912 Cold Tap"

1. In `app/src/main/res/values/strings.xml`:
```xml
<string name="app_name">South GA 912 Cold Tap</string>
```
2. In `app/src/main/AndroidManifest.xml`, ensure the application label references the string:
```xml
<application
    android:label="@string/app_name"
    ... >
```
If `android:label` is hardcoded, change it to `@string/app_name`.
3. Optional shorter launcher label: set `android:label="912 Cold Tap"` on the main `<activity>` while keeping the full name on `<application>`, so the home-screen icon is not heavily truncated. The full name still appears in Settings and the app switcher.
4. **Do not change `applicationId`** in `app/build.gradle`. Keeping the package name means rebuilds update the existing install instead of creating a second app.
5. Rebuild: `.\gradlew.bat :app:assembleDebug`.

Acceptance: launcher, app switcher, and install dialog show the new name; the rebuilt APK updates the existing install rather than installing a duplicate.

---

## 2. "Read a Point" picker screen

A searchable list of all CoreLink points from the bundled profile. Tapping a point sends a read and shows the decoded value. This is both a standalone feature and the "Add shortcut" source for Quick Poll (Section 3).

### 2.1 Data source
Load registers from `corelink_5270551_profile.json` (already loaded by the decode engine). Each row uses the profile fields: `name`, `register` (literal Modbus address), `group`, `type`, `units`, `description`.

### 2.2 List UI
- A scrollable, **searchable** list. Search matches on `name` and `description` (case-insensitive).
- **Group filter:** a labeled filter (chips or a dropdown) to narrow by `group` (e.g. Refrig, SH, Outputs-in, AlrmOuts, Defrost, System). Groups are shown as text labels or section headers, not color-coded.
- Each row shows, in text: `name`, `register` (mono), and `group`. Example: `SETPOINT1   36868   Refrig`.
- Optional: section headers by group when no filter is active, so the list reads as an organized reference.

### 2.3 Read action
- Tapping a row builds an FC3 read for that row's `register` at the **current slave address** (from settings, default 8), sends it through the existing transmit/decode path, and:
  1. Shows the decoded value inline on that row (e.g. `SETPOINT1   36868   =  28.0 F`), applying the standard decode rules (signed div10 F for temps, sentinel handling for 32767 = "no sensor", flag/enum/integer per type).
  2. Appends the TX and RX frames to the main log like any other read.
- **Multi-select + Read Selected:** allow selecting several points and reading them in sequence with a small inter-read delay, updating each row's inline value. Useful for pulling a group (for example, filter to temps, select all, read).

### 2.4 Slave address
- Show the current slave address at the top of the screen with a quick way to change it (so the same picker can target different controllers on a bus). Default 8.

Acceptance: search "discharge" filters to the discharge-air points; tapping DISCHARGETEMP1 (register 40464) sends a read and shows the decoded value (or "no sensor" if unconnected); multi-select reads several points in one action.

---

## 3. "Quick Poll" shortcut screen (one-tap reads)

A grid of user-defined shortcut buttons, each a saved read. This is the field-fast path: the points you use most as one-tap buttons that show live values on their faces, turning the screen into a mini case dashboard.

### 3.1 Shortcut model
```kotlin
data class PollShortcut(
    val id: String,
    val label: String,        // short user label, e.g. "Disch 1"
    val slaveAddress: Int,    // default from settings
    val register: Int,        // literal Modbus register from the profile
    val order: Int            // for reordering
)
```
Persist the shortcut list (Room or DataStore) so it survives app restarts.

### 3.2 Screen UI
- A grid (2 or 3 columns) or list of shortcut buttons.
- **Each button face shows:** the label, and after a read, the latest decoded value with units. Examples:
  - `Disch 1` then `34.2 F`
  - `Ctrl Temp` then `no sensor` (for the 32767 sentinel)
  - `Superheat 1` then `CRC fail` (on a bad frame)
- Status (ok / no sensor / crc fail / exception) is shown by **text**, optionally with a small icon. Not by color alone, and never red/green as the sole signal.
- **Slave address indicator** at the top, editable, applying to shortcuts that use the default (or store a per-shortcut address, see 3.1).

### 3.3 Actions
- **Tap a button:** build and send the FC3 read for that shortcut's register and slave, decode the response, update the button face, and append to the main log.
- **Poll All button:** fire every shortcut in sequence with a small inter-read delay (e.g. 100 to 200 ms), updating each face as results arrive. One tap reads the whole saved set, so the screen becomes a full case snapshot.
- **Auto-repeat toggle (optional):** a labeled on/off that re-runs Poll All (or a selected shortcut) every N seconds until turned off, so a value can be watched live (for example, watching a case pull down after defrost). Read-only only. Make the "repeating" state obvious in text (e.g. "Repeating every 5s. Tap to stop.").

### 3.4 Editing shortcuts
- **Add shortcut:** opens the Read a Point picker (Section 2). User selects a point, sets a short `label`, sets/keeps the slave address, and saves. The register and default label pre-fill from the selected profile point.
- **Reorder** (drag or up/down) and **delete** shortcuts.
- Editing persists immediately.

### 3.5 Seed defaults (first run)
On first launch, pre-populate a default CoreLink shortcut set so the screen is useful immediately, all at the current default slave address, all read-only:

| Label | Register | Point |
|---|---|---|
| Ctrl Temp | 40481 | CONTROLTEMP |
| Disch 1 | 40464 | DISCHARGETEMP1 |
| Disch 2 | 40465 | DISCHARGETEMP2 |
| Disch 3 | 40466 | DISCHARGETEMP3 |
| Return 1 | 40471 | RETURNTEMP1 |
| Return 2 | 40472 | RETURNTEMP2 |
| Return 3 | 40473 | RETURNTEMP3 |
| Coil 1 | 40458 | COILOUT1 |
| Coil 2 | 40459 | COILOUT2 |
| Coil 3 | 40460 | COILOUT3 |
| SH 1 | 40484 | SH_SECTION1 |
| SH 2 | 40485 | SH_SECTION2 |
| SH 3 | 40486 | SH_SECTION3 |
| Defrost Cnt | 49164 | DEF COUNTDOWN |
| Ctrl Status | 28201 | CTRL STATUS |
| Setpoint 1 | 36868 | SETPOINT1 |

The user can delete or reorder these and add their own.

Acceptance:
- First run shows the seeded shortcut buttons.
- Tapping "Setpoint 1" reads register 36868 and the button shows `28.0 F` (verified value on the bench controller).
- Tapping "Ctrl Temp" with no probe connected shows `no sensor`.
- Poll All updates every button face in one action.
- Adding a shortcut via the picker persists across an app restart.
- Entire screen is legible in grayscale.

---

## 4. Shared implementation notes

- All three features route reads through the **existing transmit + decode path**; do not duplicate the Modbus logic. A read produces the same `DecodedFrame` used by the log, so decoding stays consistent everywhere.
- The **decode rules are already validated:** temperatures are signed, divided by 10, in degrees F; 32767 (0x7FFF) means no sensor (show text, do not scale); flags are 0/1; enums map to labels where known. Reuse the decode engine unchanged.
- Reads use the **literal register address** from the profile directly (the profile `register` field is the true Modbus address; ignore the `console_input` field, which exists only for a third-party app's addressing quirk).
- Keep a small **inter-read delay** on any batch or repeat action so the bus and the FTDI adapter keep up cleanly.

---

## 5. Honest note on profile accuracy (carry forward)

The profile's register list is transcribed from the official 5270551 variable list. Only three points are hardware-verified so far: SETPOINT1 (36868 -> 28.0 F), SH1_HI_ALM (8195 -> OFF), CONTROLTEMP (40481 -> no sensor). The rest are inferred from the variable list's units column.

As these features get used against real cases, each sane reading validates another register (a shortcut that returns a believable discharge temp confirms that address and scale). Watch for any value that reads obviously wrong and correct the JSON. This is the last mile before the app is solid enough to hand to another technician.
