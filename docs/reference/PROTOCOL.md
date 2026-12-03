# EASY serial protocol

This document describes what PlcDock knows about the serial protocol of the Eaton/Moeller EASY controllers (easy500/700, easy800 and MFD-Titan). It is the reference behind the commands of the console, the REST API and `easy.cmd`. It is also a chapter of the *User manual and reference*.

## About this description

PlcDock is an independent implementation and contains no vendor source code. The protocol is partly derived from the publicly available documentation, whose statements were checked against real requests and responses. The rest was learned from captures of real traffic that the vendor software produced, from extensive training runs with many switched protocols and documented functions, and from controlled tests on real controllers. Together this gives a working understanding of the protocol, but **it still has blind spots**. Where the description below goes beyond what was observed, it says so.

Every statement carries one of these evidence levels:

| Level | Meaning |
| ---------------- | ------------------------------------------------------------------ |
| **Hardware** | Confirmed in a controlled run against a real controller. |
| **Capture** | Read from captured traffic of the vendor software on real controllers; PlcDock sends the same telegrams. |
| **Implemented** | Built from the observed frame structure and covered only by tests against the built-in simulated controller or a dummy adapter. A simulation proves that PlcDock agrees with itself, not how a real controller answers. |
| **Assumption** | Reading of observed bytes whose meaning is not confirmed. |

The evidence boundary and the handling of private captures are described in `docs/reference/PROTOCOL_VALIDATION.md` in the repository. This document contains no raw captures and no private project data.

## Transport

The controllers have a serial interface (easy800: the programming port; MFD-Titan: the MFD-CP8 or the integrated interface). PlcDock reaches it through a serial-to-TCP adapter:

| Setting | Value |
| ----------------- | ---------------------------------------------------------------------- |
| Serial parameters | 9600 baud, 8 data bits, no parity, 1 stop bit, no flow control |
| RFC 2217 (COM port mode of the adapter) | PlcDock sets the parameters itself, RTS active, DTR inactive, and checks the confirmation before the first frame |
| Raw TCP (transparent mode of the adapter) | The parameters are set on the adapter; RTS and DTR cannot be set |

PlcDock detects which of the two modes the adapter uses. The protocol is the same in both. After the port is opened PlcDock waits about 500 ms before the first request. The controller answers one request at a time; PlcDock serialises all calls of one PLC.

## Frame format

Every telegram is one frame. All multi-byte values are **little endian**.

**Request** (PlcDock to controller), `L` = 7 plus the number of data bytes (5 plus data in command mode, which has no argument field). The frame has `L + 2` bytes in total.

| Byte | Content |
| ------- | ------------------------------------------------------------------------ |
| 0 | `0x45` start of a request |
| 1 | `L`, the length without the start byte and the two check bytes |
| 2 | Bits 7 to 5: mode. Bit 4: retry flag. Bits 3 to 0: NET-ID (0 to 8) |
| 3 | Continuation count, `0` in a request |
| 4 | Command |
| 5, 6 | Argument (16 bit); absent in command mode |
| 7 ... | Data (write mode only) |
| L, L+1 | Check value, CRC-16 over bytes 1 to `L-1` |

**Response** (controller to PlcDock), `L` = 4 plus the number of data bytes.

| Byte | Content |
| ------- | ------------------------------------------------------------------------ |
| 0 | `0x65` start of a response |
| 1 | `L` |
| 2 | Status: `0` = success, other = the controller reports an error |
| 3 | Continuation count: `0` = last frame of the answer, `1` = another frame follows (see Display) |
| 4 ... | Data; on an error exactly one byte, the device error code |
| L, L+1 | Check value, CRC-16 over bytes 1 to `L-1` |

**Check value.** CRC-16 with the reflected polynomial `0xA001` (as in CRC-16/ARC), start value `0`, no final XOR, sent low byte first. *Capture, Hardware.*

**Modes** (bits 7 to 5 of byte 2):

