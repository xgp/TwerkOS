// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/pages/magic-link/OtpForm.tsx); see ../README.md.
import { getKcClsx } from "keycloakify/login/lib/kcClsx";
import type { PageProps } from "keycloakify/login/pages/PageProps";
import type { KcContext } from "../../KcContext";
import type { I18n } from "../../i18n";
import {
    Input,
    Label,
    Error,
    Button,
    Text,
    BottomActionContainer,
    Link
} from "branding-theme";
import { clsx } from "keycloakify/tools/clsx";

export default function OtpForm(
    props: PageProps<Extract<KcContext, { pageId: "otp-form.ftl" }>, I18n>
) {
    const { kcContext, i18n, doUseDefaultCss, Template, classes } = props;

    const { kcClsx } = getKcClsx({
        doUseDefaultCss,
        classes
    });

    const { msg, msgStr } = i18n;

    const { auth, url, messagesPerField } = kcContext;

    return (
        <Template
            kcContext={kcContext}
            i18n={i18n}
            doUseDefaultCss={doUseDefaultCss}
            classes={classes}
            displayInfo={true}
            headerNode={
                <div
                    id="kc-username"
                    className={kcClsx("kcFormGroupClass")}
                    style={{ fontSize: "16px" }}
                >
                    <label id="kc-attempted-username">{auth.attemptedUsername}</label>
                </div>
            }
        >
            <form
                id="kc-otp-login-form"
                className={clsx(kcClsx("kcFormClass"), "space-y-4")}
                action={url.loginAction}
                method="post"
            >
                <div className={clsx(kcClsx("kcFormGroupClass"), "space-y-1")}>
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
                            aria-invalid={
                                messagesPerField.existsError("totp") ? "true" : undefined
                            }
                        />
                        {messagesPerField.existsError("totp") && (
                            <Error
                                id="input-error-otp-code"
                                className={kcClsx("kcInputErrorMessageClass")}
                                aria-live="polite"
                                dangerouslySetInnerHTML={{
                                    __html: messagesPerField.get("totp")
                                }}
                            />
                        )}
                    </div>
                </div>

                <div className={kcClsx("kcFormGroupClass")}>
                    <div
                        id="kc-form-buttons"
                        className={clsx(kcClsx("kcFormButtonsClass"), "flex gap-2")}
                    >
                        <Button
                            className="order-2 flex-1"
                            name="submit"
                            id="kc-submit"
                            type="submit"
                            label={msgStr("doSubmit")}
                        />
                        <Button
                            className="order-1 flex-1"
                            name="resend"
                            id="kc-resend"
                            type="submit"
                            label={msgStr("doResend")}
                            variant="outline"
                        />
                    </div>
                </div>
            </form>
            <BottomActionContainer>
                <Link
                    id="reset-login"
                    href={url.loginRestartFlowUrl}
                    aria-label={msgStr("restartLoginTooltip")}
                >
                    {msg("restartLoginTooltip")}
                </Link>
            </BottomActionContainer>
        </Template>
    );
}
