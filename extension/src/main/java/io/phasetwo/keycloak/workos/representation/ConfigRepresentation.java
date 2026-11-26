package io.phasetwo.keycloak.workos.representation;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * An environment's settings: the realm attributes under {@code _providerConfig.workos.}, keyed
 * without the prefix. In a PUT, a null value removes the key and an absent key is left as it is.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ConfigRepresentation {
  @JsonProperty("config")
  @NotNull
  private Map<String, String> config = new LinkedHashMap<>();
}
