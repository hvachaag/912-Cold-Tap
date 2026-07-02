# South GA 912 Cold Tap — Bug Fixes & UI Overhaul Spec

Fix-and-polish pass for the working app. The Modbus engine, decoding, and live capture already work (verified: real multi-slave FC1/FC3/FC5/FC15 traffic decoding correctly with values and timestamps). This doc is about persistence, input handling, a few crashes, and making it look like a professional debugging tool. Nothing here changes the core protocol logic.

Build the fixes in order. Each item has the symptom, the fix, and acceptance criteria.

Global constraints (unchanged from prior specs):
- **Read-only defaults.** Writes stay behind the existing confirmation gate.
- **Color-vision safe (required).** The owner has a color perception consideration. Status must be carried by text label plus icon/shape plus position. Never use red vs green as the only signal. Any color is secondary reinforcement, and must not be a red/green pair as the sole distinction.
- **Typeface:** IBM Plex Mono for all hex, register numbers, addresses, values, and timestamps; IBM Plex Sans for labels and body text.
- **No em dashes** in user-facing copy.

---

## PART A: Persistence and settings

### A1. Nothing persists on exit (highest priority)
**Symptom:** All settings, the poll list, Quick Poll shortcuts, and the slave number reset to defaults when the app is closed and reopened.

**Fix:** Add durable local persistence (DataStore Preferences or Room). Persist and restore on launch:
- Serial settings: baud, parity, stop bits, capture mode
- Framing tuning: inter-frame gap floor, CRC-walk fallback, hide echoes, show malformed
- Enable-writes toggle (default OFF every launch is acceptable for safety, but the rest must persist)
- The full poll list (all rows)
- All Quick Poll shortcuts
- The current slave number(s)
- Selected decode profile

Write changes as they happen (or on Save, see A2) and read them back in the settings/poll/quick-poll screens on load.

**Acceptance:** Set baud to 19200, add a poll row, add a shortcut, force-close the app, reopen. All three are still there.

### A2. Save Settings / verify-before-apply
**Symptom:** Settings appear to take effect silently (or not at all), with no confirmation, so the user cannot tell what is actually active.

**Fix:** Add an explicit **Save** action on the Serial & capture settings screen.
- Show a **Save settings** button (and/or a "you have unsaved changes" indicator).
- On Save: persist the values (Part A1) AND apply them to the live serial layer if connected (see B1), then show a brief confirmation (a snackbar: "Settings saved. Baud 19200, 8N1.").
- If the user leaves the screen with unsaved changes, prompt: "Save changes before leaving?" with Save / Discard.
- Show the currently-active settings somewhere visible (e.g. a summary line: "Active: 9600 8N1, Active poller") so the user always knows what is really in effect versus what is pending.

**Acceptance:** Change baud, tap Save, see a confirmation naming the new baud; the active-settings summary updates; reopening the screen shows the saved values.

---

## PART B: Serial correctness

### B1. Confirm baud actually switches on the port
**Symptom:** Selecting a different baud may not change the actual serial connection; unconfirmed but suspected.

**Fix:** Ensure changing baud (and parity/stop bits) actually calls `port.setParameters(...)` on the open port, not just updates UI state.
- If **disconnected:** store the new value; apply it when Connect is pressed.
- If **connected:** on Save (A2), re-apply parameters to the live port. If the serial library requires close/reopen to change parameters, do that cleanly (close, reopen with new params, report state transitions).
- After applying, log or display the actual active parameters read back so the user can verify. The active-settings summary (A2) is the confirmation surface.
- Add a tiny debug line (visible in the log or settings) on (re)connect: "Port opened: 19200 8N1" sourced from the real port config, not the UI selection.

**Acceptance:** Connect at 9600 to a device that answers, change to 19200 and Save, confirm the device stops answering (wrong baud) and the active-settings line reads 19200; change back to 9600, device answers again. This proves the port parameter is really changing.

---

## PART C: Poll list and register input

### C1. De-hardcode the poll list
**Symptom:** The poll list is effectively hardcoded (one fixed row) and hard to edit.

**Fix:** Make the poll list a fully dynamic, persisted list of rows (Part A1). Each row: slave, register, count, interval-ms, plus a delete control. Support adding and removing arbitrary rows via "Add poll row." No fixed/undeletable rows.

**Acceptance:** Add three rows, delete the middle one, reorder is not required but add/delete must work freely; all rows persist across restart.

### C2. Slave field cannot be cleared (always keeps one digit)
**Symptom:** In poll-list rows (and the Quick Poll slave field), the slave input always retains at least one digit, so you cannot fully clear it to type a different number cleanly. Makes swapping the slave painful.

**Fix:** Allow the numeric field to be fully emptied during editing.
- Do not coerce an empty field back to a default digit on every keystroke.
- Allow empty transient state; validate on commit (on focus-loss or Save): if empty or out of range (1-247), either revert to the last valid value or show a small inline error, but do not force a stray digit mid-edit.
- Ensure backspace can remove the final character.

