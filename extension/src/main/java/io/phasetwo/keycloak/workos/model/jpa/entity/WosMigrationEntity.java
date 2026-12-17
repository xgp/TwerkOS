package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.DynamicUpdate;

/**
 * table WOS_MIGRATION: one migration per environment (the realm) (migration from WorkOS).
 *
 * <p>{@code @DynamicUpdate} (D-85): the migration timer updates this row (lease, last poll) while
 * operator requests update it (settings, state). Each transaction writes only the columns it
 * changed, so the timer's update does not put back the settings it read before a request committed.
 */
@Getter
@Setter
@DynamicUpdate
@Entity
@Table(name = "WOS_MIGRATION")
public class WosMigrationEntity {
  @Id
  @Column(name = "REALM_ID", length = 36)
  @Access(AccessType.PROPERTY)
  protected String realmId;

  /** draft, importing, syncing, paused, cutover, finished, failed, cancelled. */
  @Column(name = "STATE", length = 16)
  protected String state;

  /** the state a pause returns to. */
  @Column(name = "PAUSED_FROM", length = 16)
  protected String pausedFrom;

  /** the WorkOS API key, encrypted (util/Crypto); removed on finish or cancel. */
  @Column(name = "SOURCE_KEY_ENC", length = 1000000)
  protected String sourceKeyEnc;

  @Column(name = "SOURCE_KEY_LAST4", length = 4)
  protected String sourceKeyLast4;

  /** SHA-256 of the key: a different key is a different source. */
  @Column(name = "SOURCE_FINGERPRINT", length = 64)
  protected String sourceFingerprint;

  @Column(name = "SOURCE_CLIENT_ID", length = 64)
  protected String sourceClientId;

  @Column(name = "SOURCE_ENV_NAME", length = 255)
  protected String sourceEnvName;

  /** JSON: accept_key, sso_host, tail_seconds, fallback_days, freeze_acknowledged, dns_ready, .... */
  @Column(name = "SETTINGS", length = 1000000)
  protected String settings;

  /** JSON: object counts read when the source was saved. */
  @Column(name = "COUNTS", length = 1000000)
  protected String counts;

  /** the last applied WorkOS event ID. */
  @Column(name = "EVENT_CURSOR", length = 64)
  protected String eventCursor;

  /** where the sync starts (epoch ms): one minute before the bulk import began. */
  @Column(name = "EVENT_RANGE_START")
  protected Long eventRangeStart;

  @Column(name = "LAST_POLL_AT")
  protected Long lastPollAt;

  @Column(name = "LAST_RESCAN_AT")
  protected Long lastRescanAt;

  /** created_at of the newest applied event. */
  @Column(name = "LAST_EVENT_AT")
  protected Long lastEventAt;

  /** the event the sync stopped at. */
  @Column(name = "FAILED_EVENT", length = 64)
  protected String failedEvent;

  @Column(name = "FAILED_ATTEMPTS")
  protected Integer failedAttempts;

  /** why the migration is failed or a step stopped. */
  @Column(name = "ERROR", length = 1024)
  protected String error;

  /** the node running the job. */
  @Column(name = "LOCKED_BY", length = 64)
  protected String lockedBy;

  @Column(name = "LOCKED_UNTIL")
  protected Long lockedUntil;

  /** when a password CSV was last uploaded. */
  @Column(name = "PASSWORDS_AT")
  protected Long passwordsAt;

  @Column(name = "CUTOVER_AT")
  protected Long cutoverAt;

  @Column(name = "TAIL_UNTIL")
  protected Long tailUntil;

  /** until when the WorkOS password fallback runs. */
  @Column(name = "FALLBACK_UNTIL")
  protected Long fallbackUntil;

  /** when the bulk import first ran: users imported earlier count as imported. */
  @Column(name = "IMPORT_STARTED_AT")
  protected Long importStartedAt;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "UPDATED_AT")
  protected Long updatedAt;
}
