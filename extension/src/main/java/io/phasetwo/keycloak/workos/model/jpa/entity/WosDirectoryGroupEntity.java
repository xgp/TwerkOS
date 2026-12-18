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
 * table WOS_DIRECTORY_GROUP: a group as one directory provisions it (Directory Sync, plan §5.4,
 * D-1). TwerkOS serves SCIM groups from these rows, not from Phase Two's organization roles, and maps
 * a group to a role by {@code ROLE_SLUG}. Updated column by column (D-85).
 */
@Getter
@Setter
@Entity
@Table(name = "WOS_DIRECTORY_GROUP")
@DynamicUpdate
public class WosDirectoryGroupEntity {
  /** {@code directory_group_…}, the REST API's id. */
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  /** {@code scim_group_…}, the SCIM resource id the IdP stores; unique in the directory. */
  @Column(name = "SCIM_ID", length = 64)
  protected String scimId;

  @Column(name = "REALM_ID", length = 36)
  protected String realmId;

  /** the organization the directory belongs to. */
  @Column(name = "ORG_ID", length = 36)
  protected String orgId;

  /** {@code directory_…}, the SCIM component's {@code workos.directory.id}. */
  @Column(name = "DIRECTORY_ID", length = 64)
  protected String directoryId;

  /** SCIM {@code externalId}; nullable, not unique (D-97). */
  @Column(name = "IDP_ID", length = 255)
  protected String idpId;

  /** SCIM {@code displayName}. */
  @Column(name = "NAME", length = 255)
  protected String name;

  /** the SCIM group as the IdP last described it, without its members (JSON). */
  @Column(name = "RAW", length = 1000000)
  protected String raw;

  /** the role this group maps to; null when it maps to none. */
  @Column(name = "ROLE_SLUG", length = 255)
  protected String roleSlug;

  /** As {@link WosDirectoryUserEntity#getImported}: null, {@code unmapped} or {@code mapped}. */
  @Column(name = "IMPORTED", length = 16)
  protected String imported;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "UPDATED_AT")
  protected Long updatedAt;
}
