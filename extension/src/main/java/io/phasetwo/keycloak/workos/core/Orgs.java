package io.phasetwo.keycloak.workos.core;

import io.phasetwo.keycloak.workos.WorkOS;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosOrgDomainEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosOrgEntity;
import io.phasetwo.keycloak.workos.util.Ids;
import io.phasetwo.keycloak.workos.util.Json;
import io.phasetwo.keycloak.workos.util.Params;
import io.phasetwo.keycloak.workos.util.WorkOSException;
import io.phasetwo.service.model.DomainModel;
import io.phasetwo.service.model.OrganizationModel;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.extern.jbosslog.JBossLog;

/**
 * Organization and organization-domain writes. The organization itself, its domains and their
 * verified flag are Phase Two's; this class adds what WorkOS's objects need on top (IDs, timestamps,
 * metadata and external ID as attributes) and keeps Phase Two's view in step.
 */
@JBossLog
public final class Orgs {
  public static final String P2_DNS_RECORD_KEY = "_providerConfig.orgs.dnsRecordKey";
  private static final Set<String> CONSUMER =
      Set.of(
          "gmail.com",
          "googlemail.com",
          "yahoo.com",
          "hotmail.com",
          "outlook.com",
          "live.com",
          "icloud.com",
          "me.com",
          "aol.com",
          "proton.me",
          "protonmail.com",
          "msn.com",
          "gmx.com",
          "mail.com",
          "yandex.com");
  private static final String DOMAIN =
      "(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z][a-z0-9-]{0,61}[a-z0-9]";

  private final Ctx ctx;
  private final Directory dir;
  private final Events events;

  public Orgs(Ctx ctx) {
    this.ctx = ctx;
    this.dir = new Directory(ctx);
    this.events = new Events(ctx);
  }

  // ------------------------------------------------------------------ organizations

  private record DomainIn(String domain, boolean verified) {}

  private List<DomainIn> domainData(Map<String, Object> b) {
    if (!b.containsKey("domain_data") && !b.containsKey("domains")) return null;
    List<DomainIn> out = new ArrayList<>();
    if (b.get("domain_data") instanceof List<?> l) {
      int i = 0;
      for (Object x : l) {
        String d =
            x instanceof Map<?, ?> m && m.get("domain") instanceof String s
                ? s.trim().toLowerCase()
                : null;
        if (d == null || !d.matches(DOMAIN))
          throw WorkOSException.validation(
              "domain_data." + i + ".domain", "domain must be valid domain name");
        requireNotConsumer(d);
        out.add(new DomainIn(d, "verified".equals(((Map<?, ?>) x).get("state"))));
        i++;
      }
    } else if (b.get("domains")
        instanceof List<?> l) { // deprecated form: plain names, taken as verified
      for (Object x : l) {
        String d = String.valueOf(x).trim().toLowerCase();
        if (!d.matches(DOMAIN))
          throw WorkOSException.validation("domains", "domain must be valid domain name");
        requireNotConsumer(d);
        out.add(new DomainIn(d, true));
      }
    }
    return out;
  }

  private static void requireNotConsumer(String d) {
    if (CONSUMER.contains(d))
      throw new WorkOSException(
          422,
          Json.obj()
              .with(
                  "message",
                  "The domain "
                      + d
                      + " is a public consumer domain and cannot be attached to an organization.")
              .with("error", "Unprocessable Entity"));
  }

  private boolean enforceUniqueness() {
    return !"off".equalsIgnoreCase(ctx.realm.getAttribute(WorkOS.CONFIG_DOMAIN_UNIQUENESS));
  }

