# Changelog

## 0.2.0

A maintenance release: the platform is up to date and the code is hardened, there are no functional changes for users.

- Spring Boot 4.2 (Spring Framework 7.1, Spring Security 7.2) with Jackson 3.
- Java 27 for the build, the runtime image and CI; Node 26 for the documentation tools and the license inventory.
- The version is taken from the Git tag: the footer, the file names of the image files and the manual show `0.2.0` on a release and, for a build between two releases, for example `0.2.0-3-g503ce5c`.
- Security hardening: all findings of the CodeQL code scanning are resolved. Byte values in the EASY frames are range-checked, project and log files are only read from their own directories, the 404 response of `easy.cmd` no longer repeats the folder name, and `easy.cmd` responses are sent with `nosniff`.
- Dependency updates (Maven, npm, Alpine 3.24), kept current by Dependabot.
- The Docker Hub short description fits the 100-character limit.
- Documentation refresh: the manual screenshots were regenerated from the simulated PLC demo.

## 0.1.0

First release.

- Gateway for Eaton/Moeller EASY controllers (easy800 family) behind a serial-to-Ethernet adapter, over RFC 2217 or a raw TCP socket.
- Several PLCs on one server, each under its own path; `easy.cmd` interface, REST API under `/api/v1` with OpenAPI and Swagger page.
- Web console with live log, history, marker and object lists, and a live view of contacts and coils.
- Project viewer for easySoft `.e60` files with circuit diagrams; E60 editor (experimental): toolbar, draggable element palette, change contacts, coils and row comments.
- Capture endpoints (one port per PLC from 100 on, plus virtual mock boards) that share the adapters with COM port software, with recording and a live view.
- Administrator sign-in, optional Basic Auth for the API, IP whitelist, audit log; settings export and import (encrypted with a password, AES-256-GCM, checked on import).
- Docker image for amd64 and arm64 with the user manual as PDF.
