# South GA 912 Cold Tap — IONet Protocol Addition (Research + Build Spec)

Plan for adding Emerson **IONet** support to the app, alongside the existing Modbus support. This is a **research-first** effort, not a drop-in feature. IONet is Emerson's proprietary I/O network (the RS485 bus an E2 / Einstein / REFLECS uses to talk to its 16AI, 8RO, 4AO, 8DO, and MultiFlex boards). Unlike Modbus, it is undocumented, so the decoder must be built from observed captures, then implemented as a second protocol module in the app.

This doc has two halves: a **research phase** (crack the protocol on a bench) and a **build phase** (add an IONet mode to the app once the framing and checksum are known).

Legal/positioning note: IONet is proprietary and Emerson treats it as confidential. Reverse-engineering a protocol for interoperability/diagnostics is generally permissible, but this must be **independent, clean-room work built from your own bench captures and publicly discussed protocol characteristics only.** Do NOT incorporate Emerson source code, internal description-file internals, or confidential documentation. Present any IONet support as independently reverse-engineered for read/ping diagnostics. Keep it read-focused. This keeps the project clean for open-sourcing or sale.

Global constraints carry over: read-only defaults, color-vision-safe UI (no red/green as sole signal), IBM Plex Mono for data / Plex Sans for labels, no em dashes.

---

## PART 1: What is known about IONet (starting facts)

These are the confirmed characteristics to design around. Some come from public Emerson manuals, some from experienced-tech knowledge; all must be verified against real captures before trusting.

1. **Physical layer is RS485, same as Modbus.** IONet and Modbus share the E2's RS485 ports and termination. This means the existing capture hardware and byte-read path can physically tap an IONet bus with no hardware change. Only the framing/decode differs.

2. **It is a master/slave (client/server) network.** The site controller (E2/Einstein/REFLECS) is the master; the I/O boards are slaves. Slaves never speak unprompted. Consequences:
   - A bare board on a bench with no master produces no traffic. You cannot sniff nothing.
   - To capture, you need a real master actively polling real boards (a live store bus, or a bench rig with a scavenged E2 + board).

3. **It is a 9-bit protocol (multi-drop bus / MDB).** This is the single most important technical fact. IONet uses **9 data bits**, where the 9th bit is a mark/space **address bit** that flags "this byte is an address" vs "this byte is data." Standard 8-bit UART setups (including a normal FTDI/Android serial read) cannot see the 9th bit. Two ways to read it:
   - **Logic analyzer with UART decode set to 9 data bits** (cleanest; reads the address bit natively).
   - **FTDI MARK/SPACE parity trick:** force parity to MARK or SPACE so the parity-bit position carries the 9th (address) bit, then recover it in software. The adapter's FT232RNL supports MARK/SPACE parity, so this is possible on the existing hardware, but it is fiddlier than a logic analyzer.

4. **Baud is set by dip switch on the boards, and is one of a small set** (typically 9600 or 19200 on IONet). You can read the baud straight off the board's dip switch (MultiFlex manual, PN 026-1704, network-setup figure) or on the E2's board-status screen. So the baud is knowable without measurement; no oscilloscope needed.

5. **Approximate frame structure (to verify).** Based on experienced-tech description, an IONet packet appears to contain:
   - A **repeating start sequence** (frame delimiter to lock onto)
   - A field indicating **board type** (16AI vs 8RO vs 4AO, etc.)
   - A field indicating **board generation**
   - A **header length** field
   - A **packet length** field
   - A **checksum** at the end
   This is a strong lead: a length field inside the frame means boundaries may be found structurally (not only by timing gaps like Modbus), and a repeating start sequence gives a pattern to detect. **All of this must be confirmed by capture before it is trusted.**

6. **Injecting on a live bus causes alarms.** If the app (as a fake master) pings a board on a live store IONet bus, the board will reply, but because the request did not come from the real master, the E2 logs a **comm error/alarm.** Therefore: on a live customer system, IONet support must be **passive listen-only.** Active ping is only safe on a bench rig or an isolated bus you control.

---

## PART 2: Research phase (crack the protocol)

Goal: from real captures, determine the exact framing rules, the checksum algorithm, and enough of the address/board-type encoding to (a) recognize valid frames and (b) tell which board is being addressed and whether a reply is a valid response. Register-level meaning (what each analog input value represents) is a later, optional goal; the first target is framing + checksum + addressing.

