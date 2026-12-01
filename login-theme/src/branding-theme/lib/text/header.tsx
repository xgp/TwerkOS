// Copied from Auth.it (auth.it/libs/branding-theme/src/lib/text/header.tsx); see ../README.md.
import { HTMLAttributes, ReactNode } from "react";
import cs from "classnames";

export function Header({
  children,
  className,
  ...props
}: { children: ReactNode } & HTMLAttributes<HTMLDivElement>) {
  return (
    <h1
      className={cs("text-3xl", className)}
      css={{
        fontFamily: "var(--authit-title-font)",
      }}
      {...props}
    >
      {children}
    </h1>
  );
}

export default Header;
