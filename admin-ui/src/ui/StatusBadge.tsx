import type { ReactNode } from "react";
import { cx } from "./cx";

export type Tone = "success" | "neutral" | "warning" | "danger";

/** Green "Enabled", grey "Disabled", amber warnings, red errors. */
export function StatusBadge({ tone = "neutral", children }: { tone?: Tone; children: ReactNode }) {
  return (
    <span
      className={cx(
        "inline-flex items-center gap-1.5 rounded-full px-2 py-0.5 text-[13px] font-medium",
        tone === "success" && "bg-success/10 text-success",
        tone === "neutral" && "bg-subtle text-muted",
        tone === "warning" && "bg-warning/10 text-warning",
        tone === "danger" && "bg-danger/10 text-danger",
      )}
    >
      <span aria-hidden className="h-1.5 w-1.5 rounded-full bg-current" />
      {children}
    </span>
  );
}
