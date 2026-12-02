# syntax=docker/dockerfile:1
# TwerkOS in one image: Phase Two's Keycloak (keycloak-orgs, idp-wizard, the Admin Portal, ...) plus the
# TwerkOS extension, admin UI and sign-in theme, built from this repository.
#
#   docker build -t twerkos .
#
# The image holds no demo settings: no admin account, no environments, no HTTP-only mode. Production:
# `start --optimized` (the default command) with Postgres (docs/docker.md). Trying it: `start-dev` with
# the demo template mounted (docs/quickstart.md).

# ---------------------------------------------------------------------------------------- build
FROM --platform=$BUILDPLATFORM node:24.12.0-bookworm-slim AS node
FROM --platform=$BUILDPLATFORM maven:3.9.11-eclipse-temurin-21 AS build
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

# ---------------------------------------------------------------------------------------- image
# Phase Two's Keycloak 26.8.2 with the Phase Two extensions it ships (keycloak-orgs 0.200, keycloak-events
# 0.70, keycloak-magic-link 0.95, keycloak-themes 0.97, phasetwo-idp-wizard 0.65, phasetwo-admin-portal
# 0.66). Pinned by digest, the build of 2026-11-26: Phase Two moves the 26.8.2 tag as it releases.
FROM quay.io/phasetwo/phasetwo-keycloak:26.8.2@sha256:ae0b8b4b180f3c3e9d7d444632e96071979111b1817cd5d7b61bb2698061f77a
COPY --chmod=644 --from=build /src/extension/target/keycloak-workos-compat.jar /opt/keycloak/providers/
COPY --chmod=644 --from=build /src/dashboard/target/twerkos-dashboard.jar /opt/keycloak/providers/
COPY --chmod=644 --from=build /src/login-theme/dist_keycloak/twerkos-login-theme.jar /opt/keycloak/providers/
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
