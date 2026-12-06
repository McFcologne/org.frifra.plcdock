# PlcDock history

*One idea, four generations: from a Delphi service in 2009 to a Docker gateway today, for a controller that has been running since 2005.*

![Timeline from 2009 to 2026](history-timeline.svg)

| When | What | Technology |
| --- | --- | --- |
| 2005 | The controller is installed and in operation from then on | EASY |
| July 2009 (last changes October 2010) | Oldest version I found: Windows service with helper programs, `easy.cmd` and Telnet | Delphi 7, vendor DLL |
| 2010 to 2024 | In daily operation, carried through every Windows Server update | unchanged |
| 2024 | Several instances side by side, one service per controller | Delphi 7 |
| April 2026 | Rewrite as one service with several instances, REST API, web console | C#, .NET 8 |
| December 2026 | PlcDock: several controllers in one instance, own protocol, cascading, shared port | Java, Docker |

## 2005 and 2009: the controller and the Delphi service

The controller has been in operation since I installed it in 2005, and the software for it probably started then. The oldest version I have found so far is from July 2009 (27 July 2009 by the file dates, last changes October 2010); I am still looking for older backups. It is a Delphi program, written as a Windows service with helper programs: a console process that was the only one to use the vendor's EASY_COM library and the serial line, an HTTP task and a Telnet task that handed their commands to it through named pipes, and a small settings program. It already offered the `easy.cmd` HTTP interface and the Telnet console, and the interface is kept in PlcDock for compatibility with existing clients.

The whole command structure (server tasks, console commands such as `show configuration`, `tell`, `load` and `quit`, and the way they are called) follows the IBM Domino server, which I knew well as a Principal Certified Lotus Professional in administration and in development. The commands are still the same in PlcDock today.

![The settings program of the Delphi version](history/delphi-settings.png)

*The settings program of the Delphi version. This is a reconstruction, not a screenshot: layout, captions and values come from the form file (`frmEasySettings.dfm`), the original skin and icons are not reproduced and the values are examples.*

![A Telnet session with the Delphi version](history/delphi-telnet.png)

*A Telnet session with the Delphi version. This is a reconstruction, not a recording: the texts come from the string resources of the program (copyright line, `show server`, `show tasks`, `help`), the values (directory, uptime, ports) are examples.*

## 2010 to 2024: years of operation

After October 2010 the program stayed as it was until 2024. I kept it running through every Windows Server update, and it did its work in the background all that time.

## 2024: several instances

I extended the Delphi version, still in Delphi 7, so that several instances could be installed side by side. Several controllers that were not networked with each other hung on different COM ports and had to be addressed separately, so each needed its own service with its own COM port and its own HTTP port. That was the first step towards several controllers.

## April 2026: .NET

I rewrote it in C# on .NET 8 (EasyComServer, a Windows service, version 2.0.0 of 7 April 2026). The Delphi version had become harder and harder to maintain, and its compatibility could not be guaranteed for much longer, so I used the opportunity to port it quickly with the help of AI. It put the idea into one service: several instance blocks in one configuration, each with its own HTTP and Telnet port and its own COM port. The rewrite also added the REST API under `/api/v1`, a web console and an installer.

![The web console of the .NET version](history/dotnet-console.png)

*The web console of the .NET version, rendered from its original files against a simulated server.*

## Today: PlcDock

Both earlier versions depended on the vendor library, a Windows machine and the single connection that the serial adapter accepts. PlcDock takes the idea to its conclusion and replaces them: one instance serves several controllers, each below its own folder, and it speaks the EASY serial protocol itself, runs on Linux, macOS and Docker, and its capture endpoint lets the vendor software share the adapter. It also saves a Windows license, and since Docker runs anyway, it is the obvious solution.

Two things are new. PlcDock servers can be cascaded: an instance can use the capture endpoint of another instance as its adapter. And the vendor software can run in parallel on the same port: with the setting that allows several clients at the same time, their requests take turns on the serial line, and identical reads within one second from different clients are answered once, while the same client asking again is asked fresh.

