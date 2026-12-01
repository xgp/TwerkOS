import { useEffect, useMemo, useState, type ReactNode } from "react";
import { Dialog as RadixDialog } from "radix-ui";
import { Button } from "./Button";

/** Field name → message, as the dashboard API's 422 `errors[]` gives them. */
export type FieldErrors = Record<string, string>;

/** Thrown by a dialog's save to show messages under fields (and an optional general one). */
export class FormError extends Error {
  constructor(
    message: string,
    readonly fields: FieldErrors = {},
  ) {
    super(message);
  }
}

/**
 * A form dialog. "Save changes" stays disabled until the draft differs from the initial value; Cancel
 * or Escape discards; a {@link FormError} from `onSave` shows field messages under the fields.
 */
export function FormDialog<T>({
  open,
  onOpenChange,
  title,
  description,
  initial,
  onSave,
  saveLabel = "Save changes",
  wide = false,
  alwaysSavable = false,
  children,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  description?: ReactNode;
  initial: T;
  onSave: (value: T) => Promise<unknown>;
  saveLabel?: string;
  /** A wider dialog, for forms with lists. */
  wide?: boolean;
  /** Creation dialogs whose defaults are already valid may save unchanged. */
  alwaysSavable?: boolean;
  children: (draft: T, set: (next: T) => void, errors: FieldErrors) => ReactNode;
}) {
  const [draft, setDraft] = useState<T>(initial);
  const [errors, setErrors] = useState<FieldErrors>({});
  const [general, setGeneral] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  useEffect(() => {
    if (open) {
      setDraft(initial);
      setErrors({});
      setGeneral(null);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);
  const changed = useMemo(() => JSON.stringify(draft) !== JSON.stringify(initial), [draft, initial]);
  const dirty = changed || alwaysSavable;

  async function save() {
    setSaving(true);
    setErrors({});
    setGeneral(null);
    try {
      await onSave(draft);
      onOpenChange(false);
    } catch (e) {
      if (e instanceof FormError) {
        setErrors(e.fields);
        if (Object.keys(e.fields).length === 0) setGeneral(e.message);
      } else setGeneral(e instanceof Error ? e.message : String(e));
    } finally {
      setSaving(false);
    }
  }

  return (
    <RadixDialog.Root open={open} onOpenChange={onOpenChange}>
      <RadixDialog.Portal>
        <RadixDialog.Overlay className="fixed inset-0 z-40 bg-black/40" />
        <RadixDialog.Content className={`fixed left-1/2 top-1/2 z-50 ${wide ? "w-[34rem]" : "w-[28rem]"} max-h-[calc(100vh-4rem)] max-w-[calc(100vw-2rem)] -translate-x-1/2 -translate-y-1/2 overflow-y-auto rounded-xl border border-line bg-surface p-5 shadow-2xl`}>
          <RadixDialog.Title className="text-base font-semibold">{title}</RadixDialog.Title>
          {description ? (
            <RadixDialog.Description className="mt-1 text-sm text-muted">{description}</RadixDialog.Description>
          ) : (
            <RadixDialog.Description className="sr-only">{title}</RadixDialog.Description>
          )}
          <form
            className="mt-4 space-y-4"
            onSubmit={(e) => {
              e.preventDefault();
              if (dirty && !saving) void save();
            }}
          >
            {children(draft, setDraft, errors)}
            {general && (
              <p role="alert" className="text-sm text-danger">
                {general}
              </p>
            )}
            <div className="flex justify-end gap-2 pt-2">
              <RadixDialog.Close asChild>
                <Button>Cancel</Button>
              </RadixDialog.Close>
              <Button type="submit" variant="primary" disabled={!dirty || saving}>
                {saving ? "Saving…" : saveLabel}
              </Button>
            </div>
          </form>
        </RadixDialog.Content>
      </RadixDialog.Portal>
    </RadixDialog.Root>
  );
}
