# Keycloak 26.8.2 plus the Phase Two extensions shipped in quay.io/phasetwo/phasetwo-keycloak:26.8.2,
# with keycloak-orgs upgraded from the bundled 0.196 to the released 0.197 (Maven Central, unchanged).
# The compatibility extension is mounted at runtime from ../extension/target (see docker-compose.yml);
# `start` re-augments automatically when the provider set changes.
# Pinned by digest: Phase Two moves the 26.8.2 tag as it releases (by 2026-12-01 it carried keycloak-orgs
# 0.200). This is the build the admin UI's step 0 validated (docs/admin-ui/validation.md): keycloak-orgs
# 0.196 (replaced below), keycloak-events 0.66, keycloak-magic-link 0.94, keycloak-themes 0.94,
# phasetwo-idp-wizard 0.63, phasetwo-admin-portal 0.66.
FROM quay.io/phasetwo/phasetwo-keycloak:26.8.2@sha256:c114619e6ddf0f5e0e00353f5556749f05f96257c75573047d0a4c6d9c751d08 AS phasetwo

FROM quay.io/keycloak/keycloak:26.8.2
COPY --from=phasetwo /opt/keycloak/providers/ /opt/keycloak/providers/
COPY --from=phasetwo /opt/keycloak/themes/ /opt/keycloak/themes/
USER root
RUN rm -f /opt/keycloak/providers/io.phasetwo.keycloak-keycloak-orgs-*.jar /opt/keycloak/providers/README.md
COPY keycloak-orgs-0.197.jar /opt/keycloak/providers/io.phasetwo.keycloak-keycloak-orgs-0.197.jar
USER 1000
RUN /opt/keycloak/bin/kc.sh build --db=postgres --health-enabled=true --features-disabled=organization
