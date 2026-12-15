const test = require('node:test');
const assert = require('node:assert/strict');
const { setup, app, page } = require('../helpers.cjs');

function connect() {
  return setup(
    async (request) => {
      const url = new URL(request.url);
      const options = { method: request.method, headers: request.header, signal: AbortSignal.timeout(15000) };
      if (request.method === 'GET')
        Object.entries(request.data).forEach(([key, value]) => {
          if (value != null) url.searchParams.set(key, value);
        });
      else options.body = JSON.stringify(request.data);
      const response = await fetch(url, options);
      const text = await response.text();
      let data;
      try {
        data = JSON.parse(text);
      } catch (_) {
        data = text;
      }
      return { statusCode: response.status, data };
    },
    { apiBase: process.env.UJCMS_API_BASE || 'http://localhost:8080', siteId: process.env.UJCMS_SITE_ID || '1' },
  );
}

test('live UJCMS bootstrap, home, channels, articles, search, messages and CAPTCHA', async () => {
  const { api } = connect();
  const instance = app();
  const state = await instance.bootstrap();
  assert.ok(state.site.id);
  assert.ok(state.channels.length);
  const home = page('home');
  await home.reload();
  assert.equal(home.data.error, '');
  assert.ok(home.data.items.length);
  const channel = page('channel');
  channel._options = { slug: 'news' };
  await channel.reload();
  assert.equal(channel.data.error, '');
  assert.ok(channel.data.items.length);
  const article = page('article');
  article._options = { id: home.data.items[0].id };
  await article.reload();
  assert.equal(article.data.error, '');
  assert.ok(article.data.article.title);
  const search = page('search');
  search.setData({ q: '新闻' });
  await search.search();
  assert.equal(search.data.error, '');
  const messages = page('messages');
  await messages.reload();
  assert.equal(messages.data.error, '');
  assert.equal(messages.data.enabled, true);
  if (messages.data.items.length) {
    const detail = page('message');
    detail._id = messages.data.items[0].id;
    await detail.reload();
    assert.equal(detail.data.error, '');
    assert.ok(detail.data.message.text);
  }
  const captcha = await api.get('/captcha', { type: 'char' });
  assert.equal(captcha.type, 'char');
  assert.ok(captcha.image);
  assert.ok(captcha.token);
  for (const p of [home, channel, article, search, messages]) p.onUnload();
});

test('live encrypted demo login, token refresh, session restoration and logout', async (t) => {
  if (process.env.UJCMS_TEST_MEMBER !== '1') {
    t.skip('Set UJCMS_TEST_MEMBER=1 to test the documented demo account or UJCMS_TEST_USER/PASS.');
    return;
  }
  const { api, storage } = connect();
  app();
  if (await api.get('/captcha/is-display')) {
    t.skip('This IP currently requires a human CAPTCHA; complete login in DevTools.');
    return;
  }
  const login = page('login');
  await login.prepare();
  login.setData({ username: process.env.UJCMS_TEST_USER || 'admin', password: process.env.UJCMS_TEST_PASS || 'password' });
  try {
    await login.submit();
    assert.equal(login.data.error, '');
    assert.ok(api.getSession(), login.data.notice || 'Login did not create a session');
    const user = await api.me();
    assert.ok(user.id);
    const saved = api.getSession();
    assert.ok(storage.size);
    delete require.cache[require.resolve('../../miniprogram/utils/api')];
    const restored = require('../../miniprogram/utils/api');
    assert.equal((await restored.me()).id, user.id);
    api.saveSession({ accessToken: 'expired-access-token', refreshToken: saved.refreshToken });
    const refreshed = await api.me();
    assert.equal(refreshed.id, user.id);
    assert.notEqual(api.getSession().accessToken, 'expired-access-token');
    // a refresh token is spent by the refresh: the pair in storage is the new one
    assert.notEqual(api.getSession().refreshToken, saved.refreshToken);
  } finally {
    await api.logout();
    login.onUnload();
  }
  assert.equal(api.getSession(), null);
  assert.equal(storage.size, 0);
});
