import { useId, type InputHTMLAttributes, type ReactNode } from "react";
import { cx } from "./cx";

/** A labelled text input with an optional hint and a field-level error under it. */
export function TextField({
  label,
  hint,
  error,
  className,
  ...input
}: InputHTMLAttributes<HTMLInputElement> & { label: ReactNode; hint?: ReactNode; error?: string | undefined }) {
  const id = useId();
  return (
    <div className={cx("space-y-1", className)}>
      <label htmlFor={id} className="block text-[15px] font-medium">
        {label}
      </label>
      <input
        id={id}
        aria-invalid={!!error}
        aria-describedby={error ? `${id}-error` : hint ? `${id}-hint` : undefined}
        className={cx(
          "h-9 w-full rounded-lg border bg-well px-3 text-[15px] outline-none focus:border-accent focus:ring-2 focus:ring-accent/25",
          error ? "border-danger" : "border-line",
        )}
        {...input}
      />
      {error ? (
        <p id={`${id}-error`} className="text-[13px] text-danger">
          {error}
        </p>
      ) : hint ? (
        <p id={`${id}-hint`} className="text-[13px] text-muted">
          {hint}
        </p>
      ) : null}
    </div>
  );
}
