# syntax=mirror.gcr.io/docker/dockerfile:1
# TwerkOS in one image: Phase Two's Keycloak (keycloak-orgs, idp-wizard, the Admin Portal, ...) plus the
# TwerkOS extension, admin UI and sign-in theme, built from this repository.
#
#   docker build -t twerkos .
#
# The image holds no demo settings: no admin account, no environments, no HTTP-only mode. Production:
# `start --optimized` (the default command) with Postgres (docs/docker.md). Trying it: `start-dev` with
# the demo template mounted (docs/quickstart.md).

# ---------------------------------------------------------------------------------------- build
# Docker Hub's official images, pulled from Google's mirror of Docker Hub (the same digests): CI
# runners share IP addresses, and Docker Hub refuses their anonymous pulls with 429.
FROM --platform=$BUILDPLATFORM mirror.gcr.io/library/node:24.12.0-bookworm-slim AS node
FROM --platform=$BUILDPLATFORM mirror.gcr.io/library/maven:3.9.11-eclipse-temurin-21 AS build
# The build runs once, on the builder's own platform: its output (JARs) is the same for every
# platform, and only the image stage below is built per platform (amd64, arm64).
# Node for the admin UI and the sign-in theme (Keycloakify packages the theme with Maven)
COPY --from=node /usr/local/ /usr/local/
RUN corepack enable pnpm && corepack prepare pnpm@10.33.2 --activate
ENV COREPACK_ENABLE_DOWNLOAD_PROMPT=0
WORKDIR /src
COPY . .
# the extension (no tests here: they need Docker; run them with mvn verify in extension/)
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -f extension/pom.xml package -DskipTests -Dspotless.check.skip=true
# the admin UI, packaged as a provider JAR (pnpm with the frozen lockfile)
RUN --mount=type=cache,target=/root/.m2 --mount=type=cache,target=/root/.local/share/pnpm/store \
    cd admin-ui && pnpm install --frozen-lockfile && pnpm run build \
 && cd ../dashboard && mvn -B -q package -DskipTests -Dskip.ui=true -Dspotless.check.skip=true
# the sign-in theme
RUN --mount=type=cache,target=/root/.m2 --mount=type=cache,target=/root/.local/share/pnpm/store \
    cd login-theme && pnpm install --frozen-lockfile && pnpm build-keycloak-theme

# ---------------------------------------------------------------------------------------- bcrypt
# keycloak-bcrypt (Apache-2.0, third party) verifies the bcrypt password hashes a WorkOS migration
# imports (.dev/decisions.md D-69). Pinned by version and SHA-256, and its build provenance checked with
# `gh attestation verify` against the release's own sigstore bundle (no GitHub login needed).
FROM --platform=$BUILDPLATFORM mirror.gcr.io/library/maven:3.9.11-eclipse-temurin-21 AS bcrypt
ARG BUILDARCH
ARG GH_VERSION=2.103.3
ARG KEYCLOAK_BCRYPT_VERSION=1.8.0
ARG KEYCLOAK_BCRYPT_SHA256=d7ec1c1d32c40d50e523089e9776feeaba4ac78ac8e810084ba58cf581cfb244
RUN set -eu; \
    case "$BUILDARCH" in \
      amd64) GH_SHA256=4c806978ffce1cec70853302a56d70ac6da4f19bae7adca4e1a8ab00633dd91d ;; \
      arm64) GH_SHA256=ee32df2323c8847f5fac6cb6b4b69ca75828e9329a8f22f677021f7b3306ce63 ;; \
      *) echo "no gh checksum for $BUILDARCH" >&2; exit 1 ;; \
    esac; \
    cd /tmp; \
    curl -fsSLo gh.tgz "https://github.com/cli/cli/releases/download/v${GH_VERSION}/gh_${GH_VERSION}_linux_${BUILDARCH}.tar.gz"; \
    echo "$GH_SHA256  gh.tgz" | sha256sum -c -; \
    tar -xzf gh.tgz; \
    base="https://github.com/leroyguillaume/keycloak-bcrypt/releases/download/v${KEYCLOAK_BCRYPT_VERSION}"; \
    mkdir -p /out; cd /out; \
    curl -fsSLO "$base/keycloak-bcrypt-${KEYCLOAK_BCRYPT_VERSION}.jar"; \
    curl -fsSLo /tmp/bundle.json "$base/keycloak-bcrypt-${KEYCLOAK_BCRYPT_VERSION}.jar.sigstore.json"; \
    echo "$KEYCLOAK_BCRYPT_SHA256  keycloak-bcrypt-${KEYCLOAK_BCRYPT_VERSION}.jar" | sha256sum -c -; \
    GH_CONFIG_DIR=/tmp/gh-config /tmp/gh_${GH_VERSION}_linux_${BUILDARCH}/bin/gh attestation verify \
      "keycloak-bcrypt-${KEYCLOAK_BCRYPT_VERSION}.jar" --bundle /tmp/bundle.json \
      --repo leroyguillaume/keycloak-bcrypt --source-ref "refs/tags/v${KEYCLOAK_BCRYPT_VERSION}"

