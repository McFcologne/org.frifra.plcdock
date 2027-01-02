# Changelog

## Unreleased

- E60 editor (experimental): a click on a timing relay opens its parameters. Mode, time range (S, M:S, H:M), the set values I1 and I2 and the parameter display can be changed in easy500, easy600, easy700 and easy800 devices; changing the time range converts the entered times to the new unit; changing the mode of an easy800 relay also updates its registry entry. The written records equal the ones saved by easySoft 6.30 Pro in the test series. In easy800 devices a set value can also be an operand (MB, MW, MD, T, C and the function blocks), and a click on a counter opens its operands SH, SL, SV and QV and the parameter display. In easy500, easy600 and easy700 devices a click on a counter opens its set value (0 to 9999) and the parameter display. In easy500 and easy700 devices the set value of a counter or a timing relay can also be the current value of a counter (C) or another timing relay (T); in easy600 devices operands as set values are still set in easySoft. Weekly time switches (easy500, easy600, easy700: H; easy800: HW) and yearly time switches (easy800: HY) can be edited by a click: days, on and off times or dates of the four channels and the parameter display.

## 0.9.0

- E60 editor (experimental): elements can be placed into empty and wire cells (series contacts) and removed, a contact gets a parallel contact below it, two neighbouring cells can be joined or separated with the wire tool, and rows or whole rungs can be inserted and deleted; comments move with their rows. The eraser also removes wires. A modified copy still has to be checked in easySoft. The edited example files print as expected in easySoft 6.30 Pro.
- E60 editor, function blocks: a block (timing relay, counter, text display, comparator, boolean operation) can be removed as a whole with its registry entry. Removing a timing relay or counter also removes its stored parameters; the parameters of the other block types remain. Timing relays can be placed from the palette in easy500, easy600, easy700 and easy800 devices (also two easy800 devices in a network): in all ten operating modes in easy800 devices, in the first eight in easy500 and easy700, in the first six in easy600. Counters can be placed in easy500, easy600, easy700 and easy800 devices; timing relays and counters of easy500, easy600 and easy700 can be removed with their stored parameters. Times and values are then set in easySoft; no block can be edited yet, and the other block types cannot be placed yet.
- Build and dependency updates: Spring Boot 4.2.1, Apache MINA SSHD 2.21.0, Maven 3.10.2 in the Docker build, and updated Playwright packages.

## 0.8.0

- Build and dependency updates: Alpine 3.25 for the Docker build and runtime stages, Apache MINA SSHD 2.20.1, and the Maven License Plugin 2.10.1.

## 0.7.0

- Console: the history lists every command that reaches the server, also those of the REST API, `easy.cmd` and other consoles (the log already showed them). A button above the history shows only the commands of this console; the hover text of an entry names the caller. The history keeps the last 200 commands.
- History: the unused `POST /internal/history` is removed (the console only reads and clears the history).
- SSH console replaces the Telnet window (`plcdock.telnet-port` no longer exists): `plcdock.ssh-port` turns it on, the login is that of the API access (administrator or API account, IP whitelist applies), and `ssh host` opens a command line for all PLCs. `use <plc>` or a PLC name in front of a command picks the PLC, and `ssh host cellar show server` runs a single command. See the manual, section SSH console.
- Security: `X-Console-Silent` can suppress history entries only for safe background reads, never for `easy.cmd` commands. The SSH console accepts at most 16 connections including those still at login, in addition to its limit of 8 logged-in sessions.

## 0.6.1

- Console: the history lists every command that reaches the server, also those of the REST API, `easy.cmd` and other consoles (the log already showed them). A button above the history shows only the commands of this console; the hover text of an entry names the caller. The history keeps the last 200 commands.
- History: the unused `POST /internal/history` is removed (the console only reads and clears the history).

## 0.6.0

- Macros: a macro is a stored list of steps per PLC, called with one command: `run_macro <id>` (also `list_macros`), or by REST (`/api/v1/macros`, `POST /api/v1/macros/<id>/run`); the ID is made from the name (`Gästezimmer an` becomes `gaestezimmer-an`), stays when the macro is renamed and can be changed. A step is a guard (`if`), writes (`then`: set a value or pulse), a wait or a check. A guard that does not hold ends the macro without a change, for example "switch the light on only if it is off"; a check that does not hold reports an error, for example when the output did not change. A value that cannot be read stops the macro before anything is written, and `dry` only reads and reports. Macros are kept in the settings file (section `macros`) and are part of the export. The fourth tab *Macros* edits them: steps as blocks, operands picked by their saved names, a test run that only reads, and the command and curl call of each macro.
- Console: the live log is the only output (one source for all clients), own commands are marked, the console can be maximised, and the history keeps only the commands. A hover card shows what a line does, with the PLC, device and COM port, a button to run a history entry again and one for the curl command (every command that has a REST resource). A command can be sent to another PLC by naming it first (`keller show server`).
- Settings file: the export asks which areas to include (PLCs, access, markers, E60 data, macros, monitoring, developer mode), the import replaces only the areas contained in the file, and the export no longer fails on a password hash with the `{bcrypt}` prefix. The macro editor exports and imports the same file, limited to the macros of all PLCs. An import checks macros and developer settings like the editor does, loads only what the file changed (macros alone keep the PLC connections) and the developer mode is not chosen by default.
- Connection: the first request over another PlcDock no longer fails when the COM port there opens slowly. The initialization and the identification of a device are repeated, only these reads, never a write.
- Connection: before every request the input of the adapter is emptied, so an answer that arrives late (a slow COM port at the far end, a repeated identification) is no longer taken for the answer to the next request and the values after it no longer stay one behind.
- Update: an open page reloads itself when the server was replaced by another build (the sign-in stays). It waits while a request runs, the person acted in the last 10 seconds, a dialog is open, a macro has unsaved changes or a changed field holds something, and shows a notice with a button meanwhile.

