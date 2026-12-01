// Copied from Auth.it (auth.it/libs/branding-theme/src/lib/link/link.tsx); see ../README.md.
import cs from "classnames";
import { css } from "@emotion/react";

export function Link({
  children,
  className,
  ...props
}: React.AnchorHTMLAttributes<HTMLAnchorElement>) {
  return (
    <a
      className={cs(className, "text-sm font-medium")}
      css={{
        color: "var(--authit-links-color)",
      }}
      {...props}
    >
      {children}
    </a>
  );
}

export default Link;
