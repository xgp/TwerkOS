// Copied from Auth.it (auth.it/libs/branding-theme/src/lib/button/button.tsx); see ../README.md.
import { ReactNode } from "react";
import cs from "classnames";

export function Button({
  label,
  icon,
  className,
  variant = "primary",
  ...props
}: React.ButtonHTMLAttributes<HTMLButtonElement> & {
  label?: string | ReactNode;
  icon?: string;
  variant?: "primary" | "link" | "outline";
}) {
  let cssColors: Record<string, string | Record<string, string>> = {
    backgroundColor: "var(--authit-button-background)",
    borderColor: "var(--authit-button-background)",
    color: "var(--authit-button-text)",
    borderRadius: "var(--authit-border-radius)",
    "&:hover": {
      backgroundColor: "var(--authit-button-hover-background)",
    },
    "&:focus": {
      backgroundColor: "var(--authit-button-hover-background)",
      outline: "1px solid var(--authit-links-color)",
    },
  };

  if (variant === "link") {
    cssColors = {
      backgroundColor: "transparent",
      borderColor: "transparent",
      color: "var(--authit-links-color)",
      borderRadius: "var(--authit-border-radius)",
      "&:focus": {
        outline: "1px solid var(--authit-links-color)",
      },
    };
  }

  if (variant === "outline") {
    cssColors = {
      backgroundColor: "transparent",
      borderColor: "var(--authit-button-background)",
      color: "var(--authit-button-background)",
      borderRadius: "var(--authit-border-radius)",
      "&:hover": {
        borderColor: "var(--authit-button-hover-background)",
        outline: "1px solid var(--authit-button-hover-background)",
      },
      "&:focus": {
        outline: "1px solid var(--authit-button-hover-background)",
      },
    };
  }

  return (
    <button
      className={cs(
        className,
        "px-4 text-sm font-medium",
        "box-border flex flex-nowrap items-center justify-center gap-2 whitespace-nowrap border",
        "disabled:cursor-not-allowed disabled:opacity-45",
        {
          "py-2": icon && !label,
          "py-2.5": label,
        }
      )}
      css={cssColors}
      type="button"
      data-element={variant === "primary" ? "primary-button" : "secondary-button"}
      {...props}
    >
      {label && <span>{label}</span>}
      {icon && <i className={cs(icon, "h-6 w-6")} />}
    </button>
  );
}

export default Button;
