# Third-party notices

PlcDock's own source code is licensed under the [Apache License 2.0](LICENSE).
This file records the separately licensed material bundled with a source or
binary distribution. It is deliberately separate from `LICENSE`: the Apache grant
does not relicense any third-party work.

| Material | Location | License | Source / required notice |
| --- | --- | --- | --- |
| Spring Boot 4.2.0, Spring Framework 7.1.0, Spring Security 7.2.0 | Maven runtime dependency | Apache-2.0 | [Spring Boot](https://github.com/spring-projects/spring-boot/blob/main/LICENSE.txt) |
| Apache MINA SSHD 2.19.0 (sshd-core, sshd-common) | Maven runtime dependency | Apache-2.0 | [Apache MINA SSHD](https://github.com/apache/mina-sshd/blob/master/LICENSE.txt) |
| Apache Tomcat Embed 10.1.55 (core, el, websocket) | Maven runtime dependency | Apache-2.0 | [Apache Tomcat](https://www.apache.org/licenses/LICENSE-2.0) |
| Jackson 3.1.x (annotations 2.21) | Maven runtime dependency | Apache-2.0 | [FasterXML/Jackson](https://github.com/FasterXML/jackson/blob/2.x/LICENSE) |
| Micrometer 1.15.12 (commons, observation) | Maven runtime dependency | Apache-2.0 | [Micrometer](https://github.com/micrometer-metrics/micrometer/blob/main/LICENSE) |
| Apache Log4j API and log4j-to-slf4j 2.24.3 | Maven runtime dependency | Apache-2.0 | [Apache Log4j](https://logging.apache.org/log4j/2.x/) |
| SnakeYAML 2.4 | Maven runtime dependency | Apache-2.0 | [SnakeYAML](https://bitbucket.org/snakeyaml/snakeyaml) |
| Logback 1.5.34 | Maven runtime dependency | EPL-1.0 or LGPL-2.1 (used under the EPL-1.0) | [Logback](https://logback.qos.ch/license.html) |
| SLF4J 2.0.18 (including jcl-over-slf4j) | Maven runtime dependency | MIT | [SLF4J](https://www.slf4j.org/license.html) |
| Jakarta Annotations API 2.1.1 | Maven runtime dependency | EPL-2.0 or GPL-2.0-only with Classpath Exception | [Jakarta Annotations](https://github.com/jakartaee/common-annotations-api/blob/master/LICENSE.md) |
| Swagger UI 5.32.2 distribution and favicon | `src/main/resources/static/lib/swagger-ui*`, `src/main/resources/static/img/swagger-favicon-*` | Apache-2.0 | Copyright 2020-2021 SmartBear Software Inc.; license text and NOTICE in `static/lib/swagger-ui-LICENSE.txt` and `swagger-ui-NOTICE.txt`; the licenses of the bundled libraries in `swagger-ui-bundle.js.LICENSE.txt`; [source](https://github.com/swagger-api/swagger-ui) |
| marked 12.0.2 | `src/main/resources/static/lib/marked.min.js` | MIT | Copyright (c) 2011-2024 Christopher Jeffrey; [source](https://github.com/markedjs/marked) |
| github-markdown-css | `src/main/resources/static/lib/github-markdown-*.css` | MIT | Copyright (c) Sindre Sorhus; [source](https://github.com/sindresorhus/github-markdown-css) |
| Barlow font family | `src/main/resources/static/fonts/barlow-*.woff2` | SIL OFL-1.1 | Copyright 2017 The Barlow Project Authors; license text in `static/fonts/barlow-OFL.txt`; [source](https://github.com/jpt/barlow) |
| Share Tech Mono | `src/main/resources/static/fonts/share-tech-mono.woff2` | SIL OFL-1.1 | Copyright (c) 2012 Carrois Type Design, Ralph du Carrois; license text in `static/fonts/share-tech-mono-OFL.txt`; [source](https://fonts.google.com/specimen/Share+Tech+Mono) |
| Space Grotesk 2.000, Inter 4.001, JetBrains Mono 2.211 | `third-party/fonts/` and, as copies, `src/main/resources/static/fonts/` (PDF manual and application) | SIL OFL-1.1 | Copyright The Space Grotesk, Inter and JetBrains Mono Project Authors; license texts, source and changes in `third-party/fonts/`; [source](https://github.com/google/fonts) |
| oled-font-5x7 (5x7 dot-matrix glyph data) | `src/main/resources/static/js/lcdfont.js` | MIT | Copyright (c) 2014 Suz Hinton; [source](https://github.com/noopkat/oled-font-5x7) |
| MFD display pixel font (8x16, codes 0-255) | `src/main/resources/static/data/mfd-font-8x16.json`, `static/fonts/mfd-lcd.*` | PlcDock's own work (Apache-2.0) | Glyph pixels measured from screenshots of a controller display; the display font of the device hardware is a plain pixel font. Rebuilt by `tools/font-from-screens.py` and `tools/font-to-ttf.py` |
| EASY 8xx display dot font (5x7 glyph, rectangular dots, 6-dot cell) | `src/main/resources/static/data/easy8xx-font.json` | PlcDock's own work (Apache-2.0) | 12 glyphs (`a e i m r 0 1 2 3 6 : -`) read from full-size photos of a real EASY 819; 16 glyphs (`. = @ N W Y [ \ ] b d f h n t w`) chosen by the maintainer by comparing candidates with the real device; all others follow the common 5x7 dot-matrix convention and were compared by eye with photos of real devices, so they are assumptions. Rebuilt by `tools/easy8xx-font.py` |

The optional probe (`probe.ps1`) calls Eaton's `EASY_COM.dll`. The DLL is **not** part of this repository or of any
release or image. A user downloads it from Eaton (`plcdock.probe-dll-url`) and uses it under Eaton's own license conditions
("License conditions", `AM_EASY_COM_G.pdf`). Eaton's header files and manuals are not included either.

Every release carries a CycloneDX SBOM of the Maven runtime dependencies (`plcdock-<version>.sbom.cdx.json`); the
front-end libraries and fonts above are not Maven dependencies and are listed only here.

The Docker image additionally contains the Eclipse Temurin JRE (GPL-2.0 with Classpath Exception) and the operating
system packages of its base image; their licenses are those of the upstream distributions. The manual PDF is built
with pandoc and Chromium in a build stage that is not part of the final image; it uses the fonts Space Grotesk, Inter and JetBrains Mono (SIL OFL-1.1, listed above) and DejaVu for a few symbols (Bitstream Vera license). The licenses of the libraries inside the image are listed on the *Licenses & notices* page of the application.

The source archives of Apache-2.0 components include the Apache License 2.0
and, where supplied, a `NOTICE` file. A release process must retain those
notices alongside the corresponding artifacts. Before a tagged release, record
the exact Maven dependency versions and the Swagger UI distribution version in
the generated SBOM or release notes.

## Material intentionally not bundled

No Eaton/Moeller binary, easySoft installation, vendor PDF,
vendor screenshot, customer project, or public Eaton sample is part of this
repository or its release artifacts. The E60 examples are generated by the
writer in this repository; they contain no customer program.

## Full text: github-markdown-css (MIT)

`src/main/resources/static/lib/github-markdown-*.css`, Copyright (c) Sindre Sorhus, <https://github.com/sindresorhus/github-markdown-css/blob/main/license>:

Copyright (c) Sindre Sorhus

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
