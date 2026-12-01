// Copied from Auth.it (auth.it/libs/branding-theme/src/lib/input/radio.tsx); see ../README.md.
import { ReactElement } from "react";
import cs from "classnames";

export function Radio({
  label,
  name,
  id,
  className,
  ...props
}: {
  id: string;
  label: string | ReactElement;
  name: string;
} & React.InputHTMLAttributes<HTMLInputElement>) {
  return (
    <div className="flex gap-3">
      <div className="flex h-6 shrink-0 items-center">
        <div className="group grid size-4 grid-cols-1">
          <input
            id={id}
            name={name}
            type="radio"
            aria-describedby={`${name}-description`}
            className={cs(
              "relative size-4 appearance-none rounded-full border before:absolute before:inset-1 before:rounded-full focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 forced-colors:appearance-auto forced-colors:before:hidden [&:not(:checked)]:before:hidden",
              className,
              "before:bg-white"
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

              "&:before": {
                content: '""',
                backgroundColor: "var(--authit-button-text)",
              },

              // '&:indeterminate, &:checked:indeterminate': {
              //   borderColor: 'var(--authit-button-background)',
              //   backgroundColor: 'var(--authit-button-background)',
              //   outlineColor: 'var(--authit-button-background)',
              // },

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
        </div>
      </div>
      <div className="text-sm/6">
        <label htmlFor={id} className="font-medium">
          {label}
        </label>
      </div>
    </div>
  );
}

export default Radio;
