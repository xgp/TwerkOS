import type { Permission } from "./permissions";

/** A P1 page of the left navigation (dashboard spec §2). Out-of-scope items are not listed at all. */
export type NavItem = {
  label: string;
  path: string;
  group: "main" | "products" | "developer";
  description: string;
  /** The page's main write action, shown only to callers with `permission` (the server still checks). */
  action?: { label: string; permission: Permission };
  /** Build plan step that fills the page. */
  step: number;
  children?: Array<{ label: string; path: string }>;
};

export const NAV: NavItem[] = [
  { label: "Overview", path: "get-started", group: "main", step: 7, description: "Your environment at a glance and the settings your app needs." },
  { label: "Organizations", path: "organizations", group: "main", step: 3, description: "The organizations of this environment, their domains, members and policies.", action: { label: "Create organization", permission: "manage_users" } },
  { label: "Users", path: "users", group: "main", step: 4, description: "Everyone who can sign in to your applications.", action: { label: "Create user", permission: "manage_users" } },
  { label: "Applications", path: "applications", group: "main", step: 7, description: "Client IDs, redirect URIs, sessions and CORS.", action: { label: "Create application", permission: "manage_clients" } },
  {
    label: "Authentication", path: "authentication", group: "products", step: 6, description: "How users sign in: methods, providers and features.",
    children: [
      { label: "Methods", path: "authentication/methods" },
      { label: "Providers", path: "authentication/oauth-providers" },
      { label: "Features", path: "authentication/features" },
    ],
  },
  {
    label: "Authorization", path: "authorization", group: "products", step: 5, description: "Roles and permissions.", action: { label: "Create role", permission: "manage_realm" },
    children: [
      { label: "Roles", path: "authorization" },
      { label: "Permissions", path: "authorization/permissions" },
      { label: "Configuration", path: "authorization/configuration" },
    ],
  },
  { label: "Admin Portal", path: "admin-portal", group: "developer", step: 9, description: "Where your customers' IT teams set up SSO and verify domains.", action: { label: "Edit settings", permission: "manage_realm" } },
  { label: "Domains", path: "domains", group: "developer", step: 9, description: "The hostnames this environment answers on." },
  { label: "API Keys", path: "api-keys", group: "developer", step: 7, description: "Secret keys for your servers.", action: { label: "Create API key", permission: "manage_clients" } },
  { label: "Branding", path: "branding", group: "developer", step: 8, description: "Logos, colours and names on sign-in pages, the Admin Portal and emails.", action: { label: "Edit branding", permission: "manage_realm" } },
  { label: "Emails", path: "emails", group: "developer", step: 9, description: "Which emails are sent, and through which provider.", action: { label: "Edit configuration", permission: "manage_realm" } },
  { label: "Events", path: "events", group: "developer", step: 9, description: "Everything that happened in this environment." },
  { label: "Webhooks", path: "webhooks", group: "developer", step: 9, description: "Endpoints that receive events.", action: { label: "Create endpoint", permission: "manage_realm" } },
];

export const GROUP_LABEL: Record<NavItem["group"], string | null> = { main: null, products: "Products", developer: "Developer" };
