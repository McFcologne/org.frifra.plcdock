# Changelog

## 0.5.2

- Explorer: the display, the bit images and the value pages are no longer read while the browser tab is hidden. They continue when the tab is shown again.
- Live log: new, off-by-default option under API access to show the caller's address behind the reverse proxy (`X-Forwarded-For`, falling back to `X-Real-IP`), only trusted from a peer on the IP whitelist; otherwise only the raw peer address is shown, so a direct client cannot fake either header.
- API access: the IP whitelist now checks the one address that option resolves to (the forwarded original address once the peer is a trusted proxy, otherwise the peer itself), instead of separately demanding that every hop of X-Forwarded-For also be whitelisted; with the option off, the header is ignored for this check as well, not only for the log.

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
