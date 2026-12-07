import { h } from 'vue';
import axios from 'axios';
import dayjs from 'dayjs';
import i18n, { getLocaleHeaders } from '@/i18n';
import { BACKGROUND_HEADER, getAuthHeaders } from '@/utils/auth';
import { getSiteHeaders } from '@/utils/common';
import { useCurrentSiteStore } from '@/stores/currentSiteStore';
import { useAppStateStore } from '@/stores/appStateStore';

const {
  global: { t },
} = i18n;

/**
 * 接口答复 401：登录会话已经结束（闲置超时、到期、被强制下线、在别处改了密码）。
 * 已经登录过的，就地弹出重新登录框（App.vue 下的 ReLoginDialog），不离开当前页面，没保存的内容还在；
 * 还没有取到当前用户的（会话在打开页面之前就结束了），刷新页面，由路由守卫带到登录页。
 */
const handleUnauthorized = () => {
  const appState = useAppStateStore();
  if (appState.signedIn) {
    if (appState.messageBoxDisplay) {
      ElMessageBox.close();
    }
    appState.setLoginBoxDisplay(true);
  } else if (!appState.loginBoxDisplay) {
    window.location.reload();
  }
};

/** 敏感操作须先再次验证口令（后端的 @RecentLogin）：按异常的类名识别 */
const RECENT_LOGIN_REQUIRED = 'com.ujcms.cms.core.web.support.RecentLoginRequiredException';

let confirmWaiters: Array<(confirmed: boolean) => void> = [];
/**
 * 弹出再次验证框（App.vue 下的 ConfirmPasswordDialog），等操作员验证口令。同时被挡回的几个请求共用一个框。
 *
 * @returns 是否验证通过。取消时为 false
 */
export const requestPasswordConfirm = (): Promise<boolean> =>
  new Promise((resolve) => {
    confirmWaiters.push(resolve);
    useAppStateStore().setConfirmBoxDisplay(true);
  });
/** 再次验证框关闭时调用：把结果交给等着的请求 */
export const settlePasswordConfirm = (confirmed: boolean): void => {
  useAppStateStore().setConfirmBoxDisplay(false);
  const waiters = confirmWaiters;
  confirmWaiters = [];
  waiters.forEach((resolve) => resolve(confirmed));
};

declare module 'axios' {
  interface AxiosRequestConfig {
    /** 定时器自动发出的请求（轮询）：不算操作员的操作，不推迟会话的闲置超时。新增一个定时请求时必须写上 */
    background?: boolean;
    /** 调用方自己处理 401（安装令牌在程序重启后失效）：不弹重新登录框、不刷新页面，其它错误照常提示 */
    own401?: boolean;
    /** 已经为这个请求做过一次再次验证：再被挡回就不再弹框，免得循环 */
    passwordConfirmed?: boolean;
  }
}

const service = axios.create({
  baseURL: import.meta.env.VITE_BASE_API,
  timeout: 30000,
});

/**
 * 定时器的回调里发出的请求一律算定时请求：`setInterval(() => inBackground(poll), 3000)`。
 * 回调里同步发起的请求（第一个 await 之前的）都会带上声明，不必给每个接口函数加参数。
 * 新增一个会发请求的定时器时必须这样包一层，否则会话的闲置超时永远不会发生
 * （scripts/check-console-timers.mjs 在 lint 时检查）。
 */
let backgroundDepth = 0;
export const inBackground = <T>(fn: () => T): T => {
  backgroundDepth += 1;
  try {
    return fn();
  } finally {
    backgroundDepth -= 1;
  }
};
// 各个请求方法（get、post…）都同步地落到 request 上：在这里按当时是否处在定时回调里打上标记
const originalRequest = service.request.bind(service);
service.request = ((config: any) => originalRequest(backgroundDepth > 0 ? { ...config, background: true } : config)) as typeof service.request;

