import { useState } from "react";
import { Dialog as RadixDialog } from "radix-ui";
import { Button } from "./Button";
import { useToast } from "./Toast";

/** A secret as `prefix…last4`, never the whole value. */
export function MaskedSecret({ prefix, last4 }: { prefix: string; last4: string }) {
  return (
    <span className="inline-flex items-center rounded-md border border-line bg-well px-2 py-0.5 font-mono text-[13px]" data-testid="masked-secret">
      {prefix}…{last4}
    </span>
  );
}

/** Shows a newly created secret once, with a copy button and a "store it now" warning. */
export function SecretOnceDialog({
  open,
  onOpenChange,
  title,
  secret,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  secret: string;
}) {
  const toast = useToast();
  const [copied, setCopied] = useState(false);
  return (
    <RadixDialog.Root open={open} onOpenChange={onOpenChange}>
      <RadixDialog.Portal>
        <RadixDialog.Overlay className="fixed inset-0 z-40 bg-black/40" />
        <RadixDialog.Content className="fixed left-1/2 top-1/2 z-50 w-[30rem] max-w-[calc(100vw-2rem)] -translate-x-1/2 -translate-y-1/2 rounded-xl border border-line bg-surface p-6 shadow-2xl">
          <RadixDialog.Title className="text-lg font-semibold tracking-tight">{title}</RadixDialog.Title>
          <RadixDialog.Description className="mt-2 rounded-md border border-warning/40 bg-warning/10 p-2 text-sm text-warning">
            Store this in a secure place. It is shown only now: this server keeps a hash, not the value.
          </RadixDialog.Description>
          <div className="mt-4 flex items-center gap-2">
            <code className="min-w-0 flex-1 break-all rounded-md border border-line bg-subtle p-2 font-mono text-xs" data-testid="secret-value">
              {secret}
            </code>
            <Button
              onClick={() =>
                navigator.clipboard.writeText(secret).then(() => {
                  setCopied(true);
                  toast.show("Copied");
                })
              }
            >
              {copied ? "Copied" : "Copy"}
            </Button>
          </div>
          <div className="mt-5 flex justify-end">
            <RadixDialog.Close asChild>
              <Button variant="primary">Done</Button>
            </RadixDialog.Close>
          </div>
        </RadixDialog.Content>
      </RadixDialog.Portal>
    </RadixDialog.Root>
  );
}