### 2.1 Bench rig
Assemble a controlled capture setup so you are not dependent on a live store and cannot trip customer alarms:
- A **master:** a scavenged/junk **E2** is preferred (newer, easier to power and program than an RMCC/REFLECS). It knows IONet and will poll boards, solving the silent-slave problem.
- A **slave:** a **MultiFlex 16AI or 8RO** board (works with both E2 and REFLECS-era controllers). Set its board-address and baud dip switches per the manual.
- The **capture tap** (see 2.2).
- The MultiFlex manual (PN 026-1704) for dip-switch baud/address settings.

With the E2 polling the board, you have a real master/slave conversation to record.

### 2.2 The 9-bit tap
The existing DSDTech **SH-U11C is RS485/RS422 only (no TTL breakout)**, so provide a clean TTL tap point for the logic analyzer:
- Add a cheap **MAX485 RS485-to-TTL module** (~$2). Wire its A/B across the IONet bus in receive mode; its TTL **RX pin** is a clean logic-level tap point.
- Add an **8-channel USB logic analyzer** (~$10, FX2-based, sigrok/PulseView). Clip it to the MAX485 TTL RX pin and GND.
- In **PulseView**, add a **UART decoder set to 9 data bits** at the board's baud (9600 or 19200). This reads the raw 9-bit stream including the address bit, natively, no tricks.

Validation step before trusting anything: **first point this exact tap at your known Modbus CoreLink** (8 data bits) and confirm PulseView decodes the Modbus frames you already understand. Proving the tap on a known protocol confirms the wiring and decoder before you switch to 9-bit IONet. This mirrors the "validate on known-good first" approach used throughout the Modbus work.

### 2.3 Capture and analysis workflow
1. **Capture raw.** Record the E2-to-board traffic in PulseView (9-bit UART). Save sessions. Do not expect the bytes to mean anything at first.
2. **Isolate single transactions.** In the E2's commissioning/diagnostics, a board scan or manual commission often triggers isolated request/response exchanges. Capturing single, repeatable transactions (rather than the continuous poll firehose) is far easier to analyze. Change one variable at a time (e.g. the board's address dip switch) and observe what changes in the bytes.
3. **Find the frame delimiter.** Look for the repeating start sequence (Part 1.5). Confirm whether frames are delimited by that sequence, by an inter-frame gap, by an internal length field, or a combination.
4. **Find the address bit pattern.** Using the 9th bit, identify which byte(s) are flagged as address. This tells you where the board address lives in the frame.
5. **Correlate board type/generation.** Capture from different board types (16AI vs 8RO) and generations and diff the frames to locate the board-type and generation fields.
6. **Crack the checksum.** This is usually the hardest and slowest step. Take known-good frames and test candidate algorithms: simple 8-bit sum, sum with carry, XOR, CRC variants (try common polynomials), two's-complement checksum, etc. A frame plus its trailing checksum byte(s) is the test vector; find the algorithm that reproduces the trailing bytes across many captured frames.
7. **(Optional, later) Correlate values to points.** Warm a probe on a 16AI input and watch which bytes change, the same "watch a value move" method used for CoreLink, to map board input to value and scaling. This is only needed if the app is to decode named point values, not just ping/verify.

### 2.4 Research deliverable
A written IONet frame spec derived entirely from your captures: framing rules, address-bit usage, board-type/generation fields, length fields, and the checksum algorithm, with example annotated frames. This becomes the basis for the build phase and the decoder module. Keep it as your own clean-room notes.

---

## PART 3: Build phase (add IONet to the app)

Only start this once Part 2 has produced a confirmed framing + checksum spec. The app architecture already separates capture from decode, so IONet slots in as a second protocol.

### 3.1 Protocol selection
- Add a **protocol selector** in settings: **Modbus RTU** (existing) or **IONet** (new). Persist it (per the persistence work in the bug-fix spec).
- Selecting IONet switches: the serial framing to 9-bit handling, the frame parser to the IONet parser, and the decode/labeling to IONet semantics.

### 3.2 9-bit serial handling
- IONet mode must read **9 data bits.** On the FT232RNL adapter, implement the **MARK/SPACE parity method** to recover the 9th (address) bit in software:
  - Configure the port for the parity-based 9th-bit scheme.
  - Reconstruct each 9-bit character (8 data + address bit) from the received byte plus parity/framing info.
