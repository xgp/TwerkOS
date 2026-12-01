// Copied from Auth.it (auth.it/libs/branding-theme/src/lib/input/password.tsx); see ../README.md.
import { useState } from "react";
import Input from "./input";
import cs from "classnames";

interface ButtonAriaLabel {
  show: string;
  hide: string;
}

interface PasswordProps extends React.InputHTMLAttributes<HTMLInputElement> {
  buttonAriaLabel?: ButtonAriaLabel;
}

export function Password({
  buttonAriaLabel = {
    show: "Show password",
    hide: "Hide password",
  },
  ...props
}: PasswordProps) {
  const [revealPassword, setRevealPassword] = useState(false);
  const inputType = revealPassword ? "text" : "password";

  return (
    <div className="grid grid-cols-1">
      <Input
        className="col-start-1 row-start-1 pl-3 pr-10 sm:pr-9"
        {...props}
        type={inputType}
      />
      <button
        type="button"
        aria-label={
          revealPassword ? buttonAriaLabel.hide : buttonAriaLabel.show
        }
        className={cs(
          "z-10 col-start-1 row-start-1 mr-3 size-6 self-center justify-self-end sm:size-5",
          {
            "icon-[mdi--eye]": !revealPassword,
            "icon-[mdi--eye-off]": revealPassword,
          }
        )}
        css={{
          "&:hover": {
            backgroundColor: "var(--authit-button-hover-background)",
          },
          "&:focus": {
            color: "var(--authit-button-hover-background)",
            outline: "1px solid var(--authit-links-color)",
          },
        }}
        onClick={() => setRevealPassword(!revealPassword)}
      ></button>
    </div>
  );
}

export default Password;
