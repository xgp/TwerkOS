package io.phasetwo.keycloak.workos.representation;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** The admin UI's team: the admin realm's display name and how many members hold a team role. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TeamRepresentation {
  /** Always {@code team}. */
  @JsonProperty("object")
  private String object;

  @JsonProperty("name")
  private String name;

  /** Users of the admin realm holding one of the {@code dashboard-*} roles directly. */
  @JsonProperty("member_count")
  private long memberCount;

  /** The caller's team role ({@code dashboard-*}). */
  @JsonProperty("role")
  private String role;

  /** Whether the caller may invite and manage members (master manage-users). */
  @JsonProperty("can_manage")
  private boolean canManage;

  /** Whether the caller may create environments (master create-realm). */
  @JsonProperty("can_create_environments")
  private boolean canCreateEnvironments;
}