| Mode | Name | Use |
| ----- | --------------------- | ---------------------------------------------------- |
| 0 | Read | Reads a value; the argument selects what |
| 1 | Write | Writes the data bytes behind the argument |
| 2 | Command | Command only, no argument and no data (start, stop, lock, open and close the display) |
| 4 | Display continuation | Fetches the next part of a display answer, argument `0x8000` |

Modes 3 and 5 to 7 were never seen.

**Receiving.** A response can be preceded by stray bytes from the adapter. PlcDock searches for `0x65` followed by a length from 5 to 87, skips up to 64 stray bytes, reads the rest of the frame and checks the CRC. A wrong CRC is an error. A request for which no header arrives within the response time is a timeout; the identification request of NET-ID 0 is repeated once after 500 ms with the retry flag set (`0x10` in byte 2). *Implemented.*

**Damaged requests.** The built-in simulated controller stays silent on a request with a wrong CRC. Whether a real controller does the same is an *assumption*.

## Addressing and identification

| Item | Description |
| ------------ | ------------------------------------------------------------------ |
| NET-ID 0 | The controller that is attached to the adapter directly |
| NET-ID 1 to 8 | The other stations of the easyNet; the directly attached controller forwards the telegram |
| Identification | Read, command `0x80`, argument `0`. The answer holds the 16-bit **device code**. NET-ID 0 and every NET-ID can be asked |
| Device code `0x3000` | A controller family with its own command set (section "Older family `0x3000`"); it only answers on NET-ID 0. Which product line it is, is not established here |
| Error 6 on `0x80` | The node is an older node; PlcDock treats its code as `1`. *Implemented* |
| Device code in the E60 files | The same numbers are the device codes of the device table of the easySoft project files; for example `52` is an EASY 819-AC-RC (see `docs/reference/E60-FORMAT.md`) |

PlcDock identifies the directly attached controller once and each station the first time it is addressed. The device code decides which command set is used. The code of the **node** (answer of the station itself) also changes how the marker image is read (see Markers).

## Object types

The **object number** is the number used by the REST API, `easy.cmd` and the object selection of the PLC Explorer. It is not the wire command; the next sections show the commands.

| No. | Object | No. | Object |
| --- | ------------------------------ | --- | ---------------------------------- |
| 0 | Digital inputs (I) | 10 | Marker double words (MD) |
| 1 | Digital outputs (Q) | 11 | Network receive bits (RN) |
| 2 | Expansion inputs (R) | 12 | Network send bits (SN) |
| 3 | Expansion outputs (S) | 13 | Diagnostic bits (ID1 to ID16) |
| 4 | Markers (M) | 14 | Extended diagnostic bits (ID17 to ID32) |
| 5 | Cursor buttons (P) | 15 | Programmable LEDs (LE) |
| 6 | Network input image | 16 | Additional markers (N) |
| 7 | Network output image | 17 | Marker bytes (MB) |
| 8 | Analog inputs (IA) | 18 | SWD inputs (I) |
| 9 | Analog output (QA) | 19 | SWD outputs (Q) |

The names in brackets are the operand symbols that the console shows. The object numbers 6 and 7 have no symbol of their own: they are the network images, read per peer station.

## Commands: easy800 and compatible (device code other than `0x3000`)

### Reading

