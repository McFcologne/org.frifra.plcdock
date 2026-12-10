<p align="center">
  <img src="docs/banner.svg" width="100%" alt="PlcDock: gateway, viewer and live monitor for Eaton/Moeller EASY controllers">
</p>

<p align="center">
  A self-hosted gateway, project viewer and live monitor for Eaton/Moeller EASY controllers — talks to the PLC directly over a serial-over-TCP adapter, runs on Linux, macOS and Docker.
</p>

<p align="center">
  <b>English</b> · <a href="README.de.md">Deutsch</a>
  &nbsp;&nbsp;│&nbsp;&nbsp;
  <a href="docs/manual/MANUAL.md"><b>User manual</b></a> ·
  <a href="docs/reference/PROTOCOL.md">EASY protocol</a> ·
  <a href="docs/reference/E60-FORMAT.md">E60 file format</a> ·
  <a href="examples/e60/README.md">E60 examples</a>
  &nbsp;&nbsp;│&nbsp;&nbsp;
  <a href="SECURITY.md">Security</a> ·
  <a href="CONTRIBUTING.md">Contributing</a> ·
  <a href="LICENSE">License</a>
</p>

> **Hobby project, use at your own risk.** PlcDock is an independent project, provided "as is" without warranty of
> any kind. Writing to a PLC can start or stop machines and change what they do: test against a dummy adapter or a
> bench controller first. It is not affiliated with, endorsed by or sponsored by Eaton Corporation or Moeller. EASY,
> easySoft and easyE4 are trademarks of their owners, used here only to say which devices PlcDock is compatible with
> ([TRADEMARKS.md](TRADEMARKS.md)).

## What PlcDock does

PlcDock makes Eaton/Moeller EASY controllers reachable over the network without the vendor's Windows software. It
connects to the PLC through a serial TCP adapter such as the EXSYS EX-6030 and offers an HTTP interface in the style
of `easy.cmd`, a REST API with an OpenAPI description, a web console and a settings page. Besides operating the
controller, the console opens easySoft project files (`.e60`), draws their circuit diagrams and can show the live
state of the contacts and coils of a connected PLC. One server can operate several PLCs side by side, each under its
own path. It is built with Spring Boot 4 and Java 27 and has no vendor software at runtime.

For the local browser tests, use Java 27 as well: `PATH="$JAVA_HOME/bin:$PATH" npm test` from `e2e/` after setting `JAVA_HOME` to a Java 27 installation.

### Features

- **Direct serial communication.** No vendor software, no Windows: PlcDock speaks the EASY serial protocol itself, through RFC 2217 (COM Port mode) or a transparent raw TCP socket, with automatic detection of the mode.
- **Several PLCs, one server.** Each PLC has a name, adapter, COM number and baud rate and answers under `/name/`, for example `/cellar/` and `/attic/`.
- **`easy.cmd` and REST API.** Device identification, clock, program start/stop, lock/unlock, objects (markers also as a pulse), year and 7-day time switches and the `mc_` variants. The REST API lives under `/api/v1` with a Swagger page.
- **Web console** with live log, command history and marker view. An optional **SSH console** offers the same commands in a terminal, for all PLCs.
- **E60 project viewer.** Opens easySoft project files, lists stations and devices and draws each circuit diagram with contacts, coils, operand names and rung comments.
- **Live circuit view** *(experimental)*. Polls the connected PLC and colours the powered paths of the diagram; contacts whose state is not known are drawn dashed.
- **E60 editor and writer** *(experimental)*. Adds stations and rungs to a project and saves a new `.e60` file that easySoft opens. Not every element type is implemented yet.
- **Documented file format.** [E60-FORMAT.md](docs/reference/E60-FORMAT.md) describes the file structure; every finding comes with a synthetic example in [`examples/e60/`](examples/e60/README.md).
- **Security.** Administrator sign-in with bcrypt, CSRF protection, optional Basic Auth for the API, IP whitelist, audit log with rolling files.
- **Settings in one file.** `plcdock-settings.json` can be exported (encrypted with a password, with a checksum) and imported from the settings page.

## User manual

The [user manual](docs/manual/MANUAL.md) is the place for everything beyond the quick start: installation, the console, the PLC explorer, the editor, the settings, transparent mode, access protection, logs and the connection check, with pictures. Its PDF, the *User manual and reference*, also holds the REST API reference (generated from `openapi.yaml`) and the [EASY serial protocol](docs/reference/PROTOCOL.md). The Docker image also carries it as a PDF (footer link *Manual (PDF)*): the Docker build takes the pictures again from the built jar, the text is `MANUAL.md` of the checkout. `MANUAL=skip` leaves it out, `DOCS_PDF=target/plcdock-manual.pdf scripts/docs.sh` makes it locally.

<details>
<summary>Pictures</summary>

![Console](docs/manual/images/console.png)
![Explorer with a project](docs/manual/images/explorer-circuit.png)
![Settings](docs/manual/images/settings-plcs.png)

