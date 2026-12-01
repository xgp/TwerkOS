package io.phasetwo.keycloak.workos.representation;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** {@code GET /dashboard/ping}: the environment and the caller's permission areas. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DashboardPingRepresentation {
  /** Always {@code dashboard_ping}. */
  @JsonProperty("object")
  private String object;

  @JsonProperty("environment")
  private EnvironmentSummaryRepresentation environment;

  /** Permission area → allowed, e.g. {@code view_users: true, manage_users: false}. */
  @JsonProperty("permissions")
  private Map<String, Boolean> permissions;
}
