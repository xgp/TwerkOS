// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/pages/Error.tsx); see ../README.md.
import type { PageProps } from "keycloakify/login/pages/PageProps";
import { kcSanitize } from "keycloakify/lib/kcSanitize";
import type { KcContext } from "../KcContext";
import type { I18n } from "../i18n";
import { Button, Link, OutlineContainer, Text } from "branding-theme";

export default function Error(props: PageProps<Extract<KcContext, { pageId: "error.ftl" }>, I18n>) {
    const { kcContext, i18n, doUseDefaultCss, Template, classes } = props;

    const { message, client, skipLink } = kcContext;

    const { msg, msgStr } = i18n;

    return (
        <Template
            kcContext={kcContext}
            i18n={i18n}
            doUseDefaultCss={doUseDefaultCss}
            classes={classes}
            displayMessage={false}
            headerNode={msg("errorTitle")}
        >
            <div id="kc-error-message" className="space-y-4">
                <OutlineContainer>
                    <Text className="instruction" dangerouslySetInnerHTML={{ __html: kcSanitize(message.summary) }} />
                </OutlineContainer>
                {!skipLink && client !== undefined && client.baseUrl !== undefined && (
                    <div>
                        <a href={client.baseUrl}>
                            <Button id="backToApplication" label={msg("backToApplication")} className="w-full" />
                        </a>
                    </div>
                )}
            </div>
        </Template>
    );
}
