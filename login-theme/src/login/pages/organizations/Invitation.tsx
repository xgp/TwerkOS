// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/pages/organizations/Invitation.tsx); see ../README.md.
import { getKcClsx } from "keycloakify/login/lib/kcClsx";
import type { PageProps } from "keycloakify/login/pages/PageProps";
import type { KcContext } from "../../KcContext";
import type { I18n } from "../../i18n";
import {
    Input,
    Label,
    Error,
    Button,
    Text,
    BottomActionContainer,
    Link,
    OutlineContainer,
    Checkbox
} from "branding-theme";
import { clsx } from "keycloakify/tools/clsx";

export default function Invitation(
    props: PageProps<Extract<KcContext, { pageId: "invitation.ftl" }>, I18n>
) {
    const { kcContext, i18n, doUseDefaultCss, Template, classes } = props;

    const { kcClsx } = getKcClsx({
        doUseDefaultCss,
        classes
    });

    const { msg, msgStr } = i18n;

    const { url, orgs } = kcContext;

    return (
        <Template
            kcContext={kcContext}
            i18n={i18n}
            doUseDefaultCss={doUseDefaultCss}
            classes={classes}
            displayInfo={true}
            headerNode={<div>{msg("invitation")}</div>}
        >
            <div className="space-y-4">
                <OutlineContainer>
                    <Text>{msg("invitationTermText")}</Text>
                </OutlineContainer>
                <form
                    id="kc-otp-login-form"
                    className={clsx(kcClsx("kcFormClass"), "space-y-4")}
                    action={url.loginAction}
                    method="post"
                >
                    <div className={clsx(kcClsx("kcFormGroupClass"), "space-y-2")}>
                        {orgs.map(org => (
                            <Checkbox
                                label={org.displayName}
                                id={org.id}
                                name={"orgs"}
                                defaultChecked
                                value={org.id}
                            />
                        ))}
                    </div>

                    <div className={kcClsx("kcFormGroupClass")}>
                        <div
                            id="kc-form-buttons"
                            className={clsx(kcClsx("kcFormButtonsClass"), "flex gap-2")}
                        >
                            <Button
                                className="flex-1"
                                name="accept"
                                id="kc-accept"
                                type="submit"
                                label={msgStr("doAccept")}
                            />
                        </div>
                    </div>
                </form>
            </div>
        </Template>
    );
}
