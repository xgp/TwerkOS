// Copied from Auth.it (auth.it/libs/branding-theme/src/lib/text/text.tsx); see ../README.md.
import type { ComponentPropsWithoutRef } from "react";
import cs from "classnames";

type TextProps = ComponentPropsWithoutRef<"div">;

export function Text({ children, className, ...props }: TextProps) {
  return (
    <div className={cs("text-sm/6", className)} {...props}>
      {children}
    </div>
  );
}

export default Text;
