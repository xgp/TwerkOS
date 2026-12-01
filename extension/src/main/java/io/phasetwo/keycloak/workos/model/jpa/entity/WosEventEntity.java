package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_EVENT. Durable, ordered event log of an environment (NS-13). */
@Getter
@Setter
@Entity
@Table(name = "WOS_EVENT")
public class WosEventEntity {
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36, nullable = false)
  protected String realmId;

  @Column(name = "EVENT", length = 64)
  protected String event;

  @Column(name = "ORG_ID", length = 36)
  protected String orgId;

  @Column(name = "DATA", length = 1000000)
  protected String data;

  @Column(name = "CONTEXT", length = 1000000)
  protected String context;

  /** Public ID of the user the event is about, when there is one. */
  @Column(name = "USER_ID", length = 64)
  protected String userId;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Override
  public boolean equals(Object o) {
    return this == o || (o instanceof WosEventEntity e && id != null && id.equals(e.id));
  }

  @Override
  public int hashCode() {
    return id == null ? 0 : id.hashCode();
  }
}
