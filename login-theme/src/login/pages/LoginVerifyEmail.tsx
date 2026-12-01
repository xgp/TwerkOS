// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/pages/LoginVerifyEmail.tsx); see ../README.md.
import type { PageProps } from "keycloakify/login/pages/PageProps";
import type { KcContext } from "../KcContext";
import type { I18n } from "../i18n";
import { BottomActionContainer, Link, OutlineContainer, Text } from "branding-theme";

export default function LoginVerifyEmail(props: PageProps<Extract<KcContext, { pageId: "login-verify-email.ftl" }>, I18n>) {
    const { kcContext, i18n, doUseDefaultCss, Template, classes } = props;

    const { msg } = i18n;

    const { url, user } = kcContext;

    return (
        <Template
            kcContext={kcContext}
            i18n={i18n}
            doUseDefaultCss={doUseDefaultCss}
            classes={classes}
            displayInfo
            headerNode={msg("emailVerifyTitle")}
        >
            <div className="space-y-8 pt-4">
                <OutlineContainer>
                    <Text className="instruction">{msg("emailVerifyInstruction1", user?.email ?? "")}</Text>
                </OutlineContainer>
                <div className="text-center">
                    <Text id="kc-registration">
                        <span>
                            {msg("emailVerifyInstruction2")}{" "}
                            <div>
                                <Link tabIndex={8} href={url.loginAction}>
                                    {msg("doClickHere")}
                                </Link>{" "}
                                {msg("emailVerifyInstruction3")}
                            </div>
                        </span>
                    </Text>
                </div>
            </div>
        </Template>
    );
}
