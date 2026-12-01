import { DropdownMenu } from "radix-ui";
import { useNavigate } from "react-router";
import { useApp } from "../context";
import { useTeamRole } from "../team";

/** The footer's team menu (dashboard spec §2): the team name and team actions. */
export function TeamMenu() {
  const { env, oidc } = useApp();
  const navigate = useNavigate();
  const role = useTeamRole();
  const item = "rounded px-2 py-1.5 text-sm outline-none data-[highlighted]:bg-subtle";
  return (
    <DropdownMenu.Root>
      <DropdownMenu.Trigger data-testid="team-menu" className="flex w-full items-center gap-2 rounded-md px-2 py-2 text-left text-sm hover:bg-subtle">
        <span className="flex h-6 w-6 items-center justify-center rounded bg-subtle text-xs font-semibold">{env.teamName.slice(0, 1).toUpperCase()}</span>
        <span className="min-w-0 flex-1">
          <span className="block truncate font-medium">{env.teamName}</span>
          <span className="block truncate text-xs text-muted">{role.label}</span>
        </span>
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content side="top" align="start" sideOffset={4} className="z-50 min-w-56 rounded-md border border-line bg-surface p-1 shadow-md">
          {role.isAdmin && (
            <>
              <DropdownMenu.Item data-write="team" className={item} onSelect={() => navigate("/settings/team?invite=1")}>
                Invite team members
              </DropdownMenu.Item>
              <DropdownMenu.Item className={item} onSelect={() => navigate("/settings/team")}>
                Team settings
              </DropdownMenu.Item>
              <DropdownMenu.Separator className="my-1 h-px bg-line" />
            </>
          )}
          <DropdownMenu.Item className={item} onSelect={() => oidc.logout({ redirectTo: "home" })}>
            Sign out
          </DropdownMenu.Item>
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}
