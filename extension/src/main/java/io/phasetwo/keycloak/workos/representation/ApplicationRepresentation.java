package io.phasetwo.keycloak.workos.representation;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** An application of an environment: the Keycloak client behind a WorkOS client ID. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ApplicationRepresentation {
  /** WorkOS client ID. Generated when absent. */
  @JsonProperty("client_id")
  private String clientId;

  @JsonProperty("name")
  private String name;

  /** Redirect URIs the application may name, matched exactly. */
  @JsonProperty("redirect_uris")
  @Builder.Default
  private List<String> redirectUris = new ArrayList<>();

  @JsonProperty("logout_redirect_uris")
  @Builder.Default
  private List<String> logoutRedirectUris = new ArrayList<>();

  /**
   * Origins a browser app may call {@code POST /user_management/authenticate} from (CORS, D-136):
   * scheme, host and port, such as {@code http://localhost:5173}. Stored as the Keycloak client's
   * web origins. Absent (null) on a create or update keeps the ones the application has.
   */
  @JsonProperty("cors_origins")
  private List<String> corsOrigins;

  /** The application's own sign-in endpoint, used when a flow must start at the application. */
  @JsonProperty("initiate_login_uri")
  private String initiateLoginUri;

  /** Issuer of the application's session access tokens. Read-only. */
  @JsonProperty("issuer")
  private String issuer;

  /** Where the hosted bridge receives Keycloak's authorization response. Read-only. */
  @JsonProperty("bridge_callback")
  private String bridgeCallback;
}
