package io.phasetwo.keycloak.workos.model;

import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.PostgreSQLContainer;

/** The changelog and the WorkOS API on Postgres. */
class PostgresCompatibilityTest extends AbstractDbCompatibilityTest {
  @Override
  protected JdbcDatabaseContainer<?> createDbContainer(Network network) {
    return new PostgreSQLContainer<>("postgres:17")
        .withDatabaseName("keycloak")
        .withUsername("keycloak")
        .withPassword("keycloak")
        .withNetwork(network)
        .withNetworkAliases("postgres-db");
  }

  @Override
  protected String getDbVendor() {
    return "postgres";
  }

  @Override
  protected String getDbInternalUrl() {
    return "jdbc:postgresql://postgres-db:5432/keycloak";
  }
}
