import { useEffect, useState } from "react";
import { Dialog as RadixDialog } from "radix-ui";
import { ArrowDown, ArrowUp, GripVertical } from "lucide-react";
import { Button } from "../../../ui";

/**
 * Edit priority: drag roles (or use the arrows) to order them from highest to lowest. When a member
 * has several roles from different groups, the highest wins.
 */
export function PriorityDialog({
  open,
  onOpenChange,
  roles,
  onSave,
}: {
  open: boolean;
  onOpenChange: (o: boolean) => void;
  roles: Array<{ slug: string; name: string }>;
  onSave: (slugs: string[]) => Promise<unknown>;
}) {
  const [order, setOrder] = useState(roles);
  const [dragging, setDragging] = useState<number | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    if (open) {
      setOrder(roles);
      setError(null);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);
  const move = (from: number, to: number) => {
    if (to < 0 || to >= order.length || from === to) return;
    const next = [...order];
    const [x] = next.splice(from, 1);
    next.splice(to, 0, x!);
    setOrder(next);
  };
  const dirty = order.map((r) => r.slug).join() !== roles.map((r) => r.slug).join();
  return (
    <RadixDialog.Root open={open} onOpenChange={onOpenChange}>
      <RadixDialog.Portal>
        <RadixDialog.Overlay className="fixed inset-0 z-40 bg-black/40" />
        <RadixDialog.Content className="fixed left-1/2 top-1/2 z-50 w-[28rem] max-w-[calc(100vw-2rem)] -translate-x-1/2 -translate-y-1/2 rounded-xl border border-line bg-surface p-5 shadow-2xl">
          <RadixDialog.Title className="text-base font-semibold">Edit priority</RadixDialog.Title>
          <RadixDialog.Description className="mt-1 text-sm text-muted">
            When an organization member has different roles provisioned from different groups, the role with a higher priority will be used. Drag
            roles to change the priority, from highest to lowest.
          </RadixDialog.Description>
          <ol className="mt-4 max-h-80 space-y-1 overflow-y-auto" data-testid="priority-list">
            {order.map((r, i) => (
              <li
                key={r.slug}
                draggable
                onDragStart={() => setDragging(i)}
                onDragOver={(e) => e.preventDefault()}
                onDrop={() => {
                  if (dragging !== null) move(dragging, i);
                  setDragging(null);
                }}
                data-testid="priority-item"
                className="flex items-center gap-2 rounded-md border border-line bg-well px-2 py-1.5 text-sm"
              >
                <GripVertical size={14} className="cursor-grab text-muted" aria-hidden />
                <span className="w-5 text-xs text-muted">{i + 1}</span>
                <span className="flex-1 font-medium">{r.name}</span>
                <span className="font-mono text-xs text-muted">{r.slug}</span>
                <button type="button" aria-label={`Move ${r.name} up`} onClick={() => move(i, i - 1)} className="rounded p-0.5 text-muted hover:text-ink">
                  <ArrowUp size={14} />
                </button>
                <button type="button" aria-label={`Move ${r.name} down`} onClick={() => move(i, i + 1)} className="rounded p-0.5 text-muted hover:text-ink">
                  <ArrowDown size={14} />
                </button>
              </li>
            ))}
          </ol>
          {error && (
            <p role="alert" className="mt-3 text-sm text-danger">
              {error}
            </p>
          )}
          <div className="mt-5 flex justify-end gap-2">
            <RadixDialog.Close asChild>
              <Button>Cancel</Button>
            </RadixDialog.Close>
            <Button
              variant="primary"
              disabled={!dirty || busy}
              onClick={async () => {
                setBusy(true);
                try {
                  await onSave(order.map((r) => r.slug));
                  onOpenChange(false);
                } catch (e) {
                  setError(e instanceof Error ? e.message : String(e));
                } finally {
                  setBusy(false);
                }
              }}
            >
              Save changes
            </Button>
          </div>
        </RadixDialog.Content>
      </RadixDialog.Portal>
    </RadixDialog.Root>
  );
}
