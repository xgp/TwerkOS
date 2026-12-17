# syntax=mirror.gcr.io/docker/dockerfile:1
# The development stack's Keycloak: Phase Two's image as released, with the Phase Two extensions it
# ships (keycloak-orgs 0.200, keycloak-events 0.70, keycloak-magic-link 0.95, keycloak-themes 0.97,
# phasetwo-idp-wizard 0.65, phasetwo-admin-portal 0.66). The TwerkOS JARs are mounted at runtime from
# ../extension/target, ../dashboard/target and ../login-theme/dist_keycloak (see docker-compose.yml);
# `start` re-augments automatically when the provider set changes.
# Pinned by digest: Phase Two moves the 26.8.2 tag as it releases. This is the build of 2026-11-26.
# The packaged image (../Dockerfile) uses the same base.
FROM quay.io/phasetwo/phasetwo-keycloak:26.8.2@sha256:ae0b8b4b180f3c3e9d7d444632e96071979111b1817cd5d7b61bb2698061f77a
# keycloak-orgs 0.211 and keycloak-scim-server 1.10.0.2 for Directory Sync, swapped in as in ../Dockerfile
# (no phasetwo-keycloak build ships them yet); pinned by SHA-256. The old JARs are emptied, not removed:
# the base image is already built, and Keycloak's launcher opens every JAR of that build before
# `kc.sh build` can run, so a missing one stops it. Each becomes an empty zip that provides nothing.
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
RUN /opt/keycloak/bin/kc.sh build --db=postgres --health-enabled=true --features-disabled=organization
