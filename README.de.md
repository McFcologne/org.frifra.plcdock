<p align="center">
  <img src="docs/banner.svg" width="100%" alt="PlcDock: Gateway, Viewer und Live-Monitor für Eaton-/Moeller-EASY-Steuerungen">
</p>

<p align="center">
  Ein selbst gehostetes Gateway, Projekt-Viewer und Live-Monitor für Eaton-/Moeller-EASY-Steuerungen — spricht über einen seriellen TCP-Adapter direkt mit der SPS und läuft unter Linux, macOS und Docker.
</p>

<p align="center">
  <a href="README.md">English</a> · <b>Deutsch</b>
  &nbsp;&nbsp;│&nbsp;&nbsp;
  <a href="docs/manual/MANUAL.md"><b>Handbuch</b></a> ·
  <a href="docs/reference/PROTOCOL.md">EASY-Protokoll</a> ·
  <a href="docs/reference/E60-FORMAT.md">E60-Dateiformat</a> ·
  <a href="examples/e60/README.md">E60-Beispiele</a>
  &nbsp;&nbsp;│&nbsp;&nbsp;
  <a href="SECURITY.md">Sicherheit</a> ·
  <a href="CONTRIBUTING.md">Mitwirken</a> ·
  <a href="LICENSE">Lizenz</a>
</p>

> **Hobbyprojekt, Nutzung auf eigene Gefahr.** PlcDock ist ein unabhängiges Projekt und wird ohne jede Gewährleistung
> bereitgestellt. Schreibzugriffe auf eine SPS können Maschinen starten oder stoppen und ihr Verhalten ändern: erst
> gegen einen Dummy-Adapter oder eine Steuerung auf dem Tisch testen. PlcDock steht in keiner Verbindung zu Eaton
> oder Moeller und wird von ihnen weder unterstützt noch empfohlen. EASY, easySoft und easyE4 sind Marken ihrer
> Inhaber und werden hier nur genannt, um die Kompatibilität anzugeben ([TRADEMARKS.md](TRADEMARKS.md)).

## Was PlcDock kann

PlcDock macht Eaton-/Moeller-EASY-Steuerungen ohne die Windows-Software des Herstellers über das Netzwerk
erreichbar. Es verbindet sich über einen seriellen TCP-Adapter wie den EXSYS EX-6030 mit der SPS und bietet eine
HTTP-Schnittstelle im Stil von `easy.cmd`, eine REST-API mit OpenAPI-Beschreibung, eine Web-Konsole und eine
Einstellungen-Seite. Neben dem Bedienen der Steuerung öffnet die Konsole easySoft-Projektdateien (`.e60`), zeichnet deren
Schaltpläne und kann den Zustand von Kontakten und Spulen einer angeschlossenen SPS live anzeigen. Ein Server
bedient mehrere SPS nebeneinander, jede unter eigenem Pfad. Gebaut ist es mit Spring Boot 4 und Java 27, zur
Laufzeit wird keine Hersteller-Software benötigt.

Auch für die lokalen Browser-Tests Java 27 verwenden: Nach dem Setzen von `JAVA_HOME` auf eine Java-27-Installation im Ordner `e2e/` mit `PATH="$JAVA_HOME/bin:$PATH" npm test` starten.

### Funktionen

