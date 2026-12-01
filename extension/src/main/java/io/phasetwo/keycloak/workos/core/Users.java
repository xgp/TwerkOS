package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.Params;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.OrganizationModel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.keycloak.models.ModelException;
import org.keycloak.models.UserCredentialModel;
import org.keycloak.models.UserManager;
import org.keycloak.models.UserModel;
import org.keycloak.policy.PasswordPolicyManagerProvider;
import org.keycloak.policy.PolicyError;

/** User writes and the user list. Users are Keycloak users; WorkOS-only fields are user attributes. */
public final class Users {
  private final Ctx ctx;
  private final Directory dir;
  private final Events events;

  public Users(Ctx ctx) {
    this.ctx = ctx;
    this.dir = new Directory(ctx);
    this.events = new Events(ctx);
  }

  public static boolean validEmail(String e) {
    return e != null && e.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");
  }

  /** Creates a user as {@code POST /user_management/users} does (captured errors and all). */
  public Map<String, Object> create(Map<String, Object> b) {

    String email = Params.str(b, "email");
    if (email == null || email.isBlank() || !email.contains("@"))
      throw new WorkOSException(
          422,
          Json.obj()
              .with("message", "Validation failed")
              .with("code", "invalid_request_parameters")
              .with(
                  "errors",
                  List.of(Json.obj().with("field", "email").with("code", "email is required"))));
    email = email.trim().toLowerCase();
    Directory d = dir;
    if (d.userByEmail(email) != null
        || ctx.session.users().getUserByUsername(ctx.realm, email) != null)
      // as real WorkOS (captures/workos-real/authenticated/create-user-errors.json): 400,
      // nested email_not_available
      throw new WorkOSException(
          400,
          Json.obj()
              .with("message", "Could not create user.")
              .with("code", "user_creation_error")
              .with(
                  "errors",
                  List.of(
                      Json.obj()
                          .with("code", "email_not_available")
                          .with("message", "This email is not available."))));
    String password = Params.str(b, "password");
    if (password != null) {
      PolicyError pe =
          ctx.session.getProvider(PasswordPolicyManagerProvider.class).validate(email, password);
      if (pe != null)
        throw passwordError(
            "password_strength_error", "Password does not meet strength requirements.", pe);
    }
    Map<String, String> metadata = Directory.metadataIn(b.get("metadata"), true);
    if (Params.str(b, "external_id") != null
        && d.userByExternalId(Params.str(b, "external_id")) != null)
      throw WorkOSException.coded(
          400,
          "external_id_already_used",
          "The external_id provided has already been assigned to another user.");
    UserModel u = ctx.session.users().addUser(ctx.realm, email);
    u.setEmail(email);
    u.setEnabled(true);
    u.setEmailVerified(Boolean.TRUE.equals(b.get("email_verified")));
    if (Params.str(b, "first_name") != null) u.setFirstName(Params.str(b, "first_name"));
    if (Params.str(b, "last_name") != null) u.setLastName(Params.str(b, "last_name"));
    if (Params.str(b, "external_id") != null)
      u.setSingleAttribute(Directory.EXTERNAL_ID_ATTR, Params.str(b, "external_id"));
    if (metadata != null)
      metadata.forEach(
          (k, v) -> {
            if (v != null) u.setSingleAttribute(Directory.METADATA_PREFIX + k, v);
          });
    if (password != null) {
      try {
        u.credentialManager().updateCredential(UserCredentialModel.password(password, false));
      } catch (ModelException e) {
        throw new WorkOSException(
            400,
            Json.obj()
                .with("code", "password_strength_error")
                .with("message", "Password does not meet strength requirements.")
                .with(
                    "errors",
                    List.of(
                        Json.obj()
                            .with("code", "password_too_weak")
                            .with("message", e.getMessage()))));
      }
    }
    d.userId(u);
    new Events(ctx).emit("user.created", d.userJson(u));
    return d.userJson(u);
  }

