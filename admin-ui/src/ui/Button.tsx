import { forwardRef, type ButtonHTMLAttributes } from "react";
import { cx } from "./cx";

type Variant = "primary" | "secondary" | "ghost" | "danger";

export const Button = forwardRef<HTMLButtonElement, ButtonHTMLAttributes<HTMLButtonElement> & { variant?: Variant; size?: "sm" | "md" }>(
  function Button({ variant = "secondary", size = "md", className, type = "button", ...rest }, ref) {
    return (
      <button
        ref={ref}
        type={type}
        className={cx(
          "inline-flex items-center justify-center gap-1.5 rounded-lg font-medium transition-colors disabled:cursor-not-allowed disabled:opacity-50",
          "focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent",
          size === "sm" ? "h-8 px-3 text-[13px]" : "h-9 px-3.5 text-[15px]",
          variant === "primary" && "bg-accent text-accent-ink hover:bg-accent-hover",
          variant === "secondary" && "border border-line bg-well text-ink hover:bg-subtle",
          variant === "ghost" && "text-ink hover:bg-subtle",
          variant === "danger" && "bg-danger text-white hover:opacity-90",
          className,
        )}
        {...rest}
      />
    );
  },
);
