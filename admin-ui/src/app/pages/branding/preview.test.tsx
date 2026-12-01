import { describe, expect, it } from "vitest";
import { render, screen } from "@testing-library/react";
import { DEFAULTS, PagePreview } from "./preview";

const button = () => document.querySelector('[data-element="primary-button"]') as HTMLElement;
const background = () => screen.getByTestId("page-preview");

describe("PagePreview", () => {
  it("uses the theme's defaults when nothing is set", () => {
    render(<PagePreview login={{}} page="sign-in" mode="light" displayName="Acme" />);
    expect(button().style.backgroundColor).toBe(hexToRgb(DEFAULTS.buttonBackgroundLight!));
  });

  it("follows the draft's light and dark colours", () => {
    const login = { buttonBackgroundLight: "e11d48", buttonBackgroundDark: "22c55e", pageBackgroundDark: "111827" };
    const { unmount } = render(<PagePreview login={login} page="sign-in" mode="light" displayName="Acme" />);
    expect(button().style.backgroundColor).toBe("rgb(225, 29, 72)");
    unmount();
    render(<PagePreview login={login} page="sign-in" mode="dark" displayName="Acme" />);
    expect(button().style.backgroundColor).toBe("rgb(34, 197, 94)");
    expect(background().style.backgroundColor).toBe("rgb(17, 24, 39)");
  });

  it("shows the logo by the logo display setting, and hides sign-up when it is off", () => {
    const { rerender } = render(<PagePreview login={{ logoLight: "/realms/x/workos/assets/a" }} page="sign-in" mode="light" displayName="Acme" />);
    expect(screen.getByTestId("preview-logo").getAttribute("src")).toBe("/realms/x/workos/assets/a");
    expect(screen.queryByText("Sign up")).toBeTruthy();
    rerender(<PagePreview login={{ logoLight: "/realms/x/workos/assets/a", logoDisplay: "none", signupEnabled: false }} page="sign-in" mode="light" displayName="Acme" />);
    expect(screen.queryByTestId("preview-logo")).toBeNull();
    expect(screen.queryByText("Sign up")).toBeNull();
  });
});

function hexToRgb(h: string) {
  const n = parseInt(h, 16);
  return `rgb(${(n >> 16) & 255}, ${(n >> 8) & 255}, ${n & 255})`;
}
