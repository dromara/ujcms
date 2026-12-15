const test = require('node:test');
const assert = require('node:assert/strict');
const { setup, page, app, deferred, tick } = require('./helpers.cjs');
const ok = (data) => ({ statusCode: 200, data });
const key = require('sm-crypto').sm2.generateKeyPairHex();

function fixture(request) {
  if (request.url.endsWith('/site/1')) return ok({ id: '1', name: '测试站', messageBoard: { enabled: true, loginRequired: true } });
  if (request.url.endsWith('/env/config')) return ok({ register: { enabled: true, verifyMode: 1 }, security: {} });
  if (request.url.endsWith('/channel')) return ok([]);
  if (request.url.endsWith('/client-public-key')) return ok(key.publicKey);
  if (request.url.endsWith('/is-display')) return ok(false);
  if (request.url.endsWith('/username-not-exist')) return ok(true);
  if (request.url.endsWith('/message-board-type')) return ok([{ id: '9007199254740999', name: '咨询' }]);
  return ok({ status: 0 });
}

test('bootstrap retries failures and deduplicates startup API requests', async () => {
  let failing = true;
  const { calls } = setup((request) => {
    if (failing) throw new Error('offline');
    return fixture(request);
  });
  const instance = app();
  await assert.rejects(instance.bootstrap());
  failing = false;
  const [a, b] = await Promise.all([instance.bootstrap(), instance.bootstrap()]);
  assert.equal(a.site.name, '测试站');
  assert.equal(a, b);
  assert.equal(calls.filter((request) => request.url.endsWith('/site/1')).length, 2);
});

test('login encrypts the password, persists tokens outside page data, and returns to the requested form', async () => {
  let body;
  const { api, navigations } = setup((request) => {
    if (request.url.endsWith('/auth/jwt/login')) {
      body = request.data;
      return ok({ status: 0, result: { accessToken: 'access', refreshToken: 'refresh' } });
    }
    return fixture(request);
  });
  app();
  const p = page('login');
  p._returnTo = 'message-create';
  await p.prepare();
  p.setData({ username: 'member', password: '测试Password!29' });
  await p.submit();
  assert.equal(body.browser, false);
  assert.equal(
    require('sm-crypto').sm2.doDecrypt(Buffer.from(body.password, 'base64').toString('hex').slice(2), key.privateKey, 1),
    '测试Password!29',
  );
  assert.equal(api.getSession().accessToken, 'access');
  assert.equal(p.data.password, '');
  assert.ok(!JSON.stringify(p.data).includes('refreshToken'));
  assert.equal(navigations[0], '/pages/message-create/index');
});

test('MFA challenges require send and verify before creating a session', async () => {
  const { api } = setup((request) => {
    if (request.url.endsWith('/auth/jwt/login'))
      return ok({ status: 1020, result: { mfaToken: 'secret-challenge', maskedMobile: '138****1234' } });
    if (request.url.endsWith('/mfa/send')) return ok({ status: 0, result: { shortMessageId: 'message', cooldownSeconds: 90 } });
    if (request.url.endsWith('/mfa/verify')) {
      assert.equal(request.data.mfaToken, 'secret-challenge');
      return ok({ status: 0, result: { accessToken: 'access', refreshToken: 'refresh' } });
    }
    return fixture(request);
  });
  app();
  const p = page('login');
  await p.prepare();
  p.setData({ username: 'member', password: 'password' });
  await p.submit();
  assert.equal(api.getSession(), null);
  assert.equal(p.data.challenge, true);
  assert.equal(p.data.password, '');
  assert.ok(!JSON.stringify(p.data).includes('secret-challenge'));
  await p.submit();
  assert.match(p.data.error, /获取/);
  await p.sendCode();
  p.setData({ code: '123456' });
  await p.submit();
  assert.equal(api.getSession().accessToken, 'access');
  p.onUnload();
});

test('forced password change stays unauthenticated until a new login', async () => {
  let changed = false;
  const { api } = setup((request) => {
    if (request.url.endsWith('/auth/jwt/login')) return ok({ status: 1011, result: { changeToken: 'change-token' } });
    if (request.url.endsWith('/update-password')) {
      changed = true;
      assert.equal(request.method, 'PUT');
      // the change token and the new password, nothing else: no username, no old password, no session
      assert.deepEqual(Object.keys(request.data).sort(), ['changeToken', 'newPassword']);
      assert.equal(request.data.changeToken, 'change-token');
      assert.notEqual(request.data.newPassword, 'New!29');
      assert.equal(request.header.Authorization, undefined);
      return ok({ status: 0 });
    }
    return fixture(request);
  });
  app();
  const p = page('login');
  await p.prepare();
  p.setData({ username: 'member', password: 'old' });
  await p.submit();
  assert.equal(p.data.changePassword, true);
  assert.equal(api.getSession(), null);
  // the old password leaves the form and the change token never enters the view layer
  assert.equal(p.data.password, '');
  assert.ok(!JSON.stringify(p.data).includes('change-token'));
  p.setData({ newPassword: 'New!29', confirmPassword: 'different' });
  await p.submit();
  assert.equal(changed, false);
  p.setData({ confirmPassword: 'New!29' });
  await p.submit();
  assert.equal(changed, true);
  assert.equal(p.data.password, '');
  assert.equal(api.getSession(), null);
});

