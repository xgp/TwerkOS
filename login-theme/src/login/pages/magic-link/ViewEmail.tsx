// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/pages/magic-link/ViewEmail.tsx); see ../README.md.
import { getKcClsx } from "keycloakify/login/lib/kcClsx";
import type { PageProps } from "keycloakify/login/pages/PageProps";
import type { KcContext } from "../../KcContext";
import type { I18n } from "../../i18n";
import { Button, OutlineContainer, Text } from "branding-theme";

export default function ViewEmail(
    props: PageProps<Extract<KcContext, { pageId: "view-email.ftl" }>, I18n>
) {
    const { kcContext, i18n, doUseDefaultCss, Template, classes } = props;

    const { kcClsx } = getKcClsx({
        doUseDefaultCss,
        classes
    });

    const { msg, msgStr } = i18n;

    const { url, auth } = kcContext;

    return (
        <Template
            kcContext={kcContext}
            i18n={i18n}
            doUseDefaultCss={doUseDefaultCss}
            classes={classes}
            displayInfo={false}
            displayRequiredFields={false}
            displayMessage={false}
            headerNode={auth.attemptedUsername}
        >
            <div className="space-y-4">
                <OutlineContainer>
                    <Text>{msg("magicLinkConfirmation")}</Text>
                </OutlineContainer>
                <a
                    id="reset-login"
                    href={url.loginRestartFlowUrl}
                    aria-label={msgStr("restartLoginTooltip")}
                    className="block"
                >
                    <Button
                        label={msg("restartLoginTooltip")}
                        className="w-full"
                    ></Button>
                </a>
            </div>
        </Template>
    );
}
