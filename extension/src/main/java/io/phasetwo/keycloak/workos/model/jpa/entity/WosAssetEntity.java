package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_ASSET. A branding image of an environment; immutable, served with a long cache. */
@Getter
@Setter
@Entity
@Table(name = "WOS_ASSET")
public class WosAssetEntity {
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  /** logo, logo_icon or favicon. */
  @Column(name = "KIND", length = 32)
  protected String kind;

  /** light or dark. */
  @Column(name = "VARIANT", length = 16)
  protected String variant;

  @Column(name = "CONTENT_TYPE", length = 64)
  protected String contentType;

  /** bytea on PostgreSQL, BLOB elsewhere (no @Lob: on PostgreSQL that would map to a large object). */
  @Column(name = "BYTES", length = 1_048_576)
  protected byte[] bytes;

  @Column(name = "SHA256", length = 64)
  protected String sha256;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosAssetEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
