package io.phasetwo.keycloak.workos.policy;

import com.google.auto.service.AutoService;
import com.nulabinc.zxcvbn.Zxcvbn;
import java.util.ArrayList;
import java.util.List;
import org.keycloak.Config;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.models.RealmModel;
import org.keycloak.models.UserModel;
import org.keycloak.policy.PasswordPolicyProvider;
import org.keycloak.policy.PasswordPolicyProviderFactory;
import org.keycloak.policy.PolicyError;

/**
 * Password policy {@code workos-zxcvbn(n)}: the password's zxcvbn score (0–4, zxcvbn4j) must be at
 * least {@code n}, WorkOS's "minimum complexity" (admin UI implementation spec §4.2). The user's
 * email, username and names count against the score.
 */
@AutoService(PasswordPolicyProviderFactory.class)
public class ZxcvbnPasswordPolicyProviderFactory
    implements PasswordPolicyProviderFactory, PasswordPolicyProvider {
  public static final String ID = "workos-zxcvbn";
  public static final String MESSAGE = "workosPasswordTooWeak";
  private static final Zxcvbn ZXCVBN = new Zxcvbn();

  /** The zxcvbn score of a password, with the user's own words as a dictionary. */
  public static int score(String password, List<String> userInputs) {
    return ZXCVBN.measure(password == null ? "" : password, userInputs).getScore();
  }

  /** null when the password reaches {@code min}, else the error. */
  public static PolicyError check(String password, List<String> userInputs, int min) {
    return score(password, userInputs) < min ? new PolicyError(MESSAGE) : null;
  }

  @Override
  public PolicyError validate(RealmModel realm, UserModel user, String password) {
    Integer min = realm.getPasswordPolicy().getPolicyConfig(ID);
    List<String> inputs = new ArrayList<>();
    if (user != null) {
      for (String s :
          new String[] {
            user.getEmail(), user.getUsername(), user.getFirstName(), user.getLastName()
          }) if (s != null && !s.isBlank()) inputs.add(s);
    }
    return check(password, inputs, min == null ? 3 : min);
  }

  @Override
  public PolicyError validate(String user, String password) {
    return null; // needs the realm's setting; validate(realm, user, password) is the one Keycloak
    // calls
  }

  @Override
  public Object parseConfig(String value) {
    int n = parseInteger(value, 3);
    if (n < 1 || n > 4) throw new IllegalArgumentException("workos-zxcvbn takes 1 to 4");
    return n;
  }

  @Override
  public PasswordPolicyProvider create(KeycloakSession session) {
    return this;
  }

  @Override
  public void init(Config.Scope config) {}

  @Override
  public void postInit(KeycloakSessionFactory factory) {}

  @Override
  public String getId() {
    return ID;
  }

  @Override
  public String getDisplayName() {
    return "Minimum complexity (zxcvbn score, 1-4)";
  }

  @Override
  public String getConfigType() {
    return PasswordPolicyProvider.INT_CONFIG_TYPE;
  }

  @Override
  public String getDefaultConfigValue() {
    return "3";
  }

  @Override
  public boolean isMultiplSupported() {
    return false;
  }

  @Override
  public void close() {}
}