# ---------------------------------------------------------------------------------------- image
# Phase Two's Keycloak 26.8.2 with the Phase Two extensions it ships (keycloak-orgs 0.200, keycloak-events
# 0.70, keycloak-magic-link 0.95, keycloak-themes 0.97, phasetwo-idp-wizard 0.65, phasetwo-admin-portal
# 0.66). Pinned by digest, the build of 2026-11-26: Phase Two moves the 26.8.2 tag as it releases.
FROM quay.io/phasetwo/phasetwo-keycloak:26.8.2@sha256:ae0b8b4b180f3c3e9d7d444632e96071979111b1817cd5d7b61bb2698061f77a
# Directory Sync needs keycloak-orgs 0.211 and keycloak-scim-server 1.10.0.2, which no phasetwo-keycloak
# build ships yet (17 Dec 2026: 0.205 and 0.207, with 1.7.0.1): the two JARs are swapped, from Maven
# Central, pinned by SHA-256 (stack/Dockerfile does the same). Drop this when the base image has them.
# The old JARs are emptied, not removed: the base image is already built, and Keycloak's launcher opens
# every JAR of that build before `kc.sh build` below can run, so a missing one stops it. Each becomes
# an empty zip that provides nothing.
RUN for j in keycloak-orgs-0.200 keycloak-scim-server-1.7.0.1; do \
      printf 'PK\005\006\000\000\000\000\000\000\000\000\000\000\000\000\000\000\000\000\000\000' \
        > /opt/keycloak/providers/io.phasetwo.keycloak-$j.jar; \
    done
ADD --chmod=644 --checksum=sha256:d02e46ef5e28af3d2fbaa0fae1044a767f7b9a59308a046a4f0242b5f1569687 \
    https://repo1.maven.org/maven2/io/phasetwo/keycloak/keycloak-orgs/0.211/keycloak-orgs-0.211.jar \
    /opt/keycloak/providers/io.phasetwo.keycloak-keycloak-orgs-0.211.jar
ADD --chmod=644 --checksum=sha256:6c769e679b7847b53e712c863267adc57697ea5b12ccaa71652e6b23771fabe8 \
    https://repo1.maven.org/maven2/io/phasetwo/keycloak/keycloak-scim-server/1.10.0.2/keycloak-scim-server-1.10.0.2.jar \
    /opt/keycloak/providers/io.phasetwo.keycloak-keycloak-scim-server-1.10.0.2.jar
COPY --chmod=644 --from=build /src/extension/target/keycloak-workos-compat.jar /opt/keycloak/providers/
COPY --chmod=644 --from=build /src/dashboard/target/twerkos-dashboard.jar /opt/keycloak/providers/
COPY --chmod=644 --from=build /src/login-theme/dist_keycloak/twerkos-login-theme.jar /opt/keycloak/providers/
COPY --chmod=644 --from=bcrypt /out/keycloak-bcrypt-*.jar /opt/keycloak/providers/
COPY --chmod=644 docker/keycloak.conf /opt/keycloak/conf/keycloak.conf

# Optimized for Postgres, the production database. `start-dev` (H2, HTTP) re-augments at start.
RUN /opt/keycloak/bin/kc.sh build --db=postgres

# Environment templates (docs/templates.md) mounted here are applied at start, each once per database.
# The image ships none.
RUN mkdir -p /opt/keycloak/data/twerkos-import

EXPOSE 8080 8443 9000
HEALTHCHECK --interval=10s --timeout=5s --start-period=120s --retries=12 \
  CMD ["bash", "-c", "exec 3<>/dev/tcp/localhost/9000 && printf 'GET /health/ready HTTP/1.0\\r\\n\\r\\n' >&3 && grep -q UP <&3"]
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
CMD ["start", "--optimized"]
