package io.phasetwo.keycloak.workos.model;

import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.containers.MariaDBContainer;
import org.testcontainers.containers.Network;

/** The changelog and the WorkOS API on MariaDb. */
class MariaDbCompatibilityTest extends AbstractDbCompatibilityTest {
  @Override
  protected JdbcDatabaseContainer<?> createDbContainer(Network network) {
    return new MariaDBContainer<>("mariadb:11.4")
        .withDatabaseName("keycloak")
        .withUsername("keycloak")
        .withPassword("keycloak")
        .withNetwork(network)
        .withNetworkAliases("mariadb-db");
  }

  @Override
  protected String getDbVendor() {
    return "mariadb";
  }

  @Override
  protected String getDbInternalUrl() {
    return "jdbc:mariadb://mariadb-db:3306/keycloak";
  }
}
