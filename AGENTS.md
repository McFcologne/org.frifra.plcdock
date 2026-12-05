[PlcDock](README.md) › **AGENTS.md**

# PlcDock development and IntelliJ setup

This guide is for developers and coding agents working on PlcDock. It describes the code layout, the rules for changes and the configurations to create in IntelliJ IDEA. It does not authorize writing to a real PLC.

## Project layout and working rules

PlcDock is a gateway, project viewer and live monitor for Eaton/Moeller EASY PLCs (easy800 family) behind a serial TCP adapter. Spring Boot 4.2, Java 27. One instance serves several PLCs; each PLC lives below its own folder (`/<folder>/api/v1`, `/<folder>/easy.cmd`), the default PLC below `/`.

| Path | Purpose |
| --- | --- |
| `src/main/java/org/frifra/plcdock/protocol` | EASY frame protocol |
| `src/main/java/org/frifra/plcdock/transport` | Serial transports (TCP, RFC 2217) |
| `src/main/java/org/frifra/plcdock/server` | Command processor, REST (`/api/v1`), `easy.cmd`, security, settings, capture endpoint |
| `src/main/resources/static` | Web console, setup, API page (plain HTML/JS/CSS, no build step, i18n in `js/i18n.js`) |
| `docs/reference/` | `E60-FORMAT.md` (easySoft project file format), `PROTOCOL.md` (EASY serial protocol), `PROTOCOL_VALIDATION.md` (evidence) |
| `examples/e60/` | Synthetic example projects and generator |
| `tools/` | `e60dump.py` (dump an E60 file), `wire-proxy.cjs` (capture proxy), `plc-simulator.cjs`, `analyze-capture.cjs`, `dll-harness.py` |
| `Dockerfile`, `compose.yaml`, `compose.synology.yaml`, `.env.example` | Container operation |
| `scripts/image.sh` | Builds the image for amd64/arm64 and saves it as a file (`target/plcdock-<version>-<arch>.tar`) |
| `scripts/version.sh` | Version from the Git tag (`0.1.0`, `0.1.0-3-g503ce5c` three commits later, `-dirty` with uncommitted changes); the pom takes it as `-Drevision`, the image build and the footer show it |
| `docs/development/` | `RELEASING.md` (releases, Docker registries (ghcr.io, Docker Hub), secrets and the repository settings the workflows rely on) and `TESTPLAN-LIVE-CAPTURE.md` (live capture test plan) |
| `SECURITY.md`, `CONTRIBUTING.md`, `THIRD_PARTY_NOTICES.md`, `TRADEMARKS.md` | Policies and notices |

Keep project documentation and code comments in English. Chat with the maintainer is in German. Never commit credentials, `.env`, settings or log files, runtime data or private project files. Do not print credentials in logs or terminal output. Preserve existing user changes.

### Rules for changes

- `easy.cmd` is historic and stays. New features go to `/api/v1`; both call the same `CommandProcessor`.
- Extend existing functions instead of adding parallel ones.
- Never write to a real PLC without the explicit release of the person who owns it. Reading is fine. Build and test configurations must compile or test only.
- Test against a dummy adapter (the built-in mock of the capture endpoint or `tools/plc-simulator.cjs`) before using real hardware. Simulated logs are not evidence of real device behaviour; label assumptions as such.
- Settings live in one JSON file (`plcdock-settings.json`), sections `adapters`, `security`, `markers`, `markerDevices`. Marker names are keyed `netId.object.index` (marker M1 of NET-ID 1 = `1.4.1`); object 4 = markers.
- Every UI string goes through `t()` and has a German entry in `js/i18n.js`. Never use gendered German forms.
- The PDF of the manual is made by `scripts/manual-pdf.sh` (pandoc 3 and Chromium with Paged.js, design in `docs/manual/style-html`) and linked in the footer. The Docker build makes the manual itself, like VibeDock: the pictures are taken again from the built jar with `scripts/docs.sh` (run configuration *PlcDock documentation update*; demo server, simulated PLCs, `examples/e60`), the text is `docs/manual/MANUAL.md` of the working tree (the `git` build context only gives the commit for the PDF footer). The documentation task reads its version from `scripts/version.sh`, prints it before generating pictures and omits only the volatile commit distance and hash. `scripts/manual.sh` (run configuration *PlcDock manual (PDF only)*) builds only the manual into `target/manual/`; `MANUAL=skip` leaves the manual out of the image; `DOCS_PDF=… scripts/docs.sh` makes it locally. Never take pictures of real data.
- The layout of the PDF manual (`docs/manual/style-html`: `manual.css`, `template.html`, `manual.lua`, and the fonts in
  `third-party/fonts`) is shared with VibeDock (`org.frifra.vibedock/docs/manual/style-html/`): page geometry, fonts,
  header and footer, headings, figure frames and the table of contents are the same in both. Only `theme.css` (colours),
  `manual.yaml` and `cover-art.html` differ. A change to the shared files belongs in the other repository as well. New
  fonts must be open source and are listed in `third-party/fonts/README.md`; the license inventory picks them up.
