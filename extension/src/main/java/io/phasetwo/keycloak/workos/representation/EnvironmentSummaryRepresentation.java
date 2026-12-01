package io.phasetwo.keycloak.workos.representation;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One environment in the admin UI's switcher. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EnvironmentSummaryRepresentation {
  /** Always {@code environment}. */
  @JsonProperty("object")
  private String object;

  /** {@code environment_…}; the admin UI's URLs carry it. */
  @JsonProperty("id")
  private String id;

  /** The realm's display name, or its name. */
  @JsonProperty("name")
  private String name;

  /** {@code staging} or {@code production}. */
  @JsonProperty("type")
  private String type;

  /** The Keycloak realm; the dashboard API is under {@code /admin/realms/{realm}/workos/dashboard}. */
  @JsonProperty("realm")
  private String realm;

  @JsonProperty("hostname")
  private String hostname;
}
