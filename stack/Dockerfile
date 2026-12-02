# The development stack's Keycloak: Phase Two's image as released, with the Phase Two extensions it
# ships (keycloak-orgs 0.200, keycloak-events 0.70, keycloak-magic-link 0.95, keycloak-themes 0.97,
# phasetwo-idp-wizard 0.65, phasetwo-admin-portal 0.66). The TwerkOS JARs are mounted at runtime from
# ../extension/target, ../dashboard/target and ../login-theme/dist_keycloak (see docker-compose.yml);
# `start` re-augments automatically when the provider set changes.
# Pinned by digest: Phase Two moves the 26.8.2 tag as it releases. This is the build of 2026-11-26.
# The packaged image (../Dockerfile) uses the same base.
FROM quay.io/phasetwo/phasetwo-keycloak:26.8.2@sha256:ae0b8b4b180f3c3e9d7d444632e96071979111b1817cd5d7b61bb2698061f77a
RUN /opt/keycloak/bin/kc.sh build --db=postgres --health-enabled=true --features-disabled=organization