service.interceptors.request.use(
  (config) => {
    // 闲置超时由服务端判断。定时请求带上声明，服务端就不把它算作操作；
    // 未读数轮询每分钟一次，算作操作的话闲置超时永远不会发生
    const background = config.background ? { [BACKGROUND_HEADER]: '1' } : {};
    config.headers = { ...config.headers, ...getAuthHeaders(), ...background, ...getSiteHeaders(), ...getLocaleHeaders() };
    return config;
  },
  (error) => Promise.reject(error),
);

export interface ErrorInfo {
  message?: string;
  path?: string;
  error?: string;
  exception?: string;
  /** 5xx 错误编号（DisclosureErrorAttributes）：与服务器日志、模板管理「最近错误」中的编号一致 */
  errorId?: string;
  trace?: string;
  timestamp?: Date;
  status?: number;
}

/** 当前正在显示的微信接口错误提示，用于合并同一页面并发请求产生的相同提示 */
let openWechatAlert: string | undefined;

/**
 * 演示站只读账号的修改操作被拒绝（ujcms.demo=true，后端的 BackendInterceptor）：按异常的类名识别，不看随语言变化的 message。
 * 类名由后端的 BackendInterceptorTest 固定
 */
const DEMO_USER_FORBIDDEN = 'com.ujcms.cms.core.web.support.DemoUserForbiddenException';
/** “演示账号不能保存”的提示是否正在显示：一次保存可能同时发出几个请求，只弹一个 */
let demoReadOnlyOpen = false;

export const handleError = ({ timestamp, message, path, error, exception, errorId, trace, status }: ErrorInfo): void => {
  if (exception === 'com.ujcms.cms.core.web.support.SiteForbiddenException') {
    //没有当前站点权限，清空站点信息，刷新页面以获取默认站点
    useCurrentSiteStore().setCurrentSiteId(null);
    window.location.reload();
  } else if (exception === 'com.ujcms.cms.commercial.t3.component.WechatApiException') {
    // 微信接口错误：后端已生成含错误码与处理建议的提示，只显示提示，不显示堆栈。
    // 列表页会同时请求列表和数量，同一提示只弹一次
    if (openWechatAlert !== message) {
      openWechatAlert = message;
      const reset = () => (openWechatAlert = undefined);
      ElMessageBox.alert(message, { type: 'warning' }).then(reset, reset);
    }
  } else if (exception === 'com.ujcms.common.web.exception.LogicException') {
    ElMessageBox.alert(message, { type: 'warning' });
  } else if (exception === DEMO_USER_FORBIDDEN) {
    // 只说明演示账号不能保存，不显示 403 和请求地址；除了关闭没有别的可点
    if (!demoReadOnlyOpen) {
      demoReadOnlyOpen = true;
      const reset = () => (demoReadOnlyOpen = false);
      const body = [h('p', null, t('error.demoReadOnly'))];
      // 居中：消息区按内容收窄，不居中时演示站的二维码偏在左侧
      ElMessageBox({ title: t('error.demoReadOnly.title'), message: h('div', { class: 'text-center' }, body), confirmButtonText: t('close'), center: true }).then(reset, reset);
    }
  } else if (exception === RECENT_LOGIN_REQUIRED) {
    // 不经 axios 的请求（上传控件等）被挡回：验证之后请操作员再点一次，这里没法替他重发
    requestPasswordConfirm().then((confirmed) => {
      if (confirmed) {
        ElMessage.success(t('confirmPassword.retry'));
      }
    });
  } else if (status === 401) {
    handleUnauthorized();
  } else if (status === 404) {
    ElMessageBox({
      title: t('error.title'),
      type: 'warning',
      message: h('div', null, [h('p', { class: 'text-lg' }, t('error.notFound')), message ? h('p', { class: 'mt-2' }, message) : null]),
    });
  } else if (status === 403) {
    ElMessageBox({
      title: String(status),
      message: h('div', null, [h('p', { class: 'text-lg' }, t('error.forbidden')), h('p', { class: 'mt-2' }, path), h('p', { class: 'mt-2' }, message)]),
    });
  } else {
    ElMessageBox({
      title: t('error.title'),
      message: h('div', null, [
        h('h', null, [h('span', { class: 'text-4xl' }, status), h('span', { class: ['ml-2', 'text-xl'] }, error)]),
        h('p', { class: 'mt-2' }, dayjs(timestamp).format('YYYY-MM-DD HH:mm:ss')),
        h('p', { class: 'mt-2' }, path),
        h('p', { class: 'mt-2' }, message),
        h('p', { class: 'mt-2' }, exception),
        errorId ? h('p', { class: 'mt-2' }, `${t('error.id')}${t('punct.colon')}${errorId}`) : null,
        h('pre', { class: 'mt-2' }, [h('code', { class: ['whitespace-pre-wrap'] }, trace)]),
      ]),
      customStyle: { maxWidth: '100%' },
    });
  }
};