  /** NS-14: a domain another organization of this environment has verified cannot be added or verified. */
  private void requireNotVerifiedElsewhere(String domain, OrganizationModel self) {
    if (!enforceUniqueness()) return;
    boolean taken =
        dir.orgs()
            .getOrganizationsStreamForDomain(ctx.realm, domain, true)
            .anyMatch(o -> self == null || !o.getId().equals(self.getId()));
    if (taken)
      throw new WorkOSException(
          409,
          Json.obj()
              .with("code", "domain_verified_by_another_organization")
              .with(
                  "message",
                  "The domain "
                      + domain
                      + " is verified by another organization in this environment."));
  }

  private void applyMetadata(OrganizationModel o, Map<String, String> md) {
    if (md == null) return;
    md.forEach(
        (k, v) -> {
          if (v == null) o.removeAttribute(Directory.METADATA_PREFIX + k);
          else o.setSingleAttribute(Directory.METADATA_PREFIX + k, v);
        });
  }

  private void requireExternalIdFree(String ext, OrganizationModel self) {
    if (ext == null) return;
    OrganizationModel other = dir.orgByExternalId(ext);
    if (other != null && (self == null || !other.getId().equals(self.getId())))
      throw WorkOSException.coded(
          400,
          "external_id_already_used",
          "The external_id provided has already been assigned to another organization.");
  }

  public Map<String, Object> create(Map<String, Object> b) {
    if (!(b.get("name") instanceof String name) || name.isBlank())
      throw WorkOSException.validation("name", "name must be a string");
    Map<String, String> md = Directory.metadataIn(b.get("metadata"), false);
    List<DomainIn> domains = domainData(b);
    String ext = Params.strict(b, "external_id");
    requireExternalIdFree(ext, null);
    if (domains != null) for (DomainIn d : domains) requireNotVerifiedElsewhere(d.domain(), null);

    // Phase Two wants a unique technical name; WorkOS allows duplicate names. The display name
    // carries WorkOS's.
    String technical = name.trim();
    if (dir.orgs().getOrganizationByName(ctx.realm, technical) != null)
      technical = technical + " (" + Ids.ulid().substring(16) + ")";
    OrganizationModel o =
        dir.orgs().createOrganization(ctx.realm, technical, dir.internalUser(), false);
    o.setDisplayName(name.trim());
    WosOrgEntity w = dir.shadow(o);
    o.setSingleAttribute(Directory.CREATED_AT_ATTR, Json.iso(w.getCreatedAt()));
    if (ext != null) o.setSingleAttribute(Directory.EXTERNAL_ID_ATTR, ext);
    applyMetadata(o, md);
    new Roles(ctx).mirrorInto(o);
    if (domains != null) setDomains(o, domains, w.getCreatedAt());
    Map<String, Object> json = dir.orgJson(o);
    events.emit(
        "organization.created",
        Events.without(json, "allow_profiles_outside_organization"),
        o.getId(),
        null);
    return json;
  }

  public Map<String, Object> update(OrganizationModel o, Map<String, Object> b) {
    if (b.containsKey("name") && b.get("name") != null) {
      if (!(b.get("name") instanceof String name) || name.isBlank())
        throw WorkOSException.validation("name", "name must be a string");
      o.setDisplayName(name.trim());
    }
    Map<String, String> md = Directory.metadataIn(b.get("metadata"), false);
    List<DomainIn> domains = domainData(b);
    if (b.containsKey("external_id")) {
      String ext = Params.strict(b, "external_id");
      requireExternalIdFree(ext, o);
      if (ext == null) o.removeAttribute(Directory.EXTERNAL_ID_ATTR);
      else o.setSingleAttribute(Directory.EXTERNAL_ID_ATTR, ext);
    }
    if (domains != null) for (DomainIn d : domains) requireNotVerifiedElsewhere(d.domain(), o);
    applyMetadata(o, md);
    if (domains != null) setDomains(o, domains, ctx.now());
    if (b.containsKey("name") || md != null || b.containsKey("external_id")) dir.touchOrg(o);
    Map<String, Object> json = dir.orgJson(o);
    events.emit(
        "organization.updated",
        Events.without(json, "allow_profiles_outside_organization"),
        o.getId(),
        null);
    return json;
  }

