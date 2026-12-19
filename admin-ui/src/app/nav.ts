import type { LucideIcon } from "lucide-react";
import {
  Activity,
  AppWindow,
  Building2,
  Fingerprint,
  Globe,
  KeyRound,
  Layers,
  LayoutGrid,
  Mail,
  Palette,
  ShieldUser,
  Truck,
  User,
  Webhook,
} from "lucide-react";
import type { Permission } from "./permissions";

/** A sub-page of a section, shown in the section's own column. */
export type SubItem = { label: string; path: string };

/** A P1 page of the left navigation (dashboard spec §2). Out-of-scope items are not listed at all. */
export type NavItem = {
  label: string;
  path: string;
  icon: LucideIcon;
  group: "main" | "products" | "developer";
  description: string;
  /** The page's main write action, shown only to callers with `permission` (the server still checks). */
  action?: { label: string; permission: Permission };
  /** Build plan step that fills the page. */
  step: number;
  /** Sub-pages, shown in a second column next to the navigation (not in the navigation). */
  children?: SubItem[];
  /** Links to other sections, under "Related" in the second column. */
  related?: string[];
  /** Shown only to callers with this permission area (the server still checks every route). */
  requires?: Permission;
};

export const NAV: NavItem[] = [
  { label: "Overview", path: "get-started", icon: LayoutGrid, group: "main", step: 7, description: "Your environment at a glance and the settings your app needs." },
  { label: "Organizations", path: "organizations", icon: Building2, group: "main", step: 3, description: "The organizations of this environment, their domains, members and policies.", action: { label: "Create organization", permission: "manage_users" } },
  { label: "Users", path: "users", icon: User, group: "main", step: 4, description: "Everyone who can sign in to your applications.", action: { label: "Create user", permission: "manage_users" } },
  { label: "Applications", path: "applications", icon: Layers, group: "main", step: 7, description: "Client IDs, redirect URIs, sessions and CORS.", action: { label: "Create application", permission: "manage_clients" } },
  {
    label: "Authentication", path: "authentication", icon: Fingerprint, group: "products", step: 6, description: "How users sign in: methods, providers, features and Directory Sync.",
    children: [
      { label: "Analytics", path: "authentication/analytics" },
      { label: "Methods", path: "authentication/methods" },
      { label: "Providers", path: "authentication/oauth-providers" },
      { label: "Features", path: "authentication/features" },
      { label: "Directory Sync", path: "authentication/directory-sync" },
    ],
    related: ["authorization", "branding", "domains", "admin-portal"],
  },
  {
    label: "Authorization", path: "authorization", icon: ShieldUser, group: "products", step: 5, description: "Roles and permissions.", action: { label: "Create role", permission: "manage_realm" },
    children: [
      { label: "Roles", path: "authorization" },
      { label: "Permissions", path: "authorization/permissions" },
      { label: "Configuration", path: "authorization/configuration" },
    ],
    related: ["authentication", "organizations"],
  },
  { label: "Admin Portal", path: "admin-portal", icon: AppWindow, group: "developer", step: 9, description: "Where your customers' IT teams set up SSO and verify domains.", action: { label: "Edit settings", permission: "manage_realm" } },
  { label: "Domains", path: "domains", icon: Globe, group: "developer", step: 9, description: "The hostnames this environment answers on." },
  { label: "API Keys", path: "api-keys", icon: KeyRound, group: "developer", step: 7, description: "Secret keys for your servers.", action: { label: "Create API key", permission: "manage_clients" } },
  { label: "Branding", path: "branding", icon: Palette, group: "developer", step: 8, description: "Logos, colours and names on sign-in pages, the Admin Portal and emails.", action: { label: "Edit branding", permission: "manage_realm" } },
  {
    label: "Emails", path: "emails", icon: Mail, group: "developer", step: 9, description: "Which emails are sent, and through which provider.", action: { label: "Edit configuration", permission: "manage_realm" },
    children: [
      { label: "Events", path: "emails/events" },
      { label: "Providers", path: "emails/providers" },
      { label: "Configuration", path: "emails/configuration" },
    ],
    related: ["branding", "authentication", "domains"],
  },
  { label: "Events", path: "events", icon: Activity, group: "developer", step: 9, description: "Everything that happened in this environment." },
  { label: "Webhooks", path: "webhooks", icon: Webhook, group: "developer", step: 9, description: "Endpoints that receive events.", action: { label: "Create endpoint", permission: "manage_realm" } },
  {
    label: "Migration", path: "migration", icon: Truck, group: "developer", step: 12, requires: "migration",
    description: "Move a WorkOS environment here, keeping every ID.",
    children: [
      { label: "Status", path: "migration" },
      { label: "WorkOS source", path: "migration/source" },
      { label: "Data sync", path: "migration/data" },
      { label: "Applications", path: "migration/apps" },
      { label: "SSO connections", path: "migration/sso" },
      { label: "Directories", path: "migration/directories" },
      { label: "Cutover", path: "migration/cutover" },
    ],
  },
];

export const GROUP_LABEL: Record<NavItem["group"], string | null> = { main: null, products: "Products", developer: "Developer" };

/** The section a path (relative to the environment) belongs to. */
export function sectionOf(relativePath: string): NavItem | undefined {
  // an SSO connection belongs to its organization
  if (relativePath.startsWith("sso/")) return NAV.find((n) => n.path === "organizations");
  return NAV.find((n) => relativePath === n.path || relativePath.startsWith(`${n.path}/`));
}

/** Where a click on a section in the navigation goes: its first sub-page, if it has any. */
export function entryOf(item: NavItem): string {
  return item.children?.[0]?.path ?? item.path;
}
