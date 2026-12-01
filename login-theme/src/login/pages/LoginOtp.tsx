// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/pages/LoginOtp.tsx); see ../README.md.
import { Fragment } from "react";
import { getKcClsx } from "keycloakify/login/lib/kcClsx";
import { kcSanitize } from "keycloakify/lib/kcSanitize";
import type { PageProps } from "keycloakify/login/pages/PageProps";
import type { KcContext } from "../KcContext";
import type { I18n } from "../i18n";
import { Button, Error, Input, Label, Radio } from "branding-theme";
import { clsx } from "keycloakify/tools/clsx";

export default function LoginOtp(props: PageProps<Extract<KcContext, { pageId: "login-otp.ftl" }>, I18n>) {
    const { kcContext, i18n, doUseDefaultCss, Template, classes } = props;

    const { kcClsx } = getKcClsx({
        doUseDefaultCss,
        classes
    });

    const { otpLogin, url, messagesPerField } = kcContext;

    const { msg, msgStr } = i18n;

    return (
        <Template
            kcContext={kcContext}
            i18n={i18n}
            doUseDefaultCss={doUseDefaultCss}
            classes={classes}
            displayMessage={!messagesPerField.existsError("totp")}
            headerNode={msg("doLogIn")}
        >
            <form id="kc-otp-login-form" className={clsx(kcClsx("kcFormClass"), "space-y-4")} action={url.loginAction} method="post">
                {otpLogin.userOtpCredentials.length > 1 && (
                    <div className={kcClsx("kcFormGroupClass")}>
                        <div className={clsx(kcClsx("kcInputWrapperClass"), "space-y-2")}>
                            {otpLogin.userOtpCredentials.map((otpCredential, index) => (
                                <Fragment key={index}>
                                    <Radio
                                        className={kcClsx("kcLoginOTPListInputClass")}
                                        name="selectedCredentialId"
                                        id={otpCredential.id}
                                        defaultChecked={otpCredential.id === otpLogin.selectedCredentialId}
                                        label={otpCredential.userLabel}
                                    />
                                </Fragment>
                            ))}
                        </div>
                    </div>
                )}

                <div className={kcClsx("kcFormGroupClass")}>
                    <div className="space-y-1">
                        <div className={kcClsx("kcLabelWrapperClass")}>
                            <Label htmlFor="otp" className={kcClsx("kcLabelClass")}>
                                {msg("loginOtpOneTime")}
                            </Label>
                        </div>
                        <div className={kcClsx("kcInputWrapperClass")}>
                            <Input
                                id="otp"
                                name="otp"
                                autoComplete="off"
                                type="text"
                                className={kcClsx("kcInputClass")}
                                autoFocus
                                aria-invalid={messagesPerField.existsError("totp")}
                            />
                            {messagesPerField.existsError("totp") && (
                                <Error
                                    id="input-error-otp-code"
                                    className={kcClsx("kcInputErrorMessageClass")}
                                    aria-live="polite"
                                    dangerouslySetInnerHTML={{
                                        __html: kcSanitize(messagesPerField.get("totp"))
                                    }}
                                />
                            )}
                        </div>
                    </div>
                </div>

                <div className={kcClsx("kcFormGroupClass")}>
                    <div id="kc-form-options" className={kcClsx("kcFormOptionsClass")}>
                        <div className={kcClsx("kcFormOptionsWrapperClass")}></div>
                    </div>
                    <div id="kc-form-buttons" className={kcClsx("kcFormButtonsClass")}>
                        <Button className="w-full" name="login" id="kc-login" type="submit" label={msgStr("doLogIn")} />
                    </div>
                </div>
            </form>
        </Template>
    );
}