  /** Replaces the domain set (domain_data), as WorkOS does: every domain object is made anew. */
  private void setDomains(OrganizationModel o, List<DomainIn> domains, long now) {
    for (WosOrgDomainEntity old :
        ctx.em
            .createQuery(
                "select d from WosOrgDomainEntity d where d.orgId = :o", WosOrgDomainEntity.class)
            .setParameter("o", o.getId())
            .getResultList()) {
      if (o.getDomains().contains(old.getDomain()))
        events.emit(
            "organization_domain.deleted",
            Events.without(
                dir.domainJson(o, old.getDomain()), "verification_token", "verification_strategy"),
            o.getId(),
            null);
      ctx.em.remove(old);
    }
    ctx.em.flush();
    Set<String> names = new LinkedHashSet<>();
    for (DomainIn d : domains) names.add(d.domain());
    o.setDomains(names);
    for (DomainIn d : domains) {
      DomainModel dm = o.getDomain(d.domain());
      if (dm != null) dm.setVerified(d.verified());
      WosOrgDomainEntity e = new WosOrgDomainEntity();
      e.setId(Ids.id("org_domain"));
      e.setRealmId(ctx.realm.getId());
      e.setOrgId(o.getId());
      e.setDomain(d.domain());
      e.setStrategy(d.verified() ? "manual" : null);
      e.setCreatedAt(now);
      e.setUpdatedAt(now);
      ctx.em.persist(e);
      ctx.em.flush();
      events.emit("organization_domain.created", dir.domainJson(o, d.domain()), o.getId(), null);
    }
  }

  /** Deletes the organization with what hangs off it here; Phase Two removes members, roles and its invitations. */
  public void delete(OrganizationModel o) {
    Map<String, Object> json =
        Events.without(dir.orgJson(o), "allow_profiles_outside_organization");
    String id = o.getId();
    new Cleanup(ctx).organizationRemoved(id);
    dir.orgs().removeOrganization(ctx.realm, id);
    events.emit("organization.deleted", json, id, null);
  }

  public Keyset.Source<OrganizationModel> source(List<String> domains) {
    return source(domains, null);
  }

  /** As above, narrowed to organizations whose name or a domain contains {@code search}. */
  public Keyset.Source<OrganizationModel> source(List<String> domains, String search) {
    String q = search == null || search.isBlank() ? null : "%" + search.trim().toLowerCase() + "%";
    dir.syncOrgShadows();
    return new Keyset.Source<>() {
      @Override
      public Keyset.Key cursor(String publicId) {
        return ctx.em
            .createQuery(
                "select w from WosOrgEntity w where w.publicId = :p and w.realmId = :r",
                WosOrgEntity.class)
            .setParameter("p", publicId)
            .setParameter("r", ctx.realm.getId())
            .getResultStream()
            .findFirst()
            .map(w -> new Keyset.Key(w.getCreatedAt(), w.getPublicId()))
            .orElse(null);
      }

      @Override
      public List<Keyset.Row<OrganizationModel>> fetch(Keyset.Key bound, boolean asc, int n) {
        Map<String, Object> p = new HashMap<>();
        p.put("r", ctx.realm.getId());
        String where = "w.realmId = :r";
        if (domains != null && !domains.isEmpty()) {
          where +=
              " and exists (select 1 from DomainEntity d where d.organization.id = w.orgId and d.domain in :domains)";
          p.put("domains", domains.stream().map(String::toLowerCase).toList());
        }
        if (q != null) {
          where +=
              " and exists (select 1 from ExtOrganizationEntity o where o.id = w.orgId and (lower(o.displayName) like :q or lower(o.name) like :q or exists (select 1 from DomainEntity d2 where d2.organization.id = o.id and d2.domain like :q)))";
          p.put("q", q);
        }
        List<Keyset.Row<OrganizationModel>> out = new ArrayList<>();
        for (Object[] r :
            Keyset.query(
                ctx.em,
                "select w from WosOrgEntity w",
                where,
                "w.createdAt",
                "w.publicId",
                p,
                bound == null ? null : bound.t(),
                bound == null ? null : bound.id(),
                asc,
                n)) {
          WosOrgEntity w = (WosOrgEntity) r[0];
          OrganizationModel o = dir.orgs().getOrganizationById(ctx.realm, w.getOrgId());
          if (o != null)
            out.add(new Keyset.Row<>(o, new Keyset.Key(w.getCreatedAt(), w.getPublicId())));
        }
        return out;
      }
    };
  }

