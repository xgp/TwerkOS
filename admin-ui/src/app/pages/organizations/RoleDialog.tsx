import { FormDialog } from "../../../ui";
import type { Schemas } from "../../api";

/**
 * Edit membership role (dashboard spec §4.7): radio buttons, or checkboxes when the environment
 * allows several roles per membership; at least one role.
 */
export function RoleDialog({
  open,
  onOpenChange,
  roles,
  multiple,
  current,
  description,
  onSave,
}: {
  open: boolean;
  onOpenChange: (o: boolean) => void;
  roles: Array<Schemas["RoleChoice"]>;
  multiple: boolean;
  current: string[];
  description?: string;
  onSave: (slugs: string[]) => Promise<void>;
}) {
  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title="Edit membership role"
      description={description ?? (multiple ? "Choose one or more roles." : "Choose a role.")}
      initial={{ slugs: current }}
      onSave={async (v) => {
        if (v.slugs.length === 0) throw new Error("Choose at least one role");
        await onSave(v.slugs);
      }}
    >
      {(d, set) => (
        <div className="max-h-72 space-y-1 overflow-y-auto" role={multiple ? "group" : "radiogroup"}>
          {roles.map((r) => (
            <label key={r.slug} className="flex cursor-pointer items-start gap-2.5 rounded-md px-2 py-1.5 hover:bg-subtle">
              <input
                type={multiple ? "checkbox" : "radio"}
                name="role"
                className="mt-0.5 accent-accent"
                checked={d.slugs.includes(r.slug)}
                onChange={(e) =>
                  set({ slugs: multiple ? (e.target.checked ? [...d.slugs, r.slug] : d.slugs.filter((s) => s !== r.slug)) : [r.slug] })
                }
              />
              <span className="text-sm">
                <span className="font-medium">{r.name}</span>
                {r.default && <span className="ml-1.5 text-xs text-muted">(default)</span>}
                <span className="ml-2 font-mono text-xs text-muted">{r.slug}</span>
                {r.description && <span className="block text-xs text-muted">{r.description}</span>}
              </span>
            </label>
          ))}
        </div>
      )}
    </FormDialog>
  );
}
