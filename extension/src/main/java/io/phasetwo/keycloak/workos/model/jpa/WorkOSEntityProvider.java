package io.phasetwo.keycloak.workos.model.jpa;

import io.phasetwo.keycloak.workos.model.jpa.entity.WosApiKeyEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosAssetEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosAuthCodeEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosAuthFactorEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosAuthRequestEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosChallengeEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryGroupEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryGroupMemberEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosDirectoryUserEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosEmailLogEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosEventEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosIdMapEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosIdempotencyEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosImpersonationEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosInvitationEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosOneTimeCodeEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosOrgDomainEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosOrgEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosOrgRoleEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosPasswordResetEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosPendingAuthEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosPermissionEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosPortalLinkEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosRefreshTokenEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosSessionEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosSsoTokenEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosWebhookDeliveryEntity;
import io.phasetwo.keycloak.workos.model.jpa.entity.WosWebhookEndpointEntity;
import java.util.List;
import org.keycloak.connections.jpa.entityprovider.JpaEntityProvider;

public class WorkOSEntityProvider implements JpaEntityProvider {
  @Override
  public List<Class<?>> getEntities() {
    return List.of(
        WosSessionEntity.class,
        WosRefreshTokenEntity.class,
        WosAuthCodeEntity.class,
        WosAuthRequestEntity.class,
        WosPendingAuthEntity.class,
        WosOneTimeCodeEntity.class,
        WosPasswordResetEntity.class,
        WosAuthFactorEntity.class,
        WosChallengeEntity.class,
        WosApiKeyEntity.class,
        io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationEntity.class,
        io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationStepEntity.class,
        io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationItemEntity.class,
        io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationEventEntity.class,
        io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationPasswordEntity.class,
        io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationConnectionEntity.class,
        io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationDirectoryEntity.class,
        io.phasetwo.keycloak.workos.model.jpa.entity.WosMigrationAppEntity.class,
        WosIdMapEntity.class,
        WosOrgEntity.class,
        WosOrgDomainEntity.class,
        WosPermissionEntity.class,
        WosOrgRoleEntity.class,
        WosInvitationEntity.class,
        WosAssetEntity.class,
        WosEventEntity.class,
        WosWebhookEndpointEntity.class,
        WosWebhookDeliveryEntity.class,
        WosIdempotencyEntity.class,
        WosPortalLinkEntity.class,
        WosSsoTokenEntity.class,
        WosEmailLogEntity.class,
        WosImpersonationEntity.class,
        WosDirectoryUserEntity.class,
        WosDirectoryGroupEntity.class,
        WosDirectoryGroupMemberEntity.class);
  }

  @Override
  public String getChangelogLocation() {
    return "META-INF/jpa-changelog-workos-master.xml";
  }

  @Override
  public String getFactoryId() {
    return WorkOSEntityProviderFactory.ID;
  }

  @Override
  public void close() {}
}
