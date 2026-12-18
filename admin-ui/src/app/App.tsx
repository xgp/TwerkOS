import { BrowserRouter, Navigate, Outlet, Route, Routes } from "react-router";
import {
  MigrationAppsPage,
  MigrationCutoverPage,
  MigrationDataPage,
  MigrationDirectoriesPage,
  MigrationSourcePage,
  MigrationSsoPage,
  MigrationStatusPage,
} from "./pages/migration/MigrationPages";
import { NAV } from "./nav";
import { useState } from "react";
import { useEnvironments, useTeam } from "./queries";
import { CreateEnvironmentDialog } from "./layout/EnvironmentSwitcher";
import { Button } from "../ui";
import { lastEnvironmentId, useCurrentEnvironment } from "./environment";
import { Shell } from "./layout/Shell";
import { Overview } from "./pages/Overview";
import { Placeholder } from "./pages/Placeholder";
import { AccountPage, TeamActivityTab, TeamIndexRedirect, TeamLayout, TeamMembersTab } from "./pages/team/TeamPages";
import { Gallery } from "./pages/Gallery";
import { OrganizationsPage } from "./pages/organizations/OrganizationsPage";
import { OrganizationPage } from "./pages/organizations/OrganizationPage";
import { FeaturesTab } from "./pages/organizations/FeaturesTab";
import { UsersTab as OrgUsersTab } from "./pages/organizations/UsersTab";
import { InvitesTab } from "./pages/organizations/InvitesTab";
import { RolesTab } from "./pages/organizations/RolesTab";
import { SettingsTab } from "./pages/organizations/SettingsTab";
import { BrandingEditor, BrandingPage } from "./pages/branding/BrandingPages";
import { ApiKeysPage } from "./pages/applications/ApiKeysPage";
import { AppApiKeysTab, AppDetailsTab, AppRedirectsTab, AppSessionsTab, ApplicationPage, ApplicationsPage } from "./pages/applications/ApplicationsPages";
import { FeaturesPage, MethodsPage, ProvidersPage } from "./pages/authentication/AuthenticationPages";
import { AuthorizationConfigurationPage, PermissionsPage, RolesPage } from "./pages/authorization/AuthorizationPages";
import { InvitationsTab, UsersPage, UsersTab } from "./pages/users/UsersPage";
import { UserDetailsTab, UserEventsTab, UserPage, UserSessionsTab } from "./pages/users/UserPage";
import { NotFound } from "./pages/NotFound";
import { EmailConfigurationPage, EmailProvidersPage } from "./pages/developer/EmailsPages";
import { EventPage, EventsPage } from "./pages/developer/EventsPages";
import { WebhookPage, WebhooksPage } from "./pages/developer/WebhooksPages";
import { AdminPortalPage, DomainsPage } from "./pages/developer/PortalDomainsPages";
import { ConnectionPage } from "./pages/sso/ConnectionPage";
import { DirectorySyncSettingsPage } from "./pages/directories/DirectorySyncSettingsPage";
import { DirectoryGroupsTab, DirectoryPage, DirectoryUserPage, DirectoryUsersTab } from "./pages/directories/DirectoryPage";
import { DirectoryAttributesTab, DirectoryDeleteTab, DirectoryEventsTab, DirectoryRolesTab, DirectorySettingsTab, DirectoryTokensTab } from "./pages/directories/DirectoryConfigTabs";
import { AnalyticsPage } from "./pages/p2/AnalyticsPage";
import { JwtTemplatePage } from "./pages/p2/JwtTemplatePage";
import { EmailEventsPage } from "./pages/p2/EmailEventsPage";

/** Sections whose pages are built; the others are placeholders until their step. */
const BUILT = ["get-started", "organizations", "users", "authorization", "authentication", "applications", "api-keys", "branding", "emails", "events", "webhooks", "admin-portal", "domains"];

