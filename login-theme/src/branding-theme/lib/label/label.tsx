// Copied from Auth.it (auth.it/libs/branding-theme/src/lib/label/label.tsx); see ../README.md.
import cs from "classnames";

export function Label({
  children,
  className,
  isError,
  ...props
}: React.LabelHTMLAttributes<HTMLLabelElement> & {
  children: React.ReactNode;
  isError?: boolean;
}) {
  return (
    <label
      data-element="label"
      className={cs("block text-sm/6 font-semibold", className)}
      {...props}
    >
      {children}
    </label>
  );
}

export default Label;