- **Direkte serielle Kommunikation.** Keine Hersteller-Software, kein Windows: PlcDock spricht das serielle EASY-Protokoll selbst, über RFC 2217 (COM-Port-Modus) oder einen transparenten Raw-TCP-Socket, mit automatischer Erkennung des Modus.
- **Mehrere SPS, ein Server.** Jede SPS hat Name, Adapter, COM-Nummer und Baudrate und antwortet unter `/name/`, zum Beispiel `/keller/` und `/dachboden/`.
- **`easy.cmd` und REST-API.** Geräteabfrage, Uhr, Programm starten/stoppen, Sperre, Objekte (Merker auch als Puls), Jahres- und 7-Tage-Zeitschaltuhren und die `mc_`-Varianten. Die REST-API liegt unter `/api/v1` mit Swagger-Seite.
- **Web-Konsole** mit Live-Log, Befehlsverlauf und Merker-Ansicht. Eine optionale **SSH-Konsole** bietet dieselben Befehle im Terminal, für alle SPS.
- **E60-Projekt-Viewer.** Öffnet easySoft-Projektdateien, listet Stationen und Geräte und zeichnet jeden Schaltplan mit Kontakten, Spulen, Operandennamen und Strompfad-Kommentaren.
- **Live-Schaltplan** *(experimentell)*. Fragt die angeschlossene SPS ab und färbt die stromführenden Pfade; Kontakte mit unbekanntem Zustand werden gestrichelt gezeichnet.
- **E60-Editor und -Schreiber** *(experimentell)*. Fügt einem Projekt Stationen und Strompfade hinzu und speichert eine neue `.e60`-Datei, die easySoft öffnet. Nicht alle Elementtypen sind schon umgesetzt.
- **Dokumentiertes Dateiformat.** [E60-FORMAT.md](docs/reference/E60-FORMAT.md) beschreibt den Dateiaufbau; zu jedem Befund gibt es ein synthetisches Beispiel in [`examples/e60/`](examples/e60/README.md).
- **Sicherheit.** Administrator-Anmeldung mit bcrypt, CSRF-Schutz, optional Basic Auth für die API, IP-Whitelist, Protokoll mit rollierenden Dateien.
- **Einstellungen in einer Datei.** `plcdock-settings.json` lässt sich auf der Einstellungen-Seite exportieren (mit Passwort verschlüsselt, mit Prüfsumme) und importieren.

## Handbuch

Das [Handbuch](docs/manual/MANUAL.md) (englisch) ist die Stelle für alles über den Schnellstart hinaus: Installation, Konsole, PLC-Explorer, Editor, Einstellungen, Transparent-Modus, Zugriffsschutz, Logs und Verbindungsprüfung, mit Bildern. Das Docker-Image enthält es auch als PDF (Link *Manual (PDF)* im Footer; `MANUAL=skip` lässt es weg, `DOCS_PDF=target/plcdock-manual.pdf scripts/docs.sh` erzeugt es lokal).

<details>
<summary>Bilder</summary>

![Konsole](docs/manual/images/console.png)
![Explorer mit Projekt](docs/manual/images/explorer-circuit.png)
![Einstellungen](docs/manual/images/settings-plcs.png)

</details>

## Unterstützte Steuerungen

| Familie | Stand |
| --- | --- |
| EASY 500/700 | über die serielle Schnittstelle angesprochen; Merkerbytes nicht umgesetzt |
| EASY 800/819 | Uhr und Merker schreiben auf echter Hardware bestätigt; Projektdateien lesen und schreiben |
| EASY-8xx-Varianten mit `mc_`-Adressierung | nur gegen einen Dummy-Adapter getestet |

Als unterstützt gilt nur, was durch einen Testlauf oder öffentliche Dokumentation belegt ist; Einzelheiten im Kapitel *Operation and reference* des [Handbuchs](docs/manual/MANUAL.md) und in [Protocol validation and evidence](docs/reference/PROTOCOL_VALIDATION.md).

## Lokal starten

Der EXSYS EX-6030 wird im Modus **COM Port** betrieben (Telnet / RFC 2217, Socket-Port zum Beispiel 100). PlcDock setzt dabei Baudrate, 8N1, keine Flusssteuerung, RTS aktiv und DTR inaktiv selbst über RFC 2217. Alternativ funktioniert auch ein transparenter TCP-Server-Modus (Raw TCP) mit den seriellen Einstellungen am Adapter: 9600 Baud, 8 Datenbits, keine Parität, 1 Stoppbit, keine Flusssteuerung. PlcDock erkennt selbst, welcher Modus vorliegt.

Docker (Einstellungen und Logs bleiben in `docker.data/`):

Das Repository ist auf GitHub privat; zum Klonen ist ein Zugang nötig.

```sh
git clone git@github.com:McFcologne/org.frifra.plcdock.git
cd org.frifra.plcdock
cp .env.example .env
# Eigenes PLCDOCK_ADMIN_PASSWORD in .env setzen; eine vorhandene .env beim Aktualisieren behalten.
docker compose up -d --build
```

