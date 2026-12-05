# MANUAL=skip leaves out the manual (PDF and its pictures), for quick local builds; the footer then has no PDF link.
ARG MANUAL=full
# The Git repository of the sources, passed as the build context "git" (compose.yaml, scripts/image.sh, the release
# workflow): only the commit and its date for the footer of the manual PDF. A plain "docker build" gets this empty stage.
FROM scratch AS git

# The version comes from the Git tag of the sources (scripts/version.sh); a plain "docker build" has no "git" context and
# builds 0.0.0-SNAPSHOT.
FROM --platform=$BUILDPLATFORM alpine:3.24 AS version
RUN apk add --no-cache git
RUN --mount=type=bind,from=git,target=/repo.git --mount=type=bind,target=/w \
    GIT_DIR=/repo.git GIT_WORK_TREE=/w sh /w/scripts/version.sh > /version && cat /version

# Build: mvn package inside the image; the runtime is a plain JRE running as an unprivileged user.
# The jar does not depend on the target platform: built natively, also when building for another one.
FROM --platform=$BUILDPLATFORM maven:3.10.0-eclipse-temurin-27 AS build
WORKDIR /build
COPY pom.xml README.md README.de.md LICENSE THIRD_PARTY_NOTICES.md SECURITY.md CONTRIBUTING.md TRADEMARKS.md AGENTS.md Dockerfile compose.yaml ./
COPY tools/e60dump.py tools/wire-proxy.cjs ./tools/
COPY examples/e60 ./examples/e60
COPY docs/manual ./docs/manual
COPY docs/reference ./docs/reference
RUN mvn -B dependency:go-offline
COPY src ./src
COPY --from=version /version /version
RUN mvn -B -DskipTests package -Drevision="$(cat /version)"

FROM --platform=$BUILDPLATFORM node:26-bookworm-slim AS node-native

# Whether the sources differ from the commit: the build context (without what .dockerignore leaves out) against the "git" context.
FROM --platform=$BUILDPLATFORM alpine:3.24 AS buildstate
RUN apk add --no-cache git
RUN --mount=type=bind,from=git,target=/repo.git --mount=type=bind,target=/w \
    { GIT_DIR=/repo.git GIT_WORK_TREE=/w git -c safe.directory='*' -c core.fileMode=false diff --quiet HEAD -- . 2>/dev/null || echo snapshot; } > /state

# The runtime layer without the application: the inventory of everything installed in it (/app/legal/components.json,
# shown on the licenses page) is made here. Node.js only runs the inventory script and is not part of the image.
# Node.js (of the target platform) only runs the inventory script and is not part of the image.
FROM node:26-bookworm-slim AS node

FROM eclipse-temurin:27-jre AS runtime
RUN mkdir -p /app /data && chown -R 8083:8083 /app /data
# Node 26 needs libatomic.so.1, which the Temurin image does not ship; the package stays in the image and the inventory lists it.
RUN apt-get update && apt-get install -y --no-install-recommends libatomic1 && rm -rf /var/lib/apt/lists/*
COPY --from=node /usr/local/bin/node /tmp/node
# The fonts of the manual (third-party/fonts): only their licenses are listed by the inventory.
COPY third-party/fonts /app/fonts
COPY scripts/license-inventory.mjs /tmp/license-inventory.mjs
RUN /tmp/node /tmp/license-inventory.mjs && rm /tmp/node /tmp/license-inventory.mjs

# The user manual (docs/manual) as PDF: the pictures are taken again from the jar built above with the demo data
# (scripts/docs.sh: simulated PLCs, examples/e60), then scripts/manual-pdf.sh makes the PDF from docs/manual/MANUAL.md and the reference chapters as they are
# in the working tree. Built natively, also for another platform.
FROM build AS manual-full
# The manual is made in the HTML design (docs/manual/style-html, fonts in third-party/fonts): pandoc 3 makes HTML, Chromium prints it.
RUN apt-get update && apt-get install -y --no-install-recommends git curl pandoc fonts-dejavu-core libatomic1 \
    && rm -rf /var/lib/apt/lists/* && git config --global safe.directory '*'
COPY --from=node-native /usr/local/bin/node /usr/local/bin/node
COPY --from=node-native /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/npm
RUN ln -s ../lib/node_modules/npm/bin/npm-cli.js /usr/local/bin/npm && ln -s ../lib/node_modules/npm/bin/npx-cli.js /usr/local/bin/npx
ENV PLAYWRIGHT_BROWSERS_PATH=/ms-playwright
COPY tools/docs/package.json ./tools/docs/
RUN cd tools/docs && npm install --no-audit --no-fund --silent && npx playwright install --with-deps chromium
COPY scripts/docs.sh scripts/manual-pdf.sh scripts/license-appendix.mjs ./scripts/
COPY tools/docs ./tools/docs
COPY third-party/fonts ./third-party/fonts
# The inventory of the runtime layer: the PDF lists the same components as the licenses page (fonts included).
COPY --from=runtime /app/legal/components.json /legal/components.json
# "snapshot" when the sources have uncommitted changes (the build id of the manual's file name), else empty.
COPY --from=buildstate /state /state
RUN --mount=type=bind,from=git,target=/repo.git mkdir -p /out \
    && if git --git-dir=/repo.git rev-parse -q --verify HEAD >/dev/null; then \
      export DOCS_COMMIT=$(git --git-dir=/repo.git rev-parse HEAD) DOCS_STAMP=$(git --git-dir=/repo.git show -s --format=%ct HEAD); \
    fi \
    && PLCDOCK_VERSION="$(cat /version)" DOCS_STATE="$(cat /state)" LICENSE_INVENTORY=/legal/components.json DOCS_PDF=/out/plcdock-manual.pdf sh scripts/docs.sh \
    && cp -r docs/manual/images /out/images

FROM alpine:3.24 AS manual-skip
RUN mkdir /out

FROM manual-${MANUAL} AS manual

# Only the manual as files (scripts/manual.sh: docker buildx build --target manual-export --output ...), without the image.
FROM scratch AS manual-export
COPY --from=manual /out/ /

# The jar with the manual: the pictures and the PDF of the manual stage go into the jar (static/docs/manual), so the
# jar is packaged again; without a manual (MANUAL=skip) the first jar stays.
FROM build AS package
COPY --from=manual /out/ ./docs/manual/
RUN if [ -f docs/manual/plcdock-manual.pdf ]; then mvn -B -DskipTests package -Drevision="$(cat /version)"; fi \
    && cp target/plcdock-*.jar /plcdock.jar

FROM runtime
COPY --from=package --chown=8083:8083 /plcdock.jar /app/app.jar
USER 8083:8083
# Settings, logs and history all live in /data
ENV PLCDOCK_CONFIG_DIR=/data SERVER_ADDRESS=0.0.0.0 SERVER_PORT=8083
EXPOSE 8083 100-109
VOLUME /data
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