export function App() {
  return (
    <BrowserRouter basename={import.meta.env.BASE_URL.replace(/\/$/, "")}>
      <Routes>
        <Route path="/" element={<FirstEnvironment />} />
        <Route element={<Shell />}>
          <Route path="settings/account" element={<AccountPage />} />
          <Route path="settings/team" element={<TeamLayout />}>
            <Route index element={<TeamIndexRedirect />} />
            <Route path="members" element={<TeamMembersTab />} />
            <Route path="activity" element={<TeamActivityTab />} />
          </Route>
          <Route path=":environmentId" element={<EnvironmentGate />}>
            <Route index element={<Navigate to="get-started" replace />} />
            <Route path="get-started" element={<Overview />} />
            <Route path="organizations" element={<OrganizationsPage />} />
            <Route path="organizations/:orgId" element={<OrganizationPage />}>
              <Route index element={<FeaturesTab />} />
              <Route path="users" element={<OrgUsersTab />} />
              <Route path="invites" element={<InvitesTab />} />
              <Route path="roles" element={<RolesTab />} />
              <Route path="settings" element={<SettingsTab />} />
            </Route>
            <Route path="users" element={<UsersPage />}>
              <Route index element={<UsersTab />} />
              <Route path="invitations" element={<InvitationsTab />} />
            </Route>
            <Route path="users/:userId" element={<UserPage />}>
              <Route index element={<UserDetailsTab />} />
              <Route path="sessions" element={<UserSessionsTab />} />
              <Route path="events" element={<UserEventsTab />} />
            </Route>
            <Route path="applications" element={<ApplicationsPage />} />
            <Route path="applications/:clientId" element={<ApplicationPage />}>
              <Route index element={<AppDetailsTab />} />
              <Route path="redirects" element={<AppRedirectsTab />} />
              <Route path="sessions" element={<AppSessionsTab />} />
              <Route path="api-keys" element={<AppApiKeysTab />} />
            </Route>
            <Route path="api-keys" element={<ApiKeysPage />} />
            <Route path="branding" element={<BrandingPage />} />
            <Route path="branding/edit" element={<BrandingEditor />} />
            <Route path="authentication" element={<Navigate to="analytics" replace />} />
            <Route path="authentication/methods" element={<MethodsPage />} />
            <Route path="authentication/oauth-providers" element={<ProvidersPage />} />
            <Route path="authentication/features" element={<FeaturesPage />} />
            <Route path="authentication/directory-sync" element={<DirectorySyncSettingsPage />} />
            <Route path="authorization" element={<RolesPage />} />
            <Route path="authorization/permissions" element={<PermissionsPage />} />
            <Route path="authorization/configuration" element={<AuthorizationConfigurationPage />} />
            <Route path="emails" element={<Navigate to="providers" replace />} />
            <Route path="emails/providers" element={<EmailProvidersPage />} />
            <Route path="emails/events" element={<EmailEventsPage />} />
            <Route path="authentication/analytics" element={<AnalyticsPage />} />
            <Route path="authentication/edit-jwt-template" element={<JwtTemplatePage />} />
            <Route path="emails/configuration" element={<EmailConfigurationPage />} />
            <Route path="events" element={<EventsPage />} />
            <Route path="events/:eventId" element={<EventPage />} />
            <Route path="webhooks" element={<WebhooksPage />} />
            <Route path="webhooks/:webhookId" element={<WebhookPage />} />
            <Route path="admin-portal" element={<AdminPortalPage />} />
            <Route path="domains" element={<DomainsPage />} />
            <Route path="migration" element={<MigrationStatusPage />} />
            <Route path="migration/source" element={<MigrationSourcePage />} />
            <Route path="migration/data" element={<MigrationDataPage />} />
            <Route path="migration/apps" element={<MigrationAppsPage />} />
            <Route path="migration/sso" element={<MigrationSsoPage />} />
            <Route path="migration/directories" element={<MigrationDirectoriesPage />} />
            <Route path="migration/cutover" element={<MigrationCutoverPage />} />
            <Route path="sso/connections/:connectionId" element={<ConnectionPage />} />
            <Route path="directories/:directoryId" element={<DirectoryPage />}>
              <Route index element={<DirectoryUsersTab />} />
              <Route path="groups" element={<DirectoryGroupsTab />} />
              <Route path="roles" element={<DirectoryRolesTab />} />
              <Route path="attributes" element={<DirectoryAttributesTab />} />
              <Route path="tokens" element={<DirectoryTokensTab />} />
              <Route path="settings" element={<DirectorySettingsTab />} />
              <Route path="events" element={<DirectoryEventsTab />} />
              <Route path="delete" element={<DirectoryDeleteTab />} />
            </Route>
            <Route path="directories/:directoryId/users/:directoryUserId" element={<DirectoryUserPage />} />
            {NAV.filter((n) => !BUILT.includes(n.path)).map((n) => (
              <Route key={n.path} path={`${n.path}/*`} element={<Placeholder item={n} />} />
            ))}
            <Route path="_ui/*" element={<Gallery />} />
            <Route path="*" element={<NotFound />} />
          </Route>
        </Route>
      </Routes>
    </BrowserRouter>
  );
}

/** Opens the last environment used in this tab, else the first staging one the team member can see. */
function FirstEnvironment() {
  const envs = useEnvironments();
  if (envs.isPending) return <Centered>Loading…</Centered>;
  if (envs.isError) return <Centered>Could not load environments: {envs.error.message}</Centered>;
  const last = lastEnvironmentId();
  // the last one used; else the first staging environment, where a new team member starts in WorkOS
  const target = envs.data.find((e) => e.id === last) ?? envs.data.find((e) => e.type === "staging") ?? envs.data[0];
  if (!target) return <NoEnvironment />;
  return <Navigate to={`/${target.id}/get-started`} replace />;
}

/** The environment in the URL must be one the team member can see. */
function EnvironmentGate() {
  const envs = useEnvironments();
  const current = useCurrentEnvironment();
  if (envs.isPending) return <p className="text-sm text-muted">Loading…</p>;
  if (!current) return <p role="alert">This environment does not exist or you cannot see it.</p>;
  return <OutletWithKey id={current.id} />;
}

function OutletWithKey({ id }: { id: string }) {
  return <Outlet key={id} />;
}

/**
 * No environment to open: an admin who may create one (an empty server's first admin) is offered the
 * first environment, and becomes the team's Admin by creating it (D-68); anyone else asks an Admin.
 */
function NoEnvironment() {
  const team = useTeam();
  const [creating, setCreating] = useState(false);
  if (team.isPending) return <Centered>Loading…</Centered>;
  if (!team.data?.can_create_environments)
    return <Centered>You have no environments. Ask an Admin of your team for access.</Centered>;
  return (
    <Centered>
      <div className="max-w-md space-y-3 text-center" data-testid="first-environment">
        <h1 className="text-lg font-semibold text-ink">Create your first environment</h1>
        <p>
          An environment has its own users, organizations, applications and settings, and answers the WorkOS API on its
          own hostname. You become an Admin of the team when you create the first one.
        </p>
        <Button variant="primary" onClick={() => setCreating(true)} data-testid="create-first-environment">
          Create environment
        </Button>
      </div>
      {creating && <CreateEnvironmentDialog onClose={() => setCreating(false)} />}
    </Centered>
  );
}

function Centered({ children }: { children: React.ReactNode }) {
  return <div className="flex h-full items-center justify-center text-sm text-muted">{children}</div>;
}
