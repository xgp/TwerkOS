package io.phasetwo.twerkos.store;

import java.util.List;
import org.keycloak.connections.jpa.entityprovider.JpaEntityProvider;

public class WorkOSEntityProvider implements JpaEntityProvider {
  @Override public List<Class<?>> getEntities() {
    return List.of(WosSessionEntity.class, WosRefreshTokenEntity.class, WosAuthCodeEntity.class, WosAuthRequestEntity.class, WosPendingAuthEntity.class, WosOneTimeCodeEntity.class, WosPasswordResetEntity.class, WosAuthFactorEntity.class, WosChallengeEntity.class, WosApiKeyEntity.class, WosIdMapEntity.class,
        WosOrgEntity.class, WosOrgDomainEntity.class, WosPermissionEntity.class, WosOrgRoleEntity.class, WosInvitationEntity.class, WosEventEntity.class, WosWebhookEndpointEntity.class, WosWebhookDeliveryEntity.class, WosIdempotencyEntity.class, WosPortalLinkEntity.class, WosSsoTokenEntity.class);
  }
  @Override public String getChangelogLocation() { return "META-INF/workos-changelog.xml"; }
  @Override public String getFactoryId() { return WorkOSEntityProviderFactory.ID; }
  @Override public void close() {}
}
