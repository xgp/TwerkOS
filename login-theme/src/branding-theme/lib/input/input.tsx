// Copied from Auth.it (auth.it/libs/branding-theme/src/lib/input/input.tsx); see ../README.md.
import cs from "classnames";

export function Input({
  className,
  isInvalid,
  ...props
}: { isInvalid?: boolean } & React.InputHTMLAttributes<HTMLInputElement>) {
  return (
    <input
      data-element="text-field"
      className={cs(
        "w-full block px-3.5 py-3 text-base bg-white/20 sm:text-sm disabled:cursor-not-allowed disabled:opacity-50",
        { "invalid:border-red-500 invalid:outline-red-500": isInvalid },
        className
      )}
      css={{
        color: "var(--authit-text-color)",
        borderRadius: "var(--authit-border-radius)",
        outlineColor: "var(--authit-outline-color)",
        outlineStyle: "solid",
        outlineOffset: "-1px",
        "::placeholder": {
          color: "var(--authit-text-color)",
          opacity: 0.6,
        },
        ":focus": {
          outlineOffset: "-1px",
          outline: "2px solid var(--authit-links-color)",
        },
        '[aria-invalid="true"]': {
          border: "red",
          outline: "2px solid red",
        },
      }}
      {...props}
    />
  );
}

export default Input;
