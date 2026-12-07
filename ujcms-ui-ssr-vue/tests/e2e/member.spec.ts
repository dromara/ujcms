import { expect, test, type Page } from '@playwright/test';

// Same documented demo credentials as ujcms-theme-e2e's member fixture.
const username = process.env.UJCMS_ADMIN_USER ?? 'admin';
const password = process.env.UJCMS_ADMIN_PASS ?? 'password';

async function login(page: Page, returnTo = '/message-board/create') {
  await page.goto(`/login?returnTo=${encodeURIComponent(returnTo)}`);
  await page.getByRole('textbox', { name: '用户名', exact: true }).fill(username);
  await page.getByRole('textbox', { name: '密码', exact: true }).fill(password);
  const response = page.waitForResponse('**/member-api/login');
  await page.getByRole('button', { name: '登录', exact: true }).click();
  expect(await (await response).json()).toEqual({ status: 0 });
  await expect(page).not.toHaveURL(/\/login/);
}

// Keep form tests deterministic and free of demo-data mutations. The real
// widget is exercised separately below; these tests stub its answer and the
// final write only, preserving encryption and form/request construction.
async function stubCaptcha(page: Page) {
  await page.evaluate(() => {
    Object.assign(window, {
      UjcmsCaptcha: {
        mount: () => ({
          answer: async () => ({ captcha: 'test-answer', captchaToken: 'test-token' }),
          refresh() {},
          destroy() {},
        }),
      },
    });
  });
}

test('message list is server-rendered and filters link to replies and empty states', async ({ browser, baseURL, page }) => {
  const context = await browser.newContext({ javaScriptEnabled: false });
  try {
    const serverPage = await context.newPage();
    await serverPage.goto(`${baseURL}/message-board`);
    await expect(serverPage.getByRole('heading', { name: '留言板', exact: true })).toBeVisible();
    await expect(serverPage.locator('main article').first()).toBeVisible();
    await expect(serverPage.locator('header').getByRole('link', { name: '登录', exact: true })).toBeVisible();
  } finally {
    await context.close();
  }
  await page.goto('/message-board');
  await page.getByRole('navigation', { name: '回复状态' }).getByRole('link', { name: '已回复', exact: true }).click();
  await expect(page).toHaveURL(/isReplied=true/);
  const items = page.locator('main article');
  await expect(items.first()).toBeVisible();
  for (const item of await items.all()) await expect(item).toContainText('已回复');
  await items.first().getByRole('link').click();
  await expect(page.getByRole('heading', { name: '管理员回复' })).toBeVisible();
  await page.getByRole('link', { name: '返回列表' }).click();
  await page.getByRole('navigation', { name: '留言类别' }).getByRole('link', { name: '建议' }).click();
  await expect(page.getByText('暂无符合条件的留言。')).toBeVisible();
});

test('posting requires login and preserves the destination through registration', async ({ page }) => {
  await page.goto('/message-board/create');
  await page.getByRole('link', { name: '登录后留言' }).click();
  await expect(page).toHaveURL(/\/login\?returnTo=\/message-board\/create/);
  await page.getByRole('navigation', { name: '账号' }).getByRole('link', { name: '注册' }).click();
  await expect(page).toHaveURL(/\/register\?returnTo=\/message-board\/create/);
});

test('real login survives reload, refreshes invalid access tokens, and logout clears the session', async ({ page, context }) => {
  await login(page);
  await expect(page.getByRole('textbox', { name: '留言标题' })).toBeVisible();
  const cookies = (await context.cookies()).filter((cookie) => cookie.name.startsWith('ujcms-'));
  expect(cookies).toHaveLength(2);
  expect(cookies.every((cookie) => cookie.httpOnly && cookie.sameSite === 'Lax')).toBe(true);
  expect(await page.evaluate(() => document.cookie)).not.toContain('ujcms-access');
  await context.addCookies(cookies.filter((cookie) => cookie.name === 'ujcms-access').map((cookie) => ({ ...cookie, value: 'expired-access-token' })));
  // SSR must forward the refreshed Set-Cookie headers to the browser.
  await page.reload();
  await expect(page.getByRole('textbox', { name: '留言标题' })).toBeVisible();
  expect((await context.cookies()).find((cookie) => cookie.name === 'ujcms-access')?.value).not.toBe('expired-access-token');
  await page.locator('header').getByRole('button', { name: '退出' }).click();
  await expect(page.getByRole('link', { name: '登录后留言' })).toBeVisible();
  await page.reload();
  await expect(page.getByRole('link', { name: '登录后留言' })).toBeVisible();
  expect((await context.cookies()).filter((cookie) => cookie.name.startsWith('ujcms-'))).toHaveLength(0);
});

