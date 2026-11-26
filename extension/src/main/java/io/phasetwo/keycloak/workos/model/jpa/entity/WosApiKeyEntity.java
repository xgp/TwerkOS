package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_API_KEY. */
@Entity
@Table(name = "WOS_API_KEY")
public class WosApiKeyEntity {
  @Id
  @Column(name = "ID", length = 64)
  private String id;

  @Column(name = "REALM_ID", length = 36)
  private String realmId;

  @Column(name = "NAME", length = 255)
  private String name;

  @Column(name = "KEY_HASH", length = 64)
  private String keyHash;

  @Column(name = "PREFIX", length = 32)
  private String prefix;

  @Column(name = "CREATED_AT")
  private Long createdAt;

  public String getId() {
    return id;
  }

  public void setId(String v) {
    this.id = v;
  }

  public String getRealmId() {
    return realmId;
  }

  public void setRealmId(String v) {
    this.realmId = v;
  }

  public String getName() {
    return name;
  }

  public void setName(String v) {
    this.name = v;
  }

  public String getKeyHash() {
    return keyHash;
  }

  public void setKeyHash(String v) {
    this.keyHash = v;
  }

  public String getPrefix() {
    return prefix;
  }

  public void setPrefix(String v) {
    this.prefix = v;
  }

  public Long getCreatedAt() {
    return createdAt;
  }

  public void setCreatedAt(Long v) {
    this.createdAt = v;
  }
}