## 0.5.2

- Explorer: the display, the bit images and the value pages are no longer read while the browser tab is hidden. They continue when the tab is shown again.
- API access: behind a reverse proxy, the IP whitelist now also checks the caller's `X-Forwarded-For`/`X-Real-IP` address, not just the peer: both must be whitelisted, independently of each other. The live log shows that forwarded address once it passes, otherwise just the peer, so a direct client cannot fake either header into the log or past the whitelist.

## 0.5.1

- Connection: PlcDock asks the adapter for its RFC 2217 signature when it connects and shows the answer in the status, for example `Connected 192.168.123.100:10100 (PlcDock 0.5.1 via PlcDock 0.5.1)`. A PlcDock capture endpoint answers with its chain, so a cascade is recognised. Adapters that do not answer show nothing. The connection test reports it too.

## 0.5.0

PlcDock jumps from 0.1.0 to 0.5.0. The versions 0.2.0 to 0.4.0 were planned but never published: GitHub refuses to create the tag `v0.2.0` (a tag name that an immutable release has used cannot be used again; pushing it fails with GH013, a support ticket is open), and the following steps were built on it. Their changes are listed below under the number each step was meant to have, and all of them are part of this release.

- Capture endpoint: the setting *Allow several clients at the same time* (off by default) lets several clients use the endpoint of a PLC at once; their requests take turns on the serial line instead of a second client being refused. Another PlcDock server can use such an endpoint as its adapter (cascading), and the vendor software can run in parallel on the same port.
- Read requests that arrive within one second and ask for the same list, value or display are answered once by the PLC; a different client, local or remote, gets the same answer. Whoever asks the same again is asked fresh. A write or command drops the kept answers. `plcdock.read-cache-millis` changes the time, 0 turns it off.
- The Influx health report no longer connects to the PLC or sends a request by itself: it reports the state of the existing connection (`connected`, `idle` or the last error), so a periodic report no longer keeps the adapter occupied. The check by the API (`/api/v1/health`) and the button *Check now* still ask the PLC.
- Influx: the `plc` tag is the name given to the PLC (its folder, for example `plc1`) instead of the internal name `default`.
- Settings → Live: icon buttons in the corner of the log: copy (the lines that are shown, also over plain http) and fullscreen; the live box is taller on large screens.
- Settings → Settings file: the file and log folder paths are plain rows instead of grey dashed boxes.
- Settings → Recordings: the list is shown in columns and uses the screen height. Recordings are deleted automatically after 30 days and beyond the newest 200 (`plcdock.capture-keep-days`, `plcdock.capture-keep-files`, 0 = no limit).
- Documentation: the history of PlcDock (`docs/HISTORY.md`, and a chapter in the manual) tells how it grew out of a Delphi service from 2009 and a .NET rewrite from 2026, with a timeline and architecture picture.

## 0.4.0 (not published)

Security hardening, part of 0.5.0.

- All findings of the CodeQL code scanning are resolved. Byte values in the EASY frames are range-checked, project and log files are only read from their own directories, the 404 response of `easy.cmd` no longer repeats the folder name, and `easy.cmd` responses are sent with `nosniff`.

## 0.3.0 (not published)

Build and documentation, part of 0.5.0.

- The version is taken from the Git tag: the footer, the file names of the image files and the manual show `0.5.0` on a release and, for a build between two releases, for example `0.5.0-3-g503ce5c`.
- The Docker Hub short description fits the 100-character limit.
- The manual screenshots were regenerated from the simulated PLC demo.

## 0.2.0 (not published)

A maintenance step, part of 0.5.0: the platform is up to date, there are no functional changes for users.

- Spring Boot 4.2 (Spring Framework 7.1, Spring Security 7.2) with Jackson 3.
- Java 27 for the build, the runtime image and CI; Node 26 for the documentation tools and the license inventory.
- Dependency updates (Maven, npm, Alpine 3.24), kept current by Dependabot.

## 0.1.0

First release.

- Gateway for Eaton/Moeller EASY controllers (easy800 family) behind a serial-to-Ethernet adapter, over RFC 2217 or a raw TCP socket.
- Several PLCs on one server, each under its own path; `easy.cmd` interface, REST API under `/api/v1` with OpenAPI and Swagger page.
- Web console with live log, history, marker and object lists, and a live view of contacts and coils.
- Project viewer for easySoft `.e60` files with circuit diagrams; E60 editor (experimental): toolbar, draggable element palette, change contacts, coils and row comments.
- Capture endpoints (one port per PLC from 100 on, plus virtual mock boards) that share the adapters with COM port software, with recording and a live view.
- Administrator sign-in, optional Basic Auth for the API, IP whitelist, audit log; settings export and import (encrypted with a password, AES-256-GCM, checked on import).
- Docker image for amd64 and arm64 with the user manual as PDF.