</details>

## Supported controllers

| Family | Status |
| --- | --- |
| EASY 500/700 | addressed through the serial interface; marker bytes not implemented |
| EASY 800/819 | clock and marker writing confirmed on real hardware; project files read and written |
| EASY 8xx variants with `mc_` addressing | tested against a dummy adapter only |

Only behaviour confirmed by a test run or public documentation is listed as supported; details in the chapter *Operation and reference* of the [user manual](docs/manual/MANUAL.md) and in [Protocol validation and evidence](docs/reference/PROTOCOL_VALIDATION.md).

## Quick start

The EXSYS EX-6030 is operated in **COM Port** mode (Telnet / RFC 2217, socket port for example 100). PlcDock sets baud rate, 8N1, no flow control, RTS active and DTR inactive itself over RFC 2217. A transparent TCP server mode (raw TCP) also works, with the serial settings made on the adapter: 9600 baud, 8 data bits, no parity, 1 stop bit, no flow control. PlcDock detects which mode is in use.

Docker (settings and logs stay in `docker.data/`):

The repository is private on GitHub; cloning requires access.

```sh
git clone git@github.com:McFcologne/org.frifra.plcdock.git
cd org.frifra.plcdock
cp .env.example .env
# Set your own PLCDOCK_ADMIN_PASSWORD in .env; keep an existing .env when updating.
docker compose up -d --build
```

Without building on the target host (e.g. a Synology with an Intel/AMD CPU): `scripts/image.sh amd64` saves the image as `target/plcdock-<version>-amd64.tar` (`arm64` for ARM; without an argument both). Load it with `docker load -i <file>` or, on a Synology, under Container Manager > Image > Import. Set `PLCDOCK_IMAGE=plcdock:amd64` and `PLCDOCK_PULL_POLICY=missing` in `.env` (without the pull policy Compose builds the image itself), then `docker compose up -d`. On a Synology, `compose.synology.yaml` is the matching project for Container Manager (data in `/volume1/docker/plcdock/data`, owned by UID 8083).

| What | Where |
| --- | --- |
| Console, settings and REST API | `http://<host>:8083/` (network-wide by default, plain HTTP; `PLCDOCK_PUBLISH_ADDRESS=127.0.0.1` in `.env` limits it to the host) |
| Capture endpoints (ports 100 to 109) | `<host>:100` for the first PLC, 101 for the next and so on (`PLCDOCK_CAPTURE_PORTS` in `.env` changes the host ports); a COM port driver or easySoft on another computer talks to a PLC through PlcDock. Idle until switched on in Settings → Developer, then with *Allow other computers* and the IP whitelist |
| Persistent data | `docker.data/` (settings with password hashes, history and logs: keep it private; excluded from Git; `PLCDOCK_DATA_PATH` in `.env` moves it) |

The console is then at `http://localhost:8083/`. Running without Docker, the folders, logs, access protection, the connection check and the status of the interoperability tests are described in the chapter *Operation and reference* of the [user manual](docs/manual/MANUAL.md).

## Repository layout

| Path | Contents |
| --- | --- |
| [`src/`](src/) | Server (Spring Boot), web console, E60 viewer, editor and writer |
| [`E60-FORMAT.md`](docs/reference/E60-FORMAT.md) | Notes on the E60 file format |
| [`examples/e60/`](examples/e60/README.md) | Synthetic example projects and generator |
| [`tools/e60dump.py`](tools/e60dump.py) | Helper to inspect an E60 file |
| [`tools/wire-proxy.cjs`](tools/wire-proxy.cjs) | Capture proxy: forwards serial-over-TCP traffic unchanged and logs both directions |
| [`Dockerfile`](Dockerfile), [`compose.yaml`](compose.yaml) | Container operation |
| [`SECURITY.md`](SECURITY.md) | How to report a vulnerability |
| [`CONTRIBUTING.md`](CONTRIBUTING.md) | Contributing and rules for contributions |
| [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md), [`TRADEMARKS.md`](TRADEMARKS.md) | Third-party components and trademarks |
| [`AGENTS.md`](AGENTS.md) | IntelliJ setup and development rules |

## Safety notes

- Writes act on the controller immediately. Run PlcDock in a protected network only and never expose it to the internet without an administrator. PlcDock itself does not encrypt its traffic: use a reverse proxy with TLS or another suitable way to encrypt the transmission.
- `plcdock-settings.json` holds password hashes: keep it private and out of Git.
- Report security problems privately as described in [SECURITY.md](SECURITY.md), not in a public issue.
- Customer project files do not belong in the repository.

## History

PlcDock continues my earlier work: a Delphi service from 2009, extended in 2024 to run several instances, and a .NET rewrite from 2026. [docs/HISTORY.md](docs/HISTORY.md) tells the story.

## License

PlcDock is licensed under the [Apache License 2.0](LICENSE); see also [NOTICE](NOTICE). Third-party components keep their own licenses, see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
# org.frifra.plcdock