  /** Members of the organization (active and inactive), without Phase Two's helper accounts. */
  public long memberCount(OrganizationModel o) {
    return ctx.em
        .createQuery(
            "select count(m) from OrganizationMemberEntity m where m.organization.id = :o and not exists (select 1 from UserEntity x where x.id = m.userId and x.username like :admin)",
            Long.class)
        .setParameter("o", o.getId())
        .setParameter("admin", Directory.P2_ADMIN_PREFIX + "%")
        .getSingleResult();
  }

  /**
   * Adds domains as verified (the admin UI's rule, implementation spec 5.1): the WorkOS objects are
   * created with the {@code manual} strategy, and the uniqueness setting applies.
   */
  public List<Map<String, Object>> addVerifiedDomains(OrganizationModel o, List<String> domains) {
    for (String d : domains) {
      if (o.getDomains().contains(d))
        throw WorkOSException.coded(
            409, "domain_already_exists", "The domain " + d + " is already in this organization.");
      requireNotVerifiedElsewhere(d, o);
    }
    Set<String> names = new LinkedHashSet<>(o.getDomains());
    names.addAll(domains);
    o.setDomains(names);
    List<Map<String, Object>> out = new ArrayList<>();
    for (String d : domains) {
      DomainModel dm = o.getDomain(d);
      if (dm != null) dm.setVerified(true);
      WosOrgDomainEntity e = dir.domainRow(o, d);
      e.setStrategy("manual");
      Map<String, Object> json = dir.domainJson(o, d);
      events.emit("organization_domain.created", json, o.getId(), null);
      out.add(json);
    }
    dir.touchOrg(o);
    return out;
  }

  /** The organization's domain object with this public ID, or 404. */
  public String domainName(OrganizationModel o, String domainId) {
    Object[] d = requireDomain(domainId);
    if (!((OrganizationModel) d[0]).getId().equals(o.getId()))
      throw WorkOSException.notFound("Organization Domain", domainId);
    return ((WosOrgDomainEntity) d[1]).getDomain();
  }

  // ------------------------------------------------------------------ organization domains

  private Object[] requireDomain(String id) {
    WosOrgDomainEntity e = id == null ? null : ctx.em.find(WosOrgDomainEntity.class, id);
    OrganizationModel o =
        e == null || !ctx.realm.getId().equals(e.getRealmId())
            ? null
            : dir.orgs().getOrganizationById(ctx.realm, e.getOrgId());
    if (o == null || o.getDomain(e.getDomain()) == null)
      throw WorkOSException.notFound("Organization Domain", id);
    return new Object[] {o, e};
  }

  public Map<String, Object> createDomain(Map<String, Object> b) {
    List<String[]> errs = new ArrayList<>();
    String domain = b.get("domain") instanceof String s ? s.trim().toLowerCase() : null;
    if (domain == null || !domain.matches(DOMAIN))
      errs.add(new String[] {"domain", "domain must be valid domain name"});
    if (!(b.get("organization_id") instanceof String))
      errs.add(new String[] {"organization_id", "organization_id must be a string"});
    if (!errs.isEmpty()) throw WorkOSException.validation(errs);
    requireNotConsumer(domain);
    OrganizationModel o = dir.requireOrg((String) b.get("organization_id"));
    if (o.getDomains().contains(domain))
      throw WorkOSException.coded(
          409, "domain_already_exists", "Domain already exists for this organization.");
    requireNotVerifiedElsewhere(domain, o);
    Set<String> names = new LinkedHashSet<>(o.getDomains());
    names.add(domain);
    o.setDomains(names);
    WosOrgDomainEntity e = dir.domainRow(o, domain);
    e.setStrategy("dns");
    Map<String, Object> json = dir.domainJson(o, domain);
    events.emit("organization_domain.created", json, o.getId(), null);
    return json;
  }

