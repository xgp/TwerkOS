// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/Template.tsx); see ../README.md.
import { useEffect } from "react";
import { clsx } from "keycloakify/tools/clsx";
import { kcSanitize } from "keycloakify/lib/kcSanitize";
import type { TemplateProps } from "keycloakify/login/TemplateProps";
import { getKcClsx } from "keycloakify/login/lib/kcClsx";
import { useSetClassName } from "keycloakify/tools/useSetClassName";
import { useInitialize } from "keycloakify/login/Template.useInitialize";
import type { I18n } from "./i18n";
import type { KcContext } from "./KcContext";
import { BottomActionContainer, Header, Link, Text } from "branding-theme";
import { Global } from "@emotion/react";
import { useThemeStyles } from "./theme";

import "./index.css";

export default function Template(props: TemplateProps<KcContext, I18n>) {
  const {
    displayInfo = false,
    displayMessage = true,
    displayRequiredFields = false,
    headerNode,
    socialProvidersNode = null,
    infoNode = null,
    documentTitle,
    bodyClassName,
    kcContext,
    i18n,
    doUseDefaultCss,
    classes,
    children,
  } = props;

  const { cssVars, logo, favicon, logoIcon, logoDisplay, termsUrl, privacyUrl, customCss, signupEnabled, fontHref } = useThemeStyles(kcContext);

  const { kcClsx } = getKcClsx({ doUseDefaultCss, classes });

  const { msg, msgStr, currentLanguage, enabledLanguages } = i18n;

  const { realm, auth, url, message, isAppInitiatedAction } = kcContext;

  useEffect(() => {
    document.title = documentTitle ?? msgStr("loginTitle", kcContext.realm.displayName);
  }, []);

  useSetClassName({
    qualifiedName: "html",
    className: kcClsx("kcHtmlClass"),
  });

  useSetClassName({
    qualifiedName: "body",
    className: bodyClassName ?? kcClsx("kcBodyClass"),
  });

  useEffect(() => {
    document.body.setAttribute("data-element", "background");
  }, []);

  const { isReadyToRender } = useInitialize({ kcContext, doUseDefaultCss });

  if (!isReadyToRender) {
    return null;
  }

  if (fontHref && !document.querySelector(`link[data-twerkos-font]`)) {
    const font = document.createElement("link");
    font.rel = "stylesheet";
    font.href = fontHref;
    font.setAttribute("data-twerkos-font", "");
    document.head.appendChild(font);
  }

  if (favicon) {
    // append favicon to head
    const newLink: HTMLLinkElement = document.createElement("link");
    newLink.rel = "icon";
    newLink.href = String(favicon as string);
    document.head.appendChild(newLink);
  }

  return (
    <div className={kcClsx("kcLoginClass")} data-element="card">
      <Global styles={cssVars} />
      {!signupEnabled && <Global styles={{ "#kc-registration, #kc-registration-container": { display: "none" } }} />}
      {customCss && <style data-twerkos-custom-css>{customCss}</style>}
      {/* <div id="kc-header" className={kcClsx('kcHeaderClass')}>
        <div id="kc-header-wrapper" className={kcClsx('kcHeaderWrapperClass')}>
          {msg('loginTitleHtml', realm.displayNameHtml)}
        </div>
      </div> */}
      <div className={kcClsx("kcFormCardClass")}>
        <header className={clsx(kcClsx("kcFormHeaderClass"), "space-y-10")} data-element="header">
          {logoDisplay === "logo" && logo && <img src={logo} alt={realm.displayName ?? "logo"} data-element="logo" className="mx-auto h-full w-full max-w-[50%]" />}
          {logoDisplay === "icon" && (logoIcon ?? logo) && (
            <img src={(logoIcon ?? logo)!} alt={realm.displayName ?? "logo"} data-element="logo-icon" className="mx-auto h-12 w-12 object-contain" />
          )}
          {/* {enabledLanguages.length > 1 && (
            <div className={kcClsx('kcLocaleMainClass')} id="kc-locale">
              <div
                id="kc-locale-wrapper"
                className={kcClsx('kcLocaleWrapperClass')}
              >
                <div
                  id="kc-locale-dropdown"
                  className={clsx(
                    'menu-button-links',
                    kcClsx('kcLocaleDropDownClass'),
                  )}
                >
                  <button
                    tabIndex={1}
                    id="kc-current-locale-link"
                    aria-label={msgStr('languages')}
                    aria-haspopup="true"
                    aria-expanded="false"
                    aria-controls="language-switch1"
                  >
                    {currentLanguage.label}
                  </button>
                  <ul
                    role="menu"
                    tabIndex={-1}
                    aria-labelledby="kc-current-locale-link"
                    aria-activedescendant=""
                    id="language-switch1"
                    className={kcClsx('kcLocaleListClass')}
                  >
                    {enabledLanguages.map(({ languageTag, label, href }, i) => (
                      <li
                        key={languageTag}
                        className={kcClsx('kcLocaleListItemClass')}
                        role="none"
                      >
                        <a
                          role="menuitem"
                          id={`language-${i + 1}`}
                          className={kcClsx('kcLocaleItemClass')}
                          href={href}
                        >
                          {label}
                        </a>
                      </li>
                    ))}
                  </ul>
                </div>
              </div>
            </div>
          )} */}
          {(() => {
            const node = !(auth !== undefined && auth.showUsername && !auth.showResetCredentials) ? (
              <Header id="kc-page-title" className="text-center">
                {headerNode}
              </Header>
            ) : (
              <div id="kc-username" className={clsx(kcClsx("kcFormGroupClass"), "flex items-center justify-center gap-1")}>
                <Header id="kc-attempted-username">{auth.attemptedUsername}</Header>
                <Link id="reset-login" href={url.loginRestartFlowUrl} aria-label={msgStr("restartLoginTooltip")} className="flex items-center">
                  <div className="kc-login-tooltip flex items-center" title={msgStr("restartLoginTooltip")}>
                    <i className={clsx(kcClsx("kcResetFlowIcon"), "icon-[mdi--restart] mt-2 h-6 w-6")}></i>
                  </div>
                </Link>
              </div>
            );

            if (displayRequiredFields) {
              return (
                <div className={kcClsx("kcContentWrapperClass")}>
                  <div className="col-md-10">{node}</div>
                  <Text className={clsx(kcClsx("kcLabelWrapperClass"), "subtitle")}>
                    <span className="subtitle">
                      <span className="required">*</span>
                      {msg("requiredFields")}
                    </span>
                  </Text>
                </div>
              );
            }

            return node;
          })()}
        </header>
        <div id="kc-content">
          <div id="kc-content-wrapper">
            {/* App-initiated actions should not see warning messages about the need to complete the action during login. */}
            {displayMessage && message !== undefined && (message.type !== "warning" || !isAppInitiatedAction) && (
              <div className={clsx(`alert-${message.type}`, kcClsx("kcAlertClass"), `pf-m-${message?.type === "error" ? "danger" : message.type}`)}>
                <div className="pf-c-alert__icon">
                  {message.type === "success" && <span className={clsx("icon-[lucide--circle-check-big]", kcClsx("kcFeedbackSuccessIcon"))}></span>}
                  {message.type === "warning" && <span className={clsx("icon-[lucide--triangle-alert]", kcClsx("kcFeedbackWarningIcon"))}></span>}
                  {message.type === "error" && <span className={clsx("icon-[lucide--octagon-alert]", kcClsx("kcFeedbackErrorIcon"))}></span>}
                  {message.type === "info" && <span className={clsx("icon-[lucide--message-circle-warning]", kcClsx("kcFeedbackInfoIcon"))}></span>}
                </div>
                <span
                  className={clsx(kcClsx("kcAlertTitleClass"))}
                  dangerouslySetInnerHTML={{
                    __html: kcSanitize(message.summary),
                  }}
                />
              </div>
            )}
            {children}
            {auth !== undefined && auth.showTryAnotherWayLink && (
              <BottomActionContainer>
                <form id="kc-select-try-another-way-form" action={url.loginAction} method="post">
                  <div className={clsx(kcClsx("kcFormGroupClass"), "")}>
                    <input type="hidden" name="tryAnotherWay" value="on" />
                    <Link
                      href="#"
                      id="try-another-way"
                      onClick={(e) => {
                        e.preventDefault();
                        document.forms["kc-select-try-another-way-form" as never].submit();
                        return false;
                      }}
                    >
                      {msg("doTryAnotherWay")}
                    </Link>
                  </div>
                </form>
              </BottomActionContainer>
            )}
            {socialProvidersNode}
            {(termsUrl || privacyUrl) && (
              <p className="mt-6 flex justify-center gap-4 text-xs" data-element="legal-links">
                {termsUrl && <a href={termsUrl} target="_blank" rel="noopener noreferrer">{msg("termsTitle")}</a>}
                {privacyUrl && <a href={privacyUrl} target="_blank" rel="noopener noreferrer">Privacy Policy</a>}
              </p>
            )}
            {displayInfo && (
              <div id="kc-info" className={kcClsx("kcSignUpClass")}>
                <div id="kc-info-wrapper" className={kcClsx("kcInfoAreaWrapperClass")}>
                  {infoNode}
                </div>
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
