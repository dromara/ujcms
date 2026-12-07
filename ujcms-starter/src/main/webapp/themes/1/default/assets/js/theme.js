// theme.js — UJCMS Liquid default theme runtime helpers.
// Globals: window.fetchCsrf, window.refreshFormCsrf, window.request, window.displaySuccess,
// window.displayAlert, window.getCookie, window.setCookie, window.deleteCookie, window.currentMember.

(function () {
  'use strict';

  const csrfMeta = () => ({
    header: document.querySelector('meta[name="_csrf_header"]')?.content,
    token: document.querySelector('meta[name="_csrf"]')?.content,
  });

  function setCsrfMeta(headerName, token) {
    const headerEl = document.querySelector('meta[name="_csrf_header"]');
    const tokenEl = document.querySelector('meta[name="_csrf"]');
    if (headerEl) headerEl.setAttribute('content', headerName);
    if (tokenEl) tokenEl.setAttribute('content', token);
  }

  async function fetchCsrf() {
    const apiBase = window.visitApi;
    if (!apiBase) throw new Error('window.visitApi not set — inc_js must run before fetchCsrf');
    const res = await fetch(apiBase + '/env/csrf', { credentials: 'include' });
    if (!res.ok) throw new Error('CSRF fetch failed: ' + res.status);
    const data = await res.json();
    if (!data || !data.headerName || !data.token) {
      throw new Error('CSRF response missing headerName/token');
    }
    setCsrfMeta(data.headerName, data.token);
    return data;
  }

  async function request(method, url, body) {
    const opts = { method, credentials: 'include', headers: {} };
    const m = method.toUpperCase();
    if (m !== 'GET' && m !== 'HEAD') {
      const csrf = csrfMeta();
      if (csrf.header && csrf.token) {
        opts.headers[csrf.header] = csrf.token;
      }
    }
    if (body !== undefined && body !== null) {
      opts.headers['Content-Type'] = 'application/json';
      opts.body = JSON.stringify(body);
    }
    const res = await fetch(url, opts);
    const text = await res.text();
    let data = null;
    try { data = text ? JSON.parse(text) : null; } catch (_) { data = text; }
    if (!res.ok) {
      const err = new Error((data && data.message) || res.statusText || 'Request failed');
      err.status = res.status;
      err.data = data;
      throw err;
    }
    // 逻辑失败同样抛出：接口拒绝请求时多是 HTTP 200、响应体 status 为 -1（人机验证不对、验证码不正确、原密码不对等），
    // 不抛出的话，调用方照常提示成功
    if (data && typeof data === 'object' && data.status === -1 && 'message' in data) {
      const err = new Error(data.message || 'Request failed');
      err.status = -1;
      err.data = data;
      throw err;
    }
    return data;
  }

  function displaySuccess(msg) {
    window.dispatchEvent(new CustomEvent('toast', { detail: { kind: 'success', msg } }));
  }

  function displayAlert(msg) {
    window.dispatchEvent(new CustomEvent('toast', { detail: { kind: 'alert', msg } }));
  }

  function getCookie(name) {
    const prefix = name + '=';
    for (const pair of document.cookie.split('; ')) {
      if (pair.startsWith(prefix)) {
        return decodeURIComponent(pair.slice(prefix.length));
      }
    }
    return null;
  }

  // Client-readable helper cookies — JS must read them, so HttpOnly is not
  // applicable. Always emit SameSite=Lax; add Secure only over HTTPS (Secure on
  // plain HTTP makes the browser drop the cookie).
  function cookieFlags() {
    return '; path=/; SameSite=Lax' + (location.protocol === 'https:' ? '; Secure' : '');
  }

  function setCookie(name, value, days) {
    let expires = '';
    if (days) {
      const d = new Date();
      d.setTime(d.getTime() + days * 86400000);
      expires = '; expires=' + d.toUTCString();
    }
    document.cookie = name + '=' + encodeURIComponent(value) + expires + cookieFlags();
  }

  function deleteCookie(name) {
    document.cookie = name + '=; expires=Thu, 01 Jan 1970 00:00:00 GMT' + cookieFlags();
  }

  function pad2(n) {
    return n < 10 ? '0' + n : String(n);
  }

  function formatDateTime(value, withTime) {
    if (!value) return '';
    const d = new Date(value);
    if (isNaN(d.getTime())) return String(value);
    let s = d.getFullYear() + '-' + pad2(d.getMonth() + 1) + '-' + pad2(d.getDate());
    if (withTime !== false) s += ' ' + pad2(d.getHours()) + ':' + pad2(d.getMinutes());
    return s;
  }

  function escapeHtml(text) {
    return String(text)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }

  // @提及 的写法与服务器发提醒时的解析一致（MentionParser）：@ 前是串首或用户名字符以外的字符（邮箱地址不算），
  // 后跟 1-30 个用户名字符；末尾的 . - _ 当作句尾标点，不进链接；一条评论最多 5 个
  const MENTION_PATTERN = /(^|[^0-9A-Za-z\u4e00-\u9fa5._-])@([0-9A-Za-z\u4e00-\u9fa5._-]{1,30})(?![0-9A-Za-z\u4e00-\u9fa5._-])/g;
  const MENTION_LIMIT = 5;

  // 将用户文本安全转为可作 x-html 输出的 HTML：先整体转义，再把 @提及 替换为
  // 个人主页链接（/users/name/{username} 由后端 302 到 /users/{id}）。
  // 除本函数产出的 <a> 外不产生任何标签，因此可安全用于 x-html。
  function linkifyMentions(text, defBase) {
    const escaped = escapeHtml(text == null ? '' : text);
    const base = defBase || '';
    const linked = [];
    return escaped.replace(MENTION_PATTERN, function (match, prefix, token) {
      const name = token.replace(/[._-]+$/, '');
      if (!name) return match;
      if (!linked.includes(name)) {
        if (linked.length >= MENTION_LIMIT) return match;
        linked.push(name);
      }
      return prefix + '<a href="' + base + '/users/name/' + encodeURIComponent(name) + '" class="cm-link">@' + name + '</a>'
        + token.slice(name.length);
    });
  }

  // 当前登录的会员（/api/user/me；未登录时为 null）。静态页按游客生成，收藏、关注、会员才有的评论功能
  // 要在浏览器里问登录状态，不能看生成页面时的 user。一页只问一次
  let memberPromise = null;
  function currentMember() {
    if (!memberPromise) {
      memberPromise = fetch(window.visitApi + '/user/me', { credentials: 'include' })
        .then((res) => (res.ok ? res.json() : null))
        .then((data) => (data && data.id != null ? data : null))
        .catch(() => null);
    }
    return memberPromise;
  }

  // 普通表单（登录、退出）提交前换上最新的 CSRF 令牌：页面停留超过会话时长、或服务重启之后，页面里的令牌已经失效，
  // 直接提交只会得到 403。取不到新令牌时照旧提交。
  async function refreshFormCsrf(form) {
    try {
      const data = await fetchCsrf();
      const input = form.querySelector('input[name="' + data.parameterName + '"]');
      if (input) input.value = data.token;
    } catch (e) {
      // 照旧提交
    }
  }

  // 带 data-fresh-csrf 的表单在提交时自动换令牌
  document.addEventListener('submit', async function (ev) {
    const form = ev.target;
    if (!(form instanceof HTMLFormElement) || !form.hasAttribute('data-fresh-csrf')) return;
    ev.preventDefault();
    await refreshFormCsrf(form);
    form.submit();
  });

  window.fetchCsrf = fetchCsrf;
  window.refreshFormCsrf = refreshFormCsrf;
  window.request = request;
  window.displaySuccess = displaySuccess;
  window.displayAlert = displayAlert;
  window.getCookie = getCookie;
  window.setCookie = setCookie;
  window.deleteCookie = deleteCookie;
  window.formatDateTime = formatDateTime;
  window.escapeHtml = escapeHtml;
  window.linkifyMentions = linkifyMentions;
  window.currentMember = currentMember;
})();
