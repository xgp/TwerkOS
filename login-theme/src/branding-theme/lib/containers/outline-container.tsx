// Copied from Auth.it (auth.it/libs/branding-theme/src/lib/containers/outline-container.tsx); see ../README.md.
import { HTMLAttributes } from "react";
import cs from "classnames";

export function OutlineContainer({
  children,
  className,
  ...props
}: HTMLAttributes<HTMLDivElement>) {
  return (
    <div
      className={cs(`border-2 px-4 py-5 shadow-sm ${className}`)}
      css={{
        borderColor: "var(--authit-outline-color)",
        borderRadius: "var(--authit-border-radius)",
      }}
      {...props}
    >
      {children}
    </div>
  );
}

export default OutlineContainer;
