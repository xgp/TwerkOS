// Copied from Auth.it (auth.it/apps/keycloak-theme/src/login/theme.tsx); see ../README.md.
import { css } from "@emotion/react";
import { useState, useEffect } from "react";
import { darken, lighten } from "polished";
import { KcContext } from "../kc.gen";
import { get } from "lodash-es";

const defaultAuthitThemeVariables = {
  pageBackgroundLight: "f2f2f2",
  containerBackgroundLight: "ffffff",
  textColorLight: "3c474e",
  buttonBackgroundLight: "0284c7",
  buttonTextLight: "ffffff",
  linksLight: "3fa1e3",
  pageBackgroundDark: "1a1a1a",
  containerBackgroundDark: "333333",
  textColorDark: "f2f2f2",
  buttonBackgroundDark: "444444",
  buttonTextDark: "ffffff",
  linksDark: "3fa1e3",
  borderRadius: "4px",
  containerBorderRadius: "8px",
  titleFont: "sans",
  textFont: "sans",
  logoLight: null,
  logoDark: null,
  pageBackgroundImageLight: null,
  pageBackgroundImageDark: null,
  faviconLight: null,
  faviconDark: null,
  // added in the TwerkOS copy for the WorkOS controls (admin UI implementation spec §6)
  appearance: "system",
  logoDisplay: "logo",
  logoIconLight: null,
  logoIconDark: null,
  termsUrl: null,
  privacyUrl: null,
  customCss: null,
  signupEnabled: true,
};

/** Google Fonts the branding may name (no arbitrary font URLs); anything else is a generic family. */
export const FONTS = ["Inter", "Roboto", "Open Sans", "Lato", "Montserrat", "Poppins", "Source Sans 3", "Nunito", "Work Sans", "IBM Plex Sans", "DM Sans", "Manrope", "Merriweather", "Playfair Display"];

function fontVar(name: string): string {
  if (FONTS.includes(name)) return `"${name}", var(--authit-font-sans)`;
  return `var(--authit-font-${["serif", "mono"].includes(name) ? name : "sans"})`;
}

export function fontHref(names: string[]): string | null {
  const used = [...new Set(names.filter((n) => FONTS.includes(n)))];
  if (used.length === 0) return null;
  return `https://fonts.googleapis.com/css2?${used.map((n) => `family=${encodeURIComponent(n)}:wght@400;500;600;700`).join("&")}&display=swap`;
}

export function useThemeStyles(kcContext: KcContext) {
  let variables: typeof defaultAuthitThemeVariables & Record<string, unknown> = defaultAuthitThemeVariables;
  const customThemeValues = get(
    kcContext,
    'realm.attributes["_providerConfig.branding.login"]',
    "{}",
  );
  variables = { ...variables, ...JSON.parse(customThemeValues) };

  const appearance = variables.appearance;
  // Get initial color mode: the branding's preferred appearance, else the system's
  const getInitialMode = () => {
    if (appearance === "light" || appearance === "dark") return appearance;
    if (typeof window !== "undefined") {
      return window.matchMedia("(prefers-color-scheme: dark)").matches
        ? "dark"
        : "light";
    }
    return "light";
  };

  const [colorMode, setColorMode] = useState(getInitialMode);

  // Apply the selected mode to the document
  useEffect(() => {
    const mediaQuery = window.matchMedia("(prefers-color-scheme: dark)");

    const handleChange = (e: MediaQueryListEvent) => {
      if (appearance === "light" || appearance === "dark") return;
      const newMode = e.matches ? "dark" : "light";
      setColorMode(newMode);
      document.documentElement.classList.toggle("dark", newMode === "dark");
    };

    // Initial application of the mode
    document.documentElement.classList.toggle("dark", colorMode === "dark");

    // Listen for changes in system preference
    mediaQuery.addEventListener("change", handleChange);

    // Cleanup listener on unmount
    return () => mediaQuery.removeEventListener("change", handleChange);
  }, [colorMode]);

  const pageBackground =
    colorMode === "light"
      ? variables.pageBackgroundLight
      : variables.pageBackgroundDark;
  const containerBackground =
    colorMode === "light"
      ? variables.containerBackgroundLight
      : variables.containerBackgroundDark;
  const textColor =
    colorMode === "light" ? variables.textColorLight : variables.textColorDark;
  const buttonBackground =
    colorMode === "light"
      ? variables.buttonBackgroundLight
      : variables.buttonBackgroundDark;
  const buttonText =
    colorMode === "light"
      ? variables.buttonTextLight
      : variables.buttonTextDark;
  const links =
    colorMode === "light" ? variables.linksLight : variables.linksDark;

  const {
    borderRadius,
    containerBorderRadius,
    titleFont,
    textFont,
    logoLight,
    logoDark,
    pageBackgroundImageDark,
    pageBackgroundImageLight,
    faviconLight,
    faviconDark,
  } = variables;

  const outlineColor =
    colorMode === "light"
      ? lighten(0.4, `#${textColor}`)
      : darken(0.4, `#${textColor}`);
  const buttonHoverBackground = lighten(0.05, `#${buttonBackground}`);
  const pageBackgroundImage =
    colorMode === "light" ? pageBackgroundImageLight : pageBackgroundImageDark;
  const logo: null | string = colorMode === "light" ? logoLight : logoDark;
  const favicon: null | string =
    colorMode === "light" ? faviconLight : faviconDark;

  const cssVars = css`
    :root,
    * {
      --authit-page-background: #${pageBackground};
      --authit-container-background: #${containerBackground};
      --authit-text-color: #${textColor};
      --authit-outline-color: ${outlineColor};
      --authit-button-background: #${buttonBackground};
      --authit-button-hover-background: ${buttonHoverBackground};
      --authit-button-text: #${buttonText};
      --authit-links-color: #${links};
      --authit-border-radius: ${borderRadius};
      --authit-container-radius: ${containerBorderRadius};
      --authit-title-font: ${fontVar(titleFont)};
      --authit-text-font: ${fontVar(textFont)};
      --authit-page-background-image: url(${pageBackgroundImage});
    }
  `;

  const logoIcon: null | string = colorMode === "light" ? variables.logoIconLight : variables.logoIconDark;
  return {
    colorMode,
    cssVars,
    logo,
    favicon,
    logoIcon,
    logoDisplay: variables.logoDisplay as "icon" | "logo" | "none",
    termsUrl: variables.termsUrl as string | null,
    privacyUrl: variables.privacyUrl as string | null,
    customCss: variables.customCss as string | null,
    signupEnabled: variables.signupEnabled !== false,
    fontHref: fontHref([titleFont, textFont]),
  };
}
