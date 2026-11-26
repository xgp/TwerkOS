package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** table WOS_EVENT. Durable, ordered event log of an environment (NS-13). */
@Entity
@Table(name = "WOS_EVENT")
public class WosEventEntity {
  @Id
  @Column(name = "ID", length = 64)
  public String id;

  @Column(name = "REALM_ID", length = 36)
  public String realmId;

  @Column(name = "EVENT", length = 64)
  public String event;

  @Column(name = "ORG_ID", length = 36)
  public String orgId;

  @Column(name = "DATA", length = 1000000)
  public String data;

  @Column(name = "CONTEXT", length = 1000000)
  public String context;

  @Column(name = "CREATED_AT")
  public Long createdAt;
}
