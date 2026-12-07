import type { CurrentUser } from '#shared/types/api';
import { memberRequest } from '~/api/member';

export function useMember() {
  const user = useState<CurrentUser | null>('ujcms-member', () => null);
  const headers = useRequestHeaders(['cookie']);
  const event = useRequestEvent();

  async function refreshUser() {
    const response = await $fetch.raw<Partial<CurrentUser>>('/member-api/me', { headers: import.meta.server ? headers : undefined });
    // A token refresh during SSR must reach the real browser response.
    if (import.meta.server && event) {
      for (const cookie of response.headers.getSetCookie()) event.node.res.appendHeader('set-cookie', cookie);
      event.node.res.setHeader('Cache-Control', 'private, no-store');
    }
    user.value = response._data?.id ? (response._data as CurrentUser) : null;
  }

  async function logout() {
    await memberRequest('logout', {});
    user.value = null;
  }

  return { user, refreshUser, logout };
}
