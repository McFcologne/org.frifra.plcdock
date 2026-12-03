# Changelog

## 0.1.0

First release.

- Gateway for Eaton/Moeller EASY controllers (easy800 family) behind a serial-to-Ethernet adapter, over RFC 2217 or a raw TCP socket.
- Several PLCs on one server, each under its own path; `easy.cmd` interface, REST API under `/api/v1` with OpenAPI and Swagger page.
- Web console with live log, history, marker and object lists, and a live view of contacts and coils.
- Project viewer for easySoft `.e60` files with circuit diagrams; E60 editor (experimental): toolbar, draggable element palette, change contacts, coils and row comments.
- Capture endpoints (one port per PLC from 100 on, plus virtual mock boards) that share the adapters with COM port software, with recording and a live view.
- Administrator sign-in, optional Basic Auth for the API, IP whitelist, audit log; settings export and import (encrypted with a password, AES-256-GCM, checked on import).
- Docker image for amd64 and arm64 with the user manual as PDF.
