// The first module to run: oidc-spa must see the authorization response before anything else does.
import { oidcEarlyInit } from "oidc-spa/core";

const { shouldLoadApp } = oidcEarlyInit({
  BASE_URL: import.meta.env.BASE_URL,
  // The page forbids framing (CSP frame-ancestors 'none'), so silent restoration cannot use an iframe.
  sessionRestorationMethod: "full page redirect",
});

if (shouldLoadApp) {
  import("./bootstrap");
}
