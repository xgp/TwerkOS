'use server';
import { signOut, switchToOrganization } from '@workos-inc/authkit-nextjs';
export async function switchOrg(formData: FormData) {
  await switchToOrganization(String(formData.get('organizationId')), { returnTo: '/' });
}
export async function doSignOut() { await signOut(); }