Ohne Build auf dem Zielrechner (z. B. eine Synology mit Intel/AMD-CPU): `scripts/image.sh amd64` speichert das Image als `target/plcdock-<version>-amd64.tar` (`arm64` für ARM; ohne Argument beide). Laden mit `docker load -i <Datei>` oder auf einer Synology unter Container Manager > Image > Importieren. In `.env` `PLCDOCK_IMAGE=plcdock:amd64` und `PLCDOCK_PULL_POLICY=missing` setzen (ohne die Pull-Richtlinie baut Compose das Image selbst), dann `docker compose up -d`. Auf einer Synology ist `compose.synology.yaml` das passende Projekt für den Container Manager (Daten in `/volume1/docker/plcdock/data`, Besitzer UID 8083).

| Was | Wo |
| --- | --- |
| Konsole, Einstellungen und REST-API | `http://<Host>:8083/` (standardmäßig im ganzen Netz, unverschlüsseltes HTTP; `PLCDOCK_PUBLISH_ADDRESS=127.0.0.1` in `.env` beschränkt auf den Host) |
| Capture-Endpunkt (Port 100) | `<Host>:100` (`PLCDOCK_CAPTURE_PORT` in `.env` ändert den Host-Port); ein COM-Port-Treiber oder easySoft auf einem anderen Rechner spricht über PlcDock mit der SPS. Ruhend, bis er unter Einstellungen → Developer eingeschaltet wird, dann mit *Andere Rechner zulassen* und der IP-Whitelist |
| Dauerhafte Daten | `docker.data/` (Einstellungen mit Passwort-Hashes, Verlauf und Logs: privat halten; von Git ausgeschlossen; `PLCDOCK_DATA_PATH` in `.env` verlegt sie) |

Die Konsole ist danach unter `http://localhost:8083/` erreichbar. Ohne Docker, zu Ordnern, Logs, Zugriffsschutz, Verbindungsprüfung und Interoperabilitätsstand siehe das Kapitel *Operation and reference* im [Handbuch](docs/manual/MANUAL.md) (englisch).

## Repository-Aufbau

| Pfad | Inhalt |
| --- | --- |
| [`src/`](src/) | Server (Spring Boot), Web-Konsole, E60-Viewer, -Editor und -Schreiber |
| [`E60-FORMAT.md`](docs/reference/E60-FORMAT.md) | Notizen zum E60-Dateiformat |
| [`examples/e60/`](examples/e60/README.md) | Synthetische Beispielprojekte und Generator |
| [`tools/e60dump.py`](tools/e60dump.py) | Hilfsprogramm zum Auslesen einer E60-Datei |
| [`tools/wire-proxy.cjs`](tools/wire-proxy.cjs) | Mitschnitt-Proxy: leitet serielle TCP-Verbindungen unverändert durch und protokolliert beide Richtungen |
| [`Dockerfile`](Dockerfile), [`compose.yaml`](compose.yaml) | Container-Betrieb |
| [`SECURITY.md`](SECURITY.md) | Meldung von Sicherheitslücken |
| [`CONTRIBUTING.md`](CONTRIBUTING.md) | Mitwirken und Regeln für Beiträge |
| [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md), [`TRADEMARKS.md`](TRADEMARKS.md) | Fremdkomponenten und Marken |
| [`AGENTS.md`](AGENTS.md) | IntelliJ-Einrichtung und Entwicklungsregeln |

## Hinweise zur Sicherheit

- Schreibzugriffe wirken sofort auf die Steuerung. Nur im geschützten Netz betreiben und nie ohne Administrator ins Internet stellen. PlcDock verschlüsselt die Übertragung nicht selbst: Einen Reverse Proxy mit TLS oder einen anderen geeigneten Weg für eine verschlüsselte Übertragung nutzen.
- `plcdock-settings.json` enthält Passwort-Hashes: privat halten und nicht in Git einchecken.
- Sicherheitsprobleme bitte wie in [SECURITY.md](SECURITY.md) beschrieben privat melden, nicht als öffentliches Issue.
- Projektdateien von Kunden gehören nicht ins Repository.

## Geschichte

PlcDock setzt meine früheren Arbeiten fort: einen Delphi-Dienst von 2009, 2024 für mehrere Instanzen erweitert, und eine .NET-Neufassung von 2026. [docs/HISTORY.md](docs/HISTORY.md) erzählt die Geschichte.

## Lizenz

PlcDock steht unter der [Apache-Lizenz 2.0](LICENSE), siehe auch [NOTICE](NOTICE). Fremdkomponenten behalten ihre Lizenzen, siehe [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
