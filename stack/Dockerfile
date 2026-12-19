# syntax=mirror.gcr.io/docker/dockerfile:1
# The development stack's Keycloak: Phase Two's image as released, with the Phase Two extensions it
# ships (keycloak-orgs 0.210, keycloak-scim-server 1.10.0.2, keycloak-events 0.75, keycloak-magic-link
# 0.103, keycloak-themes 0.109, phasetwo-idp-wizard 0.68, phasetwo-admin-portal 0.68). The TwerkOS JARs
# are mounted at runtime from ../extension/target, ../dashboard/target and ../login-theme/dist_keycloak
# (see docker-compose.yml); `start` re-augments automatically when the provider set changes.
# Pinned by digest: the build of 2026-12-18. The packaged image (../Dockerfile) uses the same base.
FROM quay.io/phasetwo/phasetwo-keycloak:26.8.3.1797620458@sha256:2c789f0bc9fac1c5bb3f755a9db7020ebb2207925eb1cfdd82a3954c816e7c4e
RUN /opt/keycloak/bin/kc.sh build --db=postgres --health-enabled=true --features-disabled=organization