| Command | Argument | Answer | Level |
| ------------- | -------------------- | ------------------------------------------------ | ---------- |
| `0x80` | 0 | Device code, 2 bytes | Hardware |
| `0x1b` | 0 | Clock: hour, minute, day, month, year (2 digits), 1 byte each | Hardware |
| object number *n* (0, 1, 2, 3, 5, 8) | 0 | Process image of the type, little endian bits or words | Implemented |
| *n* = 6, 7, 9, 11, 12 | peer 1 to 8 | Image of one peer station | Implemented |
| *n* = 10 | 4 x (index - 1) | One marker double word (4 bytes) | Implemented |
| *n* = 13 | (command `0x2a`) | Diagnostic bits | Implemented |
| *n* = 14 | (command `0x13`) | Extended diagnostic bits ID17 to ID32, 2 bytes. On the MFD-Titan bit 0 is the backlight, bits 1 and 2 the lamps L1 and L2 (as easySoft shows them) | Implemented; lamps: Assumption |
| *n* = 15 | (command `0x87`) | Programmable LEDs | Implemented |
| `0x0d` | 0 | Diagnostic bits ID1 to ID16, 4 bytes | Capture |
| `4` | 0 | Marker image | Implemented |
| `4` | `0x7f` | One byte: the controller has the 16-byte marker image; error: the 12-byte one | Implemented |
| `0x0a` | see "Markers" | Marker image (12 or 16 bytes) | Hardware |
| `0x0a` | index - 1 | One marker byte (object 17) | Implemented |
| `0x0b`, `0x0c` | 0 | The 256 network bits R or S of the directly attached controller, 32 bytes | Capture |
| `0x00`, `0x01` | 1 | The 128 bits SWD input or output (16-byte controllers) | Implemented |
| `0x10` | `0x1d00` + index | Year time switch block (see "Time switches") | Capture |
| `0x10` | `0x1c00` + index | 7-day time switch block | Capture |
| `0x16` | 0 | Device information (see "Device information") | Capture |
| `0x0e` | 0 | Display (see "Display") | Capture |

Command `0x0d` is used by the vendor software for the diagnostic bits; command `0x2a`, which it also tries first, was answered with error 6 by the controller of the capture. PlcDock therefore tries `0x0d` first and falls back to `0x2a`.

### Writing

| Command | Argument | Data | Level |
| ------------- | ---------------- | ------------------------------------------------------ | ---------- |
| `0x1b` | 0 | Clock: hour, minute, day, month, year (2 digits) | Hardware |
| `4` | index - 1 | 1 byte: marker M (index 1 to 128) | Hardware |
| `10` | 4 x (index - 1) | 1 to 80 bytes: marker double words | Implemented |
| `0x87` | index - 1 | 1 byte: additional markers (index 1 to 16) | Implemented |
| `0x0a` | index - 1 | 1 to 80 bytes: marker bytes (index 1 to 512); not for old nodes | Implemented |
| `0x10` | `0x1d00` or `0x1c00` + index | `01`, channel + 2, 4 bytes word: one channel of a time switch | Capture |
| `0x25` | 0 | 8 bytes: scrambled password (see "Unlocking") | Implemented |
| `0x0f` | 0 | 1 byte: key code (see "Keys") | Capture |

Multi-part writes of more than 80 bytes are not implemented. An answer to a write carries one data byte of `0`.

### Commands without data (mode 2)

| Command | Meaning | Level |
| ------------- | ---------------------------------------------------------------- | ---------- |
| `0x01` | Start program | Implemented |
| `0x00` | Stop program | Implemented |
| `0x16` | Lock device | Implemented |
| `0x13` | Preparation: some controllers answer start or stop with error `0x85` until this command was sent (the same command is read as object 14 above) | Implemented |
| `0x0e` | Open the display | Capture |
| `0x0f` | Close the display | Capture |

When a controller answers start or stop with the device error `0x85`, PlcDock sends `0x13` (its answer is ignored), waits 200 ms and repeats the command.

### Markers

The marker memory is read as one image. Its size depends on the controller: **12 bytes (96 markers)** or **16 bytes (128 markers, with SWD)**. PlcDock finds the size by reading command `4` with argument `0x7f`: a one-byte answer means 16 bytes, an error or any other answer 12 bytes. The image is then read with command `0x0a`; the argument is `0` for older nodes (node code `1`) and otherwise `(size / 4) << 9`. Bit *k* of the image is marker *k + 1* (little endian, bit 0 of byte 0 is M1). *Hardware.*

A marker is written with command `4`, argument `index - 1` and one data byte. The value is the byte that is written: PlcDock accepts 0 to 255, the controller uses bit 0. A **pulse** (write a value, wait, write another) is made by PlcDock with two writes and a delay of its own; the controller knows nothing about it. *Hardware.*

## Older family `0x3000`

