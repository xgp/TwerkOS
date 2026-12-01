// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/pages/magic-link/ViewEmailContinuation.tsx); see ../README.md.
import { getKcClsx } from "keycloakify/login/lib/kcClsx";
import type { PageProps } from "keycloakify/login/pages/PageProps";
import type { KcContext } from "../../KcContext";
import type { I18n } from "../../i18n";
import { useEffect } from "react";
import { Button, OutlineContainer, Text } from "branding-theme";

const RELOAD_DELAY = 5000;

const reloadPage = () => {
    window.location.reload();
};

export default function ViewEmailContinuation(
    props: PageProps<Extract<KcContext, { pageId: "view-email-continuation.ftl" }>, I18n>
) {
    const { kcContext, i18n, doUseDefaultCss, Template, classes } = props;

    const { kcClsx } = getKcClsx({
        doUseDefaultCss,
        classes
    });

    const { msg, msgStr } = i18n;

    const { url, auth } = kcContext;

    useEffect(() => {
        const timeoutId = setTimeout(reloadPage, RELOAD_DELAY);
        return () => clearTimeout(timeoutId);
    }, []);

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
                    <Text>{msg("magicLinkContinuationConfirmation")}</Text>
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
