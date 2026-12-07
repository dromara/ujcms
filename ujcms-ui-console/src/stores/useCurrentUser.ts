import { reactive, readonly } from 'vue';
import type { RouteRecordRaw } from 'vue-router';
import { useAppStateStore } from '@/stores/appStateStore';
import { accountLogin, accountLogout, queryBackendState, verifySecondFactorCode } from '@/api/login';
import { noteInstalled } from '@/api/install';
import { useSysConfigStore } from '@/stores/sysConfigStore';
import { usePreferencesStore } from '@/stores/preferencesStore';
import { removeAllEditorDrafts } from '@/components/Tinymce/draft';
import type { LoginParam, SecondFactorVerifyParam } from '@/api/login';
import { skipAutoRedirectOnce } from '@/utils/externalLogin';
import type { ExternalLogin } from '@/utils/externalLogin';

export interface CurrentUser {
  databaseType?: string;
  username?: string;
  avatar?: string;
  rank: number;
  permissions?: string[];
  grantPermissions?: string[];
  globalPermission: boolean;
  allChannelPermission: boolean;
  allArticlePermission: boolean;
  allStatusPermission: boolean;
  dataScope: number;
  /** 所在组织：没有全局数据权限时，批量录入、导入用户只能放在这个组织及其下级 */
  orgId?: string;
  loginDate?: Date;
  loginIp?: string;
  dataMigrationEnabled: boolean;
  lockedPermissions: string[];
  commercialTier: number;
  /** 控制台有自己的访问地址（ujcms.security.console-origin）：前台页面不在这个地址下，预览要从站点自己的地址打开 */
  consoleIsolated: boolean;
  /** 演示站的只读账号（ujcms.demo=true 且 ID 为 10）：只能查看，修改操作一律被后端拒绝 */
  readOnlyDemo: boolean;
  /** 外部登录（单点登录）入口，后端配置了 ujcms.external-login.console-login-url 时才有 */
  externalLogin?: ExternalLogin;
}

const defaultUser: CurrentUser = {
  rank: 32767,
  globalPermission: false,
  allChannelPermission: true,
  allArticlePermission: true,
  allStatusPermission: false,
  dataScope: 4,
  dataMigrationEnabled: false,
  lockedPermissions: [],
  commercialTier: 0,
  consoleIsolated: false,
  readOnlyDemo: false,
};

// 用副本：reactive(defaultUser) 会把登录用户的值写进 defaultUser 本身，登出时的 setCurrentUser(defaultUser) 就成了自己赋给自己
const state = reactive<CurrentUser>({ ...defaultUser });

const setCurrentUser = (user: CurrentUser): void => {
  Object.assign(state, user);
};

/** 复位为未登录：逐个删掉登录用户的字段（Object.assign 只会覆盖，删不掉 username 这类默认值里没有的字段） */
const clearCurrentUser = (): void => {
  Object.keys(state).forEach((key) => delete (state as any)[key]);
  Object.assign(state, defaultUser);
  useAppStateStore().setSignedIn(false);
};

export const currentUser = readonly(state);

// 登录成功后登录凭据在服务端写入的 HttpOnly 会话 Cookie 里，这里没有任何东西要保存。
// 开启双因子认证时，口令通过后返回 status 1020（result 含 mfaToken、maskedMobile），此时尚未登录，
// 需再经 verifySecondFactor 提交短信验证码才算登录；1010 / 1011 须先修改密码，result 含 changeToken。
export const login = async (params: LoginParam): Promise<any> => accountLogin(params);

export const verifySecondFactor = async (params: SecondFactorVerifyParam): Promise<any> => verifySecondFactorCode(params);

/**
 * 退出登录。会话在服务端，必须等退出接口答复了才算退出：凭据在 HttpOnly 的 Cookie 里，这里删不掉它，
 * 不等答复就离开页面的话，会话可能还在。接口失败时照样清掉本地的状态。
 */
export const logout = async (): Promise<void> => {
  try {
    await accountLogout();
  } catch {
    // 会话已经结束、网络不通：本地照样退出
  }
  // 富文本的本地草稿是正文内容：不留给下一个用这台电脑的人
  removeAllEditorDrafts();
  clearCurrentUser();
  // 个人偏好随账号：登出即复位（清除写在 :root 上的主题色变量）
  usePreferencesStore().seed();
};

/**
 * 用户主动退出。配置了外部登录的退出地址时转到那里（认证中心的退出），返回 true；否则返回 false，由调用方回到登录页，
 * 并且下一次打开登录页不自动跳转外部登录——认证中心的登录状态还在，自动跳转会立刻又登录进来。
 */
export const signOut = async (): Promise<boolean> => {
  const external = state.externalLogin;
  await logout();
  if (external?.logoutUrl) {
    window.location.href = external.logoutUrl;
    return true;
  }
  if (external?.autoRedirect) {
    skipAutoRedirectOnce();
  }
  return false;
};