Controllers that identify as `0x3000` use other commands. They are only reachable as NET-ID 0 and have 16 markers. *Implemented; not confirmed on hardware by this project.*

| Function | Telegram |
| ------------------- | -------------------------------------------------------------------- |
| Read clock | Read `0x95`; answer 7 bytes: filler, year, month, day, filler, hour, minute |
| Write clock | Write `0x95`, data: year, month, day, hour, minute |
| Read object *n* | Read, command 0 -> `0x84`, 1 -> `0x85`, 2 -> `0x88`, 3 -> `0x89`, 4 -> `0x86` (2 bytes), 5 -> `0x8a`, 16 -> `0x87` |
| Write marker | Write `0x86` (M) or `0x87` (additional), argument index - 1, 1 byte; marker bytes `0x0a` |
| Start / stop | Command `0x84`, wait 200 ms, command `0x81` (start) or `0x80` (stop) |
| Lock | Command `0x86` |
| Unlock | Write `0x97`, 4 bytes, password of 4 decimal digits (1 to 9999) |
| 7-day time switch | Read or write `0xa1`, argument index - 1 |
| Year time switch | Read or write `0xa2`, argument index - 1 |

**Time switches of the older family.** The read answer starts with a 2-byte header; bit `0x10` of the first byte tells that the function block exists. For the 7-day switch every channel has 6 bytes from offset `2 + 6 x channel`: first day + 1, second day + 1 (`0` = not set), switch-on time as minutes since midnight (16 bit), switch-off time likewise; `0x05a0` (1440) and more means "no time". The year switch has one 32-bit word per channel from offset `2 + 4 x channel`, same layout as below. Writes send one telegram per part: the first byte is `(channel + 1) << 4` plus the part number (1 to 4 for the 7-day switch, 1 and 2 for the year switch), followed by the 2 bytes of that part.

## Time switches (easy800)

Time switches are function blocks with up to four channels (A to D). They are read and written as one block per function block, selected by the argument: `0x1c00 + n` for the 7-day switch *n* and `0x1d00 + n` for the year switch *n* (*n* = 1 to 255). *Capture.*

**Read.** The answer is a block of 24 bytes for the year switch and 25 for the 7-day switch (the latter with a trailing `0xff`). The first 8 bytes are a header that read zero on all captured controllers and is not understood. Channel *c* (A = 0 to D = 3) has a 32-bit word at offset `8 + 4 x c`. If the function block does not exist, the controller answers with the device error `0x40` or `0x41`; PlcDock reports it as "function block does not exist".

**Write.** One channel is written with mode 1, command `0x10`, the 6 data bytes `01`, *channel + 2* and the 32-bit word. A function block without a constant parameter answers with a device error from `0x42` to `0x47` (PlcDock: "function block has no constant parameter").

**Year switch word** (bit 0 is the least significant bit):

| Bits | Content |
| ---------- | ---------------------------------- |
| 0 to 4 | Switch-on day (1 to 31) |
| 5 to 8 | Switch-on month (1 to 12) |
| 9 to 15 | Switch-on year (2 digits) |
| 16 to 20 | Switch-off day |
| 21 to 24 | Switch-off month |
| 25 to 31 | Switch-off year (2 digits) |

**7-day switch word:**

| Bits | Content |
| ---------- | ---------------------------------- |
| 0 to 5 | Switch-on minute (0 to 59) |
| 6 to 10 | Switch-on hour (0 to 23) |
| 11 to 15 | First day: 0 = Sunday to 6 = Saturday |
| 16 to 21 | Switch-off minute |
| 22 to 26 | Switch-off hour |
| 27 to 31 | Second day (end of the day range) |

A value above the allowed range (the controller stores 31 or 63 for "not set") is shown by PlcDock as "not set" (REST: `null`, `easy.cmd`: `255`). On writing, `255` means "not set". A write with a time that has only an hour or only a minute is refused before it reaches the controller.

## Display

Reading the display copies what the controller shows. The sequence is the one of the vendor software. *Capture; Implemented.*

