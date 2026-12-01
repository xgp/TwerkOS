import { DropdownMenu } from "radix-ui";
import { ChevronDown, LogOut, Settings, UserPlus } from "lucide-react";
import { useNavigate } from "react-router";
import { useApp } from "../context";
import { useTeam } from "../queries";
import { useTeamRole } from "../team";

function TeamInitial({ name, large }: { name: string; large?: boolean }) {
  return (
    <span
      aria-hidden
      className={
        large
          ? "flex h-11 w-11 shrink-0 items-center justify-center rounded-lg border border-line bg-well text-lg font-semibold"
          : "flex h-7 w-7 shrink-0 items-center justify-center rounded-md border border-line bg-well text-sm font-semibold"
      }
    >
      {name.slice(0, 1).toUpperCase()}
    </span>
  );
}

/** The team picker at the bottom of the navigation (dashboard spec §2): the team and its actions. */
export function TeamMenu() {
  const { env, oidc } = useApp();
  const navigate = useNavigate();
  const team = useTeam();
  const role = useTeamRole();
  const name = team.data?.name ?? env.teamName;
  const count = team.data?.member_count;
  const item = "flex items-center gap-3 rounded-md px-2.5 py-2 text-[15px] outline-none data-[highlighted]:bg-subtle";
  return (
    <DropdownMenu.Root>
      <DropdownMenu.Trigger
        data-testid="team-menu"
        className="flex w-full items-center gap-2.5 rounded-lg border border-line bg-surface px-2.5 py-2 text-left hover:bg-subtle data-[state=open]:bg-subtle"
      >
        <TeamInitial name={name} />
        <span className="min-w-0 flex-1 truncate text-[15px] font-medium">{name}</span>
        <ChevronDown size={16} strokeWidth={1.6} className="text-muted" aria-hidden />
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content side="top" align="start" sideOffset={6} className="z-50 w-64 rounded-xl border border-line bg-surface p-1.5 shadow-xl">
          <div className="flex items-center gap-3 px-2 py-2" data-testid="team-summary">
            <TeamInitial name={name} large />
            <div className="min-w-0">
              <div className="truncate text-[15px] font-semibold">{name}</div>
              <div className="text-[13px] text-muted">
                {count === undefined ? "…" : `${count} ${count === 1 ? "member" : "members"}`} · {role.label}
              </div>
            </div>
          </div>
          <DropdownMenu.Separator className="my-1.5 h-px bg-line" />
          {role.isAdmin && (
            <>
              <DropdownMenu.Item data-write="team" className={item} onSelect={() => navigate("/settings/team?invite=1")}>
                <UserPlus size={17} strokeWidth={1.6} aria-hidden /> Invite team members
              </DropdownMenu.Item>
              <DropdownMenu.Item className={item} onSelect={() => navigate("/settings/team")}>
                <Settings size={17} strokeWidth={1.6} aria-hidden /> Team settings
              </DropdownMenu.Item>
              <DropdownMenu.Separator className="my-1.5 h-px bg-line" />
            </>
          )}
          <DropdownMenu.Item className={item} onSelect={() => oidc.logout({ redirectTo: "home" })}>
            <LogOut size={17} strokeWidth={1.6} aria-hidden /> Sign out
          </DropdownMenu.Item>
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}
