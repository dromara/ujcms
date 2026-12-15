const config = require('../config');
const base = config.apiBase.replace(/\/+$/, '');
const storageKey = 'ujcms:session:' + base + ':' + config.siteId;
let session;
let refreshPromise;
let generation = 0;
let identity = 0;

class ApiError extends Error {
  constructor(message, status = 0, code = 0) {
    super(message);
    this.status = status;
    this.code = code;
  }
}

function getSession() {
  if (session === undefined) {
    try {
      session = wx.getStorageSync(storageKey) || null;
    } catch (_) {
      session = null;
    }
  }
  return session;
}

function persistSession(tokens, renewing = false) {
  if (!tokens || !tokens.accessToken || !tokens.refreshToken) throw new ApiError('登录响应无效，请重试。');
  session = { accessToken: tokens.accessToken, refreshToken: tokens.refreshToken };
  generation += 1;
  if (!renewing) identity += 1;
  // A full storage device must not prevent an in-memory login.
  try {
    wx.setStorageSync(storageKey, session);
  } catch (_) {
    /* session lasts until exit */
  }
}
function saveSession(tokens) {
  persistSession(tokens);
}

function clearSession() {
  generation += 1;
  identity += 1;
  session = null;
  try {
    wx.removeStorageSync(storageKey);
  } catch (_) {
    /* in-memory session is cleared */
  }
}

function transport(path, data, method, token) {
  if (!/^\/[a-z0-9]/i.test(path) || path.includes('://')) return Promise.reject(new ApiError('接口地址无效。'));
  return new Promise((resolve, reject) =>
    wx.request({
      url: base + '/api' + path,
      method,
      data,
      timeout: config.requestTimeout,
      dataType: path === '/env/client-public-key' ? 'text' : 'json',
      header: {
        accept: 'application/json',
        'content-type': 'application/json',
        'accept-language': 'zh-CN',
        ...(token ? { Authorization: 'Bearer ' + token } : {}),
      },
      success(response) {
        if (response.statusCode >= 200 && response.statusCode < 300) resolve(response.data);
        else {
          const fallback =
            response.statusCode === 404
              ? '内容不存在或已下线。'
              : response.statusCode === 401
                ? '登录已过期，请重新登录。'
                : '请求失败，请稍后重试。';
          reject(new ApiError((response.data && response.data.message) || fallback, response.statusCode));
        }
      },
      fail() {
        reject(new ApiError('网络连接失败，请检查网络后重试。'));
      },
    }),
  );
}

function refresh() {
  if (refreshPromise) return refreshPromise;
  const current = getSession();
  if (!current) return Promise.reject(new ApiError('请先登录。', 401));
  const started = generation;
  // Each refresh token works once: the answer carries a new pair and both tokens are replaced. Concurrent 401s
  // share this one call (refreshPromise) — a second refresh with the token just spent would look like a copy of it.
  refreshPromise = transport('/auth/jwt/refresh-token', { refreshToken: current.refreshToken }, 'POST')
    .then((body) => {
      if (started !== generation) throw new ApiError('登录状态已更改，请重试。', 401);
      // A status other than 0 is the server's own word that this login has ended: signed out, password changed,
      // ended by an administrator, unused for too long. Only then are the tokens dropped.
      if (!body || body.status !== 0 || !body.result || !body.result.accessToken || !body.result.refreshToken)
        throw new ApiError('登录已过期，请重新登录。', 401);
      persistSession(body.result, true);
    })
    .catch((error) => {
      // A network failure or a 5xx answer is a passing fault: the login is still good, keep the tokens.
      if (started === generation && (error.status === 401 || error.status === 403)) clearSession();
      throw error;
    })
    .finally(() => {
      refreshPromise = null;
    });
  return refreshPromise;
}

async function request(path, data = {}, method = 'GET', authenticated = false) {
  const current = authenticated ? getSession() : null;
  const startedIdentity = identity;
  try {
    return await transport(path, data, method, current && current.accessToken);
  } catch (error) {
    if (error.status !== 401 || !current || !getSession()) throw error;
    if (startedIdentity !== identity) throw new ApiError('登录状态已更改，请重试。', 401);
    // Another request may already have refreshed these tokens.
    if (getSession().accessToken === current.accessToken) await refresh();
    if (startedIdentity !== identity) throw new ApiError('登录状态已更改，请重试。', 401);
    try {
      return await transport(path, data, method, getSession() && getSession().accessToken);
    } catch (retryError) {
      if (retryError.status === 401 && startedIdentity === identity) clearSession();
      throw retryError;
    }
  }
}

const get = (path, params = {}, authenticated = false) =>
  request(path, { ...(config.siteId ? { siteId: config.siteId } : {}), ...params }, 'GET', authenticated);
async function action(path, data, method = 'POST', authenticated = false) {
  const body = await request(path, data, method, authenticated);
  if (!body || ![0, 100, 1010, 1011, 1020, 1021].includes(body.status))
    throw new ApiError((body && body.message) || '操作失败，请重试。', 0, body && body.status);
  return body;
}
async function me() {
  if (!getSession()) return null;
  try {
    const user = await get('/user/me', {}, true);
    return user && user.id ? user : null;
  } catch (error) {
    if (error.status === 401) return null;
    throw error;
  }
}
// Ends this login only; the same account stays signed in on other devices.
async function logout() {
  const current = getSession();
  clearSession();
  if (current) await action('/auth/jwt/logout', { refreshToken: current.refreshToken });
}
module.exports = { config, base, ApiError, get, request, action, me, logout, getSession, saveSession, clearSession };