Beyond testing, the cascade is a development tool. One PlcDock runs in production; a second one on my development machine uses its capture endpoint as its adapter, and I attach the vendor software to that second instance. That way I can record protocols on the development machine without touching the production server. The protocol work is not finished, and this is how I still learn the last details.

The earlier versions were also what made the first tests possible, before PlcDock could share the port.

![The three versions side by side](history-architecture.svg)

![The web console of PlcDock](history/plcdock-console.png)

*The web console of PlcDock (demo data).*

![The PLC Explorer of PlcDock with the active display](history/plcdock-explorer.png)

*The PLC Explorer of PlcDock showing the display of a simulated controller (demo data).*


# PlcDock-Geschichte

*Eine Idee, vier Generationen: von einem Delphi-Dienst 2009 zu einem Docker-Gateway heute, für eine Steuerung, die seit 2005 läuft.*

![Zeitstrahl von 2009 bis 2026](history-timeline.svg)

| Wann | Was | Technik |
| --- | --- | --- |
| 2005 | Die Steuerung wird eingebaut und ist seitdem in Betrieb | EASY |
| Juli 2009 (letzte Änderungen Oktober 2010) | Älteste gefundene Version: Windows-Dienst mit Hilfsprogrammen, `easy.cmd` und Telnet | Delphi 7, Hersteller-DLL |
| 2010 bis 2024 | Im täglichen Betrieb, über jedes Windows-Server-Update mitgenommen | unverändert |
| 2024 | Mehrere Instanzen nebeneinander, ein Dienst je Steuerung | Delphi 7 |
| April 2026 | Neufassung als ein Dienst mit mehreren Instanzen, REST-API, Web-Konsole | C#, .NET 8 |
| Dezember 2026 | PlcDock: mehrere Steuerungen in einer Instanz, eigenes Protokoll, Kaskadierung, geteilter Port | Java, Docker |

## 2005 und 2009: die Steuerung und der Delphi-Dienst

Die Steuerung ist seit dem Einbau 2005 in Betrieb, und die Software dafür ist vermutlich damals entstanden. Die älteste Version, die ich bisher gefunden habe, stammt von Juli 2009 (27. Juli 2009 nach den Dateidaten, letzte Änderungen Oktober 2010); nach älteren Sicherungen suche ich noch. Es ist ein Delphi-Programm, geschrieben als Windows-Dienst mit Hilfsprogrammen: ein Konsolenprozess, der als einziger die EASY_COM-Bibliothek des Herstellers und die serielle Leitung nutzte, eine HTTP- und eine Telnet-Aufgabe, die ihre Befehle über benannte Pipes an ihn weitergaben, und ein kleines Einstellungsprogramm. Sie bot schon die HTTP-Schnittstelle `easy.cmd` und die Telnet-Konsole; die Schnittstelle bleibt in PlcDock aus Kompatibilität zu bestehenden Clients erhalten.

Die ganze Kommandostruktur (Server-Aufgaben, Konsolenbefehle wie `show configuration`, `tell`, `load` und `quit` und die Art, sie aufzurufen) folgt dem IBM-Domino-Server, den ich als Principal Certified Lotus Professional in Administration und in Entwicklung gut kannte. Die Befehle sind in PlcDock bis heute dieselben.

![Das Einstellungsprogramm der Delphi-Version](history/delphi-settings.png)

*Das Einstellungsprogramm der Delphi-Version. Das ist eine Rekonstruktion, kein Screenshot: Anordnung, Beschriftungen und Werte stammen aus der Formulardatei (`frmEasySettings.dfm`); Skin und Symbole des Originals sind nicht nachgebildet, die Werte sind Beispiele.*

![Eine Telnet-Sitzung mit der Delphi-Version](history/delphi-telnet.png)

*Eine Telnet-Sitzung mit der Delphi-Version. Das ist eine Rekonstruktion, keine Aufzeichnung: Die Texte stammen aus den Textressourcen des Programms (Copyright-Zeile, `show server`, `show tasks`, `help`), die Werte (Verzeichnis, Laufzeit, Ports) sind Beispiele.*