- Provide a capture-health note in IONet mode indicating 9-bit mode is active.
- Keep the existing 8-bit path untouched for Modbus mode.

### 3.3 IONet frame parser (from the research spec)
Implement per the confirmed spec from Part 2. Expected responsibilities:
- Detect the **start sequence** and/or use the internal **length field** to bound frames (IONet may not need the pure timing-gap approach Modbus uses, if it has a length field).
- Validate the **checksum** (the algorithm cracked in 2.3 step 6).
- Extract: **board address** (via the 9th-bit address flag), **board type**, **board generation**, header/packet lengths, and the payload.
- Produce a parsed frame object analogous to the Modbus `DecodedFrame`, so it can flow into the same log and detail UI.

### 3.4 Decode/labeling
- At minimum (v1 IONet), the app should show, per frame: direction/type, board address, board type (16AI/8RO/etc.), a request/response indication, checksum OK/fail, timestamp, and raw hex. This alone is a genuinely useful diagnostic ("is board 5 alive and answering the E2").
- Optionally (later), decode analog/relay point values if Part 2.3 step 7 mapped them, with correct scaling.
- Reuse the existing tap-to-expand detail screen, adding IONet-specific fields (board type/generation, address-bit annotation).

### 3.5 Modes and safety (critical)
- **Passive sniffer mode on live buses only.** In IONet mode, default to and strongly steer toward **listen-only**. Watching a live E2-to-board bus is safe and is the primary field use.
- **Active ping is bench/isolated only.** If an active IONet ping is implemented at all, gate it behind a prominent warning that injecting on a live bus will cause the real master (E2) to log **comm-error alarms**, and require explicit confirmation. Make clear it is for bench/controlled use, not live stores.
- No writes to IONet devices in v1.

### 3.6 UI
- IONet log rows follow the same pro layout as the Modbus rows (from the UI overhaul spec): direction/type chip, board address (e.g. `B5` for board 5), board-type tag, summary, checksum OK/FAIL as text+icon (color-vision-safe, never red/green alone), mono timestamp.
- Detail view adds the IONet-specific fields and a byte annotation showing the start sequence, address byte (with the 9th bit noted), type/generation, length, payload, and checksum.

---

## PART 4: Kit list (research phase)

- Existing **DSDTech SH-U11C** USB-C RS485 adapter (bus interface; can also attempt 9-bit via MARK/SPACE parity in the build phase)
- **MAX485 RS485-to-TTL module** (~$2) for a clean TTL tap point
- **8-channel USB logic analyzer** (~$10, FX2/sigrok/PulseView) for native 9-bit UART capture
- Scavenged **E2** (preferred master) + a **MultiFlex 16AI or 8RO** board
- MultiFlex I/O Board manual (PN 026-1704) for dip-switch baud/address
- A laptop running PulseView (and optionally a Raspberry Pi as a dedicated long-capture logging box; Pi UARTs handle 9-bit more readily than a phone)

Approx tooling cost beyond salvaged controller/boards: about $12.

---

## PART 5: Honest sequencing and risk

- **Do the Modbus app first.** Finish the bug fixes and UI overhaul; validate more CoreLink registers on the bench (only three are hardware-confirmed so far). That app is nearly shippable and useful today.
- **IONet is a separate, larger effort.** The physical capture is free (existing tap), but cracking an undocumented 9-bit protocol, especially the checksum, is a real research slog that could stall for a while. Budget it as its own project with an open-ended timeline.
- **Biggest technical risks, in order:** (1) the checksum algorithm may be non-obvious and take time; (2) 9-bit handling in the app via MARK/SPACE parity may be finicky across the serial stack; (3) reliable framing on a busy bus. Retire risk (1) and (3) in the research phase before writing app code.
- **Keep it clean.** Build only from your own captures and publicly discussed protocol characteristics. No Emerson source, no confidential internals. This preserves the ability to open-source or sell the result and keeps you clear.

## Acceptance milestones
- Research: PulseView decodes 9-bit IONet frames from the bench E2+board; the start sequence, address bit, board-type field, and checksum algorithm are identified and documented in your own notes.
- Build: the app, in IONet passive mode, shows live E2-to-board frames with board address, board type, checksum OK/FAIL, and raw hex, in the same pro log/detail UI as Modbus.
- Safety: passive is default; any active ping is gated behind a live-bus comm-error-alarm warning; no writes.
