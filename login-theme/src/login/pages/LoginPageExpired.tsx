// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/pages/LoginPageExpired.tsx); see ../README.md.
import type { PageProps } from "keycloakify/login/pages/PageProps";
import type { KcContext } from "../KcContext";
import type { I18n } from "../i18n";
import { Button, Link, Text } from "branding-theme";

export default function LoginPageExpired(props: PageProps<Extract<KcContext, { pageId: "login-page-expired.ftl" }>, I18n>) {
    const { kcContext, i18n, doUseDefaultCss, Template, classes } = props;

    const { url } = kcContext;

    const { msg, msgStr } = i18n;

    return (
        <Template kcContext={kcContext} i18n={i18n} doUseDefaultCss={doUseDefaultCss} classes={classes} headerNode={msg("pageExpiredTitle")}>
            <Text id="instruction1" className="instruction space-y-4">
                <div className="grid grid-cols-1 justify-items-center gap-1">
                    <Text className="font-semibold">{msg("pageExpiredMsg1")}</Text>
                    <a id="loginRestartLink" href={url.loginRestartFlowUrl} className="w-full">
                        <Button variant="outline" label={msgStr("doClickHere")} className="w-full" />
                    </a>
                </div>
                <div className="grid grid-cols-1 justify-items-center gap-1">
                    <Text className="font-semibold">{msg("pageExpiredMsg2")}</Text>
                    <a id="loginRestartLink" href={url.loginAction} className="w-full">
                        <Button variant="outline" label={msgStr("doClickHere")} className="w-full" />
                    </a>
                </div>
            </Text>
        </Template>
    );
}
