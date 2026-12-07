package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_MIGRATION_EVENT: applied WorkOS events: dedupe and the recent events list; purged 30 days after finish (migration from WorkOS). */
@Getter
@Setter
@Entity
@Table(name = "WOS_MIGRATION_EVENT")
public class WosMigrationEventEntity {
  /** realm ID | WorkOS event ID. */
  @Id
  @Column(name = "ID", length = 100)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36)
  protected String realmId;

  @Column(name = "EVENT_ID", length = 64)
  protected String eventId;

  @Column(name = "EVENT", length = 64)
  protected String event;

  /** applied, ignored, failed, skipped. */
  @Column(name = "RESULT", length = 16)
  protected String result;

  @Column(name = "MESSAGE", length = 1024)
  protected String message;

  @Column(name = "ATTEMPTS")
  protected Integer attempts;

  /** created_at of the WorkOS event. */
  @Column(name = "EVENT_CREATED_AT")
  protected Long eventCreatedAt;

  @Column(name = "CREATED_AT")
  protected Long createdAt;
}
