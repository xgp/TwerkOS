import { useEffect, useState, type ReactNode } from "react";
import { AlertDialog } from "radix-ui";
import { Button } from "./Button";

/**
 * Confirms an action. With `phrase` (e.g. "DELETE ORGANIZATION"), the red button stays disabled until
 * the phrase is typed exactly; without it, a plain confirmation ("Deactivate", "Revoke").
 */
export function ConfirmDialog({
  open,
  onOpenChange,
  title,
  consequence,
  confirmLabel,
  phrase,
  destructive = true,
  onConfirm,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  consequence: ReactNode;
  confirmLabel: string;
  phrase?: string;
  destructive?: boolean;
  onConfirm: () => Promise<void> | void;
}) {
  const [typed, setTyped] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    if (open) {
      setTyped("");
      setError(null);
    }
  }, [open]);
  const ready = !phrase || typed === phrase;
  return (
    <AlertDialog.Root open={open} onOpenChange={onOpenChange}>
      <AlertDialog.Portal>
        <AlertDialog.Overlay className="fixed inset-0 z-40 bg-black/40" />
        <AlertDialog.Content className="fixed left-1/2 top-1/2 z-50 w-[28rem] max-w-[calc(100vw-2rem)] -translate-x-1/2 -translate-y-1/2 rounded-xl border border-line bg-surface p-6 shadow-2xl">
          <AlertDialog.Title className="text-lg font-semibold tracking-tight">{title}</AlertDialog.Title>
          <AlertDialog.Description className="mt-2 text-[15px] text-muted">{consequence}</AlertDialog.Description>
          {phrase && (
            <label className="mt-4 block space-y-1.5 text-[15px]">
              <span>
                Type <span className="font-mono font-semibold">{phrase}</span> to confirm.
              </span>
              <input
                autoFocus
                data-testid="confirm-phrase"
                value={typed}
                onChange={(e) => setTyped(e.target.value)}
                className="h-9 w-full rounded-lg border border-line bg-well px-3 font-mono text-[15px] outline-none focus:border-accent"
              />
            </label>
          )}
          {error && (
            <p role="alert" className="mt-3 text-sm text-danger">
              {error}
            </p>
          )}
          <div className="mt-5 flex justify-end gap-2">
            <AlertDialog.Cancel asChild>
              <Button>Cancel</Button>
            </AlertDialog.Cancel>
            <Button
              variant={destructive ? "danger" : "primary"}
              disabled={!ready || busy}
              onClick={async () => {
                setBusy(true);
                setError(null);
                try {
                  await onConfirm();
                  onOpenChange(false);
                } catch (e) {
                  setError(e instanceof Error ? e.message : String(e));
                } finally {
                  setBusy(false);
                }
              }}
            >
              {confirmLabel}
            </Button>
          </div>
        </AlertDialog.Content>
      </AlertDialog.Portal>
    </AlertDialog.Root>
  );
}
