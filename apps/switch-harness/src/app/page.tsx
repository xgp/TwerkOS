import { withAuth, getWorkOS } from '@workos-inc/authkit-nextjs';
import { decodeJwt } from 'jose';
import { switchOrg, doSignOut } from './actions';

export default async function Home() {
  const { user, organizationId, role, permissions, sessionId, accessToken } = await withAuth();
  if (!user) return (<main><h1 id="state">signed-out</h1><a id="login" href="/login">Sign in</a></main>);
  const memberships = await getWorkOS().userManagement.listOrganizationMemberships({ userId: user.id });
  return (
    <main>
      <h1 id="state">signed-in</h1>
      <dl>
        <dt>email</dt><dd id="email">{user.email}</dd>
        <dt>sid</dt><dd id="sid">{sessionId}</dd>
        <dt>org</dt><dd id="org">{organizationId ?? ''}</dd>
        <dt>role</dt><dd id="role">{role ?? ''}</dd>
        <dt>token iat</dt><dd id="iat">{accessToken ? String(decodeJwt(accessToken).iat) : ''}</dd>
        <dt>permissions</dt><dd id="permissions">{(permissions ?? []).join(',')}</dd>
      </dl>
      {memberships.data.map((m) => (
        <form key={m.id} action={switchOrg}>
          <input type="hidden" name="organizationId" value={m.organizationId} />
          <button type="submit" data-org-name={m.organizationName}>Switch to {m.organizationName}</button>
        </form>
      ))}
      <form action={doSignOut}><button id="signout" type="submit">Sign out</button></form>
    </main>
  );
}