## 2010 bis 2024: Jahre im Betrieb

Nach Oktober 2010 blieb das Programm bis 2024 so, wie es war. Ich habe es über jedes Windows-Server-Update mitgenommen und am Laufen gehalten, und es hat die ganze Zeit im Hintergrund seine Arbeit getan.

## 2024: mehrere Instanzen

Ich habe die Delphi-Version erweitert, noch in Delphi 7, damit sich mehrere Instanzen nebeneinander installieren lassen. Mehrere Steuerungen, die nicht untereinander vernetzt waren, hingen an verschiedenen COM-Ports und mussten getrennt angesprochen werden. Dafür brauchte jede einen eigenen Dienst mit eigenem COM-Port und eigenem HTTP-Port. Das war der erste Schritt zu mehreren Steuerungen.

## April 2026: .NET

Ich habe es in C# auf .NET 8 neu geschrieben (EasyComServer, ein Windows-Dienst, Version 2.0.0 vom 7. April 2026). Die Delphi-Version war immer schwerer zu warten, und ihre Kompatibilität ließ sich auf absehbare Zeit nicht mehr sicherstellen. Deshalb habe ich die Gelegenheit genutzt, sie mit Hilfe von KI schnell zu portieren. Es fasste den Gedanken in einem Dienst zusammen: mehrere Instanzblöcke in einer Konfiguration, jeder mit eigenem HTTP- und Telnet-Port und eigenem COM-Port. Die Neufassung brachte außerdem die REST-API unter `/api/v1`, eine Web-Konsole und ein Installationsprogramm.

![Die Web-Konsole der .NET-Version](history/dotnet-console.png)

*Die Web-Konsole der .NET-Version, aus ihren Originaldateien gegen einen simulierten Server gerendert.*

## Heute: PlcDock

Beide früheren Versionen hingen von der Herstellerbibliothek, einem Windows-Rechner und der einen Verbindung ab, die der serielle Adapter zulässt. PlcDock führt den Gedanken konsequent weiter und löst sie ab: Eine Instanz bedient mehrere Steuerungen, jede unter einem eigenen Ordner, und es spricht das serielle EASY-Protokoll selbst, läuft unter Linux, macOS und Docker, und sein Capture-Endpunkt lässt die Herstellersoftware den Adapter mitbenutzen. Das spart außerdem eine Windows-Lizenz, und da Docker ohnehin läuft, ist es die naheliegendste Lösung.

Neu sind zwei Dinge. PlcDock-Server lassen sich kaskadieren: Eine Instanz kann den Capture-Endpunkt einer anderen Instanz als ihren Adapter nutzen. Und die Herstellersoftware kann parallel am selben Port laufen: Mit der Einstellung, die mehrere Clients gleichzeitig erlaubt, kommen ihre Anfragen abwechselnd auf der seriellen Leitung dran, und gleiche Lesezugriffe verschiedener Clients innerhalb einer Sekunde werden nur einmal beantwortet, während derselbe Client bei erneuter Frage neu abgefragt wird.

Über das Testen hinaus ist die Kaskade ein Entwicklungswerkzeug. Ein PlcDock läuft produktiv; ein zweiter auf meinem Entwicklungsrechner nutzt dessen Capture-Endpunkt als Adapter, und an diese zweite Instanz hänge ich die Herstellersoftware. So kann ich Protokolle auf dem Entwicklungsrechner mitschneiden, ohne den produktiven Server anzufassen. Die Arbeit am Protokoll ist nicht abgeschlossen, und so lerne ich die letzten Einzelheiten.

Die früheren Versionen machten auch die ersten Tests möglich, bevor PlcDock den Port teilen konnte.

![Die drei Versionen nebeneinander](history-architecture.svg)

![Die Web-Konsole von PlcDock](history/plcdock-console.png)

*Die Web-Konsole von PlcDock (Demodaten).*

![Der PLC-Explorer von PlcDock mit dem aktiven Display](history/plcdock-explorer.png)

*Der PLC-Explorer von PlcDock mit dem Display einer simulierten Steuerung (Demodaten).*