  public Map<String, Object> getDomain(String id) {
    Object[] d = requireDomain(id);
    return dir.domainJson((OrganizationModel) d[0], ((WosOrgDomainEntity) d[1]).getDomain());
  }

  public void deleteDomain(String id) {
    Object[] d = requireDomain(id);
    OrganizationModel o = (OrganizationModel) d[0];
    WosOrgDomainEntity e = (WosOrgDomainEntity) d[1];
    e.setUpdatedAt(ctx.now());
    Map<String, Object> json = dir.domainJson(o, e.getDomain());
    Set<String> names = new LinkedHashSet<>(o.getDomains());
    names.remove(e.getDomain());
    o.setDomains(names);
    ctx.em.remove(e);
    events.emit("organization_domain.deleted", json, o.getId(), null);
  }

  /** Looks the DNS TXT record up now. The domain stays pending when the record is not there. */
  /**
   * Marks a domain of a Phase Two organization verified without a DNS check (operators only).
   *
   * @return false when the organization or the domain does not exist in this environment
   */
  public boolean verifyByHand(String p2OrgId, String domain) {
    OrganizationModel o = dir.orgs().getOrganizationById(ctx.realm, p2OrgId);
    if (o == null || o.getDomain(domain) == null) return false;
    o.getDomain(domain).setVerified(true);
    return true;
  }

  public Map<String, Object> verifyDomain(String id) {
    Object[] d = requireDomain(id);
    OrganizationModel o = (OrganizationModel) d[0];
    WosOrgDomainEntity e = (WosOrgDomainEntity) d[1];
    DomainModel dm = o.getDomain(e.getDomain());
    if (dm.isVerified())
      throw WorkOSException.coded(400, "domain_already_verified", "Domain is already verified.");
    requireNotVerifiedElsewhere(e.getDomain(), o);
    if (e.getStrategy() == null) e.setStrategy("dns");
    e.setUpdatedAt(ctx.now());
    String recordKey =
        Optional.ofNullable(ctx.realm.getAttribute(P2_DNS_RECORD_KEY))
            .orElse("_org-domain-ownership");
    boolean found =
        txt(recordKey + "." + e.getDomain()).contains(Directory.dnsValue(e.getDomain(), o.getId()));
    if (found) dm.setVerified(true);
    Map<String, Object> json = dir.domainJson(o, e.getDomain());
    // A check that finds no record leaves the domain pending and reports an update, as WorkOS
    // does for a domain with no record. WorkOS's verification_failed marks the end of its own retry
    // period, which this single check does not have.
    events.emit(
        found ? "organization_domain.verified" : "organization_domain.updated",
        json,
        o.getId(),
        null);
    return json;
  }

  /** TXT values of a name, through the JDK's DNS client; the resolver can be set per environment (tests, split DNS). */
  private List<String> txt(String name) {
    List<String> out = new ArrayList<>();
    try {
      Hashtable<String, String> env = new Hashtable<>();
      env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
      String resolver = ctx.realm.getAttribute(WorkOS.CONFIG_DNS_RESOLVER);
      if (resolver != null && !resolver.isBlank()) env.put("java.naming.provider.url", resolver);
      env.put("com.sun.jndi.dns.timeout.initial", "2000");
      env.put("com.sun.jndi.dns.timeout.retries", "1");
      javax.naming.directory.DirContext c = new javax.naming.directory.InitialDirContext(env);
      try {
        javax.naming.directory.Attribute a = c.getAttributes(name, new String[] {"TXT"}).get("TXT");
        if (a != null)
          for (int i = 0; i < a.size(); i++)
            out.add(String.valueOf(a.get(i)).replace("\"", "").replace(" ", ""));
      } finally {
        c.close();
      }
    } catch (javax.naming.NameNotFoundException e) {
      // no record
    } catch (Exception e) {
      log.debugf(e, "DNS TXT lookup of %s failed", name);
    }
    return out;
  }