- The look of the application (`src/main/resources/static/css/`, fonts in `static/fonts`) follows the same design language as
  VibeDock (`org.frifra.vibedock/vibedock-server/src/main/resources/static/app.css`): fonts, dark header band with the
  accent-to-highlight line, cards, status lamps, buttons, tabs. Only the accent colours and the product icon differ
  (PlcDock: blue and amber, VibeDock: violet and lime). Cross-check in both directions: after every change to the design of
  the application, the manual's layout or the shared fonts in one project, check whether the same change is relevant for the
  other project, and make it there as well or say why not. The design language is described in `docs/DESIGN.md` (identical in both repositories).
- Structure of the repository and the README banner (`docs/banner.svg`, drawn by `docs/make-banner.py`): see "Repository structure and README" in `docs/DESIGN.md`, identical in both repositories. Documents go where that section says (formats and protocol in `docs/reference/`, releasing and test plans in `docs/development/`); the README stays short and the details belong in the manual. After a change of colors, motif, name or tagline run `python3 docs/make-banner.py` and commit the SVG; do the same in VibeDock.
- Documentation always matches the code. With every change of the implementation, reconcile the Javadoc and code comments, `docs/manual/MANUAL.md`, `docs/reference/PROTOCOL.md`, the README files, `openapi.yaml` and every other reference to the changed behaviour, and rebuild the manual. A comment or document that no longer matches the code is a defect.
- Do not document private project data (file names, device or room names) in tracked files.

### Local-only data (never commit)

`docs/e60/`, `e60/`, `local-data/`, `probe/`, `capture/`, `.idea/`, `.env`, `docker.data/` and the settings/log files are git-ignored. They hold private project files, captures, vendor files and screenshots used for the e60 analysis. Keep them out of commits and out of the docs.

### Git

- Short commit messages, one line.
- No `Co-Authored-By` lines.
- Never run a destructive pull, reset or checkout while uncommitted changes exist.
- Commit only when asked.

## Prerequisites

- IntelliJ IDEA with Java and Maven support. Enable the **Shell scripts** plugin for `scripts/image.sh`. Enable Docker support if available; otherwise use the IDE terminal for Docker Compose.
- A Java **27** JDK for local builds and debugging. Docker supplies its own Java runtime, so a host JDK is not required for Docker-only operation.
- Maven **3.6.3 or newer**, or IntelliJ's bundled Maven. The repository has no Maven wrapper.
- Docker Desktop (or any Docker with Compose and buildx), running, for the image and Compose workflows.
- Node.js for `node --check` of the frontend and for the helper tools in `tools/*.cjs`; Python 3 for `tools/e60dump.py`.
- Network access for the first Maven and Docker dependency downloads.

Terminal checks, where the corresponding tools are installed:

```sh
java -version
mvn -version
docker version
docker compose version
node --version
python3 --version
```

IntelliJ's configured JDK and Maven can differ from the terminal versions. Check both when a build fails.

