// Copied from Auth.it (auth.it/libs/branding-theme/src/lib/label/error.tsx); see ../README.md.
import { HTMLAttributes, ReactNode } from "react";
import cs from "classnames";

export function Error({
  children,
  className,
  ...props
}: { children?: ReactNode } & HTMLAttributes<HTMLDivElement>) {
  return (
    <div className={cs("text-sm/6 text-red-500", className)} {...props}>
      {children}
    </div>
  );
}

export default Error;