test('the admin API and the console login are not reachable through this site', async ({ request }) => {
  // The public REST API is relayed…
  expect((await request.get('/api/env/client-public-key')).status()).toBe(200);
  // …the admin API and the console's own login are not: this site is a public front end.
  expect((await request.get('/api/backend/core/user?page=1&pageSize=1')).status()).toBe(404);
  expect((await request.post('/api/auth/console/login', { data: { username, password: 'x' }, headers: { 'X-Ujcms-Console': '1' } })).status()).toBe(404);
});

test('a refresh token is spent once and the gateway keeps the pair it was given', async ({ page, context }) => {
  await login(page);
  // The header tells who is signed in whatever the message board's own settings are.
  const signedIn = page.locator('header').getByRole('button', { name: '退出' });
  const signedOut = page.locator('header').getByRole('link', { name: '登录', exact: true });
  await expect(signedIn).toBeVisible();
  const refreshCookie = () => context.cookies().then((cookies) => cookies.find((cookie) => cookie.name === 'ujcms-refresh')?.value);
  const first = await refreshCookie();
  const expire = async () => {
    const access = (await context.cookies()).find((cookie) => cookie.name === 'ujcms-access')!;
    await context.addCookies([{ ...access, value: 'expired-access-token' }]);
  };
  // Each expiry trades the refresh token for a new pair; the browser ends up holding the newest one every time.
  await expire();
  await page.reload();
  await expect(signedIn).toBeVisible();
  const second = await refreshCookie();
  expect(second).not.toBe(first);
  await expire();
  await page.reload();
  await expect(signedIn).toBeVisible();
  expect(await refreshCookie()).not.toBe(second);
  // A refresh token two generations old is a copy, not a late request: presenting it ends the login it belonged to.
  const refresh = (await context.cookies()).find((cookie) => cookie.name === 'ujcms-refresh')!;
  await context.addCookies([{ ...refresh, value: first! }]);
  await expire();
  await page.reload();
  await expect(signedOut).toBeVisible();
  expect((await context.cookies()).filter((cookie) => cookie.name.startsWith('ujcms-'))).toHaveLength(0);
});

test('a forced password change keeps the change token out of the page and sends only the new password', async ({ page, context }) => {
  await page.goto('/login');
  await stubCaptcha(page);
  await page.route('**/api/captcha/is-display', (route) => route.fulfill({ json: false }));
  // The gateway's own answer to a login that must change its password first: no token in the body, an HttpOnly cookie.
  await page.route('**/member-api/login', (route) =>
    route.fulfill({ json: { status: 1010, message: '首次登录请先修改密码' }, headers: { 'set-cookie': 'ujcms-change=test-change-token; Path=/; HttpOnly; SameSite=Lax' } }),
  );
  let sent: Record<string, unknown> | undefined;
  await page.route('**/member-api/password', async (route) => {
    sent = route.request().postDataJSON();
    await route.fulfill({ json: { status: 0 } });
  });
  await page.getByRole('textbox', { name: '用户名', exact: true }).fill(username);
  await page.getByRole('textbox', { name: '密码', exact: true }).fill(password);
  await page.getByRole('button', { name: '登录', exact: true }).click();
  await expect(page.getByRole('status')).toHaveText('首次登录请先修改密码');
  // The old password was checked by the login: the form asks only for the new one.
  await expect(page.getByRole('textbox', { name: '密码', exact: true })).toHaveCount(0);
  expect(await page.evaluate(() => document.cookie)).not.toContain('ujcms-change');
  expect((await context.cookies()).find((cookie) => cookie.name === 'ujcms-change')?.httpOnly).toBe(true);
  await page.getByRole('textbox', { name: '新密码', exact: true }).fill('NewPassword!29');
  await page.getByRole('textbox', { name: '确认新密码', exact: true }).fill('NewPassword!29');
  await page.getByRole('button', { name: '修改密码', exact: true }).click();
  await expect(page.getByRole('status')).toHaveText('密码已修改，请使用新密码登录。');
  expect(Object.keys(sent!)).toEqual(['newPassword']);
  expect(String(sent!.newPassword).length).toBeGreaterThan(100);
});

