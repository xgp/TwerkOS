// Copied from Auth.it (auth.it/libs/branding-theme/src/lib/containers/bottom-action-container.tsx); see ../README.md.
import { HTMLAttributes, ReactNode } from "react";
import cs from "classnames";

export function BottomActionContainer({
  children,
  className,
  ...props
}: {
  children: ReactNode;
  className?: string;
} & HTMLAttributes<HTMLDivElement>) {
  return (
    <div
      className={cs(
        "mt-4 border-t border-gray-200 pt-4 text-center",
        className
      )}
      {...props}
    >
      {children}
    </div>
  );
}

export default BottomActionContainer;
