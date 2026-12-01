// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/pages/LoginUpdatePassword.tsx); see ../README.md.
import { Button, Checkbox, Error, Label, Password } from "branding-theme";
import { kcSanitize } from "keycloakify/lib/kcSanitize";
import { getKcClsx, type KcClsx } from "keycloakify/login/lib/kcClsx";
import type { PageProps } from "keycloakify/login/pages/PageProps";
import { clsx } from "keycloakify/tools/clsx";
import type { KcContext } from "../KcContext";
import type { I18n } from "../i18n";

export default function LoginUpdatePassword(props: PageProps<Extract<KcContext, { pageId: "login-update-password.ftl" }>, I18n>) {
  const { kcContext, i18n, doUseDefaultCss, Template, classes } = props;

  const { kcClsx } = getKcClsx({
    doUseDefaultCss,
    classes,
  });

  const { msg, msgStr } = i18n;

  const { url, messagesPerField, isAppInitiatedAction } = kcContext;

  return (
    <Template
      kcContext={kcContext}
      i18n={i18n}
      doUseDefaultCss={doUseDefaultCss}
      classes={classes}
      displayMessage={!messagesPerField.existsError("password", "password-confirm")}
      headerNode={msg("updatePasswordTitle")}
    >
      <form id="kc-passwd-update-form" className={clsx(kcClsx("kcFormClass"), "space-y-4")} action={url.loginAction} method="post">
        <div className={kcClsx("kcFormGroupClass")}>
          <div className={kcClsx("kcLabelWrapperClass")}>
            <Label htmlFor="password-new" className={kcClsx("kcLabelClass")}>
              {msg("passwordNew")}
            </Label>
          </div>
          <div className={kcClsx("kcInputWrapperClass")}>
            <Password
              type="password"
              id="password-new"
              name="password-new"
              autoComplete="new-password"
              autoFocus
              aria-invalid={messagesPerField.existsError("password", "password-confirm")}
              buttonAriaLabel={{
                show: msgStr("showPassword"),
                hide: msgStr("hidePassword"),
              }}
            />

            {messagesPerField.existsError("password") && (
              <Error
                id="input-error-password"
                className={kcClsx("kcInputErrorMessageClass")}
                aria-live="polite"
                dangerouslySetInnerHTML={{
                  __html: kcSanitize(messagesPerField.get("password")),
                }}
              />
            )}
          </div>
        </div>

        <div className={kcClsx("kcFormGroupClass")}>
          <div className={kcClsx("kcLabelWrapperClass")}>
            <Label htmlFor="password-confirm" className={kcClsx("kcLabelClass")}>
              {msg("passwordConfirm")}
            </Label>
          </div>
          <div className={kcClsx("kcInputWrapperClass")}>
            <Password
              type="password"
              id="password-confirm"
              name="password-confirm"
              autoComplete="new-password"
              autoFocus
              aria-invalid={messagesPerField.existsError("password", "password-confirm")}
              buttonAriaLabel={{
                show: msgStr("showPassword"),
                hide: msgStr("hidePassword"),
              }}
            />

            {messagesPerField.existsError("password-confirm") && (
              <Error
                id="input-error-password-confirm"
                className={kcClsx("kcInputErrorMessageClass")}
                aria-live="polite"
                dangerouslySetInnerHTML={{
                  __html: kcSanitize(messagesPerField.get("password-confirm")),
                }}
              />
            )}
          </div>
        </div>
        <div className={clsx(kcClsx("kcFormGroupClass"), "space-y-4")}>
          <LogoutOtherSessions kcClsx={kcClsx} i18n={i18n} />
          <div id="kc-form-buttons" className={clsx(kcClsx("kcFormButtonsClass"), "space-y-2")}>
            <Button
              className={clsx(
                kcClsx("kcButtonClass", "kcButtonPrimaryClass", (!isAppInitiatedAction ? "kcButtonBlockClass" : undefined), "kcButtonLargeClass"),
                "w-full",
              )}
              type="submit"
              label={msgStr("doSubmit")}
            />
            {isAppInitiatedAction && (
              <Button
                className={clsx(kcClsx("kcButtonClass", "kcButtonDefaultClass", "kcButtonLargeClass"), "w-full")}
                type="submit"
                name="cancel-aia"
                value="true"
                label={msg("doCancel")}
                variant="outline"
              />
            )}
          </div>
        </div>
      </form>
    </Template>
  );
}

function LogoutOtherSessions(props: { kcClsx: KcClsx; i18n: I18n }) {
  const { kcClsx, i18n } = props;

  const { msg } = i18n;

  return (
    <div id="kc-form-options" className={kcClsx("kcFormOptionsClass")}>
      <div className={kcClsx("kcFormOptionsWrapperClass")}>
        <div className="checkbox">
          <Checkbox id="logout-sessions" name="logout-sessions" defaultChecked={true} label={msg("logoutOtherSessions")} />
        </div>
      </div>
    </div>
  );
}
