// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/pages/Terms.tsx); see ../README.md.
import { getKcClsx } from "keycloakify/login/lib/kcClsx";
import type { PageProps } from "keycloakify/login/pages/PageProps";
import type { KcContext } from "../KcContext";
import type { I18n } from "../i18n";
import { Button, OutlineContainer, Text } from "branding-theme";

export default function Terms(props: PageProps<Extract<KcContext, { pageId: "terms.ftl" }>, I18n>) {
    const { kcContext, i18n, doUseDefaultCss, Template, classes } = props;

    const { kcClsx } = getKcClsx({
        doUseDefaultCss,
        classes
    });

    const { msg, msgStr } = i18n;

    const { url } = kcContext;

    return (
        <Template
            kcContext={kcContext}
            i18n={i18n}
            doUseDefaultCss={doUseDefaultCss}
            classes={classes}
            displayMessage={false}
            headerNode={msg("termsTitle")}
        >
            <div className="space-y-4">
                <OutlineContainer>
                    <Text id="kc-terms-text">{msg("termsText")}</Text>
                </OutlineContainer>
                <form className="form-actions space-y-2" action={url.loginAction} method="POST">
                    <Button name="accept" id="kc-accept" type="submit" label={msgStr("doAccept")} className="w-full" />
                    <Button variant="link" name="cancel" id="kc-decline" type="submit" label={msgStr("doDecline")} className="mx-auto" />
                </form>
            </div>
        </Template>
    );
}