**Acceptance:** Clear the slave field entirely (empty), type "42", it accepts 42; clearing and typing a new value never leaves a leftover digit.

### C3. Smart register input (number OR name -> autocomplete)
**Symptom:** Register entry is number-only and there is a separate "Quick-add point by name" box; the user wants one smart input.

**Fix:** In the poll-list register field AND the Quick Poll "Add shortcut" flow, provide a single smart input backed by the decode profile:
- If the user types **digits**, treat it as a raw Modbus register (e.g. `36868`) and accept it directly.
- If the user types **letters** (e.g. `case temp`, `discharge`, `control`), show an autocomplete/dropdown of matching points from the profile (match on `name` and `description`, case-insensitive). Selecting one fills in the register number (and can prefill a label).
- Show the resolved point name next to the register once set, so the row reads meaningfully (e.g. `40481  CONTROLTEMP`), instead of a bare number.
- If a typed number matches a known profile register, display its name automatically.
- If a typed number has no profile match, accept it anyway and show `unknown@<reg>`.

This unifies "type the number" and "type the name" into one field, which is the requested behavior.

**Acceptance:** Typing `40481` shows `CONTROLTEMP`; typing `discharge` offers the discharge points and selecting one fills `40464`; an unknown number like `59999` is accepted as `unknown@59999`.

---

## PART D: Crash fix

### D1. "Show malformed" crashes on sniff start
**Symptom:** Enabling "Show malformed" and starting capture immediately crashes the app (Android "app keeps stopping" report screen; no logcat captured). Likely a null/index error when the malformed-frame path tries to parse or decode bytes that do not form a valid frame.

**Fix:** Harden the malformed-frame path so it can never throw.
- When a buffer is flagged malformed (too short, no valid function code, failed structural parse, bad/again CRC after walk), do NOT attempt full parse or decode.
- Build a minimal display object with only: timestamp, direction (or UNKNOWN), raw hex string, and a `malformed` flag. Skip slave/function/register/value decoding entirely.
- Guard every array access in the parse/decode entry points with length checks; return a malformed result instead of indexing out of bounds.
- Wrap the per-frame handling in a try/catch at the capture-to-model boundary: on any exception, emit a malformed row with the raw bytes and a short note ("parse error"), never crash.
- Render malformed rows in the log distinctly by **text label** ("MALFORMED") plus an icon, not color alone.

**Acceptance:** Enable Show malformed, start capture on a noisy or partial stream, malformed frames appear as raw-hex rows labeled MALFORMED, and the app does not crash.

---

## PART E: UI overhaul (make it look like a pro debugging tool)

The engine works; this is fit-and-finish. Target aesthetic: dense, intentional, monospace data columns, calm neutral chrome, the feel of a real protocol analyzer. Apply the frontend design guidance for spacing and type scale.

### E1. App name clipped in the top-left
**Symptom:** On the log screen, the app title is cut off (shows a clipped "C" fragment) because the toolbar has too many actions crowding the title.

**Fix:**
- Give the log screen a clean top bar with a short title that fits: use **"912 Cold Tap"** (or an icon + "Cold Tap") as the toolbar title, not the full "South GA 912 Cold Tap," which is too long for the action-crowded bar.
- Ensure the title has room: move overflow actions (share, some toggles) into an overflow menu (three-dot) so the top bar holds only the most-used actions (search, filter, pause, connect/settings) plus the title.
- Title must never truncate to a single stray letter.

**Acceptance:** The log screen shows a legible title ("912 Cold Tap") with no clipping, and secondary actions live in an overflow menu.

### E2. Poll-list row is cramped (labels wrap, values clip)
**Symptom:** The four fields (Slave/Reg/Cnt/ms) plus delete are squeezed so labels wrap ("Slav / e") and values clip ("36ξ").

**Fix:**
- Do not force all four fields on one line at equal width. Options: (a) give Reg more width than Slave/Cnt/ms, since register numbers are longer; (b) use a two-line row (Slave + Reg on top, Cnt + ms + delete below) on narrow screens; or (c) a compact card per poll row with labeled fields stacked cleanly.
- Labels must not wrap. Use short labels that fit ("Slave", "Reg", "Cnt", "ms") at a font size that fits the column, or place labels above fields with enough width.
- Register field shows the resolved name under/next to it (from C3), e.g. `40481` with `CONTROLTEMP` beneath in smaller text.

**Acceptance:** No label wraps, no value clips, and each poll row clearly shows slave, register (+name), count, interval, and delete.

### E3. Quick Poll cards: text wrapping and slave-badge collision
**Symptom:** Card titles wrap mid-word and collide with the slave badge ("AMBIENT TEMP" with "S2 / 8" stacked, "CONTROLTEMP" breaking oddly, superscript-looking S28 badges).