1. Command `0x0e` in command mode opens the display.
2. Read `0x0e`: the answer holds the first part. Its continuation count is `1` while another frame follows.
3. For each further frame: mode 4, command `0x0e`, argument `0x8000`.
4. Command `0x0f` in command mode closes the display. PlcDock always sends it, also after an error.

The data of the first frame starts with **12 header bytes**, then the display cells. Each cell is a 16-bit value: the low byte is the character (ASCII), the high byte is `0` or an attribute (for example `2` at the colon of the clock). PlcDock keeps the characters from 32 to 126 and shows other values as blanks; the raw cell data is also returned as hex.

Header bytes as seen on a controller with a display of 4 lines of 16 characters (the answers of two frames hold the 64 cells):

| Byte | Reading |
| ---- | ----------------------------------------------------------------- |
| 0 | Columns - 1 (15) *Assumption* |
| 6 | Rows - 1 (3) *Assumption* |
| 7 | Counts 0 to 2 from read to read; meaning not known |
| 8 | Alternates 0 and 1 with the blinking colon of the clock: blink phase *Assumption* |
| others | Constant in the capture; not understood |

Columns times rows has to match the number of characters; otherwise PlcDock does not split the text into lines. Larger displays would need more continuation frames; PlcDock follows up to 16, but only one continuation was ever observed.

## Keys

A key press is a write telegram: command `0x0f`, argument `0`, one data byte, the key code. One telegram per press. The codes are defined in `display-layouts.json`, the one file from which the server takes the codes and the console draws the keypad.

| Code | Key | Code | Key |
| ---- | ----------------- | ---- | ------------------------------------ |
| 1 | Left | 6 | OK |
| 2 | Up | 7 | DEL |
| 3 | Down | 8 | ALT |
| 4 | Right | 9 | DEL and ALT together (opens the menu) |
| 5 | ESC | 10 | `*` (MFD-Titan only) |

The codes 2, 3, 5 and 6 come from captures of the vendor software (*Capture*). The codes 1, 4 and 7 to 10 are implemented in the layout file and used by the console; no capture of them is kept in the repository (*Implemented*). The keypad layouts (easy400 to easy800, MFD-Titan) follow the display dialogs of easySoft 6.30.

A key without an open display is answered with the device error `0x31`; PlcDock therefore opens the display (`0x0e`), sends the key and closes the display (`0x0f`), unless another client keeps the display open.

## Device information

Read `0x16`, argument `0`. The data bytes: *Capture.*

| Data bytes | Content |
| ------------- | --------------------------------------------------------------- |
| 0 and 1 | Device code (for example 52 = EASY 819-AC-RC) |
| 2 to 5 | Operating system version as text, for example `1.21` |
| 6 and 7 | Build number, 16 bit (`0x0137` = 311), shown as `V1.21.311` |
| further | Not decoded; PlcDock returns them as hex |

## Unlocking

The password never travels in clear. For the easy800 command set (`0x25`) it has **6 hexadecimal digits** (1 to `0x999999`), for the older family (`0x97`) 4 decimal digits. PlcDock builds the telegram as follows. *Implemented.*

1. Draw a random 32-bit value (the nonce) and XOR it with the password value.
2. The telegram has 8 bytes (4 for the older family). For round 0 to 3, take the next group of 8 (4) bits of the XORed value; bit *i* of the group goes to bit `7 - 2 x round` of telegram byte *i*.
3. The matching bit of the nonce goes to bit `6 - 2 x round` of byte `width - 1 - i`.

A wrong password is answered with the device error `0x67` (older family: `0x10`); PlcDock then waits 5 seconds before the next call. Lock is a command without data. Neither unlocking nor locking has been confirmed on hardware by this project.

## Device errors

If the status byte of a response is not `0`, the one data byte is the device error code. Seen or handled:

