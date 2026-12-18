package io.phasetwo.keycloak.workos.model.jpa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.Objects;
import lombok.Getter;
import lombok.Setter;

/**
 * table WOS_DIRECTORY_GROUP_MEMBER: a directory user in a directory group (plan §5.4). Keyed by the
 * pair; {@code REALM_ID} is there so the environment's removal takes the rows (D-97).
 */
@Getter
@Setter
@Entity
@Table(name = "WOS_DIRECTORY_GROUP_MEMBER")
@IdClass(WosDirectoryGroupMemberEntity.Key.class)
public class WosDirectoryGroupMemberEntity {
  /** {@code directory_group_…}. */
  @Id
  @Column(name = "GROUP_ID", length = 64)
  protected String groupId;

  /** {@code directory_user_…}. */
  @Id
  @Column(name = "DIRECTORY_USER_ID", length = 64)
  protected String directoryUserId;

  @Column(name = "REALM_ID", length = 36)
  protected String realmId;

  @Column(name = "CREATED_AT")
  protected Long createdAt;

  /** The primary key: the group and the directory user. */
  @Getter
  @Setter
  public static class Key implements Serializable {
    protected String groupId;
    protected String directoryUserId;

    public Key() {}

    public Key(String groupId, String directoryUserId) {
      this.groupId = groupId;
      this.directoryUserId = directoryUserId;
    }

    @Override
    public boolean equals(Object o) {
      return o instanceof Key k
          && Objects.equals(groupId, k.groupId)
          && Objects.equals(directoryUserId, k.directoryUserId);
    }

    @Override
    public int hashCode() {
      return Objects.hash(groupId, directoryUserId);
    }
  }
}
