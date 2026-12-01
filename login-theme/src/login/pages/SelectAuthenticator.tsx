// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/pages/SelectAuthenticator.tsx); see ../README.md.
import { getKcClsx } from "keycloakify/login/lib/kcClsx";
import type { PageProps } from "keycloakify/login/pages/PageProps";
import type { KcContext } from "../KcContext";
import type { I18n } from "../i18n";
import { clsx } from "keycloakify/tools/clsx";
import { Text } from "branding-theme";

export default function SelectAuthenticator(props: PageProps<Extract<KcContext, { pageId: "select-authenticator.ftl" }>, I18n>) {
    const { kcContext, i18n, doUseDefaultCss, Template, classes } = props;
    const { url, auth } = kcContext;

    const { kcClsx } = getKcClsx({ doUseDefaultCss, classes });
    const { msg, advancedMsg } = i18n;

    return (
        <Template
            kcContext={kcContext}
            i18n={i18n}
            doUseDefaultCss={doUseDefaultCss}
            classes={classes}
            displayInfo={false}
            headerNode={msg("loginChooseAuthenticator")}
        >
            <form id="kc-select-credential-form" className={kcClsx("kcFormClass")} action={url.loginAction} method="post">
                <div className={clsx(kcClsx("kcSelectAuthListClass"), "space-y-6 text-sm/6")}>
                    {auth.authenticationSelections.map((authenticationSelection, i) => (
                        <button
                            key={i}
                            className={clsx(
                                kcClsx("kcSelectAuthListItemClass"),
                                "box-border flex w-full items-center justify-between gap-2 border px-3 py-2 text-left text-sm"
                            )}
                            type="submit"
                            name="authenticationExecution"
                            value={authenticationSelection.authExecId}
                            css={{
                                backgroundColor: "transparent",
                                borderColor: "var(--authit-outline-color)",
                                borderRadius: "var(--authit-border-radius)",
                                "&:hover": {
                                    borderColor: "var(--authit-button-hover-background)",
                                    outline: "1px solid var(--authit-button-hover-background)"
                                },
                                "&:focus": {
                                    outline: "1px solid var(--authit-button-hover-background)"
                                }
                            }}
                        >
                            {/* <div className={kcClsx('kcSelectAuthListItemIconClass')}>
                <i className={kcClsx('kcSelectAuthListItemIconPropertyClass', authenticationSelection.iconCssClass)} />
              </div> */}
                            <div className={clsx(kcClsx("kcSelectAuthListItemBodyClass"), "space-y-1")}>
                                <Text className={clsx(kcClsx("kcSelectAuthListItemHeadingClass"), "text-base font-semibold")}>
                                    {advancedMsg(authenticationSelection.displayName)}
                                </Text>
                                <Text className={kcClsx("kcSelectAuthListItemDescriptionClass")}>
                                    {advancedMsg(authenticationSelection.helpText)}
                                </Text>
                            </div>
                            <div className="icon-[lucide--chevron-right] size-4 shrink-0"></div>
                            {/* <div className={kcClsx('kcSelectAuthListItemFillClass')} />
              <div className={kcClsx('kcSelectAuthListItemArrowClass')}>
                <i className={kcClsx('kcSelectAuthListItemArrowIconClass')} />
              </div> */}
                        </button>
                    ))}
                </div>
            </form>
        </Template>
    );
}