## Open the project in IntelliJ

1. Use **File → Open** on the repository folder and import `pom.xml` as a Maven project if prompted.
2. Under **File → Project Structure → Project**, select a Java 27 SDK. The POM defines the Java version.
3. Under **Settings → Build, Execution, Deployment → Build Tools → Maven**, select bundled Maven or an installed compatible version, and set the importer and runner JDK to Java 27 where available.
4. Reload the Maven project and wait for dependency resolution before running builds.

Menu names vary slightly by IntelliJ version. The executable JAR is `target/plcdock-<version>.jar`.

### Run configuration: Verify PlcDock

Create **Run → Edit Configurations → + → Maven**:

| Field | Value |
| --- | --- |
| Name | `Verify PlcDock` |
| Working directory | `$PROJECT_DIR$` |
| Command line / goals | `verify` |
| JRE | Java 27 / project JDK |

Run it to compile, execute the tests and package the JAR. Terminal equivalent:

```sh
mvn verify
```

This is a setup recipe, not a supplied file. It does not start the server. Quick compile without tests: `mvn -DskipTests compile`.

### Run configuration: Debug PlcDock locally

For Java debugging, create an **Application** (or Spring Boot) configuration:

| Field | Value |
| --- | --- |
| Name | `Debug PlcDock` |
| Main class | `org.frifra.plcdock.PlcDockApplication` |
| Module / classpath | The imported Maven module |
| Working directory | `$PROJECT_DIR$` |
| JRE | Java 27 |
| VM options | `-Dplcdock.config-dir=<an empty or private directory>` (default: the working directory) |
| Before launch | Build |

Without VM option the settings file `plcdock-settings.json` is created in the working directory. Use a separate directory for an isolated debugging session. Terminal equivalent: `mvn spring-boot:run`. The server listens on port 8083; the console is at `http://localhost:8083/`. A default PLC can be given in `application-local.properties` and started with `--spring.profiles.active=local` (see the README). Stop a Docker instance using the same port before starting it.

## Start with Docker Compose

### Prepare local configuration

Create `.env` only if it does not already exist:

```sh
cp .env.example .env
```

Edit `.env` and set your own non-empty `PLCDOCK_ADMIN_PASSWORD`. Reuse an existing `.env` rather than overwriting it. The default user name is `admin`. `.env` is ignored by Git.

### Connect IntelliJ to Docker Desktop

Under **Settings → Build, Execution, Deployment → Docker**, add or select the Docker connection and confirm that it succeeds. The **Services** tool window then shows containers and logs.

If the build reports `docker-credential-desktop: executable file not found in $PATH`, the failure occurs before the Dockerfile stages run. Check Docker Desktop's CLI tool installation and whether the IDE can locate its credential helper (Docker.app and `~/.docker/bin`). Keep the credential store enabled. `scripts/image.sh` adds both directories to its `PATH`.

### Run configuration: PlcDock — Compose

Create **Run → Edit Configurations → + → Docker → Docker Compose**, or use the run action on `compose.yaml`:

| Field | Value |
| --- | --- |
| Name | `PlcDock — Compose` |
| Compose files | `$PROJECT_DIR$/compose.yaml` |
| Services | `plcdock` |
| Environment file | `$PROJECT_DIR$/.env` (Compose uses the adjacent `.env` by default) |
| Build | Enable rebuilding when the Dockerfile or the application changed |

The service and the container are both named **`plcdock`**. A direct Dockerfile configuration does not apply Compose's container name, port mapping, environment or volume. Terminal equivalent:

```sh
docker compose up -d --build
docker compose ps
docker compose logs --tail=100 plcdock
```

Default deployment:

| Setting | Value |
| --- | --- |
| Console, setup and REST API | `http://127.0.0.1:8083/` on the Docker host |
| Port mapping | `${PLCDOCK_PUBLISH_ADDRESS:-0.0.0.0}:8083:8083` (network-wide by default, plain HTTP) |
| Persistent data | Host directory `docker.data/` mounted at `/data` (override with `PLCDOCK_DATA_PATH`); the container user is UID 8083 |
| Prebuilt image | `PLCDOCK_IMAGE=plcdock:amd64` and `PLCDOCK_PULL_POLICY=missing` in `.env` run an imported image instead of building |

