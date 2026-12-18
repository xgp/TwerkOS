package io.phasetwo.keycloak.workos.core;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The resolver of roles from directory groups (Directory Sync plan §5.4, D-99): the mapped roles of
 * a member's groups give the highest by priority, or all of them with multiple roles, else the
 * default role.
 */
class RoleMappingTest {
  private static final List<String> PRIORITY = List.of("owner", "admin", "billing", "member");

  @Test
  void theHighestPriorityMappedRoleWins() {
    assertThat(
        DirectoryRoles.resolve(List.of("billing", "admin"), PRIORITY, false, "member"),
        contains("admin"));
    assertThat(
        DirectoryRoles.resolve(List.of("member", "owner", "billing"), PRIORITY, false, "member"),
        contains("owner"));
  }

  @Test
  void multipleRolesGiveEveryMappedRoleHighestFirst() {
    assertThat(
        DirectoryRoles.resolve(List.of("billing", "owner", "admin"), PRIORITY, true, "member"),
        contains("owner", "admin", "billing"));
  }

  @Test
  void aMemberOfNoMappedGroupHasTheDefaultRole() {
    assertThat(DirectoryRoles.resolve(List.of(), PRIORITY, false, "member"), contains("member"));
    assertThat(DirectoryRoles.resolve(List.of(), PRIORITY, true, "billing"), contains("billing"));
  }

  @Test
  void twoGroupsMappedToOneRoleGiveItOnce() {
    assertThat(
        DirectoryRoles.resolve(List.of("admin", "admin"), PRIORITY, true, "member"),
        contains("admin"));
  }

  @Test
  void changingTheMappingOrThePriorityChangesTheResult() {
    // a mapping change: the member's groups now map to billing alone
    assertThat(
        DirectoryRoles.resolve(List.of("billing"), PRIORITY, false, "member"), contains("billing"));
    // a priority change: billing above admin
    assertThat(
        DirectoryRoles.resolve(
            List.of("admin", "billing"),
            List.of("owner", "billing", "admin", "member"),
            false,
            "member"),
        contains("billing"));
  }

  @Test
  void aRoleMissingFromThePriorityListRanksLast() {
    assertThat(
        DirectoryRoles.resolve(List.of("custom", "billing"), PRIORITY, true, "member"),
        contains("billing", "custom"));
    assertThat(
        DirectoryRoles.resolve(List.of("custom", "billing"), PRIORITY, false, "member"),
        contains("billing"));
  }
}
