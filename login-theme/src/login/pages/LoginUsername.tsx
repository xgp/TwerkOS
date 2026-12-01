// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/pages/LoginUsername.tsx); see ../README.md.
import { useState } from "react";
import { clsx } from "keycloakify/tools/clsx";
import { getKcClsx } from "keycloakify/login/lib/kcClsx";
import type { PageProps } from "keycloakify/login/pages/PageProps";
import type { KcContext } from "../KcContext";
import type { I18n } from "../i18n";
import { Button, Checkbox, Input, Label, Text, Link, Error, BottomActionContainer } from "branding-theme";
import { kcSanitize } from "keycloakify/lib/kcSanitize";

export default function LoginUsername(props: PageProps<Extract<KcContext, { pageId: "login-username.ftl" }>, I18n>) {
    const { kcContext, i18n, doUseDefaultCss, Template, classes } = props;

    const { kcClsx } = getKcClsx({
        doUseDefaultCss,
        classes
    });

    const { social, realm, url, usernameHidden, login, registrationDisabled, messagesPerField } = kcContext;

    const { msg, msgStr } = i18n;

    const [isLoginButtonDisabled, setIsLoginButtonDisabled] = useState(false);

    return (
        <Template
            kcContext={kcContext}
            i18n={i18n}
            doUseDefaultCss={doUseDefaultCss}
            classes={classes}
            displayMessage={!messagesPerField.existsError("username")}
            displayInfo={realm.password && realm.registrationAllowed && !registrationDisabled}
            infoNode={
                <BottomActionContainer id="kc-registration-container" className="mt-4 border-t border-gray-200 pt-4 text-center">
                    <Text id="kc-registration">
                        <span>
                            {msg("noAccount")}{" "}
                            <Link tabIndex={6} href={url.registrationUrl}>
                                {msg("doRegister")}
                            </Link>
                        </span>
                    </Text>
                </BottomActionContainer>
            }
            headerNode={msg("doLogIn")}
            socialProvidersNode={
                <>
                    {realm.password && social?.providers !== undefined && social.providers.length !== 0 && (
                        <div id="kc-social-providers" className={kcClsx("kcFormSocialAccountSectionClass")}>
                            <hr />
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
                                            {/* <span className={clsx(kcClsx('kcFormSocialAccountNameClass'), p.iconClasses && 'kc-social-icon-text')}>
                        {p.displayName}
                      </span> */}
                                        </a>
                                    </li>
                                ))}
                            </ul>
                        </div>
                    )}
                </>
            }
        >
            <div id="kc-form">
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
                                        autoComplete="off"
                                        isInvalid={messagesPerField.existsError("username")}
                                        aria-invalid={messagesPerField.existsError("username")}
                                    />
                                    {messagesPerField.existsError("username") && (
                                        <Error
                                            id="input-error"
                                            className={kcClsx("kcInputErrorMessageClass")}
                                            aria-live="polite"
                                            dangerouslySetInnerHTML={{
                                                __html: kcSanitize(messagesPerField.getFirstError("username"))
                                            }}
                                        />
                                    )}
                                </div>
                            )}

                            <div id="kc-form-buttons" className={kcClsx("kcFormGroupClass")}>
                                <Button
                                    tabIndex={4}
                                    disabled={isLoginButtonDisabled}
                                    name="login"
                                    id="kc-login"
                                    type="submit"
                                    label={msgStr("doLogIn")}
                                    className="w-full"
                                />
                            </div>
                            <div className={kcClsx("kcFormGroupClass", "kcFormSettingClass")}>
                                <div id="kc-form-options">
                                    {realm.rememberMe && !usernameHidden && (
                                        <div className="checkbox">
                                            <Checkbox
                                                tabIndex={3}
                                                id="rememberMe"
                                                name="rememberMe"
                                                defaultChecked={!!login.rememberMe}
                                                label={msgStr("rememberMe")}
                                            />
                                        </div>
                                    )}
                                </div>
                            </div>
                        </form>
                    )}
                </div>
            </div>
        </Template>
    );
}
