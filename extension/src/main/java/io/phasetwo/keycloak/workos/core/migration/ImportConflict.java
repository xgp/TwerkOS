package io.phasetwo.keycloak.workos.core.migration;

/**
 * An imported object matches a TwerkOS object that carries a different WorkOS ID (or uses the same
 * unique value): the item fails with "conflict" and nothing is overwritten (plan §6.3).
 */
public class ImportConflict extends RuntimeException {
  public ImportConflict(String message) {
    super(message);
  }
}
