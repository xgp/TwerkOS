package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** table WOS_MIGRATION_STEP: bulk import progress and resume, one row per step (migration from WorkOS). */
@Getter
@Setter
@Entity
@Table(name = "WOS_MIGRATION_STEP")
public class WosMigrationStepEntity {
  /** realm ID | step. */
  @Id
  @Column(name = "ID", length = 100)
  @Access(AccessType.PROPERTY)
  protected String id;

  @Column(name = "REALM_ID", length = 36)
  protected String realmId;

  @Column(name = "STEP", length = 32)
  protected String step;

  /** order of the step. */
  @Column(name = "POSITION")
  protected Integer position;

  /** pending, running, done, failed. */
  @Column(name = "STATE", length = 16)
  protected String state;

  /** the WorkOS cursor after the last saved page (for per-organization steps: organization | cursor). */
  @Column(name = "CURSOR_VALUE", length = 255)
  protected String cursorValue;

  @Column(name = "SOURCE_COUNT")
  protected Integer sourceCount;

  @Column(name = "OK_COUNT")
  protected Integer okCount;

  @Column(name = "NOTE_COUNT")
  protected Integer noteCount;

  @Column(name = "FAILED_COUNT")
  protected Integer failedCount;

  @Column(name = "SKIPPED_COUNT")
  protected Integer skippedCount;

  @Column(name = "STARTED_AT")
  protected Long startedAt;

  @Column(name = "FINISHED_AT")
  protected Long finishedAt;
}