**Fix:**
- Put the slave badge on its own line or corner, not superscripted into the title. E.g. title on top (single line, ellipsized if long), a small "Slave 8" chip below or in the top-right corner as a proper chip (not superscript text).
- Allow the point name to ellipsize cleanly (`DISCHARGETE...`) rather than wrap into the badge.
- Card layout: Name (bold, one line, ellipsized) / value line (large: "28.0 F" or "no sensor" or "not read") / register in small mono ("reg 40481") / slave chip. Consistent across all cards.
- Value status by text ("not read", "no sensor", "CRC fail", "28.0 F"), not color alone.

**Acceptance:** Every Quick Poll card has a clean single-line (ellipsized) title, a distinct slave chip that does not collide with the title, a clear value line, and the register in mono. Cards look uniform.

### E4. Log rows: fix the "? " chip and make it read as pro
**Symptom:** Every log row begins with a "· ?" chip that reads as unfinished/placeholder. The rows are functional but look rough.

**Fix:** Redesign the log row to a clean, dense, monospace-aligned layout. Suggested columns, left to right:
1. **Direction indicator:** a small labeled chip with shape, `TX ▶` / `RX ◀` / `ECHO` / `MALFORMED`. Replace the "· ?" with a real direction/type indicator. If direction is genuinely unknown (passive mode, unpaired), show a neutral `? ` with a tooltip "direction unknown," but style it as intentional (muted chip), not a broken glyph. Prefer resolving direction where possible.
2. **Slave:** `S8` in mono.
3. **Function:** `READ FC3` / `WRITE FC5` with a READ/WRITE family tag. Keep the current text style; it reads well.
4. **Summary:** the decoded summary (`SETPOINT1 = 28.0 F`, `read 4 @264`, `write @27...`). Prefer showing the point name when known over a bare address.
5. **Validity:** `OK` / `CRC FAIL` / `EXC` as a text label with an icon. The current light-blue `OK` pill is fine as long as failure states use a different, color-vision-safe treatment with distinct text+icon (e.g. amber `CRC FAIL` with a warning icon, never green/red).
6. **Timestamp:** `HH:MM:SS.mmm` in mono, right-aligned.

Row polish:
- Consistent row height, subtle divider or alternating row tint (very light) for scanability.
- Monospace alignment so columns line up down the list (this alone makes it feel like a real analyzer).
- Tapping a row still opens the full detail view.

**Acceptance:** Log rows show a real direction/type chip (no stray "? "), aligned monospace columns, clear READ/WRITE and OK/FAIL text labels, and read as a professional protocol log. Grayscale-legible.

### E5. Empty state (before connect)
**Symptom:** Before connecting, the log screen is mostly blank white space with just the buttons and a "0 f/s ... 0 rows" line, which looks unfinished.

**Fix:** Add a friendly, useful empty state in the log area when there are no rows:
- A centered, muted message: "Not connected. Tap Connect to start capturing." or when connected but idle: "Waiting for traffic..."
- Optionally a one-line hint of the active settings ("Active poller, 9600 8N1, slave 8").
- Keep the capture-health line (f/s, crc-fail/min, rows) but style it as a compact status strip, not floating text.

**Acceptance:** Before connecting, the log area shows a clear empty-state message instead of blank space; after connecting with no traffic, it shows a waiting message.

### E6. General visual pass
- Apply consistent spacing and a clear type scale (frontend-design guidance). Section cards (Serial, Capture mode, Poll list, etc.) already look decent; keep that card structure, tighten internal padding.
- Use IBM Plex Sans for labels/headers and IBM Plex Mono for all data (hex, registers, values, timestamps).
- Ensure dark mode is clean (mechanical rooms are dim); verify contrast in both light and dark.
- Selected/active chips (baud, parity, mode) already use a filled state; make sure the selected state is obvious by more than color (e.g. filled + checkmark or bolder border), for color-vision safety.

**Acceptance:** The app reads as a deliberate, professional tool: aligned data, consistent spacing, legible in light and dark and grayscale, with no clipped or placeholder-looking elements.

---

## Suggested build order
1. A1 persistence (unblocks everything; test by restarting).
2. C2 slave-clear + C1 dynamic poll list (input correctness).
3. C3 smart register input (used by poll list and Quick Poll).
4. B1 baud-apply + A2 Save/verify (serial correctness + confidence).
5. D1 malformed crash fix (stability).
6. E1-E6 UI overhaul (polish, once behavior is solid).

## Regression check (use known bench values)
- Reading register 36868 still decodes to SETPOINT1 = 28.0 F.
- Register 40481 with no probe still shows CONTROLTEMP = no sensor (32767 sentinel).
- Register 8195 still reads SH1_HI_ALM = OFF.
- Live capture still shows correct multi-slave FC1/FC3/FC5/FC15 rows.
- After all changes, settings and poll list survive a force-close.
