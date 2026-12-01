// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/pages/WebauthnRegister.tsx); see ../README.md.
import { getKcClsx, type KcClsx } from "keycloakify/login/lib/kcClsx";
import { useScript } from "keycloakify/login/pages/WebauthnRegister.useScript";
import type { PageProps } from "keycloakify/login/pages/PageProps";
import type { KcContext } from "../KcContext";
import type { I18n } from "../i18n";
import { Button, Checkbox } from "branding-theme";
import { clsx } from "keycloakify/tools/clsx";

export default function WebauthnRegister(props: PageProps<Extract<KcContext, { pageId: "webauthn-register.ftl" }>, I18n>) {
    const { kcContext, i18n, doUseDefaultCss, Template, classes } = props;

    const { kcClsx } = getKcClsx({ doUseDefaultCss, classes });

    const { url, isSetRetry, isAppInitiatedAction } = kcContext;

    const { msg, msgStr } = i18n;

    const authButtonId = "registerWebAuthn"; // Keycloak's own id (the acceptance suites use it)

    useScript({
        authButtonId,
        kcContext,
        i18n
    });

    return (
        <Template
            kcContext={kcContext}
            i18n={i18n}
            doUseDefaultCss={doUseDefaultCss}
            classes={classes}
            headerNode={
                <>
                    <span className={kcClsx("kcWebAuthnKeyIcon")} />
                    {msg("webauthn-registration-title")}
                </>
            }
        >
            <div className="space-y-4">
                <form id="register" className={kcClsx("kcFormClass")} action={url.loginAction} method="post">
                    <div className={kcClsx("kcFormGroupClass")}>
                        <input type="hidden" id="clientDataJSON" name="clientDataJSON" />
                        <input type="hidden" id="attestationObject" name="attestationObject" />
                        <input type="hidden" id="publicKeyCredentialId" name="publicKeyCredentialId" />
                        <input type="hidden" id="authenticatorLabel" name="authenticatorLabel" />
                        <input type="hidden" id="transports" name="transports" />
                        <input type="hidden" id="error" name="error" />
                        <LogoutOtherSessions kcClsx={kcClsx} i18n={i18n} />
                    </div>
                </form>
                <div className="space-y-2">
                    <Button type="submit" id={authButtonId} label={msgStr("doRegisterSecurityKey")} className="w-full"></Button>
                    {!isSetRetry && isAppInitiatedAction && (
                        <form
                            action={url.loginAction}
                            className={clsx(kcClsx("kcFormClass"), "flex justify-center")}
                            id="kc-webauthn-settings-form"
                            method="post"
                        >
                            <Button
                                variant="link"
                                type="submit"
                                id="cancelWebAuthnAIA"
                                name="cancel-aia"
                                value="true"
                                label={msgStr("doCancel")}
                            ></Button>
                        </form>
                    )}
                </div>
            </div>
        </Template>
    );
}

function LogoutOtherSessions(props: { kcClsx: KcClsx; i18n: I18n }) {
    const { kcClsx, i18n } = props;

    const { msgStr } = i18n;

    return (
        <div id="kc-form-options" className={kcClsx("kcFormOptionsClass")}>
            <div className={kcClsx("kcFormOptionsWrapperClass")}>
                <div className="checkbox">
                    <Checkbox id="logout-sessions" name="logout-sessions" defaultChecked={true} label={msgStr("logoutOtherSessions")} />
                </div>
            </div>
        </div>
    );
}