  public Map<String, Object> update(UserModel u, Map<String, Object> b) {
    Map<String, String> md = Directory.metadataIn(b.get("metadata"), true);
    String email =
        b.get("email") == null ? null : String.valueOf(b.get("email")).trim().toLowerCase();
    if (email != null && !validEmail(email))
      throw WorkOSException.invalidParameters(
          "email_required", "Email must be a valid email address.");
    if (email != null && !email.equals(u.getEmail())) {
      UserModel other = ctx.session.users().getUserByEmail(ctx.realm, email);
      if (other == null) other = ctx.session.users().getUserByUsername(ctx.realm, email);
      if (other != null && !other.getId().equals(u.getId()))
        throw WorkOSException.coded(400, "email_not_available", "This email is not available.");
    }
    if (b.containsKey("external_id") && b.get("external_id") != null) {
      UserModel other = dir.userByExternalId(Params.strict(b, "external_id"));
      if (other != null && !other.getId().equals(u.getId()))
        throw WorkOSException.coded(
            400,
            "external_id_already_used",
            "The external_id provided has already been assigned to another user.");
    }
    String password = Params.str(b, "password");
    if (password != null) {
      PolicyError pe =
          ctx.session
              .getProvider(PasswordPolicyManagerProvider.class)
              .validate(ctx.realm, u, password);
      if (pe != null)
        throw passwordError(
            "password_strength_error", "Password does not meet strength requirements.", pe);
    }
    if (b.get("password_hash") != null)
      throw WorkOSException.invalidParameters(
          "password_hash_not_supported", "password_hash is not supported by this server.");

    boolean changed = false;
    if (email != null && !email.equals(u.getEmail())) {
      boolean usernameIsEmail =
          u.getUsername() != null && u.getUsername().equalsIgnoreCase(u.getEmail());
      u.setEmail(email);
      if (usernameIsEmail) u.setUsername(email);
      // a changed address is unverified unless the caller vouches for it in the same call
      // (captured)
      u.setEmailVerified(Boolean.TRUE.equals(b.get("email_verified")));
      changed = true;
    } else if (b.get("email_verified") instanceof Boolean v) {
      u.setEmailVerified(v);
      changed = true;
    }
    if (b.containsKey("first_name")) {
      u.setFirstName(Params.str(b, "first_name"));
      changed = true;
    }
    if (b.containsKey("last_name")) {
      u.setLastName(Params.str(b, "last_name"));
      changed = true;
    }
    if (b.containsKey("name")) {
      setOrRemove(u, Directory.NAME_ATTR, Params.str(b, "name"));
      changed = true;
    }
    if (b.containsKey("locale")) {
      setOrRemove(u, "locale", Params.str(b, "locale"));
      changed = true;
    }
    if (b.containsKey("external_id")) {
      setOrRemove(u, Directory.EXTERNAL_ID_ATTR, Params.str(b, "external_id"));
      changed = true;
    }
    if (md != null) {
      md.forEach((k, v) -> setOrRemove(u, Directory.METADATA_PREFIX + k, v));
      changed = true;
    }
    if (password != null) {
      try {
        u.credentialManager().updateCredential(UserCredentialModel.password(password, false));
      } catch (ModelException e) {
        throw new WorkOSException(
            400,
            Json.obj()
                .with("code", "password_strength_error")
                .with("message", "Password does not meet strength requirements.")
                .with(
                    "errors",
                    List.of(
                        Json.obj()
                            .with("code", "password_too_weak")
                            .with("message", e.getMessage()))));
      }
      changed = true;
    }
    if (changed) {
      dir.touchUser(u);
      events.emit("user.updated", dir.userJson(u));
    }
    return dir.userJson(u);
  }

  private static void setOrRemove(UserModel u, String attr, String v) {
    if (v == null) u.removeAttribute(attr);
    else u.setSingleAttribute(attr, v);
  }

  public void delete(UserModel u) {
    dir.touchUser(u);
    Map<String, Object> json = Events.without(dir.userJson(u), "metadata");
    // memberships go with the user; say so before they are gone
    Members members = new Members(ctx);
    for (OrganizationModel o : dir.orgs().getUserOrganizationsStream(ctx.realm, u).toList())
      members.emitDeleted(o, u);
    new Sessions(ctx).revokeAllForUser(u);
    new Cleanup(ctx).userRemoved(u.getId());
    new UserManager(ctx.session).removeUser(ctx.realm, u);
    events.emit("user.deleted", json);
  }

  /** Users by creation time. Filters: exact email, active membership of an organization. */
  public Keyset.Source<UserModel> source(String email, OrganizationModel org) {
    return source(email, org, null);
  }

