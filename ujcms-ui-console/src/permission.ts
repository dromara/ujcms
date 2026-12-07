import NProgress from 'nprogress';
import 'nprogress/nprogress.css';
import type { RouteLocationNormalized } from 'vue-router';
import i18n from '@/i18n';
import { hasCurrentUser, fetchCurrentUser, hasPermission, isCommercialLocked } from '@/stores/useCurrentUser';
import { isSystemInstalled } from '@/api/install';
import router from './router';

NProgress.configure({ showSpinner: false });

const LOGIN_PATH = '/login';
const INSTALL_PATH = '/install';

/**
 * 是否已登录。登录状态在服务端（凭据在 HttpOnly 的会话 Cookie 里，脚本读不到），控制台只能问：
 * 已经取到当前用户的不再问，否则向 /env/backend-state 取一次。请求失败（网络不通）按未登录处理
 */
const isSignedIn = async (): Promise<boolean> => {
  if (hasCurrentUser()) return true;
  try {
    return (await fetchCurrentUser()) != null;
  } catch {
    return false;
  }
};

router.beforeEach(async (to: RouteLocationNormalized) => {
  // 不需要权限
  if (!to.meta?.requiresPermission) {
    if (to.path === LOGIN_PATH) {
      // 已登录状态访问登录页面，跳转到首页
      if (await isSignedIn()) return '/';
      // 未安装系统（install-flow D2）：登录页让位安装向导。
      // 探测结果粘滞缓存（已安装即不再发请求），失败视为已安装（fail-open）
      if (!(await isSystemInstalled())) return INSTALL_PATH;
    }
    // 已安装后访问安装页回登录
    if (to.path === INSTALL_PATH && (await isSystemInstalled())) return LOGIN_PATH;
    NProgress.start();
    return true;
  }
  // 需要权限。redirect 用 fullPath（带查询串，由 vue-router 编码）：构建器等页面的路由参数
  // （?page=&region=）在重新登录后必须原样带回，否则落回缺参错误页
  const toLogin = { path: LOGIN_PATH, query: { redirect: to.fullPath } };
  NProgress.start();
  // 未登录，跳转到登录页面（未安装系统则跳安装向导）
  if (!(await isSignedIn())) {
    NProgress.done();
    if (!(await isSystemInstalled())) return INSTALL_PATH;
    return toLogin;
  }
  // 没有权限
  if (!hasPermission(to.meta?.requiresPermission)) {
    NProgress.done();
    if (to.path === '/') {
      return '/403';
    }
    return '/';
  }
  // 社区版预览模式：被锁定的商业功能跳转到功能介绍页（覆盖菜单点击、深链与编程式跳转）
  if (isCommercialLocked(to.meta?.requiresPermission)) {
    NProgress.done();
    return { path: '/commercial-feature', query: { perm: to.meta?.requiresPermission } };
  }
  return true;
});

router.afterEach((to: RouteLocationNormalized) => {
  document.title = getPageTitle(to.meta.title);
  NProgress.done();
});

function getPageTitle(pageTitle?: string): string {
  const {
    global: { t },
  } = i18n;
  // VITE_APP_TITLE 可固定站点自定义标题；未设置时随控制台语言
  const title = import.meta.env.VITE_APP_TITLE || t('app.title');
  if (pageTitle) {
    return `${t(pageTitle)} - ${title}`;
  }
  return `${title}`;
}
