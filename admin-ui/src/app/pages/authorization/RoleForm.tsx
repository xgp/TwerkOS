import { useState } from "react";
import { Checkbox, TextField, type FieldErrors } from "../../../ui";

export type RoleDraft = { name: string; slug: string; description: string; permissions: string[]; more?: boolean };

/** A slug from a name: lower case, hyphens between words. */
export function slugify(name: string): string {
  return name
    .toLowerCase()
    .normalize("NFKD")
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "");
}

/**
 * The role fields of Create role and Edit role: name, a slug generated from it (fixed once created,
 * with an optional fixed prefix), description, and a searchable permission list.
 */
export function RoleFields({
  draft,
  set,
  errors,
  permissions,
  editing,
  prefix = "",
  showMore,
}: {
  draft: RoleDraft;
  set: (d: RoleDraft) => void;
  errors: FieldErrors;
  permissions: Array<{ slug: string; name: string }>;
  editing: boolean;
  prefix?: string;
  showMore?: boolean;
}) {
  const [q, setQ] = useState("");
  const [slugTouched, setSlugTouched] = useState(false);
  const shown = permissions.filter((p) => !q || p.slug.includes(q.toLowerCase()) || p.name.toLowerCase().includes(q.toLowerCase()));
  return (
    <>
      <TextField
        label="Name"
        value={draft.name}
        onChange={(e) => set({ ...draft, name: e.target.value, slug: editing || slugTouched ? draft.slug : prefix + slugify(e.target.value) })}
        error={errors.name}
        autoFocus
      />
      <TextField
        label="Slug"
        value={draft.slug}
        disabled={editing}
        onChange={(e) => {
          setSlugTouched(true);
          const v = e.target.value;
          set({ ...draft, slug: prefix && !v.startsWith(prefix) ? prefix + v.replace(/^o?r?g?-?/, "") : v });
        }}
        error={errors.slug}
        hint={editing ? "The slug cannot be changed." : prefix ? `Starts with ${prefix}; cannot be changed later.` : "Cannot be changed later."}
      />
      <TextField label="Description" value={draft.description} onChange={(e) => set({ ...draft, description: e.target.value })} error={errors.description} />
      <div className="space-y-1.5">
        <span className="block text-sm font-medium">Permissions</span>
        <input
          type="search"
          aria-label="Search permissions"
          placeholder="Search permissions"
          value={q}
          onChange={(e) => setQ(e.target.value)}
          className="h-8 w-full rounded-md border border-line bg-well px-2.5 text-sm outline-none focus:border-accent"
        />
        <div className="max-h-44 space-y-1.5 overflow-y-auto rounded-md border border-line p-2" data-testid="permission-options">
          {shown.length === 0 && <p className="text-xs text-muted">No permissions. Create them on the Permissions page.</p>}
          {shown.map((p) => (
            <Checkbox
              key={p.slug}
              label={<span className="font-mono text-xs">{p.slug}</span>}
              description={p.name}
              checked={draft.permissions.includes(p.slug)}
              onChange={(on) => set({ ...draft, permissions: on ? [...draft.permissions, p.slug] : draft.permissions.filter((x) => x !== p.slug) })}
            />
          ))}
        </div>
        {errors.permissions && <p className="text-xs text-danger">{errors.permissions}</p>}
      </div>
      {showMore && <Checkbox label="Create more" checked={!!draft.more} onChange={(v) => set({ ...draft, more: v })} />}
    </>
  );
}
