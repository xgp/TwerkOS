import { useState } from "react";
import { DropdownMenu } from "radix-ui";
import { useApp } from "../context";
import { applyAppearance, getAppearance, type Appearance } from "../../ui/theme";
import { initials } from "../../ui";

export function AccountMenu() {
  const { member, oidc } = useApp();
  const [appearance, setAppearance] = useState<Appearance>(getAppearance());
  const item = "rounded px-2 py-1.5 text-sm outline-none data-[highlighted]:bg-subtle";
  return (
    <DropdownMenu.Root>
      <DropdownMenu.Trigger
        data-testid="account-menu"
        aria-label={`Account of ${member.email}`}
        className="flex h-8 w-8 items-center justify-center rounded-full bg-ink text-xs font-medium text-canvas"
      >
        {initials(member.name)}
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content align="end" sideOffset={4} className="z-50 min-w-56 rounded-md border border-line bg-surface p-1 shadow-md">
          <div className="px-2 py-1.5">
            <div className="text-sm font-medium">{member.name}</div>
            <div className="text-xs text-muted">{member.email}</div>
          </div>
          <DropdownMenu.Separator className="my-1 h-px bg-line" />
          <DropdownMenu.Label className="px-2 py-1 text-xs text-muted">Appearance</DropdownMenu.Label>
          <DropdownMenu.RadioGroup
            value={appearance}
            onValueChange={(v) => {
              const a = v as Appearance;
              setAppearance(a);
              applyAppearance(a);
            }}
          >
            {(["system", "light", "dark"] as const).map((a) => (
              <DropdownMenu.RadioItem key={a} value={a} data-testid={`appearance-${a}`} className={`${item} flex items-center gap-2`}>
                <span className="w-3">{appearance === a ? "•" : ""}</span>
                {a === "system" ? "System" : a === "light" ? "Light" : "Dark"}
              </DropdownMenu.RadioItem>
            ))}
          </DropdownMenu.RadioGroup>
          <DropdownMenu.Separator className="my-1 h-px bg-line" />
          <DropdownMenu.Item className={item} onSelect={() => oidc.logout({ redirectTo: "home" })}>
            Sign out
          </DropdownMenu.Item>
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}
