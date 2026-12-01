// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/pages/magic-link/EmailConfirmation.tsx); see ../README.md.
import type { PageProps } from "keycloakify/login/pages/PageProps";
import type { KcContext } from "../../KcContext";
import type { I18n } from "../../i18n";
import { Button, OutlineContainer, Text } from "branding-theme";

export default function EmailConfirmation(
    props: PageProps<Extract<KcContext, { pageId: "email-confirmation.ftl" }>, I18n>
) {
    const { kcContext, i18n, doUseDefaultCss, Template, classes } = props;

    const { msg } = i18n;

    const { magicLinkContinuation } = kcContext;

    return (
        <Template
            kcContext={kcContext}
            i18n={i18n}
            doUseDefaultCss={doUseDefaultCss}
            classes={classes}
            displayInfo={false}
            displayMessage={false}
            displayRequiredFields={false}
            headerNode={<>Session Confirmed</>}
        >
            {magicLinkContinuation.sameBrowser && (
                <div className="space-y-4">
                    <OutlineContainer>
                        <Text>{msg("magicLinkSuccessfulLogin")}</Text>
                    </OutlineContainer>
                    <a
                        href={magicLinkContinuation.url}
                        id="mode-barcode"
                        className="block"
                    >
                        <Button label={msg("loginPage")} className="w-full"></Button>
                    </a>
                </div>
            )}
        </Template>
    );
}