  // ------------------------------------------------------------------ migration import

  /**
   * Creates or updates an organization from a WorkOS organization object, keeping its ID, its
   * domains' IDs and states, and its timestamps (migration import). Verified domains are kept
   * verified without a DNS check. Matches by WorkOS ID, then by external_id when that organization
   * has no WorkOS ID.
   *
   * @return notes about what could not be carried over (empty when everything was)
   */
  public List<String> importOrg(Map<String, Object> w) {
    String id = Params.str(w, "id");
    String name = Params.str(w, "name");
    if (id == null || name == null || name.isBlank())
      throw new IllegalArgumentException("an organization needs an id and a name");
    List<String> notes = new ArrayList<>();
    OrganizationModel o = dir.orgByPublicId(id);
    String ext = Params.str(w, "external_id");
    if (o == null && ext != null) {
      OrganizationModel byExt = dir.orgByExternalId(ext);
      if (byExt != null) {
        String other = byExt.getFirstAttribute(Directory.ID_ATTR);
        WosOrgEntity sh = ctx.em.find(WosOrgEntity.class, byExt.getId());
        if (sh != null) other = sh.getPublicId();
        if (other != null && !other.equals(id))
          throw new io.phasetwo.keycloak.workos.core.migration.ImportConflict(
              "the external_id " + ext + " belongs to organization " + other);
        o = byExt;
      }
    } else if (ext != null) {
      OrganizationModel other = dir.orgByExternalId(ext);
      if (other != null && !other.getId().equals(o.getId()))
        throw new io.phasetwo.keycloak.workos.core.migration.ImportConflict(
            "the external_id " + ext + " belongs to another organization");
    }
    long created = epochOr(w.get("created_at"), ctx.now());
    long updated = epochOr(w.get("updated_at"), created);
    if (o == null) {
      String technical = name.trim();
      if (dir.orgs().getOrganizationByName(ctx.realm, technical) != null)
        technical = technical + " (" + id.substring(Math.max(0, id.length() - 10)) + ")";
      o = dir.orgs().createOrganization(ctx.realm, technical, dir.internalUser(), false);
      o.setSingleAttribute(Directory.ID_ATTR, id);
      o.setSingleAttribute(Directory.CREATED_AT_ATTR, Json.iso(created));
      new Roles(ctx).mirrorInto(o);
    }
    o.setDisplayName(name.trim());
    WosOrgEntity sh = dir.shadow(o);
    if (!id.equals(sh.getPublicId())) {
      sh.setPublicId(id);
      o.setSingleAttribute(Directory.ID_ATTR, id);
    }
    sh.setCreatedAt(created);
    sh.setUpdatedAt(updated);
    if (ext == null) o.removeAttribute(Directory.EXTERNAL_ID_ATTR);
    else o.setSingleAttribute(Directory.EXTERNAL_ID_ATTR, ext);
    for (String a : List.copyOf(o.getAttributes().keySet()))
      if (a.startsWith(Directory.METADATA_PREFIX)) o.removeAttribute(a);
    if (w.get("metadata") instanceof Map<?, ?> md)
      for (Map.Entry<?, ?> e : md.entrySet())
        if (e.getValue() != null)
          o.setSingleAttribute(
              Directory.METADATA_PREFIX + e.getKey(), String.valueOf(e.getValue()));
    if (Params.str(w, "stripe_customer_id") != null)
      o.setSingleAttribute("workos.stripe_customer_id", Params.str(w, "stripe_customer_id"));
    if (w.get("domains") instanceof List<?> ds) notes.addAll(importDomains(o, ds));
    return notes;
  }

