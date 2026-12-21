import React from 'react';
import { createRoot } from 'react-dom/client';
import { AuthKitProvider, useAuth } from '@workos-inc/authkit-react';

// The suite sets window.__AUTHKIT_CFG with Playwright's addInitScript:
// { clientId, apiHostname, port, https, devMode }. Opened by hand, the query string can set them:
// ?clientId=client_…&apiHostname=localhost&port=8090&https=false
const q = new URLSearchParams(location.search);
const cfg = window.__AUTHKIT_CFG ?? {
  clientId: q.get('clientId') ?? undefined,
  apiHostname: q.get('apiHostname') ?? undefined,
  port: q.get('port') ? Number(q.get('port')) : undefined,
  https: q.get('https') ? q.get('https') === 'true' : undefined,
};
const APP = `${location.origin}/`;

function App() {
  const auth = useAuth();
  // the suite calls the hook's functions (getAccessToken, switchToOrganization) through this
  window.__authkit = auth;
  const { isLoading, user, sessionId, signIn, signOut } = auth;
  if (isLoading) return <p id="status">loading</p>;
  return (
    <div>
      <p id="status">{user ? 'signed-in' : 'signed-out'}</p>
      <p id="user">{user?.email ?? ''}</p>
      <p id="session">{sessionId ?? ''}</p>
      <button id="sign-in" onClick={() => signIn()}>Sign in</button>
      <button id="sign-out" onClick={() => signOut({ returnTo: APP })}>Sign out</button>
    </div>
  );
}

createRoot(document.getElementById('root')).render(
  <AuthKitProvider
    clientId={cfg.clientId}
    apiHostname={cfg.apiHostname}
    port={cfg.port}
    https={cfg.https}
    devMode={cfg.devMode}
    redirectUri={APP}
    onRefreshFailure={() => { window.__authkitRefreshFailures = (window.__authkitRefreshFailures ?? 0) + 1; }}
  >
    <App />
  </AuthKitProvider>
);