Do not delete `docker.data/` as routine cleanup: it holds the settings with password hashes, the history and the logs.

### If using a direct Dockerfile run configuration

Configure all of these explicitly: container name `plcdock`, `PLCDOCK_ADMIN_USER`, `PLCDOCK_ADMIN_PASSWORD`, `SERVER_ADDRESS=0.0.0.0` (already set in the image), the port mapping `8083:8083` and a bind mount of `docker.data` at `/data`. A Dockerfile `EXPOSE` declaration does not publish a host port. Changing mappings requires container recreation. Preserve any data stored only inside an existing container before replacing it.

## Build the image for another machine

`scripts/image.sh` builds for `linux/amd64` and/or `linux/arm64` and saves each image as a file:

```sh
scripts/image.sh amd64     # Intel/AMD NAS, e.g. Synology
scripts/image.sh           # both platforms
```

The files land in `target/plcdock-<version>-<arch>.tar` (`docker load -i <file>` or Synology Container Manager > Image > Import). The shared run configuration `.run/PlcDock images (amd64 + arm64).run.xml` starts the script from IntelliJ. Building the other platform runs the Maven build under emulation (Docker Desktop includes it) and takes longer. `compose.synology.yaml` is the matching project for Container Manager.

## Share configurations without sharing secrets

IntelliJ's **Store as project file** option saves credential-free configurations in `.run/*.run.xml`. Supplied is the image build configuration; the verify, debug and Compose configurations above are instructions to create them. Keep machine-specific SDK paths, Docker connection details and passwords local, and review a run configuration's XML for credentials before committing it.

## First-run checklist

1. Import the project in IntelliJ and run `Verify PlcDock`.
2. Create or reuse `.env`, set the password and start the **Compose** configuration.
3. Confirm the container name and published port with `docker compose ps`, then open `http://localhost:8083/`.
4. Sign in as the administrator and set up the PLC (adapter host, port, COM number, baud rate) on the **Setup** page.
5. Read the PLC clock first. Reading is fine; writing needs the explicit release of the PLC's owner.
6. Import an E60 project to name the markers and to see the circuit diagram.

## Common problems

| Symptom | Check |
| --- | --- |
| Container receives a random name | The Dockerfile was run directly; select Compose or set the container name in the configuration. |
| Container runs but the console is unreachable | Published host port 8083, `PLCDOCK_PUBLISH_ADDRESS`, and the correct URL. |
| Startup fails with missing password | `PLCDOCK_ADMIN_PASSWORD` in `.env` or in the run configuration's environment. |
| `No space left on device` in the container log | Docker's own disk is full, not the host: `docker system df`, then `docker builder prune -af` and `docker image prune -f`, or raise the disk image size in Docker Desktop. |
| Data directory not writable | The container user is UID 8083; the host directory needs write access for it. |
| Port already in use | Stop the conflicting development instance; only one process can own the same address and port. |
| README page shows 404 for a linked document | The image was built before the document was added; rebuild the image. |
| Image has the wrong architecture | Build with `scripts/image.sh amd64` (Intel/AMD) or `arm64` and import that file. |
| Marker names missing | Import the E60 project on the **PLC Explorer** page; names are kept per PLC in the settings file. |

## References

- [IntelliJ Docker integration](https://www.jetbrains.com/help/idea/docker.html)
- [IntelliJ Docker Compose workflow](https://www.jetbrains.com/help/idea/docker-compose.html)
- [Sharing IntelliJ run configurations](https://www.jetbrains.com/help/idea/run-debug-configuration.html)
- [README](README.md) · [E60 format notes](docs/reference/E60-FORMAT.md) · [Releasing](docs/development/RELEASING.md) · [Contributing](CONTRIBUTING.md)
