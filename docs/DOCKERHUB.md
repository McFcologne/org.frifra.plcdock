# PlcDock

**Read and switch Eaton/Moeller EASY controllers from the browser – clock, markers, circuit diagrams and a live view.**

PlcDock is a self-hosted gateway, project viewer and live monitor for Eaton/Moeller EASY controllers. It talks to the
PLC directly over a serial-over-TCP adapter (for example the EXSYS EX-6030), shows easySoft projects (`.e60`) with their
circuit diagrams, reads and writes the clock, time switches and markers, and offers a REST API (OpenAPI/Swagger) next
to the web console.

## Quick start

```sh
docker pull mcfcologne/plcdock:latest
```

`compose.yaml`:

```yaml
services:
  plcdock:
    image: mcfcologne/plcdock:latest
    container_name: plcdock
    restart: unless-stopped
    ports:
      - "8083:8083"                     # console, setup and REST API (plain HTTP)
      - "100:100"                       # capture endpoint (Settings > Developer: port 100); idle until switched on
    environment:
      PLCDOCK_ADMIN_USER: ${PLCDOCK_ADMIN_USER:-admin}
      PLCDOCK_ADMIN_PASSWORD: ${PLCDOCK_ADMIN_PASSWORD:?Set PLCDOCK_ADMIN_PASSWORD in .env}
      TZ: ${TIME_ZONE:-Europe/Berlin}
    volumes:
      - /srv/plcdock:/data              # owned by UID 8083, mode 700
    sysctls:
      net.ipv4.ip_unprivileged_port_start: 0   # lets the unprivileged container user listen on port 100
    security_opt:
      - no-new-privileges:true
    cap_drop:
      - ALL
```

`.env` next to it (`chmod 600`):

```sh
PLCDOCK_ADMIN_PASSWORD=choose-a-long-password
```

Then `docker compose up -d` and open `http://<host>:8083/`. Update with
`docker compose pull && docker compose up -d`; the data stays in `/data`.

Run it only in a protected network. For access from outside, put a reverse proxy with HTTPS in front of it.

`/data` holds the settings (with password hashes), the history and the logs: keep it and its backups private.

## Tags and platforms

`latest` and `<version>` (e.g. `0.1.0`), each for `linux/amd64` and `linux/arm64`. The same image is published as
`ghcr.io/mcfcologne/plcdock`.

## More

- Source, issues and releases: <https://github.com/McFcologne/org.frifra.plcdock>
- License: Apache-2.0

PlcDock is an independent hobby project, provided as is without warranty. Writing to a PLC can start or stop machines:
test against a dummy adapter first. Eaton, Moeller and EASY are trademarks of their owners and are named only to state
compatibility.
