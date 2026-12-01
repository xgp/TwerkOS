import { useState } from "react";
import { DropdownMenu } from "radix-ui";
import { useApp } from "../context";
import { applyAppearance, getAppearance, type Appearance } from "../../ui/theme";
import { LogOut, Monitor, Moon, Sun } from "lucide-react";
import { initials } from "../../ui";

export function AccountMenu() {
  const { member, oidc } = useApp();
  const [appearance, setAppearance] = useState<Appearance>(getAppearance());
  const item = "flex items-center gap-3 rounded-md px-2.5 py-2 text-[15px] outline-none data-[highlighted]:bg-subtle";
  return (
    <DropdownMenu.Root>
      <DropdownMenu.Trigger
        data-testid="account-menu"
        aria-label={`Account of ${member.email}`}
        className="flex h-8 w-8 items-center justify-center rounded-full bg-accent text-[13px] font-semibold text-accent-ink"
      >
        {initials(member.name)}
      </DropdownMenu.Trigger>
      <DropdownMenu.Portal>
        <DropdownMenu.Content align="end" sideOffset={4} className="z-50 w-64 rounded-xl border border-line bg-surface p-1.5 shadow-xl">
          <div className="px-2 py-1.5">
            <div className="text-[15px] font-semibold">{member.name}</div>
            <div className="text-[13px] text-muted">{member.email}</div>
          </div>
          <DropdownMenu.Separator className="my-1 h-px bg-line" />
          <DropdownMenu.Label className="px-2.5 py-1 text-[13px] text-muted">Appearance</DropdownMenu.Label>
          <DropdownMenu.RadioGroup
            value={appearance}
            onValueChange={(v) => {
              const a = v as Appearance;
              setAppearance(a);
              applyAppearance(a);
            }}
          >
            {(["system", "light", "dark"] as const).map((a) => (
              <DropdownMenu.RadioItem key={a} value={a} data-testid={`appearance-${a}`} className={`${item} ${appearance === a ? "font-medium" : ""}`}>
                {a === "system" ? <Monitor size={17} strokeWidth={1.6} /> : a === "light" ? <Sun size={17} strokeWidth={1.6} /> : <Moon size={17} strokeWidth={1.6} />}
                {a === "system" ? "System" : a === "light" ? "Light" : "Dark"}
                {appearance === a && <span className="ml-auto text-accent">●</span>}
              </DropdownMenu.RadioItem>
            ))}
          </DropdownMenu.RadioGroup>
          <DropdownMenu.Separator className="my-1 h-px bg-line" />
          <DropdownMenu.Item className={item} onSelect={() => oidc.logout({ redirectTo: "home" })}>
            <LogOut size={17} strokeWidth={1.6} /> Sign out
          </DropdownMenu.Item>
        </DropdownMenu.Content>
      </DropdownMenu.Portal>
    </DropdownMenu.Root>
  );
}
