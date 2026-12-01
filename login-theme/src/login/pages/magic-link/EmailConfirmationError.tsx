// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/pages/magic-link/EmailConfirmationError.tsx); see ../README.md.
import type { PageProps } from "keycloakify/login/pages/PageProps";
import type { KcContext } from "../../KcContext";
import type { I18n } from "../../i18n";
import { OutlineContainer, Text } from "branding-theme";

export default function EmailConfirmationError(
    props: PageProps<Extract<KcContext, { pageId: "email-confirmation-error.ftl" }>, I18n>
) {
    const { kcContext, i18n, doUseDefaultCss, Template, classes } = props;

    const { msg } = i18n;

    return (
        <Template
            kcContext={kcContext}
            i18n={i18n}
            doUseDefaultCss={doUseDefaultCss}
            classes={classes}
            displayInfo={false}
            displayRequiredFields={false}
            displayMessage={false}
            headerNode={<>Session Expired</>}
        >
            <OutlineContainer>
                <Text>{msg("magicLinkFailLogin")}</Text>
            </OutlineContainer>
        </Template>
    );
}