/**
 * responseType 为 blob 的请求（文件下载）失败时，错误响应体同样是 Blob：解析出其中的 JSON 再按普通错误提示。
 * 这类请求须带 skipErrorHandler，由调用方 catch 后交给本函数
 */
export const handleBlobError = async (e: any): Promise<void> => {
  let data = e?.response?.data;
  if (data instanceof Blob) {
    try {
      data = JSON.parse(await data.text());
    } catch {
      data = undefined;
    }
  }
  if (data != null && typeof data === 'object') {
    handleError(data);
    return;
  }
  handleError({ status: e?.response?.status });
};

/**
 * 上传控件（el-upload）的失败回调：服务器的 JSON 错误照常提示；代理返回的 HTML 错误页（如 Nginx 的 413）、
 * 网络中断时，el-upload 给的不是 JSON，按状态码提示，不能什么都不显示
 */
export const handleUploadError = (error: any): void => {
  let data: any;
  try {
    data = JSON.parse(error?.message);
  } catch {
    data = undefined;
  }
  if (data != null && typeof data === 'object') {
    handleError(data);
    return;
  }
  const status = error?.status;
  if (status === 413) {
    ElMessageBox.alert(t('error.proxyTooLarge'), t('error.title'), { type: 'warning' });
  } else if (!status) {
    ElMessageBox.alert(t('error.network'), t('error.title'), { type: 'warning' });
  } else {
    handleError({ status });
  }
};

service.interceptors.response.use(
  (response) => response,
  (e) => {
    // 调用方自行处理错误（如 409 乐观锁冲突的 diff 后重试），跳过全局弹窗，抛出原始错误；主动取消的请求不提示
    if ((e.config as any)?.skipErrorHandler || axios.isCancel(e)) {
      return Promise.reject(e);
    }
    if (e.config?.own401 && e.response?.status === 401) {
      return Promise.reject(e);
    }
    // 敏感操作被挡回：弹出再次验证框，验证通过后把原来的请求重发一次，调用方感觉不到中间多了一步。
    // 取消时请求照常失败，但不再弹错误提示
    if (e.response?.data?.exception === RECENT_LOGIN_REQUIRED && e.config && !e.config.passwordConfirmed) {
      return requestPasswordConfirm().then((confirmed) =>
        confirmed ? service({ ...e.config, passwordConfirmed: true }) : Promise.reject(e),
      );
    }
    // 没有响应：超时或网络中断。服务器上的操作可能仍在进行，要提示出来，不能什么都不显示
    if (e.response == null) {
      ElMessageBox.alert(t(e.code === 'ECONNABORTED' || e.code === 'ETIMEDOUT' ? 'error.timeout' : 'error.network'), t('error.title'), { type: 'warning' });
      return Promise.reject(e);
    }
    const {
      response: { data, status, statusText },
    } = e;
    // spring boot 的响应（JSON）。代理返回的 HTML 错误页（413、502、504 等）不是它：按状态码提示
    if (data && typeof data === 'object') {
      handleError(data);
      return Promise.reject(data.error);
    }
    if (status === 413) {
      ElMessageBox.alert(t('error.proxyTooLarge'), t('error.title'), { type: 'warning' });
      return Promise.reject(statusText);
    }
    // 没有响应体的错误（过滤链直接答复的 401 等）
    handleError({ status });
    return Promise.reject(statusText);
  },
);

export default service;
