# PlcDock user manual

PlcDock is a gateway, project viewer and live monitor for Eaton/Moeller EASY controllers (easy400 to easy800 and MFD-Titan) behind a serial-to-Ethernet adapter. This manual walks through the window, the views and the settings. Except for those in the [History](#history) chapter, all pictures show a demo server with four simulated PLCs (easy800, MFD-Titan, easy700 and easy400) and a synthetic example project; they are made again by `scripts/docs.sh` from the sources of each version. The simulated PLCs and their texts are invented; they show the layouts, not a real installation.

## Disclaimer

**Use at your own risk.** PlcDock is free open-source software (Apache License 2.0), provided "as is", without warranty of any kind, express or implied, including fitness for a particular purpose. To the fullest extent permitted by applicable law, the authors and contributors are not liable for any damage arising from installing, operating or being unable to operate PlcDock, in particular:

- **Writing to a PLC.** Writes reach the real controller. They can switch outputs, start or stop machines and change markers, the clock and the behaviour of the program, and a wrong write can cause damage or injury. This applies to everything PlcDock sends itself (keys, markers, the clock, calls of the REST API and of `easy.cmd`) and to the commands of third-party programs that it passes on unchanged, such as the original easySoft or programs that use the vendor DLL in forwarding mode. PlcDock is made to control real PLCs, for example the lights at home. Try a new command on the mock or on a bench controller first, use it on a production plant only if you are sure what you are doing, and only write to a PLC that you may operate.
- **Device behaviour.** The protocol was worked out from recordings of the real traffic of the vendor software, from extensive tests with many logged protocol runs and from the available documentation, to understand how the devices answer. That understanding is still incomplete and has blind spots. Devices and firmware versions can behave differently, and values shown may be wrong, delayed or missing. Not every device type was tested on real hardware; the pictures of this manual come from simulated PLCs. PlcDock is not a safety function and must not be used for safety-relevant or emergency functions.
- **Security.** No software is free of errors, and PlcDock cannot be guaranteed free of security vulnerabilities. The administration and the API use plain HTTP unless you put HTTPS in front of them, and whoever may reach them with valid credentials can write to the connected PLCs. The settings file holds password hashes, and the data directory the history and the logs; keep both private. Protecting the host, the network and the data directory is your responsibility, and PlcDock should not be exposed to the internet.
- **Third-party software and services** included in or used by PlcDock are subject to their own licenses and terms.

PlcDock is an independent, unofficial hobby project. It is not affiliated with, endorsed or sponsored by Eaton Corporation or Moeller. EASY, easySoft and MFD-Titan are trademarks of their owners, used here only to say which devices PlcDock works with. The full warranty disclaimer and limitation of liability are in the MIT License (see [License](#license)).

## About this manual

PlcDock is a gateway, project viewer and live monitor for Eaton/Moeller EASY controllers (easy400 to easy800 and MFD-Titan) behind a serial-to-Ethernet adapter. The **server** talks to the controllers over the adapter, serves the web console, the PLC Explorer and the E60 editor, and offers the REST API and the historic `easy.cmd` interface to other programs.

This manual walks through the installation, every page of the application, operation and configuration details, the REST API, the EASY serial protocol and the easySoft project file format. All pictures show a demo server with four simulated PLCs (easy800, MFD-Titan, easy700 and easy400) and a synthetic example project; they are made by a script and can be made again after every change (see [Regenerating this manual](#regenerating-this-manual)). The simulated PLCs and their texts are invented; they show the layouts, not a real installation.

| Address | What |
| --- | --- |
| `http://<host>:8083/` | Console, PLC Explorer, E60 editor, settings and API page (sign-in required once an administrator exists) |
| `http://<host>:8083/<folder>/` | The same for the PLC with that folder name; the default PLC has no folder |
| `<host>:100` to `109` | Capture endpoints for COM port software on another computer, one port per PLC; idle until switched on under Settings → Developer |

The administrator user and password are set in `.env` (`PLCDOCK_ADMIN_USER`, `PLCDOCK_ADMIN_PASSWORD`).

## History

PlcDock continues my earlier work with the same controllers. This chapter tells how it came about, because the older versions are the reason for several things in PlcDock that you will meet in this manual: the `easy.cmd` interface, the console commands and the idea of one folder per controller.

![One idea, four generations](images/history-timeline.svg)

**2005 and 2009: the controller and the Delphi service.** The controller has been in operation since I installed it in 2005, and the software for it probably started then. The oldest version I have found so far is from July 2009 (last changes October 2010); I am still looking for older backups. It is a Delphi program, written as a Windows service with helper programs: a console process that was the only one to use the vendor's EASY_COM library and the serial line, an HTTP task and a Telnet task that handed their commands to it through named pipes, and a small settings program. It already offered `easy.cmd` and the Telnet console. The whole command structure (server tasks, commands such as `show configuration`, `tell`, `load` and `quit`) follows the IBM Domino server, which I knew well as a Principal Certified Lotus Professional in administration and in development. The commands are still the same in PlcDock.

![The settings program of the Delphi version. A reconstruction, not a screenshot: layout, captions and values come from the form file, the original skin is not reproduced and the values are examples.](images/history-delphi-settings.png){width=52%}

![A Telnet session with the Delphi version. A reconstruction, not a recording: the texts come from the string resources of the program, the values are examples.](images/history-delphi-telnet.png){width=72%}

**2010 to 2024: years of operation.** After October 2010 the program stayed as it was until 2024. I kept it running through every Windows Server update.

**2024: several instances.** I extended the Delphi version, still in Delphi 7, so that several instances could be installed side by side. Several controllers that were not networked with each other hung on different COM ports and had to be addressed separately, so each needed its own service with its own COM port and its own HTTP port.

**April 2026: .NET.** The Delphi version had become harder and harder to maintain, and its compatibility could not be guaranteed for much longer, so I used the opportunity to port it quickly with the help of AI to C# on .NET 8 (EasyComServer 2.0.0 of 7 April 2026). It put the idea into one service with several instance blocks, each with its own HTTP and Telnet port and its own COM port, and added the REST API under `/api/v1`, a web console and an installer.

![The web console of the .NET version, rendered from its original files against a simulated server.](images/history-dotnet-console.png)

**Today: PlcDock.** Both earlier versions depended on the vendor library, a Windows machine and the single connection that the serial adapter accepts. PlcDock replaces them: one instance serves several controllers, each below its own folder, it speaks the EASY serial protocol itself, runs on Linux, macOS and Docker, and its capture endpoint lets the vendor software share the adapter. That also saves a Windows license, and since Docker runs anyway, it is the obvious solution. PlcDock servers can be cascaded, and the vendor software can run in parallel on the same port (see [Transparent mode](#transparent-mode-com-port-software-through-plcdock)). The cascade is also a development tool: one PlcDock runs in production, a second one on the development machine uses its capture endpoint as its adapter, and the vendor software is attached to that second instance, so protocols can be recorded on the development machine without touching the production server. The protocol work is not finished, and this is how the last details are still learned. The earlier versions made the first tests of PlcDock possible, before it could share the port.

![The three versions side by side](images/history-architecture.svg)

## Installing the server with Docker

The server runs as one Docker container. The image contains everything it needs: the server, the web console, the manual as PDF and the example projects. Nothing has to be installed next to it.

### Requirements

- A computer that runs around the clock in the same network as the serial adapter: a small Linux server, a NAS, a Raspberry Pi 4/5 (arm64) or a Mac/PC with Docker Desktop. The image exists for **amd64** and **arm64**.
- **Docker Engine with the Compose plugin 2.17 or later** (`docker compose version`), or Docker Desktop.
- A free TCP port **8083**, and the ports **100 to 109** if you use the capture endpoints.
- A serial-to-Ethernet adapter that is connected to the programming port of the controller, for example an EXSYS EX-6030 in COM Port mode (see the README).
- For building from the sources: Git, access to the repository and internet access during the build (Maven, npm). The first build takes several minutes.

Choose one of these ways:

| Way | When |
| --- | --- |
| [Build from the sources](#build-from-the-sources-docker-compose) | Default; updates with `git pull` |
| [Ready-made image from the registry](#ready-made-image-from-the-registry) | No build on the target machine |
| [Image file](#image-file-for-a-machine-without-registry-access) | The target machine reaches no registry |
| [Synology NAS](#synology-nas) | Container Manager on a Synology |

### Build from the sources (Docker Compose)

```sh
git clone git@github.com:McFcologne/org.frifra.plcdock.git
cd org.frifra.plcdock
cp .env.example .env
```

Open `.env` and set at least your own password:

```sh
PLCDOCK_ADMIN_PASSWORD=choose-a-long-password
```

Then build and start:

```sh
docker compose up -d --build
docker compose ps
```

This uses `compose.yaml` of the repository; there is nothing to edit in it, all settings come from `.env`. The console is then at `http://localhost:8083/`. Sign in as the administrator and set up the PLC under *Settings → PLCs*. Every `up` builds again; the layers are cached, so it is quick when nothing changed.

### Settings in `.env`

| Variable | Meaning |
| --- | --- |
| `PLCDOCK_ADMIN_USER` | Name of the administrator, created on the first start when none exists (default `admin`); an existing administrator is never changed |
| `PLCDOCK_ADMIN_PASSWORD` | Password of that administrator; required |
| `PLCDOCK_PUBLISH_ADDRESS` | Address the ports are published on: `0.0.0.0` (default, network-wide) or `127.0.0.1` (this host only) |
| `PLCDOCK_SSH_PORT` | Port of the [SSH console](#ssh-console); without it the console is off. Activate the matching line under `ports` in `compose.yaml` as well |
| `PLCDOCK_CAPTURE_PORTS` | Host ports of the capture endpoints (default `100-109`; ten ports, for example `200-209`) |
| `TIME_ZONE` | Time zone of the container (default `Europe/Berlin`) |
| `PLCDOCK_DATA_PATH` | Data directory on the host (default `./docker.data`) |
| `PLCDOCK_IMAGE` | A ready-made image instead of the one that is built (see below) |
| `PLCDOCK_PULL_POLICY` | `build` (default) or `missing` to use `PLCDOCK_IMAGE` as it is |
| `PLCDOCK_MANUAL` | `skip` builds the image without the manual (quicker, for local tests) |

### Network and security

- The console and the API use **plain HTTP**. Use a strong password and a trusted network, or set `PLCDOCK_PUBLISH_ADDRESS=127.0.0.1` and reach PlcDock through an SSH tunnel:

  ```sh
  ssh -L 8083:127.0.0.1:8083 your-server
  # then open http://127.0.0.1:8083/
  ```

- The SSH console is off until you set `PLCDOCK_SSH_PORT`. It always asks for the login of the API access (administrator or API account) and obeys the IP whitelist, but it can run every command, writes included: publish it only on a trusted network, and with `PLCDOCK_PUBLISH_ADDRESS=127.0.0.1` it can be reached from this host only.
- For HTTPS put a reverse proxy with TLS in front of port 8083 (on a Synology: Web Station, see [Synology NAS](#synology-nas)).
- Writes act on the controller immediately. Never expose PlcDock to the internet. Under *Settings → Access* you can enable Basic Auth for the API with its own credentials and an IP whitelist.
- The capture ports are idle until you switch them on under *Settings → Developer*; the IP whitelist of the Access tab applies to them.
- The container runs as user **8083** without any Linux capabilities and with `no-new-privileges`.

### Data directory and backup

Everything PlcDock keeps lives in the data directory, by default `docker.data/` next to `compose.yaml` (mounted as `/data` in the container):

| Path in `/data` | Content |
| --- | --- |
| `plcdock-settings.json` | The PLCs, the administrator, the API account, the IP whitelist, marker names and imported projects; passwords only as hashes |
| `plcdock-history.json` | The last 200 commands that reached the server (console, REST API, `easy.cmd`, SSH console) with the address of the caller, written a moment after a change |
| `plcdock-ssh-hostkey` | The host key of the SSH console, created at its first start; private, keep it with the directory so that SSH clients do not report a changed host |
| `logs/` | `plcdock.log`, rolled daily and at 10 MB, kept 30 days |
| `probe/` | The vendor DLL of the DLL probe, only when you use it |

The directory contains the **password hashes** and the imported project files: keep it private, never commit or publish it. The container user (UID 8083) needs write access; a directory that Docker creates for you has it. Do not delete the directory as routine cleanup.

To keep the data elsewhere, prepare a directory for user 8083 and name it in `.env`:

```sh
sudo mkdir -p /srv/plcdock
sudo chown 8083:8083 /srv/plcdock
sudo chmod 700 /srv/plcdock
echo 'PLCDOCK_DATA_PATH=/srv/plcdock' >> .env
docker compose up -d
```

**Backup:** stop the container briefly and copy the whole directory, then start it again. The settings file alone can also be exported under *Settings → Settings file*.

```sh
docker compose stop
sudo tar -czf plcdock-backup-$(date +%F).tar.gz -C docker.data .
docker compose start
```

Restore by unpacking into an empty data directory before the start. The backup contains password hashes: store it as carefully as the directory itself.

### Updating

```sh
cd org.frifra.plcdock
git pull
docker compose up -d --build
```

`.env` and the data directory stay as they are. Do not run `git pull` while you have uncommitted changes of your own in the checkout.

A console or settings page that stays open during the update notices the new version (the server names its build in every answer of the internal API) and reloads itself. The sign-in stays, because it is stored in the data directory. The page waits while a request runs, you acted in the last ten seconds, a dialog is open, a macro has unsaved changes or a changed field holds something; a notice with a button *Reload now* is shown meanwhile. Pages of a development build never reload.

### Ready-made image from the registry

The release workflow publishes the image as `ghcr.io/mcfcologne/plcdock` and, when the Docker Hub secrets are set, as `mcfcologne/plcdock` (tags `<version>` and `latest`; `amd64` and `arm64`). Use it instead of building:

```sh
echo 'PLCDOCK_IMAGE=ghcr.io/mcfcologne/plcdock:latest' >> .env
echo 'PLCDOCK_PULL_POLICY=missing' >> .env
docker compose pull
docker compose up -d
```

While the repository is private the images are not published; build from the sources or use an image file.

### Image file for a machine without registry access

`scripts/image.sh` builds the image on a computer with Docker and saves it as a file (the IntelliJ run configuration *PlcDock images (amd64 + arm64)* starts it):

```sh
scripts/image.sh amd64     # Intel/AMD NAS, e.g. Synology
scripts/image.sh arm64     # ARM servers and Apple Silicon
scripts/image.sh           # both
```

The files land in `target/plcdock-<version>-<arch>.tar`. Copy the file to the target machine and load it:

```sh
docker load -i plcdock-0.1.0-amd64.tar
echo 'PLCDOCK_IMAGE=plcdock:amd64' >> .env
echo 'PLCDOCK_PULL_POLICY=missing' >> .env
docker compose up -d
```

Building the other platform runs the Maven build under emulation (Docker Desktop includes it) and takes longer. `MANUAL=skip scripts/image.sh amd64` leaves out the manual.

### Synology NAS

`compose.synology.yaml` is the matching project for Container Manager. Import the image file (*Container Manager → Image → Import*, platform amd64 for an Intel/AMD NAS), create the folder `/volume1/docker/plcdock/data` owned by UID 8083, create a project from `compose.synology.yaml` in `/volume1/docker/plcdock` and set `PLCDOCK_ADMIN_PASSWORD`. Container Manager does not always read a `.env`; then write the password into the file on the NAS, never into Git. For HTTPS publish port 8083 through Web Station as a reverse proxy.

### Troubleshooting

| Symptom | Cause and remedy |
| --- | --- |
| `Set PLCDOCK_ADMIN_PASSWORD in .env` | Password missing in `.env` |
| The container gets a random name | The Dockerfile was run directly; use Compose |
| The console is unreachable | Published port 8083, `PLCDOCK_PUBLISH_ADDRESS` and the URL; `docker compose ps` |
| SSH login is refused | The account (administrator or API account, no other user), the IP whitelist, and whether the address was blocked for 10 minutes after 5 failed logins; the log names the reason |
| The data directory is not writable, the settings are not saved | The container user is UID 8083: `sudo chown -R 8083:8083 <directory>` |
| `port is already allocated` | Port 8083 (or 100 to 109) in use; stop the other instance or change the host side (`PLCDOCK_CAPTURE_PORTS`, or `"8084:8083"` in `compose.yaml`) |
| `No space left on device` during the build | Docker's own disk is full, not the host: `docker system df`, then `docker builder prune -af` and `docker image prune -f`, or enlarge the disk image in Docker Desktop |
| `docker-credential-desktop: executable file not found` | Docker Desktop's CLI tools are not on the `PATH` of the IDE; `scripts/image.sh` adds them |
| A linked document shows 404 on the README page | The image was built before the document was added: rebuild |
| Wrong architecture after importing an image file | Build with `scripts/image.sh amd64` (Intel/AMD) or `arm64` |
| PLC not reachable | Adapter address, port and mode under *Settings → PLCs*; read the clock first (`read_clock 0`) |
| Marker names are missing | Import the E60 project in the PLC Explorer; the names are kept per PLC in the settings |

Logs: `docker compose logs --tail=100 plcdock` for the console, `/data/logs/plcdock.log` for commands with source address and result, sign-ins and failed attempts, rejected accesses and changes of the settings. Passwords are not logged.

**Removing** PlcDock: `docker compose down` stops and removes the container; the data directory stays until you delete it yourself.

## Getting started

1. **Sign in.** PlcDock asks for the administrator account when one is configured (`PLCDOCK_ADMIN_USER` / `PLCDOCK_ADMIN_PASSWORD`, or the first-run setup under Settings). *Stay signed in* keeps the browser signed in for 30 days; the period renews while you use PlcDock.
2. **Set up the PLC.** Under *Settings → PLCs* enter the address and TCP port of the serial-to-Ethernet adapter, the COM number and the baud rate of the controller. One PlcDock serves several PLCs; each lives below its own folder (`/<folder>/api/v1`, `/<folder>/easy.cmd`), the default PLC below `/`.
3. **Read before you write.** Open the console and run `read_clock 0` (or click it in the left column). Reading is always safe. Everything that writes to the PLC (keys, markers, the clock) asks for a confirmation, and you must only write to a PLC that you may operate.
4. **Import the project** (optional). In the PLC Explorer *Import E60* reads an easySoft project file: the operands get their names and the circuit diagram becomes available.

![Sign-in page](images/login.png)

The **DE / EN** button in the header switches the language, **Dark** / **Light** the appearance. Both choices stay in the browser.

## The window

The first menu item has four views, selected by the tabs above the work area: the console, the PLC Explorer, the E60 editor and the macros (the last three only for a PLC on a serial adapter). The bar above the work area shows the connection state of the selected PLC and lets you switch between the configured PLCs and the running mock boards (marked *Mock*). The view, the explorer page and the PLC you chose are remembered. The columns on both sides fold in and out with the handles at their edges. Each area remembers its own state of the two columns: the console starts with both open; the PLC Explorer starts with the command list folded in, so that the display has room; the circuit diagram also starts with the log folded in, so that the whole diagram fits. If you open or close a column, that choice stays for this area in your browser. The footer shows the version and links the README, the license, the notices and this manual.

### Console

The left column lists the commands of the `easy.cmd` interface by group (server, connection, process image, device, security); a click runs the command or asks for its parameters. The input line at the bottom accepts any command (Tab completes). The right column shows the live log of all requests and, under *History*, the earlier ones. The small *curl* button of a line shows the same call as a REST request.

![Console](images/console.png)

The live log is the only output of the console, and it is the same for every client that is connected: what you type, what the REST API receives and what other programs send all appear in it. Your own commands are marked. A command for another PLC is sent by naming that PLC first (`keller show server`). The history lists every command that reaches the server, also those of the REST API, `easy.cmd` and other consoles; the button above it shows only the commands of this console, and the hover text of an entry names the caller. The last 200 commands are kept. Hovering a line or a history entry shows a card with what the command does, the PLC, the device and the COM port, a button to run the command again and one that shows the same call as a `curl` command. The console can be maximised. The same commands are available in a terminal over SSH, see [SSH console](#ssh-console).

In the console every answer goes to the output. In the PLC Explorer the output is hidden; there the commands that you click in the left column show their answer in a small popup, prepared for reading: the clock as date and time, object values in decimal, hexadecimal and binary, and `show connections` as one block per PLC with its type, adapter, baud rate, state and the external clients that share it. Commands from the input line, the history or the PLC switch only write to the console.

![Popup of a command in the explorer](images/popup-connections.png)

<!-- page break -->

### PLC Explorer

The PLC Explorer has three cards, selected by the tabs above the work area, in this order: *Display*, *Objects* and *Circuit diagram*. The cards share the project devices and the names of the operands, which come from the imported project. The example pictures use a synthetic example project: the first station has a garage light, a heater and a gate sensor, the station NET-ID 5 a hall light, a stairs light, an outside light and a night mode.

#### Display

The *Display* card shows the display of the PLC as it is, with the keys of its device family. PlcDock reads the family from the device information and draws the matching display and keypad:

| Family | Display | Keys and lamps |
|---|---|---|
| EASY 400 to 700 | 4 lines of 12 characters, 5 x 5 dots | DEL, ALT, cursor cross, ESC, OK |
| EASY 800 | 4 lines of 15 or 16 characters, 5 x 7 dots | the same keys |
| MFD-Titan | graphic display, 4 lines of 16 characters in the 8 x 16 pixel font | OK in the middle of the cross, extra key `*`, lamps L1 (red) and L2 (green) beside the display |

**What is verified and what is not.** The display of the **EASY 800** was checked against the original easySoft: both read the same display at the same time and show the same content. Its font was rebuilt from photographs found on the internet, to look closer to a real device than the original software does. All other displays (**EASY 400/700 and MFD-Titan**) are **guessed**: their layout, font and colours follow screenshots and photographs from the internet and the specification as it was learned with the EASY 800, and they have not been compared with a real device. Treat their look as an approximation.

DEL and ALT together open the menu. Each family has its own display colour. Characters outside plain ASCII (umlauts, the pound sign, box and arrow symbols) are drawn from the code of the cell; the glyphs of the EASY 400 and 800 that were not photographed are derived from the Titan font and are an assumption as well. The layouts are defined in `static/data/display-layouts.json`; the server reads the key codes from the same file, so a new device type is added there.

PlcDock chooses the NET-ID of the display itself: the directly attached controller (NET-ID 0) when there is no easyNet project, else the first station of the project. It jumps to a valid NET-ID when you switch the PLC. Keys are sent to the PLC of the live display and only after they were enabled; every key press is a write to the PLC.

![Display of an easy800](images/display-easy800.png)

![Display of an easy700](images/display-easy700.png)

![Display of an easy400](images/display-easy400.png)

![Display of an MFD-Titan](images/display-mfd.png)

The pages beside the display show the device information (station, device type and operating system version as far as the controller reports them) and the bit images of the inputs, outputs and markers as lamps, the values of the marker bytes, words and double words and the other objects.

![Device information](images/display-device.png)

The bit pages open on the first station of the project and show one lamp per operand, with its name where the project has one: lit means 1. Inputs I and the expansion inputs R show the state of the terminals, outputs Q and the expansion outputs S the state of the relays or transistors, markers M the internal bits of the program.

![Inputs I](images/display-inputs-i.png)

![Inputs R](images/display-inputs-r.png)

![Outputs Q](images/display-outputs-q.png)

![Outputs S](images/display-outputs-s.png)

![Markers M](images/display-markers-m.png)

The other pages (marker bytes, words and double words, P buttons, network and diagnostic bits, analog values) work the same way; you see them when you open them in the program.

An MFD can show more than text (symbols, bar graphs, bitmaps of a visualisation mask). easySoft reads the MFD display with the same telegram as the other families: 4 lines of 16 character cells, each a character code and an attribute byte, and draws them into its 132 x 64 dot raster with its own font. What the telegram carries for the other screen parts is not known yet, and PlcDock shows only the character cells.

#### Objects

*Objects* lists the operands of the selected device with their names. The object selection offers all operand types of the PLC: digital inputs (I) and outputs (Q), expansion inputs and outputs, markers (M), analog inputs and outputs, network bits, diagnostic bits and more. The names come from the imported project: the example station NET-ID 5 has the input names *Button hall*, *Button stairs*, *Dusk sensor* and *Day switch* and the output names *Hall light*, *Stairs light* and *Outside light*. *Named only* hides operands without a name; *Read values* reads the current values from the PLC and shows them beside the names. The *Labels* column of the device table counts the names of the chosen object type, the markers by default.

![Digital outputs of a station with saved names](images/explorer-objects.png)

![Digital inputs of the same station](images/explorer-inputs.png)

Writing to a marker needs *Send directly* or a confirmation each time. Only write to a PLC that you may operate.

#### Circuit diagram

*Circuit diagram* draws the diagram of the project. *Live* keeps reading the PLC: it refreshes the values of the chosen object (for example the digital outputs) and colours the powered paths of the diagram. The switch is remembered in the browser. The operand names of the diagram are the same as in the other two cards, and the *Labels* column counts all names of the station here.

![Explorer with a project](images/explorer-circuit.png)

<!-- page break -->

### E60 Editor *(experimental)*

Opens an `.e60` project, adds stations and rungs and saves a new file with *Download copy*. The original is never changed.

![E60 editor](images/editor.png)

### Macros

A macro is a stored list of steps for one PLC, called with a single command. It is meant for what you do by hand again and again, for example: when the output of the stairs light is off, give the marker that the PLC program uses as a button a short pulse. The picture shows exactly that: *if* Q2 of NET-ID 5 is 0, *then* pulse M2 for 10 ms. When Q2 is 1, the light is already on: the condition is not met, nothing is written and the macro ends with the message "Already on". A pulse of 10 ms has been enough to trigger an impulse relay on the PLC used for testing; take a longer one when your program needs it. The tab *Macros* edits the macros of the selected PLC. It is shown for PLCs on a serial adapter only.

![Macros](images/macros.png)

A macro has a name and an ID. The ID is made from the name (`Stairs light on` becomes `stairs-light-on`), stays when the macro is renamed and can be changed; it is what the command and the REST call use. The steps run from top to bottom, and there are four kinds:

| Step | What it does |
|---|---|
| If | Compares one or more operands with a value (`==`, `!=`, `<`, `>`, `<=`, `>=`). When the condition does not hold, the macro ends here without any change and reports the message of this step (for example "Already on"). With several conditions you choose whether all or any of them must hold. |
| Then | Writes: *Set* a value (0 to 255) or *Pulse* (write 1, wait the given milliseconds, write 0). Up to eight writes in one step. |
| Wait | Waits 0 to 10000 ms, for example until the PLC has reacted. |
| Check | Like *If*, but the result is the answer of the macro: one message when the condition holds, another when it does not. A check that does not hold is reported as an error. |

A *Wait* and a *Check* after the *Then* are optional; add them when the macro has to confirm that the output really changed.

Operands are picked by the names that you saved in the PLC Explorer (or typed as NET-ID, object and index). A macro has up to 50 steps. A value that cannot be read stops the macro before anything is written.

**Test run** only reads. It goes through the steps, reports what each one would do and writes nothing. **Run** writes to the PLC, so use the test run first. The runs of one PLC do not overlap. *Duplicate* copies a macro under a new name.

Once a macro is saved, the editor shows its call:

```sh
run_macro stairs-light-on          # in the console or by easy.cmd
run_macro stairs-light-on dry      # test run
list_macros
curl -X POST 'http://127.0.0.1:8083/api/v1/macros/stairs-light-on/run'
```

The REST calls (`/api/v1/macros`) are described in the REST API reference. The macros of all PLCs are kept in the settings file (section `macros`) and are part of its export. *Export* and *Import* above the list use the same encrypted file as the settings page, restricted to the macros: the export asks for a password, and the import replaces the macros of all PLCs with those of the file.

## API

The **API** page is the Swagger page of the REST API under `/api/v1`: it lists every call and sends it from the browser. API credentials are set under Settings → Access. `easy.cmd` is the historic interface and stays; new features go to `/api/v1`, and both call the same command processor.

The complete description of every call, with parameters, answers and examples, is in the chapter [REST API reference](#rest-api-reference) of this book. The telegrams that the calls send to the controller are described in the chapter [EASY serial protocol](#easy-serial-protocol). The structure of the `.e60` files that the PLC Explorer and the E60 editor read and write is in the chapter [easySoft project file format](#easysoft-project-file-format-.e60).

## Smart home: switching lights and reading states

PlcDock was built to connect a PLC at home to smart home systems. Any system that can send HTTP requests (Home Assistant, openHAB, ioBroker, Node-RED, a script with `curl`) can read inputs, outputs and markers and switch lights through the REST API. The Swagger page (*API*) shows every call and lets you try it.

### What to use

| Task | Object | How |
|---|---|---|
| Is the light on? | digital output Q (object 1) | read it |
| Is the wall switch pressed? | digital input I (object 0) | read it |
| Switch a light on or off | marker M (object 4) | write 1 or 0 |
| Toggle a light like a push button | marker M (object 4) | **pulse** |

The index counts from 1: `I01` is index 1, `Q02` is index 2, `M03` is index 3. The NET-ID is 1 for a single PLC; in a network it is the NET-ID of the station. Every PLC has its own folder, so the address is `http://<host>:8083/<folder>/api/v1/...` (`/api/v1/...` for the default PLC). The *PLC Explorer* shows the object numbers and the names of your project.

Let the PLC program do the switching and use a **marker as the interface**, not the output itself. A marker is only a flag: the program decides what it does, and the wall switches keep working. For a push-button light (impulse relay) put the wall switch `I01` and the marker `M01` as parallel contacts in front of the impulse relay coil (the example project *net5-coils-comments* has such a rung). A pulse on `M01` then toggles the light exactly like a press on the wall switch, and `Q01` tells you the new state.

### Calls

Read the light (output Q1) and the wall switch (input I1) of NET-ID 1:

```sh
curl -u admin:PASSWORD http://HOST:8083/PLC/api/v1/device/1/objects/1/1
curl -u admin:PASSWORD http://HOST:8083/PLC/api/v1/device/1/objects/0/1
```

The answer contains `result.value` (0 or 1). Toggle the light with a pulse on marker M1: write 1, wait 300 ms, write 0:

```sh
curl -u admin:PASSWORD -X PUT -H 'Content-Type: application/json' \
  -d '{"length":1,"pulse":{"on":1,"off":0,"ms":300}}' \
  http://HOST:8083/PLC/api/v1/device/1/objects/4/1
```

A plain `{"length":1,"value":1}` sets the marker and leaves it set; use that when the program treats the marker as a switch position and not as a push button. `-u` is only needed when the API login is switched on under *Settings → Access*.

### Two interfaces, one command processor

PlcDock has two interfaces that do the same thing. For smart home and any other integration use the **REST API** under `/api/v1`, as in the calls above: it has proper resources, JSON in and out, status codes and the Swagger description.

The other one, `easy.cmd`, is in fact the **console API**: the command name followed by its parameters, exactly as you type them in the console, and the answer is one line of plain text. It stays because the console and the explorer use it themselves (and because the first integration of this project started with it). The REST API is a proper wrapper around the same command processor. You can use `easy.cmd` from outside as well, for a quick test or a system that cannot do more than a simple GET, but for a normal integration the REST API is clearly the better choice:

```sh
# read output Q1 of NET-ID 1 (answer: OK | 1)
curl "http://HOST:8083/PLC/easy.cmd?read_object_value%201%201%201"
# pulse marker M1: write 1, wait 300 ms, write 0
curl "http://HOST:8083/PLC/easy.cmd?\
write_object_value%201%204%201%201%201%7C0%7C300"
```

`%20` is the space between the parameters and `%7C` is the `|` of the pulse (`Value1|Value2|Ms`). The parameters of `write_object_value` are NET-ID, object, index, length and value. Both interfaces use the same PLC folders and are protected by the same rules: if *Basic Auth for the API* is switched on (*Settings → Access*), `easy.cmd` needs the credentials like the REST API (HTTP Basic, the API user or the administrator); only the console and the explorer, signed in as the administrator, call it without a header. If the API login is off, both interfaces are open to every address of the IP whitelist, and because `easy.cmd` switches with a plain GET request, any page or script on a computer in that network can trigger a write. So switch the API login on as soon as the PlcDock is reachable by other devices.

A third way in is the [SSH console](#ssh-console): the same commands in a terminal, with the login of the API access. It uses the same command processor as well.

### Example: Home Assistant

The snippets are an example to adapt; they are not tested against every version of Home Assistant.

```yaml
rest_command:
  hall_light_toggle:
    url: "http://plcdock:8083/PLC/api/v1/device/1/objects/4/1"
    method: put
    username: admin
    password: !secret plcdock_password
    content_type: "application/json"
    payload: '{"length":1,"pulse":{"on":1,"off":0,"ms":300}}'

binary_sensor:
  - platform: rest
    name: "Hall light"
    resource: "http://plcdock:8083/PLC/api/v1/device/1/objects/1/1"
    authentication: basic
    username: admin
    password: !secret plcdock_password
    value_template: "{{ value_json.result.value == 1 }}"
    scan_interval: 5
```

A template switch can use the sensor as its state and the `rest_command` for both *on* and *off*, each only when the state differs. That keeps the light in step if somebody uses the wall switch.

### Good to know

- The values are **polled**. A press shorter than the polling interval is missed. If you need every press, let the PLC program store it in a marker and read the marker.
- A pulse has to be longer than the cycle time of the PLC program. A few hundred milliseconds are a safe start.
- The marker pulse was confirmed on a real PLC. Writes to other objects and device families are so far only covered by the dummy adapter (see the README); check them on your own PLC first.
- PlcDock talks plain HTTP. Keep it in your home network, switch the API login on, and do not publish the port to the internet.
- Only one command runs on the serial line at a time. Poll sensibly (every few seconds), not in a tight loop.

## Settings

The Settings page has three groups of tabs, separated by a thin line in the tab bar: the general settings, the developer settings and the settings file. The pictures show the content of the tab only.

### General settings

| Tab | Content |
|---|---|
| PLCs | Adapters, names, COM numbers, baud rate and timing of each PLC |
| Access | Administrator account, API access and the IP whitelist |
| Monitoring | History and audit log |

![PLCs](images/settings-plcs.png)

![Access](images/settings-access.png)

![Monitoring](images/settings-monitoring.png)

### Developer settings

For protocol work and for the transparent mode (see the chapter below).

| Tab | Content |
|---|---|
| Capture endpoint | The listeners (one port per PLC or virtual board), forwarding or mock, the IP whitelist |
| Live | The telegrams of the capture endpoint as they pass: client, PlcDock's own commands, notes |
| Test package | A ZIP with a PowerShell script for a Windows machine, prepared from this server, and the diagram of the setup |
| Recordings | The recorded sessions for download |

![Capture endpoint](images/settings-developer.png)

![Test package](images/settings-package.png)

### Settings file

| Tab | Content |
|---|---|
| Settings file | Export and import of the settings as one encrypted file, for backup or for moving to another server |

![Settings file](images/settings-settings.png)

*Export* asks for the areas and for a password. The areas are: PLCs and adapters; administrator, API access and IP whitelist; marker names, devices and actions; E60 projects, comments and NET stations; macros; monitoring (InfluxDB); and the developer mode (not chosen by default). Only the chosen areas go into the file. *Import* replaces exactly the areas that the file contains and leaves the others as they are; only what changed is loaded again. The file is checked completely before anything is replaced.

![Export dialog](images/settings-export.png)

## Transparent mode: COM port software through PlcDock

The EASY PLC is connected serially. PlcDock reaches it through a **serial-to-Ethernet adapter** (an EXSYS or similar box): the adapter has a network address and a TCP port on one side and the serial cable to the PLC on the other. Vendor software such as easySoft expects a **COM port** instead. A **virtual COM port driver** (for example Serial to Ethernet Connector, or any driver that speaks Telnet / RFC 2217 or raw TCP) makes a COM port on a Windows machine that is really a TCP connection to an address and port.

Normally the adapter accepts only one connection, so PlcDock and the vendor software would lock each other out. The **capture endpoint** (*Settings → Capture endpoint*) solves that: PlcDock offers the adapter's behaviour itself. The virtual COM port driver connects to PlcDock, and PlcDock passes the telegrams to the real adapter unchanged and gives the answers back, in both directions byte for byte. That is why it is called transparent mode.

![How a COM port program reaches the PLC through PlcDock](images/transparent-mode.png)

The picture is the one of *Settings → Test package*; the numbers are the steps of that page. The highlighted path follows the chosen listener: address, port, COM number and the device behind it follow your settings.

**What PlcDock does meanwhile.** The console, the explorer, the live view and the API keep working. PlcDock and the client take turns on the one connection to the adapter: a request of one side is sent, its answer is read, then the next request goes out. EASY has no multi-part commands that a second request could break, so a read of PlcDock between two telegrams of the vendor software does no harm. Only **one client at a time** may be connected to the endpoint; a second one is refused.

**Which transport is used toward the adapter.** The endpoint follows the adapter of the chosen PLC: a PLC whose adapter works in raw TCP mode is reached in raw mode, any other as Telnet / RFC 2217 (COM port mode of the adapter). The vendor software does not have to know that.

![Capture endpoint tab](images/settings-developer.png)

### Setting it up

1. **On the adapter** choose the mode first. For Telnet / RFC 2217 (the EXSYS *COM Port* mode) the adapter takes the serial parameters over the network. Baud rate and wiring have to match the PLC; the baud rate in the PLC's entry under *Settings → PLCs* is the one PlcDock uses toward the adapter.
2. Under *Settings → PLCs* the PLC has to work with PlcDock on its own first (IP address, TCP port, baud rate; the console shows *connected*).
3. Open *Settings → Capture endpoint*. Every PLC has a row with its own **listen port**, counted up from 100; tick the row of the PLC to forward to and keep *Forward* as the mode. Tick **Capture endpoint on** and save. The status column says `listening` for the row, or why it could not.
4. Tick **Allow other computers** when the virtual COM port driver runs on another machine. Without it the endpoint listens on this computer only. Other computers are checked against the IP whitelist on the same tab (the whitelist of *Settings → Access* is separate and only applies to the API); an **empty whitelist lets every computer in**, so enter your addresses there on a network you do not fully trust.
5. On the Windows machine configure the virtual COM port driver for **this PlcDock address and the listen port**, protocol Telnet / RFC 2217 (or raw), and give it the COM number the vendor software uses.
6. Start the vendor software. The *Live* tab shows the telegrams: normal colour for the client, blue for PlcDock's own commands, grey for notes and the meaning of a telegram.

### Mock

With the mode **Mock** the listener of a row answers itself and nothing reaches the adapter or the PLC. The **simulated device** sets which device the vendor software sees. Use it to try the software, a driver or a test without touching a PLC; the mock acknowledges every telegram, its answers say nothing about a real device. A running mock is also a PLC for PlcDock itself: it appears in the PLC selection of the console and the explorer as *(Mock)* and in `show connections` and the API (`mock: true`). The console talks to the same simulated controller as the external client, over a local connection that never takes over the client. While an external client is connected, the status of the mock reads *Shared with an external client*, with its address. The simulated devices include the EASY 400, 700, 800 and the MFD-Titan, and test patterns that show every character code for the font work (*Settings → Capture endpoint*, column *Device*). **Add virtual board** creates a simulated controller without a PLC behind it. Write commands of the DLL probe are only possible with the mock.

### In Docker

The endpoint listens inside the container, so the port has to be published. The compose files and the example in the Docker Hub text publish the **ports 100 to 109** (`PLCDOCK_CAPTURE_PORTS` changes the host ports in `compose.yaml`) and set `net.ipv4.ip_unprivileged_port_start=0`, which the unprivileged container user needs to listen on a port below 1024. With `docker run` or an IDE run configuration add `--publish 100-109:100-109 --sysctl net.ipv4.ip_unprivileged_port_start=0` yourself. A port that was published after the container was created needs a **new container**; restarting the old one is not enough. In *Settings → Capture endpoint* **Allow other computers** has to be ticked, otherwise the endpoint listens on the container's own loopback and nothing reaches it from outside. A listen port outside 100 to 109 has to be published the same way.

### Recordings and safety

- Every session is recorded in `capture/` of the settings folder (hex and text dump, direction and time per line); the *Recordings* tab lists the files for download. **They can contain passwords and project data**, so keep them private.
- The endpoint is **off by default** and nothing listens until you switch it on. Plain TCP without encryption: use it in a trusted network, with the IP whitelist set.
- Writes of the vendor software reach the real PLC unchanged in forwarding mode, so know what you send. PlcDock is made to control real PLCs, for example the lights at home, and that is fine. Try a new command on the mock first, or on a marker nothing important depends on. Be careful on a production plant and use it there only if you are sure what you are doing: a wrong write can stop a machine, and no liability is accepted for that. The source code is open: it shows what PlcDock sends itself and how it passes on the commands of third-party programs (the original easySoft or calls of the vendor DLL) to the PLC.
- If the vendor software cannot connect, check in this order: the endpoint is on and `listening on …` is shown; *Allow other computers*; the whitelist; the port is published (Docker) and no firewall blocks it; no second client is connected; the adapter mode and baud rate match the PLC.

### DLL probe

The *Test package* tab can create a ZIP for a Windows machine: a PowerShell script that calls the functions of the vendor DLL one after another, with a configuration prepared from this server (address, capture port, baud rate). Nothing has to be installed; the script compiles a small helper with Windows PowerShell and starts itself in 32-bit mode. The DLL is not part of this repository. The ZIP is only handed out complete: before the download, fetch the DLL from the vendor server (address preset in `plcdock.probe-dll-url`) or upload your own copy; the server keeps it in `<config-dir>/probe/` and puts it into the ZIP. While the probe runs, the live view and the capture log show the telegrams, and `probe-calls.log` lists each call with a UTC timestamp. The default list reads every object type of the DLL. Write commands are only possible when the capture endpoint runs as a **mock**: PlcDock then forwards nothing and a built-in simulated controller (selectable device type) acknowledges every telegram. The mock log is marked as simulated; its answers are not evidence of how a real device answers.

## Operation and reference

This chapter collects what the other chapters leave out: running without Docker, folders, logs and timeouts, PLC names and paths, the access protection, the connection check and the status of the interoperability tests.

### Running without Docker

```sh
mvn package
java -Dplcdock.config-dir=/var/lib/plcdock -jar target/plcdock-server.jar
```

The PLCs (adapter, COM number, baud rate) are then set up on the **Settings** page. Alternatively a default PLC can be given in a file `application-local.properties` and started with `--spring.profiles.active=local`:

```properties
plcdock.adapter-host=192.168.123.253
plcdock.adapter-port=100
plcdock.adapter-baud-rate=9600
```

### Settings, logs and timeouts

- **The VM option `-Dplcdock.config-dir=/path`** sets the folder for settings and logs. Without it the working directory is used. The folder is created if needed.
- All settings live in **one** file, `plcdock-settings.json`: the PLCs, the administrator, the API account, the IP whitelist and the marker names. Passwords are stored only as bcrypt hashes. On **Settings → Settings file** it can be exported and imported again (for example as a backup or for a second machine). The export contains the hashes, so keep the file safe. The files `plcdock-adapters.json` and `plcdock-security.json` of earlier versions are taken over on the first start.
- **Logging** (Logback, rolling): `<folder>/logs/plcdock.log`, a new file every day and at 10 MB, compressed as `plcdock.YYYY-MM-DD.N.log.gz`, kept for 30 days, at most 500 MB. Adjustable with `plcdock.log.max-file-size`, `plcdock.log.max-history` and `plcdock.log.total-size-cap`. Logged are startup, every command with source address and result, sign-ins and failed attempts, rejected accesses, and changes to PLCs, administrator, API account, whitelist and imports.

Started directly, the application listens on `127.0.0.1:8083` by default (the Docker image sets `SERVER_ADDRESS=0.0.0.0`). The SSH console is optional and also binds to loopback; see [SSH console](#ssh-console).

The TCP socket stays open after commands for further calls. After 300 seconds without activity PlcDock closes it and reconnects with the next command. `plcdock.idle-timeout-seconds` changes the default; 0 disables automatic closing. The web console still uses `show configuration com_idle_timeout` and `set configuration "com_idle_timeout=300"` for this.

### PLCs, names and paths

Each entry is a Moeller/Eaton EASY PLC that is addressed serially through an adapter (one COM port). It is reachable under its name as a URL path, for example `/boiler/` and `/cellar/`. They are created on the **Settings** page (`http://127.0.0.1:8083/settings.html`, tab **PLCs**). Each PLC has a name, adapter IP, socket port, COM number, baud rate, idle timeout and waiting time; the transport is detected automatically. The selection in the status line of the console decides which PLC the commands go to.

- `http://127.0.0.1:8083/cellar/easy.cmd?read_clock%200` and `http://127.0.0.1:8083/cellar/api/v1/device/0/clock` address the PLC `cellar`.
- The paths without a name (`/easy.cmd`, `/api/v1/...`) belong to the default PLC (`default`). It starts empty and can be filled in on the Settings page, but not deleted. A name is optional for the default PLC: with a name it also answers under `/name/`.
- `open_comport N baud` has to match the COM number of the PLC. Each adapter IP with socket port may belong to one PLC only.
- `show connections` and `/api/v1/instances` list all PLCs. `mc_closeall` closes all connections.
- Names consist of 1 to 32 characters `a-z`, `0-9`, `-` and `_`. Reserved names such as `api` or `css` are not possible. The SSH console takes a PLC name in front of a command (`cellar show server`); a name that is also the first word of a command wins as a PLC name.

### Administrator and API access

An administrator can be created on the **Settings** page (tab **Access**, Spring Security). Without an administrator, the setup is reachable on `127.0.0.1` only and the API is open. With an administrator:

- The setup (`/internal/**`) requires a sign-in by form (`/login.html`). The session uses an `HttpOnly` cookie with `SameSite=Strict`; writing requests need the CSRF token (cookie `XSRF-TOKEN`, header `X-XSRF-TOKEN`).
- **Basic Auth for the API** can be enabled (`easy.cmd`, `/api/v1/...`, also under the PLC paths). Separate API credentials apply (Settings → Access), otherwise the administrator's. Requests with `Authorization: Basic` need no CSRF token. The SSH console always asks for a login, see [SSH console](#ssh-console).
- The password is stored as a bcrypt hash in the `security` section of the settings file. If it is lost, stop the server and remove that section from `plcdock-settings.json`.
- Failed sign-ins are delayed by 0.4 seconds.

The console has a live log on the right with all executed commands, their results and the source address (passwords masked).

Further protection (Settings):

- **IP whitelist for the API**: allowed single addresses, CIDR ranges (`192.168.1.0/24`) or from-to ranges (`192.168.1.10-192.168.1.20`). Empty = all. Calls from the console of a signed-in administrator are exempt. An `X-Forwarded-For` header is checked as well: behind a reverse proxy its address has to be listed too, and all addresses in the header must be allowed.
- With an administrator, all pages except the sign-in need a login.
- The console history is kept on the server and survives reloads.

### SSH console

The same commands as in the web console, in a terminal, for all PLCs. It replaces the Telnet window of earlier versions (`plcdock.telnet-port` no longer exists) and is off by default.

- **Switching it on.** `plcdock.ssh-port` (environment `PLCDOCK_SSH_PORT`) sets the port, for example `2222`. `plcdock.ssh-address` (`PLCDOCK_SSH_ADDRESS`) sets the address it listens on; the default `127.0.0.1` reaches this computer only. In Docker the container listens on all addresses; publish the port in `compose.yaml` (the line is prepared there) and limit it with `PLCDOCK_PUBLISH_ADDRESS`.
- **Login.** The user name and password of the API access: the administrator or the separate API account (Settings → Access). The IP whitelist applies. A login is always required, also while Basic Auth for the API is off; as long as no account exists, nobody can log in. After 5 failed logins from one address, further logins from it are refused for 10 minutes. For IPv6 the /64 network is counted as well, with a higher limit of 50, because one client can use any address of its network. Behind the Docker port mapping of some systems (Docker Desktop, the userland proxy) all clients can appear with one address; then 5 failed logins from anyone block everyone for 10 minutes, and the IP whitelist sees that address too. At most 8 sessions are logged in at the same time and at most 16 connections, including connections not yet logged in, are accepted. A connection that has not logged in after 10 seconds is closed, an idle session ends after 10 minutes. There is no login by public key.
- **Shell.** `ssh -p 2222 admin@host` opens a command line. The prompt names the PLC (`cellar> `), `help` lists the commands. `use cellar` selects a PLC for the following commands, `use default` goes back, `use` alone lists them. A PLC name in front of a command sends only that one command there: `cellar show server`. `exit`, `quit` or Ctrl-D leave. The line can be edited with Backspace, Ctrl-U (clear line) and Ctrl-C (drop line); the arrow keys up and down walk through the earlier lines of the session.
- **A single command.** `ssh -p 2222 admin@host cellar show server` prints the result and ends. The exit status is 1 when the result starts with `ERROR`, so scripts can check it. Input from a pipe is read as UTF-8, one command per line. Control characters, invisible formatting characters (zero-width, text direction) and line separators are replaced by blanks, and a line of more than 2000 characters is refused. In a terminal only printable ASCII characters can be typed.
- **Host key.** It is created at the first start as `plcdock-ssh-hostkey` in the data folder (an EC key, P-256) and kept. Keep the file private and with the data folder; with a new key, SSH clients warn about a changed host. It is not part of the settings export.
- **Not available.** Port forwarding, agent forwarding and file transfer (SFTP).
- **Log and history.** Every command appears in the live log and the log file with the source `address (ssh account)`, for example `192.168.1.20 (ssh admin)`.

```text
$ ssh -p 2222 admin@host
PlcDock. Commands as in the web console; use <plc> selects a PLC, exit leaves.
PLCs: cellar, default
default> use cellar
Using cellar
cellar> exit
```

### Connection and read check

On the local test page `http://127.0.0.1:8083/adapter-test.html` an IPv4 address and port can be applied for the running session. The settings apply until the next start. **Check TCP** only opens the socket. **Identify PLC** and **Read PLC clock** use reading EASY requests. With `--plcdock.wire-trace=true`, **Communication log** contains the last 512 entries including TX and RX bytes. The connection can be closed via `/easy.cmd?close_ethernetport`.

- `http://127.0.0.1:8083/easy.cmd?test_tcp` or `/api/v1/connection/tcp` opens the TCP connection for the following calls. The test sends no payload to the adapter or the PLC.
- `http://127.0.0.1:8083/easy.cmd?identify` checks the TCP access and the reading device identification including the response checksum on a new connection. While the connection exists, the detected device code is reused.
- `http://127.0.0.1:8083/easy.cmd?read_clock%200` reads the clock of the directly connected PLC.
- `http://127.0.0.1:8083/api/v1/device/0/clock` offers the same read as a REST call.
- `http://127.0.0.1:8083/` opens the web console.

A TCP connection error concerns the network and the adapter first. An error after a successful TCP connection concerns the EASY exchange. Causes can be the adapter mode, serial settings, wiring or an unsupported PLC variant.

### Interoperability status

PlcDock is an independent implementation tested against configured serial adapters, a dummy adapter and controlled PLC test runs. It does not require or ship vendor software. The project records only behaviours that have been confirmed by test or by publicly available technical documentation; the evidence boundary and handling of private captures are described in Protocol validation and evidence (`docs/reference/PROTOCOL_VALIDATION.md` in the repository) in the repository.

**Writing markers.** `write_object_value NetId Obj Index Length Value` writes a value from 0 to 255. `Value1|Value2|Ms` performs a pulse: it writes `Value1` immediately and `Value2` after `Ms` milliseconds. A marker pulse was confirmed on a real PLC. Other objects and device families currently have dummy-adapter coverage only. Multi-part writes over 80 bytes and marker bytes on easy500/700 are not implemented.

On a new socket PlcDock performs a bounded, read-only initialization exchange and retries once before restoring the normal response timeout. RFC 2217 can configure RTS and DTR; transparent raw TCP cannot set those adapter signals.

#### EXSYS in COM Port mode

The [EXSYS manual](https://docs.rs-online.com/3028/A700000011102738.pdf) shows CentosSEC as a TELNET client for port 100. The manufacturer of the underlying software documents this [TELNET mode as RFC 2217](https://wiki.eltima.com/user-guides/sec/intro-sec.html).

For this operation choose **COM Port** on the EXSYS first. In `plcdock.transport-mode=auto`, PlcDock starts with **Telnet / RFC 2217** and prefers the last transport confirmed by an EASY identification reply. If initialization fails, it checks the other transport on a fresh socket. The requested operation is sent after identification succeeds. If a running operation loses the connection, PlcDock checks the transport again on the next request. Set `rfc2217` or `raw` to use a fixed mode. In RFC 2217 operation PlcDock requires the Telnet binary and COM port negotiation and checks the confirmation of the serial parameters before it sends an EASY frame. The parameters are the configured baud rate, 8N1, no flow control, RTS active and DTR inactive. The plain TCP test sends no payload in this mode either.

In the live test on 23 November 2026 the EX-6030 with firmware of 4 June 2013 confirmed all requested serial settings. PlcDock detected the PLC and read its clock twice. The second request on the same socket took about 86 ms over the local REST interface.

## Regenerating this manual

The pictures are made by `scripts/docs.sh`. The script builds the server (when no jar exists), starts it as a demo server with four simulated PLCs (easy800, MFD-Titan, easy700, easy400; no connection to a real PLC) and the demo settings of `tools/docs/demo-settings.json`, imports the synthetic example project of `examples/e60`, and photographs every page with Playwright (`tools/docs/screenshots.mjs`). The pictures land in `docs/manual/images`. Never take pictures of real data.

```sh
scripts/docs.sh                                      # pictures only
DOCS_PDF=target/plcdock-manual.pdf scripts/docs.sh   # pictures and PDF
scripts/manual.sh                                    # manual only
```

`scripts/manual.sh` builds only the manual in Docker (the same build stages as the image) into `target/manual/`.

- `DOCS_PDF` also makes the PDF with `scripts/manual-pdf.sh`: pandoc 3 makes HTML with the template and filter of `docs/manual/style-html`, the Chromium of the screenshots lays it out with Paged.js and prints it (`tools/docs/manual-pdf.mjs`). Colours and cover are in `theme.css` and `cover-art.html` there; the fonts (Space Grotesk, Inter, JetBrains Mono, SIL OFL) are in `third-party/fonts` and are listed with their license at the end of the License chapter. The application sends the PDF as `plcdock-manual-<build id>.pdf`: version, `g` and the commit, and `-snapshot` when the sources have uncommitted changes (the build id is in `plcdock-manual.id` next to the PDF).
- `CHROME` uses an installed Chrome or Chromium instead of the one that Playwright installs.
- `PLCDOCK_VERSION`, `DOCS_COMMIT` and `DOCS_STAMP` set the version, the commit and the commit time on the title page (default: the version of the pom and the checkout).

**What the PDF contains.** The book is `docs/manual/MANUAL.md`. Three reference chapters are inserted in front of this chapter:

1. **REST API reference**: `docs/manual/API-INTRO.md`, then every call, generated from `src/main/resources/static/openapi.yaml` by `tools/docs/api-reference.mjs` (the same file that the API page shows, so both always agree);
2. **EASY serial protocol**: `docs/reference/PROTOCOL.md`;
3. **easySoft project file format** (`.e60`: description, specification and how it was derived): `docs/reference/E60-FORMAT.md`, which is also the file that the README links.

The chapter **License** at the end is followed by the list of the third-party components of the build (`scripts/license-appendix.mjs`, from `target/legal/MAVEN-THIRD-PARTY.txt`).

**In the Docker image.** Every Docker build (Compose, `scripts/image.sh`) runs the same steps in its own build stage and puts the PDF into the image. The footer of the application links it as **Manual (PDF)**; it always matches the installed version. The pictures are taken again from the jar that the build made, the text is the one of the checkout. `MANUAL=skip` (`PLCDOCK_MANUAL=skip` for Compose) leaves the manual out; the footer then has no PDF link.

After a change to a page, update the demo data in `tools/docs/screenshots.mjs` if needed, run the script, check the pictures and adjust this text. After a change to the REST API, change `openapi.yaml`; after a change to the protocol implementation, change `PROTOCOL.md` and the Javadoc: the documentation always matches the code.

## License

PlcDock is licensed under the **Apache License 2.0**. You may use, copy, change and pass on the software, also commercially, as long as you keep the license, the copyright and the `NOTICE` file and mark changes. The license also grants a patent license for the contributions. The full text is in `LICENSE` in the repository. The software comes without any warranty (sections 7 and 8 of the license).

Third-party components keep their own licenses. This manual ends with the complete list of the components of its build, grouped by license; the license page of PlcDock (**Third-party notices** in the footer) also holds every license text. The most important ones:

| Component | Used for | License |
| --- | --- | --- |
| Spring Boot and other Java libraries | Server | Apache-2.0 and others (Maven report on the license page) |
| Swagger UI (SmartBear) | API page | Apache-2.0 |
| marked, github-markdown-css, oled-font-5x7 | README page, display fonts | MIT |
| Barlow, Share Tech Mono | Fonts of the web console | SIL OFL-1.1 |
| Eclipse Temurin JRE | Docker image | GPL-2.0 with Classpath Exception |
| DejaVu fonts | This manual | Bitstream Vera / public domain |

No vendor software, vendor document or customer project is part of PlcDock. This manual and its pictures are part of the repository and fall under the same license.
