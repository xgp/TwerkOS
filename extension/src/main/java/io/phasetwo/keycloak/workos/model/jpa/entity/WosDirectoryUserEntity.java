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
 * table WOS_DIRECTORY_USER: a user as one directory provisions it (Directory Sync, plan §5.3). One
 * user can be in the directories of several organizations, so this is a row, not a user attribute.
 * Updated column by column (D-85): SCIM requests and the directory's bookkeeping both write it.
 */
@Getter
@Setter
@Entity
@Table(name = "WOS_DIRECTORY_USER")
@DynamicUpdate
public class WosDirectoryUserEntity {
  /** {@code directory_user_…}, the REST API's id. */
  @Id
  @Column(name = "ID", length = 64)
  @Access(AccessType.PROPERTY)
  protected String id;

  /** {@code scim_user_…}, the SCIM resource id the IdP stores; unique in the directory. */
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

  /** the Keycloak user ID. */
  @Column(name = "USER_ID", length = 36)
  protected String userId;

  /** SCIM {@code externalId}; nullable. Not unique, as on WorkOS (D-94). */
  @Column(name = "IDP_ID", length = 255)
  protected String idpId;

  /** active, suspended, inactive; internally deleted and removed (D-94). */
  @Column(name = "STATE", length = 16)
  protected String state;

  /** the SCIM user as the IdP last described it (JSON). */
  @Column(name = "RAW", length = 1000000)
  protected String raw;

  /** RAW's {@code userName}, lowercased: unique in the directory but for removed rows (D-109). */
  @Column(name = "USER_NAME", length = 255)
  protected String userName;

  /** the directory user's email, lowercased: unique among the directory's active rows (D-109). */
  @Column(name = "EMAIL", length = 255)
  protected String email;

  /** computed from RAW and the environment's and directory's mappings (JSON). */
  @Column(name = "CUSTOM_ATTRIBUTES", length = 1000000)
  protected String customAttributes;

  /**
   * null for a row TwerkOS's SCIM made or the IdP wrote; {@code unmapped} for a row the migration
   * imported whose SCIM id is a placeholder; {@code mapped} once it is WorkOS's (D-117).
   */
  @Column(name = "IMPORTED", length = 16)
  protected String imported;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  @Column(name = "UPDATED_AT")
  protected Long updatedAt;
}
