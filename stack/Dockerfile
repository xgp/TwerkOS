# Keycloak 26.8.2 plus the Phase Two extensions shipped in quay.io/phasetwo/phasetwo-keycloak:26.8.2,
# with keycloak-orgs upgraded from the bundled 0.196 to the released 0.197 (Maven Central, unchanged).
# The compatibility extension is mounted at runtime from ../extension/target (see docker-compose.yml);
# `start` re-augments automatically when the provider set changes.
FROM quay.io/phasetwo/phasetwo-keycloak:26.8.2 AS phasetwo

FROM quay.io/keycloak/keycloak:26.8.2
COPY --from=phasetwo /opt/keycloak/providers/ /opt/keycloak/providers/
COPY --from=phasetwo /opt/keycloak/themes/ /opt/keycloak/themes/
USER root
RUN rm -f /opt/keycloak/providers/io.phasetwo.keycloak-keycloak-orgs-0.196.jar /opt/keycloak/providers/README.md
COPY keycloak-orgs-0.197.jar /opt/keycloak/providers/io.phasetwo.keycloak-keycloak-orgs-0.197.jar
USER 1000
RUN /opt/keycloak/bin/kc.sh build --db=postgres --health-enabled=true --features-disabled=organization