test('registration validates confirmation and duplicate names, and preserves manual review', async () => {
  let submitted = 0;
  const { navigations } = setup((request) => {
    if (request.url.endsWith('/register')) {
      submitted++;
      assert.equal(request.data.captchaToken, 'test-token');
      assert.notEqual(request.data.password, 'Password!29');
      return ok({ status: 100 });
    }
    if (request.url.endsWith('/username-not-exist')) return ok(request.data.username !== 'existing');
    return fixture(request);
  });
  app();
  const p = page('register');
  await p.prepare();
  p.setData({ username: 'newuser', password: 'Password!29', confirm: 'different' });
  await p.submit();
  assert.match(p.data.error, /不一致/);
  p.setData({ username: 'existing', confirm: 'Password!29' });
  await p.submit();
  assert.match(p.data.error, /已存在/);
  p.setData({ username: 'newuser' });
  await p.submit();
  await p.submit();
  assert.equal(submitted, 1);
  assert.equal(p.data.completed, true);
  assert.match(p.data.notice, /审核/);
  assert.equal(navigations.length, 0);
});

test('email registration binds verification to its recipient and uses email fields', async () => {
  let body;
  setup((request) => {
    if (request.url.endsWith('/env/config')) return ok({ register: { enabled: true, verifyMode: 3 } });
    if (request.url.endsWith('/sms/email')) return ok({ status: 0, result: { shortMessageId: 'email-message' } });
    if (request.url.endsWith('/register')) {
      body = request.data;
      return ok({ status: 0 });
    }
    return fixture(request);
  });
  app();
  const p = page('register');
  await p.prepare();
  p.setData({ username: 'newuser', password: 'Password!29', confirm: 'Password!29', receiver: 'one@example.com' });
  await p.sendCode();
  p.field({ currentTarget: { dataset: { field: 'receiver' } }, detail: { value: 'two@example.com' } });
  p.setData({ code: '123456' });
  await p.submit();
  assert.equal(body, undefined);
  p.setData({ cooldown: 0 });
  await p.sendCode();
  await p.submit();
  assert.equal(body.email, 'two@example.com');
  assert.equal(body.emailMessageId, 'email-message');
  assert.equal(body.captcha, undefined);
  p.onUnload();
});

test('message submission enforces login, preserves form on failure and prevents duplicate success', async () => {
  let count = 0;
  const { api } = setup((request) => {
    if (request.url.endsWith('/user/me')) return ok({ id: '1', username: 'member' });
    if (request.url.endsWith('/message-board') && request.method === 'POST') {
      count++;
      assert.equal(request.data.typeId, '9007199254740999');
      assert.equal(request.data.open, false);
      assert.equal(request.header.Authorization, 'Bearer access');
      return ok(count === 1 ? { status: 1, message: '请重试' } : { status: 0 });
    }
    return fixture(request);
  });
  app();
  const p = page('message-create');
  await p.reload();
  assert.equal(p.data.loginRequired, true);
  await p.submit();
  assert.equal(count, 0);
  api.saveSession({ accessToken: 'access', refreshToken: 'refresh' });
  await p.reload();
  p.setData({ title: '问题', text: '正文', open: false });
  await p.submit();
  assert.equal(p.data.text, '正文');
  assert.match(p.data.error, /重试/);
  await p.submit();
  await p.submit();
  assert.equal(count, 2);
  assert.equal(p.data.completed, true);
  assert.equal(global.getApp().globalData.messageSubmitted, true);
});

test('search pagination uses the submitted filters even while form inputs are edited', async () => {
  const requests = [];
  setup((request) => {
    requests.push(request.data);
    return ok({ content: [{ id: String(request.data.page) }], page: { totalPages: '2' } });
  });
  const p = page('search');
  p.setData({ q: 'submitted' });
  await p.search();
  p.setData({ q: 'unsubmitted' });
  await p.loadMore();
  assert.equal(requests[1].q, 'submitted');
  assert.equal(requests[1].page, 2);
});
