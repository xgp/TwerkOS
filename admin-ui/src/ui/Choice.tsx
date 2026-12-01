import { useId, type ReactNode, type SelectHTMLAttributes } from "react";
import { cx } from "./cx";

/** A labelled checkbox with an optional description under the label. */
export function Checkbox({
  label,
  description,
  checked,
  onChange,
  disabled,
  title,
  testId,
}: {
  label: ReactNode;
  description?: ReactNode;
  checked: boolean;
  onChange: (checked: boolean) => void;
  disabled?: boolean;
  title?: string;
  testId?: string;
}) {
  const id = useId();
  return (
    <div className={cx("flex items-start gap-2.5", disabled && "opacity-60")} title={title}>
      <input
        id={id}
        type="checkbox"
        data-testid={testId}
        className="mt-0.5 h-4 w-4 shrink-0 accent-accent"
        checked={checked}
        disabled={disabled}
        onChange={(e) => onChange(e.target.checked)}
      />
      <label htmlFor={id} className="text-sm">
        <span className="font-medium">{label}</span>
        {description && <span className="mt-0.5 block text-[13px] text-muted">{description}</span>}
      </label>
    </div>
  );
}

/** A labelled native select, styled like the text fields. */
export function SelectField({
  label,
  hint,
  error,
  options,
  className,
  ...select
}: SelectHTMLAttributes<HTMLSelectElement> & {
  label: ReactNode;
  hint?: ReactNode;
  error?: string;
  options: Array<{ value: string; label: string }>;
}) {
  const id = useId();
  return (
    <div className={cx("space-y-1", className)}>
      <label htmlFor={id} className="block text-sm font-medium">
        {label}
      </label>
      <select
        id={id}
        aria-invalid={!!error}
        className={cx(
          "h-8 w-full rounded-md border bg-well px-2 text-sm outline-none focus:border-accent focus:ring-2 focus:ring-accent/25",
          error ? "border-danger" : "border-line",
        )}
        {...select}
      >
        {options.map((o) => (
          <option key={o.value} value={o.value}>
            {o.label}
          </option>
        ))}
      </select>
      {error ? <p className="text-xs text-danger">{error}</p> : hint ? <p className="text-xs text-muted">{hint}</p> : null}
    </div>
  );
}

/** A section heading inside a dialog. */
export function FieldGroup({ title, children }: { title: ReactNode; children: ReactNode }) {
  return (
    <fieldset className="space-y-2.5">
      <legend className="mb-1 text-[13px] font-semibold text-muted">{title}</legend>
      {children}
    </fieldset>
  );
}
