package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.service.model.OrganizationModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.keycloak.models.IdentityProviderModel;
import org.keycloak.models.UserModel;

/**
 * The admin UI's Search (P2, dashboard spec §2): users, organizations and SSO connections of the
 * environment by name, email or ID, a few of each. An exact public ID ({@code user_…}, {@code org_…},
 * {@code conn_…}) finds its object first.
 */
public final class Search {
  public static final int PER_KIND = 5;

  private final Ctx ctx;

  public Search(Ctx ctx) {
    this.ctx = ctx;
  }

  public Map<String, Object> find(String q, boolean users, boolean orgs, boolean connections) {
    String query = q == null ? "" : q.trim();
    Directory dir = new Directory(ctx);
    List<Map<String, Object>> u = new ArrayList<>();
    List<Map<String, Object>> o = new ArrayList<>();
    List<Map<String, Object>> c = new ArrayList<>();
    if (query.length() >= 2) {
      if (users) {
        UserModel byId = query.startsWith("user_") ? dir.userByPublicId(query) : null;
        if (byId != null) u.add(user(dir, byId));
        for (var row : new Users(ctx).source(null, null, query).fetch(null, false, PER_KIND)) {
          if (u.size() >= PER_KIND) break;
          if (byId == null || !byId.getId().equals(row.item().getId()))
            u.add(user(dir, row.item()));
        }
      }
      if (orgs) {
        OrganizationModel byId = query.startsWith("org_") ? dir.orgByPublicId(query) : null;
        if (byId != null) o.add(org(dir, byId));
        for (var row : new Orgs(ctx).source(null, query).fetch(null, false, PER_KIND)) {
          if (o.size() >= PER_KIND) break;
          if (byId == null || !byId.getId().equals(row.item().getId())) o.add(org(dir, row.item()));
        }
      }
      if (connections) {
        String lower = query.toLowerCase();
        dir.allIdps()
            .filter(Directory::isEnterprise)
            .filter(
                idp ->
                    dir.connectionId(idp).equalsIgnoreCase(query)
                        || idp.getAlias().toLowerCase().contains(lower)
                        || (idp.getDisplayName() != null
                            && idp.getDisplayName().toLowerCase().contains(lower)))
            .limit(PER_KIND)
            .forEach(idp -> c.add(connection(dir, idp)));
      }
    }
    return Json.obj()
        .with("object", "search")
        .with("query", query)
        .with("users", u)
        .with("organizations", o)
        .with("connections", c);
  }

  private static Map<String, Object> user(Directory dir, UserModel x) {
    Map<String, Object> j = dir.userJson(x);
    return Json.obj()
        .with("id", j.get("id"))
        .with("email", j.get("email"))
        .with(
            "name",
            String.join(
                    " ",
                    String.valueOf(j.get("first_name") == null ? "" : j.get("first_name")),
                    String.valueOf(j.get("last_name") == null ? "" : j.get("last_name")))
                .trim());
  }

  private static Map<String, Object> org(Directory dir, OrganizationModel x) {
    return Json.obj().with("id", dir.orgId(x)).with("name", dir.orgName(x));
  }

  private static Map<String, Object> connection(Directory dir, IdentityProviderModel idp) {
    OrganizationModel owner = dir.ownerOrg(idp);
    return Json.obj()
        .with("id", dir.connectionId(idp))
        .with("name", idp.getDisplayName() != null ? idp.getDisplayName() : idp.getAlias())
        .with("organization_name", owner == null ? null : dir.orgName(owner));
  }
}
