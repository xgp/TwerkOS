package io.phasetwo.keycloak.workos.model;

import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.Network;

/** The changelog and the WorkOS API on MySql. */
class MySqlCompatibilityTest extends AbstractDbCompatibilityTest {
  @Override
  protected JdbcDatabaseContainer<?> createDbContainer(Network network) {
    return new MySQLContainer<>("mysql:8.4")
        .withDatabaseName("keycloak")
        .withUsername("keycloak")
        .withPassword("keycloak")
        .withNetwork(network)
        .withNetworkAliases("mysql-db");
  }

  @Override
  protected String getDbVendor() {
    return "mysql";
  }

  @Override
  protected String getDbInternalUrl() {
    return "jdbc:mysql://mysql-db:3306/keycloak";
  }
}
