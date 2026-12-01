/** Light, dark or the system's choice; remembered in this browser only. */
export type Appearance = "system" | "light" | "dark";
const KEY = "twerkos.appearance";

export function getAppearance(): Appearance {
  try {
    const v = localStorage.getItem(KEY);
    return v === "light" || v === "dark" ? v : "system";
  } catch {
    return "system";
  }
}

export function applyAppearance(a: Appearance) {
  try {
    if (a === "system") localStorage.removeItem(KEY);
    else localStorage.setItem(KEY, a);
  } catch {
    /* storage unavailable: still apply for this page */
  }
  const dark = a === "dark" || (a === "system" && window.matchMedia("(prefers-color-scheme: dark)").matches);
  // switch every colour at once rather than animating each control through its transition
  const root = document.documentElement;
  root.classList.add("theme-switching");
  root.classList.toggle("dark", dark);
  requestAnimationFrame(() => requestAnimationFrame(() => root.classList.remove("theme-switching")));
}

/** Applies the remembered appearance and follows the system while on "system". */
export function initAppearance() {
  applyAppearance(getAppearance());
  window.matchMedia("(prefers-color-scheme: dark)").addEventListener("change", () => {
    if (getAppearance() === "system") applyAppearance("system");
  });
}
