/**
 * 外部登录（单点登录）的控制台入口。后端配置 ujcms.external-login.* 后，/api/env/backend-state 返回 externalLogin：
 * 登录页显示外部登录按钮（autoRedirect 时直接跳转），会话超时的重新登录框也显示这个按钮，退出后转到 logoutUrl。
 * 认证由二次开发的单点登录代码完成，完成后后端开一个控制台会话、写入会话 Cookie（HttpOnly），再转回控制台。
 */
export interface ExternalLogin {
  loginUrl: string;
  label?: string;
  autoRedirect: boolean;
  logoutUrl?: string;
}

// 主动退出后，下一次打开登录页不自动跳转：认证中心的登录状态还在，自动跳转会立刻又登录进来
const SKIP_AUTO_REDIRECT = 'ujcms-external-login-skip';

/** 外部登录地址，带上登录后要回到的控制台路由（redirect 参数） */
export const externalLoginHref = (login: ExternalLogin, redirect?: string | null): string => {
  if (!redirect) return login.loginUrl;
  const separator = login.loginUrl.includes('?') ? '&' : '?';
  return `${login.loginUrl}${separator}redirect=${encodeURIComponent(redirect)}`;
};

export const skipAutoRedirectOnce = (): void => {
  try {
    sessionStorage.setItem(SKIP_AUTO_REDIRECT, '1');
  } catch {
    // 浏览器禁用存储时只是会自动跳转
  }
};

/** 取出并清除“这一次不自动跳转”的标记 */
export const consumeSkipAutoRedirect = (): boolean => {
  try {
    const skip = sessionStorage.getItem(SKIP_AUTO_REDIRECT) != null;
    sessionStorage.removeItem(SKIP_AUTO_REDIRECT);
    return skip;
  } catch {
    return false;
  }
};
