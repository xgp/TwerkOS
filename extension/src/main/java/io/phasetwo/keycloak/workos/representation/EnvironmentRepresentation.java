package io.phasetwo.keycloak.workos.representation;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** A realm's binding as a WorkOS environment: the hostname it answers on and its public origin. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EnvironmentRepresentation {
  /** The environment's ID ({@code environment_…}). Read-only. */
  @JsonProperty("id")
  private String id;

  /**
   * The environment's name in the admin UI. Optional on {@code PUT}: given, it renames the
   * environment; absent, a new environment is named after the realm display name or realm name.
   */
  @JsonProperty("name")
  private String name;

  /** {@code staging} or {@code production}, from the {@code environment-type} setting. Read-only. */
  @JsonProperty("type")
  private String type;

  /** Realm name. Read-only. */
  @JsonProperty("realm")
  private String realm;

  /** Hostname requests for this environment arrive on, e.g. {@code auth.example.com}. */
  @JsonProperty("hostname")
  @NotBlank
  private String hostname;

  /** Public origin, e.g. {@code https://auth.example.com}. Becomes the realm's frontend URL. */
  @JsonProperty("origin")
  @NotBlank
  private String origin;
}