| Code | Meaning | Level |
| ----------- | ------------------------------------------------------------ | ---------- |
| 2 | General refusal: command, argument or object not available on this controller; the code of the simulated controller for everything it does not model | Capture |
| 6 | Node or command not available; identification of an old node | Capture |
| `0x10` | Wrong password (older family) | Implemented |
| `0x31` | Key pressed while the display is not open | Capture |
| `0x40`, `0x41` | Function block does not exist | Capture |
| `0x42` to `0x47` | Function block has no constant parameter | Implemented |
| `0x67` | Wrong password | Implemented |
| `0x85` | Start or stop needs command `0x13` first | Implemented |

PlcDock passes the code on: the REST API answers `DEVICE_ADVERSE_RESPONSE` with `deviceError`, `easy.cmd` answers `ERROR Device adverse response` and `Device error: N`. The meaning of other codes is not known.

## What PlcDock sends for each call

| REST call | `easy.cmd` | Telegrams |
| ------------------------------------------ | ------------------------ | -------------------------------------------- |
| `GET /connection/identify` | `identify` | `0x80` |
| `GET /device/{n}/clock` | `read_clock` | `0x1b` (`0x95` older family) |
| `PUT /device/{n}/clock` | `write_clock` | write `0x1b` |
| `GET /device/{n}/objects/{o}/{i}` | `read_object_value` | one read, see "Reading" |
| `GET /device/{n}/objects/{o}/{i}/value` | `read_operand` | the image read of the type (as the scan), one operand selected |
| `GET /device/{n}/objects/{o}/scan` | (none) | the image read of the type |
| `PUT /device/{n}/objects/{o}/{i}` | `write_object_value` | write marker, double word or byte |
| `GET`/`PUT` year and 7-day time switch | `read_channel_...` / `write_channel_...` | `0x10`, per channel |
| `POST /device/{n}/start`, `/stop` | `start_program`, `stop_program` | command `1` or `0` |
| `POST /device/{n}/lock`, `/unlock` | `lock_device`, `unlock_device` | command `0x16`, write `0x25` |
| `GET /device/{n}/info` | `read_info` | `0x16` |
| `GET /device/{n}/display` | `read_display` | `0x0e`, `0x0e`, `0x0e` mode 4, `0x0f` |
| `POST /device/{n}/key` | `press_key` | `0x0e`, write `0x0f`, `0x0f` |

The prefix `mc_` of `easy.cmd` (`mc_read_clock`, ...) addresses several PLCs in one session: the first argument is a handle for a PLC folder; the telegrams are the same.

## Not covered and open questions

These parts of the communication are not documented because they were not observed or not understood:

- **Program transfer.** Reading or writing the circuit program of a controller over the serial line is not implemented. PlcDock reads and writes the `.e60` project files only (see `docs/reference/E60-FORMAT.md`), and forwards the telegrams of the vendor software unchanged in transparent mode.
- **Display details:** the header bytes other than those listed, the attribute byte of a cell, symbols and graphics (the characters of special symbols show up as blanks), and displays with more than one continuation frame.
- **Keys:** a capture of each of the keys left, right, DEL, ALT, DEL+ALT and `*` as proof of their codes.
- **Device information:** the bytes after the build number.
- **Time switch block header:** the first 8 bytes of the block. **Other function blocks** (counters, timing relays, comparators and the others) and their parameters are not read or written, only the time switches.
- **Commands the vendor software sends during its connect sequence** whose use is not known (for example `0x1f`, answered with 44 bytes, and `0x25` read as 2 bytes; the built-in simulation answers them with stand-in data), and the meaning of `0x2a`.
- **Device errors** other than those in the table above.
- **Timing:** how long a controller needs for a request and which response time is safe on a loaded easyNet. PlcDock waits for a response header with a time that you can set (waiting time).
- **MFD-Titan:** the connect sequence is reproduced from captures; the lamps L1 and L2 and the backlight (object 14) are read as easySoft does, but not yet checked on a device.
- **Behaviour on a damaged request** and the maximum frame length of a real controller.
- **Writes** other than the clock and markers have been tested only against the simulated controller.

A finding that closes one of these points is welcome: record it as described in `docs/reference/PROTOCOL_VALIDATION.md`, with the controller family, the request and the response, and without credentials or project data.