  /** As above, narrowed to users whose email, first or last name contains {@code search}. */
  public Keyset.Source<UserModel> source(String email, OrganizationModel org, String search) {
    return source(email, org, search, null);
  }

  /**
   * As above; {@code signedIn} true keeps users who have signed in (Active), false those who never
   * have (Inactive), null both.
   */
  public Keyset.Source<UserModel> source(
      String email, OrganizationModel org, String search, Boolean signedIn) {
    String q = search == null || search.isBlank() ? null : "%" + search.trim().toLowerCase() + "%";
    return new Keyset.Source<>() {
      @Override
      public Keyset.Key cursor(String publicId) {
        UserModel u = dir.userByPublicId(publicId);
        return u == null
            ? null
            : new Keyset.Key(
                u.getCreatedTimestamp() == null ? 0 : u.getCreatedTimestamp(), u.getId());
      }

      @Override
      public List<Keyset.Row<UserModel>> fetch(Keyset.Key bound, boolean asc, int n) {
        Map<String, Object> p = new HashMap<>();
        p.put("r", ctx.realm.getId());
        p.put("admin", Directory.P2_ADMIN_PREFIX + "%");
        p.put("internal", Directory.INTERNAL_USER);
        String where =
            "u.realmId = :r and u.serviceAccountClientLink is null and u.username not like :admin and u.username <> :internal";
        if (email != null) {
          where += " and u.email = :email";
          p.put("email", email.trim().toLowerCase());
        }
        if (q != null) {
          where +=
              " and (lower(u.email) like :q or lower(u.firstName) like :q or lower(u.lastName) like :q)";
          p.put("q", q);
        }
        if (signedIn != null) {
          where +=
              (signedIn ? " and" : " and not")
                  + " exists (select 1 from UserAttributeEntity a where a.user = u and a.name = '"
                  + Directory.LAST_SIGN_IN_ATTR
                  + "')";
        }
        if (org != null) {
          where +=
              " and exists (select 1 from OrganizationMemberEntity m where m.userId = u.id and m.organization.id = :org"
                  + " and not exists (select 1 from OrganizationMemberAttributeEntity a where a.organizationMember = m and a.name = '"
                  + Directory.STATUS_ATTR
                  + "' and a.value = 'inactive'))";
          p.put("org", org.getId());
        }
        List<Keyset.Row<UserModel>> out = new ArrayList<>();
        for (Object[] r :
            Keyset.query(
                ctx.em,
                "select u.id, u.createdTimestamp from UserEntity u",
                where,
                "coalesce(u.createdTimestamp, 0)",
                "u.id",
                p,
                bound == null ? null : bound.t(),
                bound == null ? null : bound.id(),
                asc,
                n)) {
          UserModel u = ctx.session.users().getUserById(ctx.realm, (String) r[0]);
          if (u != null)
            out.add(
                new Keyset.Row<>(u, new Keyset.Key(r[1] == null ? 0 : (Long) r[1], (String) r[0])));
        }
        return out;
      }
    };
  }

  public static WorkOSException passwordError(String code, String message, PolicyError pe) {
    String detail =
        switch (pe.getMessage()) {
          case "invalidPasswordMinLengthMessage" -> "password_too_short";
          case "invalidPasswordMaxLengthMessage" -> "password_too_long";
          case "invalidPasswordNotEmailMessage", "invalidPasswordNotUsernameMessage" ->
              "password_contains_email";
          default -> "password_too_weak";
        };
    Object param =
        pe.getParameters() != null && pe.getParameters().length > 0 ? pe.getParameters()[0] : null;
    // messages as real WorkOS words them where captured (password_too_short); readable text
    // otherwise
    String text =
        switch (detail) {
          case "password_too_short" ->
              "The provided password does not meet the minimum length requirements. Please try a password with "
                  + param
                  + " or more characters.";
          case "password_too_long" ->
              "The provided password exceeds the maximum length of " + param + " characters.";
          case "password_contains_email" ->
              "The provided password must not contain the email address.";
          default -> "The provided password is not strong enough.";
        };
    Json.Obj err = Json.obj().with("code", detail).with("message", text);
    if ("password_too_short".equals(detail) && param != null)
      err.with(
          "minimum_length", param instanceof Number n ? n : Integer.valueOf(String.valueOf(param)));
    return new WorkOSException(
        400, Json.obj().with("code", code).with("message", message).with("errors", List.of(err)));
  }
}