/**
 * 会话已在服务端结束（刚修改了自己的密码，这个账号在各处的登录全部结束）：就地重新登录，不离开当前页面，
 * 没保存的修改还在。当前用户的信息留着：重新登录框要显示是哪个账号。登录框是挂在 App.vue 下的 ReLoginDialog，
 * 由 loginBoxDisplay 驱动；会话闲置超时、被强制下线时由 request.ts 在接口答复 401 时弹出同一个框。
 */
export const reLogin = (): void => {
  const appState = useAppStateStore();
  if (appState.messageBoxDisplay) {
    ElMessageBox.close();
  }
  appState.setLoginBoxDisplay(true);
};

/**
 * 取当前登录状态（/env/backend-state）。登录状态在服务端：控制台不保存凭据，是否已登录只凭这里的答复。
 *
 * @returns 已登录时返回用户信息；未登录返回 undefined
 */
export const fetchCurrentUser = async (): Promise<any> => {
  const user = await queryBackendState();
  noteInstalled(user?.installed !== false);
  // 未登录时答复里只有安装状态和外部登录入口（登录页要用），没有用户名
  if (!user?.username) {
    clearCurrentUser();
    if (user?.externalLogin) {
      state.externalLogin = user.externalLogin;
    }
    return undefined;
  }
  setCurrentUser({
    databaseType: user.databaseType,
    username: user.username,
    avatar: user.avatar,
    rank: user.rank,
    permissions: user.permissions,
    grantPermissions: user.grantPermissions,
    globalPermission: user.globalPermission,
    allChannelPermission: user.allChannelPermission,
    allArticlePermission: user.allArticlePermission,
    allStatusPermission: user.allStatusPermission,
    dataScope: user.dataScope,
    orgId: user.orgId,
    loginDate: user.loginDate,
    loginIp: user.loginIp,
    dataMigrationEnabled: user.dataMigrationEnabled,
    lockedPermissions: user.lockedPermissions,
    commercialTier: user.commercialTier,
    consoleIsolated: user.consoleIsolated === true,
    readOnlyDemo: user.readOnlyDemo === true,
    externalLogin: user.externalLogin,
  });
  useAppStateStore().setSignedIn(true);
  // 控制台偏好随 backend-state 下发（侧栏风格、主题色、首页设置）及安装默认外观（console-shell D7），外壳首屏即按偏好绘制
  usePreferencesStore().seed(user.preferences, user.console);
  // /env/config strips admin-only security fields (ssrfList, password
  // aging policy, login-attempt thresholds). Now that the session is
  // authenticated, pull them from /backend/core/config so TinyMCE's
  // image-fetch SSRF check and password forms see the real values.
  useSysConfigStore().enrichForAdmin();
  return user;
};

function includes(arr: string[] | undefined, str: string): boolean {
  if (arr == null) {
    return false;
  }
  return arr.includes(str) || arr.includes('*');
}

export const hasCurrentUser = (): boolean => state.username !== undefined;
export const isUnlocked = (permission?: string): boolean => !permission || !includes(state.lockedPermissions, permission);
export const hasPermission = (permission?: string): boolean => !permission || includes(state.permissions, permission);
/** 是否缺少权限（true = 无权；语义反转以便直接绑定 :disabled）。 */
export const perm = (permission?: string): boolean => !hasPermission(permission);
// 社区版（commercialTier===0）预览模式下被锁定的商业功能：入口展示徽标，点击进入功能介绍页。
// 商业版（commercialTier>=1）对更高级别功能保持隐藏，本函数恒为 false。
export const isCommercialLocked = (permission?: string): boolean =>
  state.commercialTier === 0 && permission != null && !isUnlocked(permission);
// importData:*（数据迁移，T1）在商业级别之上再受 ujcms.data-migration-enabled 开关控制：社区版照常出锁定徽标进介绍页，
// 商业版只在已解锁且开关开启时显示
export const isShowPerm = (permission?: string): boolean =>
  permission?.startsWith('importData:')
    ? isCommercialLocked(permission) || (isUnlocked(permission) && state.dataMigrationEnabled)
    : isUnlocked(permission) || isCommercialLocked(permission);
// 分组（含 /stat 的二级分组）的可见性由子项推导：任一子项可见则分组可见，子项全不可见则分组隐藏。
// menu.* 分组码只用于社区版分组行的商业徽标，不参与可见性——角色 CSV 里的分组码是保存时的快照，
// 菜单项跨组移动后旧角色缺目标组的码，若以码判断会让该项从侧栏消失（console-menu 规约）。
export const isShowMenu = (route: RouteRecordRaw): boolean => {
  if (route.meta?.hidden) {
    return false;
  }
  if (route.children?.length) {
    return route.children.some((child) => isShowMenu(child));
  }
  return hasPermission(route.meta?.requiresPermission) && isShowPerm(route.meta?.requiresPermission);
};
// 级别区块展示判断：社区版全部展示用于推广，商业版只展示已购级别
export const isShowTier = (tier: number): boolean => state.commercialTier === 0 || state.commercialTier >= tier;
