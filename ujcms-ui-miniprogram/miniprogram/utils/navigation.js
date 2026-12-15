const { base } = require('./api');
const { absoluteUrl } = require('./content');
const tabs = ['home', 'channels', 'messages', 'member'];
function go(page, params = {}, replace = false) {
  const url =
    '/pages/' +
    page +
    '/index' +
    (Object.keys(params).length
      ? '?' +
        Object.keys(params)
          .map((key) => encodeURIComponent(key) + '=' + encodeURIComponent(params[key]))
          .join('&')
      : '');
  const method = tabs.includes(page) ? 'switchTab' : replace ? 'redirectTo' : 'navigateTo';
  wx[method]({
    url,
    fail() {
      wx.showToast({ title: '打开失败，请返回后重试', icon: 'none' });
    },
  });
}
function openLink(value) {
  const url = absoluteUrl(value);
  if (!url) {
    wx.showToast({ title: '暂无可打开的链接', icon: 'none' });
    return;
  }
  // Match the whole origin, so example.com.evil cannot become an internal URL.
  const origin = base.match(/^https?:\/\/[^/]+/i)[0];
  if (url === origin || url.startsWith(origin + '/')) {
    const pathname = url.slice(origin.length).split(/[?#]/)[0];
    const match = pathname.match(/\/(article|channel)\/([^/]+?)(?:\.html)?$/);
    if (match) {
      let key;
      try {
        key = decodeURIComponent(match[2]);
      } catch (_) {
        key = match[2];
      }
      if (match[1] === 'article' && /^\d+(?:-|$)/.test(key)) go('article', { id: key.match(/^\d+/)[0] });
      else go(match[1], { slug: key });
      return;
    }
  }
  // web-view requires a separately verified business domain and is unavailable
  // for some account types. Copying also supports an arbitrary CMS external link.
  wx.setClipboardData({ data: url });
}
function afterLogin(returnTo) {
  if (returnTo === 'message-create') go('message-create', {}, true);
  else go('member');
}
module.exports = { go, openLink, afterLogin };
