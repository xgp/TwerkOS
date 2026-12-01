// Copied from Auth.it (auth.it/libs/branding-theme/src/lib/label/label-help-text.tsx); see ../README.md.
import cs from "classnames";

export function LabelHelpText({
  children,
  className,
  ...props
}: React.LabelHTMLAttributes<HTMLDivElement> & {
  children: React.ReactNode;
}) {
  return (
    <div className={cs("block text-sm/6 opacity-80", className)} {...props}>
      {children}
    </div>
  );
}

export default LabelHelpText;
