import type { ApiBody } from '#shared/types/api';

interface Tokens {
  accessToken: string;
  refreshToken: string;
}

interface LoginResult extends Partial<Tokens> {
  /** Sent with status 1010 / 1011: lets this login set a new password without typing the old one again. */
  changeToken?: string;
}

// A deliberately small gateway: the member's tokens stay in HttpOnly session cookies and never enter the Vue
// state, SSR payload, localStorage, or browser responses.
const endpoints: Record<string, string> = {
  'GET me': '/user/me',
  'POST login': '/auth/jwt/login',
  'POST logout': '/auth/jwt/logout',
  'POST mfa/send': '/auth/jwt/mfa/send',
  'POST mfa/verify': '/auth/jwt/mfa/verify',
  'POST register': '/register',
  'POST sms/email': '/sms/email',
  'POST sms/mobile': '/sms/mobile',
  'POST message-board': '/message-board',
  'PUT password': '/update-password',
};

const UNAVAILABLE = '服务暂时不可用，请稍后重试。';

export default defineEventHandler(async (event) => {
  const action = getRouterParam(event, 'path') ?? '';
  const method = event.method;
  const endpoint = endpoints[`${method} ${action}`];
  if (!endpoint) throw createError({ statusCode: 404 });
  setHeader(event, 'Cache-Control', 'private, no-store');

  // JSON-only writes and same-origin validation protect the cookie session
  // against CSRF, including login CSRF. The gateway has no CORS allowance.
  if (method !== 'GET') {
    const origin = getHeader(event, 'origin');
    if ((origin && origin !== getRequestURL(event).origin) || !getHeader(event, 'content-type')?.startsWith('application/json')) {
      throw createError({ statusCode: 403, message: '请求来源无效，请刷新后重试。' });
    }
  }

  const secure = getRequestURL(event).protocol === 'https:';
  const cookieOptions = { httpOnly: true, sameSite: 'lax' as const, secure, path: '/' };
  // Over HTTPS the names take the `__Host-` prefix: a browser accepts such a cookie only with Secure, Path=/ and
  // no Domain, so a sibling subdomain (or a plain-HTTP page of this host) cannot plant or overwrite the session.
  // The prefix needs Secure, so plain-HTTP development keeps the bare names.
  const prefix = secure ? '__Host-' : '';
  const names = { access: `${prefix}ujcms-access`, refresh: `${prefix}ujcms-refresh`, change: `${prefix}ujcms-change` };
  const clearSession = () => {
    deleteCookie(event, names.access, cookieOptions);
    deleteCookie(event, names.refresh, cookieOptions);
  };
  const saveSession = (tokens: Tokens) => {
    setCookie(event, names.access, tokens.accessToken, cookieOptions);
    setCookie(event, names.refresh, tokens.refreshToken, cookieOptions);
  };
  let accessToken = getCookie(event, names.access);
  const refreshToken = getCookie(event, names.refresh);
  const changeToken = getCookie(event, names.change);
  const body = method === 'GET' ? undefined : await readBody<Record<string, unknown>>(event);
  // `undefined` means the backend could not be reached or answered 5xx: a passing fault. The member is still
  // logged in, so the tokens are kept — throwing them away would force a new login after every backend restart.
  const upstream = async (path: string, requestMethod: string, data?: unknown, token?: string): Promise<Response | undefined> => {
    try {
      const response = await fetch(`${backendOrigin()}/api${path}`, {
        method: requestMethod,
        headers: {
          accept: 'application/json',
          'accept-language': getHeader(event, 'accept-language') ?? 'zh-CN',
          ...clientHeaders(event),
          ...(data ? { 'content-type': 'application/json' } : {}),
          ...(token ? { authorization: `Bearer ${token}` } : {}),
        },
        body: data ? JSON.stringify(data) : undefined,
        signal: AbortSignal.timeout(15_000),
      });
      return response.status >= 500 ? undefined : response;
    } catch {
      return undefined;
    }
  };
  const unavailable = () => {
    if (action === 'me') return {};
    setResponseStatus(event, 503);
    return { status: 503, message: UNAVAILABLE };
  };

  if (action === 'logout') {
    // Ends this login only: the member's other devices stay signed in.
    clearSession();
    if (refreshToken) await upstream(endpoint, 'POST', { refreshToken });
    return { status: 0 };
  }
  if (action === 'me' && !accessToken && !refreshToken) return {};

  // A login that answered 1010 / 1011 left a change token in a cookie: the new password goes with it and needs
  // neither the old password nor a session. Without one, changing the password is the signed-in member's own act.
  const forcedChange = action === 'password' && !!changeToken;
  const authenticated = action === 'me' || action === 'message-board' || (action === 'password' && !forcedChange);
  let payload: unknown = body;
  if (action === 'login') payload = { ...body, browser: true };
  if (forcedChange) payload = { changeToken, newPassword: body?.newPassword };

  let response = await upstream(endpoint, method, payload, authenticated ? accessToken : undefined);
  if (!response) return unavailable();
  if (authenticated && response.status === 401 && refreshToken) {
    // The access token has expired: trade the refresh token for a new pair and try once more. Each refresh token
    // works once; when two requests of the same page refresh together the backend hands both the same new pair.
    const refreshed = await upstream('/auth/jwt/refresh-token', 'POST', { refreshToken });
    if (!refreshed) return unavailable();
    const result = (await refreshed.json()) as ApiBody<Tokens>;
    if (refreshed.ok && result.status === 0 && result.result?.accessToken && result.result.refreshToken) {
      accessToken = result.result.accessToken;
      saveSession(result.result);
      response = await upstream(endpoint, method, payload, accessToken);
      if (!response) return unavailable();
    } else {
      // The backend said so itself: this login has ended (signed out elsewhere, idle too long, password changed).
      clearSession();
    }
  }
  if (response.status === 401) {
    clearSession();
    if (action === 'me') return {};
  }
  // Never relay backend stack traces or token-bearing bodies.
  const result = (await response.json()) as ApiBody<LoginResult>;
  if (!response.ok) {
    setResponseStatus(event, response.status);
    return { status: response.status, message: result.message || '请求失败，请稍后重试。' };
  }
  if ((action === 'login' || action === 'mfa/verify') && result.status === 0 && result.result?.accessToken && result.result.refreshToken) {
    saveSession({ accessToken: result.result.accessToken, refreshToken: result.result.refreshToken });
    return { status: 0 };
  }
  if ((action === 'login' || action === 'mfa/verify') && result.result?.changeToken) {
    // 1010 (must change the password first) / 1011 (password expired). The token is good for ten minutes and for
    // one change; like the session it stays out of the page.
    setCookie(event, names.change, result.result.changeToken, { ...cookieOptions, maxAge: 600 });
    return { status: result.status, message: result.message };
  }
  if (forcedChange && result.status === 0) deleteCookie(event, names.change, cookieOptions);
  return result;
});
