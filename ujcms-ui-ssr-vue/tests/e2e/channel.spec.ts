import { expect, test } from '@playwright/test';

// Uses the same running backend and default demo seed as smoke.spec.ts.
test('About Us renders the CMS body before JavaScript runs', async ({ browser, baseURL, request }) => {
  const response = await request.get('/api/channel/slug/about-us');
  expect(response.ok()).toBe(true);
  const channel = await response.json();
  expect(channel.text).toBeTruthy();

  const context = await browser.newContext({ javaScriptEnabled: false });
  const page = await context.newPage();
  try {
    await page.goto(`${baseURL}/channel/about-us`);
    await expect(page.locator('article h1')).toHaveText(channel.name);
    const body = page.locator('article .article-body');
    await expect(body).toBeVisible();
    expect(await body.evaluate((element) => element.innerHTML)).toBe(channel.text);
    await expect(page.getByRole('navigation', { name: '面包屑' })).toContainText(channel.name);
    await expect(page.getByRole('navigation', { name: '分页', exact: true })).toHaveCount(0);
    await expect(page.locator('main aside')).toHaveCount(0);
    await expect(page.getByText('暂无文章', { exact: true })).toHaveCount(0);
    await expect(page.getByRole('link', { name: '全部', exact: true })).toHaveCount(0);
  } finally {
    await context.close();
  }
});

test('navigation switches between article listings and About Us without fetching articles for the single page', async ({ page }) => {
  const hydrationErrors: string[] = [];
  page.on('console', (message) => {
    if (/hydration/i.test(message.text())) hydrationErrors.push(message.text());
  });

  await page.goto('/channel/news');
  await expect(page.locator('main a[href^="/article/"]').first()).toBeVisible();
  await expect(page.getByRole('navigation', { name: '分页', exact: true })).toBeVisible();

  const articleRequests: string[] = [];
  await page.route('**/api/article/**', async (route) => {
    articleRequests.push(route.request().url());
    await route.fulfill({ status: 503, contentType: 'application/json', body: '{}' });
  });
  const viewRequest = page.waitForRequest(/\/api\/channel\/view\/\d+$/);
  await page.locator('header nav').getByRole('link', { name: '关于我们', exact: true }).click();
  await expect(page).toHaveURL(/\/channel\/about-us$/);
  await expect(page.locator('article h1')).toHaveText('关于我们');
  await expect(page.locator('article .article-body p').first()).toContainText('本站是用 UJCMS 搭建的综合门户');
  await expect(page.getByRole('navigation', { name: '分页', exact: true })).toHaveCount(0);
  await expect(page.locator('main aside')).toHaveCount(0);
  await viewRequest;
  expect(articleRequests).toEqual([]);

  await page.unroute('**/api/article/**');
  await page.locator('header nav').getByRole('link', { name: '新闻', exact: true }).click();
  await expect(page).toHaveURL(/\/channel\/news$/);
  await expect(page.locator('main a[href^="/article/"]').first()).toBeVisible();
  await expect(page.getByRole('navigation', { name: '分页', exact: true })).toBeVisible();
  await expect(page.locator('main aside')).toBeVisible();
  await expect(page.locator('article h1')).toHaveCount(0);
  expect(hydrationErrors).toEqual([]);
});
