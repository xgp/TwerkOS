// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/pages/Login.tsx); see ../README.md.
import { useState } from "react";
import { kcSanitize } from "keycloakify/lib/kcSanitize";
import { useIsPasswordRevealed } from "keycloakify/tools/useIsPasswordRevealed";
import { clsx } from "keycloakify/tools/clsx";
import type { PageProps } from "keycloakify/login/pages/PageProps";
import { getKcClsx, type KcClsx } from "keycloakify/login/lib/kcClsx";
import type { KcContext } from "../KcContext";
import type { I18n } from "../i18n";
import { Button, Error, Input, Label, Link, Password, Text, BottomActionContainer, Checkbox } from "branding-theme";

export default function Login(props: PageProps<Extract<KcContext, { pageId: "login.ftl" }>, I18n>) {
    const { kcContext, i18n, doUseDefaultCss, Template, classes } = props;

    const { kcClsx } = getKcClsx({
        doUseDefaultCss,
        classes
    });

    const { social, realm, url, usernameHidden, login, auth, registrationDisabled, messagesPerField } = kcContext;

    const { msg, msgStr } = i18n;

    const [isLoginButtonDisabled, setIsLoginButtonDisabled] = useState(false);

    return (
        <Template
            kcContext={kcContext}
            i18n={i18n}
            doUseDefaultCss={doUseDefaultCss}
            classes={classes}
            displayMessage={!messagesPerField.existsError("username", "password")}
            headerNode={msg("loginAccountTitle")}
            displayInfo={realm.password && realm.registrationAllowed && !registrationDisabled}
            infoNode={
                <BottomActionContainer id="kc-registration-container">
                    <Text id="kc-registration">
                        <span>
                            {msg("noAccount")}{" "}
                            <Link tabIndex={8} href={url.registrationUrl}>
                                {msg("doRegister")}
                            </Link>
                        </span>
                    </Text>
                </BottomActionContainer>
            }
            socialProvidersNode={
                <>
                    {realm.password && social?.providers !== undefined && social.providers.length !== 0 && (
                        <div id="kc-social-providers" className={kcClsx("kcFormSocialAccountSectionClass")}>
                            <h2>{msg("identity-provider-login-label")}</h2>
                            <ul
                                className={clsx(
                                    `kcFormSocialAccountListClass-${Math.min(social.providers.length, 3)}`,
                                    kcClsx("kcFormSocialAccountListClass", (social.providers.length > 3 ? "kcFormSocialAccountListGridClass" : undefined))
                                )}
                                // TwerkOS: labelled buttons, one per row
                                style={{ display: "flex", flexDirection: "column", gap: "0.75rem" }}
                            >
                                {social.providers.map((...[p, , providers]) => (
                                    <li key={p.alias}>
                                        <a
                                            id={`social-${p.alias}`}
                                            className={kcClsx(
                                                "kcFormSocialAccountListButtonClass",
                                                (providers.length > 3 ? "kcFormSocialAccountGridItem" : undefined)
                                            )}
                                            type="button"
                                            href={p.loginUrl}
                                        >
                                            {/* TwerkOS: a labelled button, as the hosted page had before this theme */}
                                            <Button
                                                variant="outline"
                                                icon={p.iconClasses ? `icon-[fa6-brands--${p.alias}]` : undefined}
                                                label={`Sign in with ${kcSanitize(p.displayName || p.alias)}`}
                                                className="w-full"
                                                data-element="secondary-button"
                                            />
                                        </a>
                                    </li>
                                ))}
                                {/* Hidden social providers to force classes to be created for icons */}
                                <i className="icon-[fa6-brands--google] hidden" aria-hidden="true"></i>
                                <i className="icon-[fa6-brands--microsoft] hidden" aria-hidden="true"></i>
                                <i className="icon-[fa6-brands--apple] hidden" aria-hidden="true"></i>
                                <i className="icon-[fa6-brands--github] hidden" aria-hidden="true"></i>
                            </ul>
                        </div>
                    )}
                </>
            }
        >
            <div id="kc-form" className="mt-3">
                <div id="kc-form-wrapper">
                    {realm.password && (
                        <form
                            id="kc-form-login"
                            onSubmit={() => {
                                setIsLoginButtonDisabled(true);
                                return true;
                            }}
                            action={url.loginAction}
                            method="post"
                            className="space-y-4"
                        >
                            {!usernameHidden && (
                                <div className={clsx(kcClsx("kcFormGroupClass"), "space-y-1")}>
                                    <Label htmlFor="username">
                                        {!realm.loginWithEmailAllowed
                                            ? msg("username")
                                            : !realm.registrationEmailAsUsername
                                              ? msg("usernameOrEmail")
                                              : msg("email")}
                                    </Label>
                                    <Input
                                        tabIndex={2}
                                        id="username"
                                        className={kcClsx("kcInputClass")}
                                        name="username"
                                        defaultValue={login.username ?? ""}
                                        type="text"
                                        autoFocus
                                        autoComplete="username"
                                        isInvalid={messagesPerField.existsError("username", "password")}
                                        aria-invalid={messagesPerField.existsError("username", "password")}
                                    />
                                    {messagesPerField.existsError("username", "password") && (
                                        <Error
                                            id="input-error"
                                            className={kcClsx("kcInputErrorMessageClass")}
                                            aria-live="polite"
                                            dangerouslySetInnerHTML={{
                                                __html: kcSanitize(messagesPerField.getFirstError("username", "password"))
                                            }}
                                        />
                                    )}
                                </div>
                            )}

                            <div className={clsx(kcClsx("kcFormGroupClass"), "space-y-1")}>
                                <Label htmlFor="password">{msg("password")}</Label>
                                <Password
                                    tabIndex={3}
                                    id="password"
                                    name="password"
                                    type="password"
                                    autoComplete="current-password"
                                    aria-invalid={messagesPerField.existsError("username", "password")}
                                    buttonAriaLabel={{
                                        show: msgStr("showPassword"),
                                        hide: msgStr("hidePassword")
                                    }}
                                />
                                {usernameHidden && messagesPerField.existsError("username", "password") && (
                                    <Error
                                        id="input-error"
                                        className={kcClsx("kcInputErrorMessageClass")}
                                        aria-live="polite"
                                        dangerouslySetInnerHTML={{
                                            __html: kcSanitize(messagesPerField.getFirstError("username", "password"))
                                        }}
                                    />
                                )}
                            </div>

                            <div id="kc-form-buttons" className={kcClsx("kcFormGroupClass")}>
                                <input type="hidden" id="id-hidden-input" name="credentialId" value={auth.selectedCredential} />
                                <Button
                                    tabIndex={7}
                                    disabled={isLoginButtonDisabled}
                                    name="login"
                                    id="kc-login"
                                    type="submit"
                                    label={msgStr("doLogIn")}
                                    className="w-full"
                                />
                            </div>

                            <div
                                className={clsx(kcClsx("kcFormGroupClass", "kcFormSettingClass"), "flex", {
                                    "justify-center": realm.resetPasswordAllowed && !realm.rememberMe,
                                    "justify-between": realm.resetPasswordAllowed && realm.rememberMe && !usernameHidden
                                })}
                            >
                                {realm.resetPasswordAllowed && (
                                    <span>
                                        <Link tabIndex={6} href={url.loginResetCredentialsUrl}>
                                            {msg("doForgotPassword")}
                                        </Link>
                                    </span>
                                )}
                                {realm.rememberMe && !usernameHidden && (
                                    <div className="checkbox">
                                        <Checkbox
                                            tabIndex={5}
                                            id="rememberMe"
                                            name="rememberMe"
                                            defaultChecked={!!login.rememberMe}
                                            label={msgStr("rememberMe")}
                                        />
                                    </div>
                                )}
                            </div>
                        </form>
                    )}
                </div>
            </div>
        </Template>
    );
}
