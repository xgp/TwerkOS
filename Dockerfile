# syntax=docker/dockerfile:1
# TwerkOS in one image: Phase Two's Keycloak (keycloak-orgs, idp-wizard, the Admin Portal, ...) plus the
# TwerkOS extension, admin UI and sign-in theme, built from this repository. Docker is all it needs:
#
#   docker build -t twerkos .
#   docker run --rm -p 8080:8080 twerkos
#
# then open http://localhost:8080/realms/master/twerkos/ (admin / admin). docs/docker.md has the rest,
# including Postgres with docker/docker-compose.yml.

# ---------------------------------------------------------------------------------------- build
FROM maven:3.9.11-eclipse-temurin-21 AS build
# Node for the admin UI and the sign-in theme (Keycloakify packages the theme with Maven)
COPY --from=node:24.12.0-bookworm-slim /usr/local/ /usr/local/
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

# Defaults for trying it; each is overridable with -e / environment:.
# The base image turns HTTP off with this variable, which outranks keycloak.conf
ENV KC_HTTP_ENABLED=true \
    # the first admin (master realm), who is also made an Admin of the TwerkOS team
    KC_BOOTSTRAP_ADMIN_USERNAME=admin \
    KC_BOOTSTRAP_ADMIN_PASSWORD=admin \
    # the environment the first start creates: its name, type, API hostname and public origin.
    # The admin UI answers on any other hostname (localhost); the environment's WorkOS API and
    # sign-in pages on this one.
    KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_SEED_ENVIRONMENT=Staging \
    KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_SEED_TYPE=staging \
    KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_SEED_HOSTNAME=127.0.0.1 \
    KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_SEED_ORIGIN=http://127.0.0.1:8080 \
    KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_SEED_TEAM_ADMIN=admin \
    # its first application's redirect URI (the AuthKit Next.js example's)
    KC_SPI_REALM_RESTAPI_EXTENSION_WORKOS_SEED_REDIRECT_URI=http://localhost:3000/callback

# Pre-built for H2. Another database (KC_DB=postgres) is picked up at start, which then re-augments
# once (about 20 seconds).
RUN /opt/keycloak/bin/kc.sh build

EXPOSE 8080 9000
HEALTHCHECK --interval=10s --timeout=5s --start-period=120s --retries=12 \
  CMD ["bash", "-c", "exec 3<>/dev/tcp/localhost/9000 && printf 'GET /health/ready HTTP/1.0\\r\\n\\r\\n' >&3 && grep -q UP <&3"]
ENTRYPOINT ["/opt/keycloak/bin/kc.sh"]
CMD ["start"]
