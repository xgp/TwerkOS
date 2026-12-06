package io.phasetwo.keycloak.workos.core.migration;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.core.Ctx;
import io.phasetwo.keycloak.workos.core.Directory;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationPasswordEntity;
import io.phasetwo.keycloak.workos.util.Crypto;
import io.phasetwo.keycloak.workos.util.Json;
import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.keycloak.models.UserModel;

/**
 * The password hash export from WorkOS support (plan §6.5): a CSV of {@code
 * email,password_hash,first_name,last_name}. Read as a stream and never stored as a file; a hash
 * for a user already imported is stored at once, any other is kept encrypted in {@code
 * WOS_MIGRATION_PASSWORD} until the user is imported, then removed. The answer counts rows and
 * lists errors by row number; it never repeats a hash or an email.
 */
public final class PasswordImport {
  private final Ctx ctx;

  public PasswordImport(Ctx ctx) {
    this.ctx = ctx;
  }

  /** Parses one CSV line (RFC 4180 quotes). */
  static List<String> fields(String line) {
    List<String> out = new ArrayList<>();
    StringBuilder cur = new StringBuilder();
    boolean q = false;
    for (int i = 0; i < line.length(); i++) {
      char ch = line.charAt(i);
      if (q) {
        if (ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
          cur.append('"');
          i++;
        } else if (ch == '"') q = false;
        else cur.append(ch);
      } else if (ch == '"') q = true;
      else if (ch == ',') {
        out.add(cur.toString());
        cur.setLength(0);
      } else cur.append(ch);
    }
    out.add(cur.toString());
    return out;
  }

  public Map<String, Object> upload(BufferedReader in) throws IOException {
    WosMigrationEntity m = new Migration(ctx).require();
    String header = in.readLine();
    if (header == null) throw new Migration.Refused("invalid_file", "The CSV is empty.");
    List<String> cols = fields(header.replace("﻿", "").trim().toLowerCase());
    int emailCol = cols.indexOf("email"), hashCol = cols.indexOf("password_hash");
    if (emailCol < 0 || hashCol < 0)
      throw new Migration.Refused(
          "invalid_file",
          "The CSV needs the columns email and password_hash (WorkOS's export: email,password_hash,first_name,last_name).");
    int rows = 0, applied = 0, staged = 0, unsupported = 0;
    List<Object> errors = new ArrayList<>();
    Directory dir = new Directory(ctx);
    ctx.session.setAttribute(WorkOS.IMPORT_ATTR, Boolean.TRUE);
    String line;
    int n = 1;
    while ((line = in.readLine()) != null) {
      n++;
      if (line.isBlank()) continue;
      rows++;
      List<String> f = fields(line);
      String email = f.size() > emailCol ? f.get(emailCol).trim().toLowerCase() : "";
      String hash = f.size() > hashCol ? f.get(hashCol).trim() : "";
      if (!email.contains("@")) {
        errors.add(Json.obj().with("row", n).with("error", "no email"));
        continue;
      }
      if (hash.isEmpty()) {
        errors.add(Json.obj().with("row", n).with("error", "no password_hash"));
        continue;
      }
      String format = PasswordHashes.format(hash);
      if (PasswordHashes.UNSUPPORTED.equals(format)) unsupported++;
      UserModel u = dir.userByEmail(email);
      if (u != null && u.getFirstAttribute(Directory.ID_ATTR) != null) {
        PasswordHashes.store(ctx, u, hash);
        removeStaged(email);
        applied++;
      } else {
        stage(email, hash, format);
        staged++;
      }
    }
    m.setPasswordsAt(ctx.now());
    return Json.obj()
        .with("object", "password_import")
        .with("rows", rows)
        .with("applied", applied)
        .with("staged", staged)
        .with("unsupported_format", unsupported)
        .with("errors", errors);
  }

  private String id(String email) {
    return ctx.realm.getId() + "|" + io.phasetwo.keycloak.workos.util.Ids.sha256(email);
  }

  private void stage(String email, String hash, String format) {
    WosMigrationPasswordEntity p = ctx.em.find(WosMigrationPasswordEntity.class, id(email));
    if (p == null) {
      p = new WosMigrationPasswordEntity();
      p.setId(id(email));
      p.setRealmId(ctx.realm.getId());
      p.setEmail(email);
      ctx.em.persist(p);
    }
    p.setHashEnc(Crypto.encrypt(ctx.session, ctx.realm, hash));
    p.setFormat(format);
    p.setCreatedAt(ctx.now());
    ctx.em.flush();
  }

  private void removeStaged(String email) {
    WosMigrationPasswordEntity p = ctx.em.find(WosMigrationPasswordEntity.class, id(email));
    if (p != null) ctx.em.remove(p);
  }

  /** The staged hash for this email, removed as it is taken; null when there is none. */
  public String takeStaged(String email) {
    if (email == null) return null;
    WosMigrationPasswordEntity p =
        ctx.em.find(WosMigrationPasswordEntity.class, id(email.trim().toLowerCase()));
    if (p == null) return null;
    String hash = Crypto.decrypt(ctx.session, ctx.realm, p.getHashEnc());
    ctx.em.remove(p);
    return hash;
  }

  public long stagedCount() {
    return ctx.em
        .createQuery(
            "select count(p) from WosMigrationPasswordEntity p where p.realmId = :r", Long.class)
        .setParameter("r", ctx.realm.getId())
        .getSingleResult();
  }

  public void clearStaged() {
    ctx.em
        .createQuery("delete from WosMigrationPasswordEntity p where p.realmId = :r")
        .setParameter("r", ctx.realm.getId())
        .executeUpdate();
  }
}