test('registration validates passwords and duplicate usernames and opens the real captcha', async ({ page }) => {
  await page.goto('/register');
  await page.getByRole('textbox', { name: '用户名', exact: true }).fill(username);
  await page.getByRole('textbox', { name: '密码', exact: true }).fill('TestPassword!29');
  await page.getByRole('textbox', { name: '确认密码', exact: true }).fill('OtherPassword!29');
  await page.getByRole('button', { name: '注册', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('两次输入的密码不一致');
  await page.getByRole('textbox', { name: '确认密码', exact: true }).fill('TestPassword!29');
  await page.getByRole('button', { name: '注册', exact: true }).click();
  await expect(page.getByRole('alert')).toContainText('用户名已存在');
  await page.getByRole('textbox', { name: '用户名', exact: true }).fill(`t${Date.now().toString().slice(-10)}`);
  await page.getByRole('button', { name: '注册', exact: true }).click();
  await expect(page.getByRole('dialog')).toBeVisible();
  await expect(page.getByRole('dialog').getByRole('button', { name: '看不清？使用字符验证码' })).toBeEnabled();
  await page.getByRole('dialog').getByRole('button', { name: '关闭', exact: true }).click();
  await expect(page.getByRole('dialog')).toHaveCount(0);
  await expect(page.getByRole('button', { name: '注册', exact: true })).toBeEnabled();
});

test('registration encrypts the password and directs successful registrations to login', async ({ page }) => {
  await page.goto('/register?returnTo=/message-board/create');
  await stubCaptcha(page);
  await page.route('**/member-api/register', async (route) => {
    const body = route.request().postDataJSON();
    expect(body.password).not.toBe('TestPassword!29');
    expect(body.password.length).toBeGreaterThan(100);
    expect(body.captchaToken).toBe('test-token');
    await route.fulfill({ json: { status: 0 } });
  });
  await page.getByRole('textbox', { name: '用户名', exact: true }).fill(`t${Date.now().toString().slice(-10)}`);
  await page.getByRole('textbox', { name: '密码', exact: true }).fill('TestPassword!29');
  await page.getByRole('textbox', { name: '确认密码', exact: true }).fill('TestPassword!29');
  await page.getByRole('button', { name: '注册', exact: true }).click();
  await expect(page).toHaveURL(/\/login\?registered=1/);
  await expect(page.getByRole('status')).toHaveText('注册成功，请登录。');
  await expect(page.getByRole('textbox', { name: '密码', exact: true })).toHaveValue('');
});

test('message submission preserves string IDs and retries errors before showing moderation feedback', async ({ page }) => {
  await login(page);
  await stubCaptcha(page);
  let attempts = 0;
  await page.route('**/member-api/message-board', async (route) => {
    const body = route.request().postDataJSON();
    expect(typeof body.typeId).toBe('string');
    expect(body.siteId).toBe('1');
    expect(body.title).toBe('留言测试');
    expect(body.open).toBe(false);
    await route.fulfill({ json: ++attempts === 1 ? { status: 1, message: '验证失败，请重试' } : { status: 0 } });
  });
  await page.getByRole('textbox', { name: '留言标题' }).fill('留言测试');
  await page.getByRole('textbox', { name: '留言内容' }).fill('提交后等待审核。');
  await page.getByRole('checkbox', { name: '公开留言内容' }).uncheck();
  await page.getByRole('button', { name: '确认提交' }).click();
  await expect(page.getByRole('alert')).toContainText('验证失败');
  await expect(page.getByRole('textbox', { name: '留言标题' })).toHaveValue('留言测试');
  await page.getByRole('button', { name: '确认提交' }).click();
  await expect(page).toHaveURL(/message-board\?submitted=1/);
  await expect(page.getByRole('status')).toContainText('等待管理员审核');
});

test('unsafe return URLs are rejected and cookie writes require same-origin JSON', async ({ page, request }) => {
  await page.goto('/login?returnTo=//example.com');
  await expect(page.getByRole('navigation', { name: '账号' }).getByRole('link', { name: '注册' })).toHaveAttribute('href', '/register?returnTo=/');
  const crossOrigin = await request.post('/member-api/logout', { data: {}, headers: { origin: 'https://example.com' } });
  expect(crossOrigin.status()).toBe(403);
  const form = await request.post('/member-api/logout', { form: {} });
  expect(form.status()).toBe(403);
  expect((await request.get('/member-api/unknown')).status()).toBe(404);
});
