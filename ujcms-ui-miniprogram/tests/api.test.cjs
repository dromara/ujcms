const test = require('node:test');
const assert = require('node:assert/strict');
const { setup, deferred, tick } = require('./helpers.cjs');

test('only authenticated requests carry tokens; API failures remain failures', async () => {
  const { api, calls } = setup((request) => ({ statusCode: request.url.endsWith('/missing') ? 404 : 200, data: {} }));
  api.saveSession({ accessToken: 'access', refreshToken: 'refresh' });
  await api.get('/site/1');
  await api.get('/user/me', {}, true);
  assert.equal(calls[0].header.Authorization, undefined);
  assert.equal(calls[1].header.Authorization, 'Bearer access');
  await assert.rejects(api.get('/missing'), { status: 404 });
  await assert.rejects(api.request('https://another.example/steal', {}, 'GET', true));
});

test('concurrent 401 responses share one refresh and replay with new tokens', async () => {
  let refreshCount = 0;
  const pending = deferred();
  const { api } = setup(async (request) => {
    if (request.url.endsWith('/refresh-token')) {
      refreshCount++;
      await pending.promise;
      return { statusCode: 200, data: { status: 0, result: { accessToken: 'new', refreshToken: 'new-refresh' } } };
    }
    return request.header.Authorization === 'Bearer new'
      ? { statusCode: 200, data: { id: '9007199254740999' } }
      : { statusCode: 401, data: {} };
  });
  api.saveSession({ accessToken: 'expired', refreshToken: 'refresh' });
  const requests = [api.get('/user/me', {}, true), api.get('/user/me', {}, true)];
  await tick();
  pending.resolve();
  const results = await Promise.all(requests);
  assert.equal(refreshCount, 1);
  assert.equal(results[0].id, '9007199254740999');
  assert.equal(api.getSession().accessToken, 'new');
});

test('logout cannot be undone by an in-flight token refresh', async () => {
  const pending = deferred();
  const { api } = setup(async (request) => {
    if (request.url.endsWith('/refresh-token')) {
      await pending.promise;
      return { statusCode: 200, data: { status: 0, result: { accessToken: 'new', refreshToken: 'refresh' } } };
    }
    return { statusCode: 401, data: {} };
  });
  api.saveSession({ accessToken: 'old', refreshToken: 'refresh' });
  const request = api.get('/user/me', {}, true);
  const rejection = assert.rejects(request, { status: 401 });
  await tick();
  api.clearSession();
  pending.resolve();
  await rejection;
  assert.equal(api.getSession(), null);
});

test('a refused refresh clears the session; outages and server errors retain it', async () => {
  // status -1 is the server's word that the login has ended; a body without tokens is no login either
  for (const data of [{ status: -1 }, { status: 0, result: { accessToken: 'only-access' } }]) {
    const { api } = setup((request) =>
      request.url.endsWith('/refresh-token') ? { statusCode: 200, data } : { statusCode: 401, data: {} },
    );
    api.saveSession({ accessToken: 'old', refreshToken: 'refresh' });
    await assert.rejects(api.get('/user/me', {}, true), { status: 401 });
    assert.equal(api.getSession(), null);
  }
  const { api } = setup(() => {
    throw new Error('offline');
  });
  api.saveSession({ accessToken: 'old', refreshToken: 'refresh' });
  await assert.rejects(api.get('/user/me', {}, true), /网络/);
  assert.equal(api.getSession().accessToken, 'old');
  // the backend is restarting: the refresh answers 503, the tokens are still good
  const restarting = setup((request) => (request.url.endsWith('/refresh-token') ? { statusCode: 503, data: {} } : { statusCode: 401, data: {} }));
  restarting.api.saveSession({ accessToken: 'old', refreshToken: 'refresh' });
  await assert.rejects(restarting.api.get('/user/me', {}, true), { status: 503 });
  assert.equal(restarting.api.getSession().refreshToken, 'refresh');
});

test('a refresh replaces both tokens and sends nothing but the refresh token', async () => {
  const { api, calls } = setup((request) =>
    request.url.endsWith('/refresh-token')
      ? { statusCode: 200, data: { status: 0, result: { accessToken: 'new', refreshToken: 'new-refresh' } } }
      : { statusCode: request.header.Authorization === 'Bearer new' ? 200 : 401, data: { id: '1' } },
  );
  api.saveSession({ accessToken: 'old', refreshToken: 'refresh' });
  await api.get('/user/me', {}, true);
  assert.deepEqual(calls.find((request) => request.url.endsWith('/refresh-token')).data, { refreshToken: 'refresh' });
  assert.deepEqual(api.getSession(), { accessToken: 'new', refreshToken: 'new-refresh' });
});

test('storage quota does not break login, and logout clears memory even offline', async () => {
  const { api } = setup(() => {
    throw new Error('offline');
  });
  wx.setStorageSync = () => {
    throw new Error('quota');
  };
  api.saveSession({ accessToken: 'access', refreshToken: 'refresh' });
  assert.equal(api.getSession().accessToken, 'access');
  await assert.rejects(api.logout());
  assert.equal(api.getSession(), null);
});

test('a delayed 401 cannot replay a write under a different account', async () => {
  const pending = deferred();
  const { api, calls } = setup(async () => {
    await pending.promise;
    return { statusCode: 401, data: {} };
  });
  api.saveSession({ accessToken: 'account-a', refreshToken: 'refresh-a' });
  const rejected = assert.rejects(api.action('/message-board', { title: 'A private message' }, 'POST', true), { status: 401 });
  await tick();
  api.saveSession({ accessToken: 'account-b', refreshToken: 'refresh-b' });
  pending.resolve();
  await rejected;
  assert.equal(calls.length, 1);
  assert.equal(api.getSession().accessToken, 'account-b');
});

test('a refreshed token rejected again clears the session without a retry loop', async () => {
  const { api, calls } = setup((request) =>
    request.url.endsWith('/refresh-token')
      ? { statusCode: 200, data: { status: 0, result: { accessToken: 'new', refreshToken: 'refresh' } } }
      : { statusCode: 401, data: {} },
  );
  api.saveSession({ accessToken: 'old', refreshToken: 'refresh' });
  await assert.rejects(api.get('/user/me', {}, true), { status: 401 });
  assert.equal(calls.length, 3);
  assert.equal(api.getSession(), null);
});