  private static long epochOr(Object iso, long fallback) {
    if (!(iso instanceof String s) || s.isBlank()) return fallback;
    try {
      return java.time.Instant.parse(s).toEpochMilli();
    } catch (Exception e) {
      return fallback;
    }
  }

  /** Replaces the organization's domains with WorkOS's, keeping their IDs and states. */
  private List<String> importDomains(OrganizationModel o, List<?> ds) {
    List<String> notes = new ArrayList<>();
    Map<String, Map<?, ?>> wanted = new java.util.LinkedHashMap<>();
    for (Object x : ds)
      if (x instanceof Map<?, ?> m && m.get("domain") instanceof String d) {
        String dn = d.trim().toLowerCase();
        if (!dn.matches(DOMAIN) || CONSUMER.contains(dn)) {
          notes.add("domain " + dn + " not carried over: not a domain an organization can have");
          continue;
        }
        boolean verified =
            "verified".equals(m.get("state")) || "legacy_verified".equals(m.get("state"));
        if (verified && enforceUniqueness()) {
          boolean taken =
              dir.orgs()
                  .getOrganizationsStreamForDomain(ctx.realm, dn, true)
                  .anyMatch(other -> !other.getId().equals(o.getId()));
          if (taken) {
            notes.add(
                "domain "
                    + dn
                    + " is verified by another organization: set domain-uniqueness to off to keep both");
            continue;
          }
        }
        wanted.put(dn, m);
      }
    for (WosOrgDomainEntity old :
        ctx.em
            .createQuery(
                "select d from WosOrgDomainEntity d where d.orgId = :o", WosOrgDomainEntity.class)
            .setParameter("o", o.getId())
            .getResultList()) {
      Map<?, ?> m = wanted.get(old.getDomain());
      if (m == null || !String.valueOf(m.get("id")).equals(old.getId())) ctx.em.remove(old);
    }
    ctx.em.flush();
    o.setDomains(new LinkedHashSet<>(wanted.keySet()));
    for (Map.Entry<String, Map<?, ?>> e : wanted.entrySet()) {
      Map<?, ?> m = e.getValue();
      boolean verified =
          "verified".equals(m.get("state")) || "legacy_verified".equals(m.get("state"));
      DomainModel dm = o.getDomain(e.getKey());
      if (dm != null) dm.setVerified(verified);
      String did = m.get("id") instanceof String s ? s : Ids.id("org_domain");
      WosOrgDomainEntity row = ctx.em.find(WosOrgDomainEntity.class, did);
      if (row != null && !row.getOrgId().equals(o.getId())) {
        notes.add(
            "domain "
                + e.getKey()
                + ": its ID is used by another organization, a new one was made");
        row = null;
        did = Ids.id("org_domain");
      }
      if (row == null) {
        row = new WosOrgDomainEntity();
        row.setId(did);
        row.setRealmId(ctx.realm.getId());
        row.setOrgId(o.getId());
        row.setDomain(e.getKey());
        ctx.em.persist(row);
      }
      Object strategy = m.get("verification_strategy");
      row.setStrategy("dns".equals(strategy) ? "dns" : verified ? "manual" : null);
      row.setCreatedAt(epochOr(m.get("created_at"), ctx.now()));
      row.setUpdatedAt(epochOr(m.get("updated_at"), ctx.now()));
      ctx.em.flush();
    }
    return notes;
  }

  /** Deletes an organization that WorkOS deleted (migration sync): no event. */
  public void importDelete(OrganizationModel o) {
    String id = o.getId();
    new Cleanup(ctx).organizationRemoved(id);
    dir.orgs().removeOrganization(ctx.realm, id);
  }
}
