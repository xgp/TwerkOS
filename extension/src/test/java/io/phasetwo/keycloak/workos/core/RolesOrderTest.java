package io.phasetwo.keycloak.workos.core;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The role resolver: when several roles apply to a member (several groups mapped to roles, or
 * multiple roles held), the priority list decides which is reported first (D-59).
 */
class RolesOrderTest {
  @Test
  void priorityDecidesTheFirstRole() {
    List<String> priority = List.of("owner", "admin", "billing", "member");
    assertThat(Roles.order(List.of("member", "admin"), priority), contains("admin", "member"));
    assertThat(Roles.order(List.of("billing", "owner", "member"), priority).get(0), is("owner"));
  }

  @Test
  void reorderingTheListChangesTheWinner() {
    assertThat(
        Roles.order(List.of("member", "admin"), List.of("member", "admin")).get(0), is("member"));
  }

  @Test
  void rolesMissingFromTheListComeLastInTheirOwnOrder() {
    assertThat(
        Roles.order(List.of("zeta", "alpha", "admin"), List.of("admin")),
        contains("admin", "zeta", "alpha"));
    assertThat(Roles.order(List.of(), List.of("admin")).isEmpty(), is(true));
  }
}
