package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_ID_MAP. */
@Entity
@Table(name = "WOS_ID_MAP")
public class WosIdMapEntity {
  @Id
  @Column(name = "PUBLIC_ID", length = 64)
  private String publicId;

  @Column(name = "REALM_ID", length = 36)
  private String realmId;

  @Column(name = "KIND", length = 32)
  private String kind;

  @Column(name = "INTERNAL_ID", length = 255)
  private String internalId;

  @Column(name = "CREATED_AT")
  private Long createdAt;

  public String getPublicId() {
    return publicId;
  }

  public void setPublicId(String v) {
    this.publicId = v;
  }

  public String getRealmId() {
    return realmId;
  }

  public void setRealmId(String v) {
    this.realmId = v;
  }

  public String getKind() {
    return kind;
  }

  public void setKind(String v) {
    this.kind = v;
  }

  public String getInternalId() {
    return internalId;
  }

  public void setInternalId(String v) {
    this.internalId = v;
  }

  public Long getCreatedAt() {
    return createdAt;
  }

  public void setCreatedAt(Long v) {
    this.createdAt = v;
  }
}
