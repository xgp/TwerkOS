import { useState } from "react";
import { useToast } from "./Toast";

/** An ID in a chip; a click copies it. */
export function CopyChip({ value, label }: { value: string; label?: string }) {
  const toast = useToast();
  const [copied, setCopied] = useState(false);
  return (
    <button
      type="button"
      title="Copy"
      data-testid="copy-chip"
      onClick={async () => {
        try {
          await navigator.clipboard.writeText(value);
          setCopied(true);
          toast.show(`${label ?? "Value"} copied`);
          setTimeout(() => setCopied(false), 1200);
        } catch {
          toast.show("Could not copy", "danger");
        }
      }}
      className="inline-flex max-w-full items-center gap-1 rounded-md border border-line bg-subtle px-1.5 py-0.5 font-mono text-xs text-muted hover:text-ink"
    >
      <span className="truncate">{value}</span>
      <span aria-hidden>{copied ? "✓" : "⧉"}</span>
    </button>
  );
}
