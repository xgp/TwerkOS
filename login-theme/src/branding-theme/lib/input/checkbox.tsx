// Copied from Auth.it (auth.it/libs/branding-theme/src/lib/input/checkbox.tsx); see ../README.md.
import { ReactElement } from "react";
import cs from "classnames";

export function Checkbox({
  label,
  name,
  className,
  ...props
}: {
  label: string | ReactElement;
  name: string;
} & React.InputHTMLAttributes<HTMLInputElement>) {
  return (
    <div className="flex gap-3">
      <div className="flex h-6 shrink-0 items-center">
        <div className="group grid size-4 grid-cols-1">
          <input
            defaultChecked
            id={name}
            name={name}
            type="checkbox"
            aria-describedby={`${name}-description`}
            className={cs(
              "col-start-1 row-start-1 appearance-none rounded forced-colors:appearance-auto",
              className
            )}
            css={{
              border: "1px solid var(--authit-button-background)",
              backgroundColor: "var(--authit-button-text)",
              outlineColor: "var(--authit-button-background) !important",

              "[type=checkbox]:checked, &:checked, &:checked:hover, &:checked:focus":
                {
                  borderColor: "var(--authit-button-background)",
                  backgroundColor: "var(--authit-button-background)",
                  outlineColor: "var(--authit-button-background)",
                },

              "&:indeterminate, &:checked:indeterminate": {
                borderColor: "var(--authit-button-background)",
                backgroundColor: "var(--authit-button-background)",
                outlineColor: "var(--authit-button-background)",
              },

              "&:focus, &:focusVisible, &:checked:focusVisible": {
                outline: "2px solid var(--authit-button-background)",
                outlineOffset: "2px",
              },
              "&:[type=checkbox]:focus, &:[type=checkbox]": {
                outlineColor: "var(--authit-button-background)",
              },

              "&:disabled": {
                opacity: 0.5,
              },
            }}
            {...props}
          />
          <svg
            fill="none"
            viewBox="0 0 14 14"
            className="pointer-events-none col-start-1 row-start-1 size-3.5 self-center justify-self-center group-has-[:disabled]:stroke-gray-950/25"
            css={{
              stroke: "var(--authit-button-text)",
            }}
          >
            <path
              d="M3 8L6 11L11 3.5"
              strokeWidth={2}
              strokeLinecap="round"
              strokeLinejoin="round"
              className="opacity-0 group-has-[:checked]:opacity-100"
            />
            <path
              d="M3 7H11"
              strokeWidth={2}
              strokeLinecap="round"
              strokeLinejoin="round"
              className="opacity-0 group-has-[:indeterminate]:opacity-100"
            />
          </svg>
        </div>
      </div>
      <div className="text-sm/6">
        <label htmlFor={name} className="font-medium">
          {label}
        </label>
      </div>
    </div>
  );
}

export default Checkbox;
