package io.phasetwo.keycloak.workos.representation;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** An API key of an environment. The value is returned once, by the call that creates the key. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ApiKeyRepresentation {
  @JsonProperty("id")
  private String id;

  @JsonProperty("name")
  private String name;

  /** The secret. Present only in the response to the create call; only its hash is stored. */
  @JsonProperty("value")
  private String value;
}
