import Cookies from 'js-cookie';

/**
 * 控制台的登录凭据放在服务端写入的会话 Cookie 里（HttpOnly）：页面里的脚本读不到它，也不需要读，
 * 浏览器自动把它带在 /api 的请求上。控制台自己不保存任何凭据。
 *
 * 控制台只做一件事：在每个请求上带这个自定义请求头。后端只在请求带着它、并且是同源请求时才采信 Cookie——
 * 别的网站的页面发不出自定义请求头，借不走已登录的会话。axios 之外发请求的地方（上传控件、fetch、XHR）
 * 都用 getAuthHeaders() 取请求头，新增一处时照此办理。
 */
export const CONSOLE_HEADER = 'X-Ujcms-Console';

/**
 * 定时器自动发出的请求带这个请求头：它不算操作员的操作，不推迟会话的闲置超时（闲置超时由服务端判断）。
 * axios 请求写 `{ background: true }` 即可，见 utils/request.ts
 */
export const BACKGROUND_HEADER = 'X-Ujcms-Background';

export const getAuthHeaders = (): Record<string, string> => ({ [CONSOLE_HEADER]: '1' });

/**
 * 旧版本把访问令牌和刷新令牌放在脚本读得到的 Cookie 里。升级后它们已经没有用处，启动时清除一次
 */
const LEGACY_TOKEN_COOKIES = ['jwt-access-token', 'jwt-access-at', 'jwt-refresh-token', 'jwt-refresh-at', 'jwt-session-timeout'];
export const removeLegacyTokens = (): void => {
  LEGACY_TOKEN_COOKIES.forEach((name) => Cookies.remove(name));
};
