import { expect, test } from '@playwright/test';

// Like smoke.spec.ts, these tests use the running backend's default demo seed.
test('homepage renders the first slide and latest news before JavaScript runs', async ({ browser, baseURL }) => {
  const context = await browser.newContext({ javaScriptEnabled: false });
  const page = await context.newPage();
  try {
    await page.goto(baseURL!);
    const carousel = page.getByRole('region', { name: '焦点图轮播' });
    await expect(carousel.getByRole('link')).toHaveCount(1);
    await expect(carousel.getByRole('link')).toBeVisible();
    await expect(carousel.getByRole('button', { name: '第 1 张' })).toHaveAttribute('aria-current', 'true');
    const latest = page.getByRole('region', { name: '最新文章' });
    await expect(latest.getByRole('listitem')).toHaveCount(10);
    await expect(latest.getByRole('button', { name: '点击加载更多' })).toBeVisible();
  } finally {
    await context.close();
  }
});

test('carousel supports arrows, indicators and keyboard navigation after hydration', async ({ page }) => {
  const hydrationErrors: string[] = [];
  page.on('console', (message) => {
    if (/hydration/i.test(message.text())) hydrationErrors.push(message.text());
  });
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await page.goto('/');
  const carousel = page.getByRole('region', { name: '焦点图轮播' });
  const indicators = carousel.getByRole('button', { name: /^第 \d+ 张$/ });
  const count = await indicators.count();
  expect(count).toBeGreaterThan(1);
  await carousel.getByRole('button', { name: '下一张' }).click();
  await expect(indicators.nth(1)).toHaveAttribute('aria-current', 'true');
  await expect(carousel.getByRole('link')).toHaveCount(1);
  await carousel.getByRole('button', { name: '上一张' }).click();
  await expect(indicators.first()).toHaveAttribute('aria-current', 'true');
  await carousel.getByRole('button', { name: '上一张' }).click();
  await expect(indicators.last()).toHaveAttribute('aria-current', 'true');
  await indicators.first().click();
  await page.keyboard.press('ArrowRight');
  await expect(indicators.nth(1)).toHaveAttribute('aria-current', 'true');
  await page.keyboard.press('ArrowLeft');
  await expect(indicators.first()).toHaveAttribute('aria-current', 'true');
  expect(hydrationErrors).toEqual([]);
});

test('carousel autoplay pauses for hover, keyboard focus and reduced motion', async ({ page }) => {
  await page.clock.install();
  await page.goto('/');
  const carousel = page.getByRole('region', { name: '焦点图轮播' });
  const indicators = carousel.getByRole('button', { name: /^第 \d+ 张$/ });
  const count = await indicators.count();
  expect(count).toBeGreaterThan(1);
  await expect(indicators.first()).toHaveAttribute('aria-current', 'true');
  await page.clock.fastForward(5000);
  await expect(indicators.nth(1)).toHaveAttribute('aria-current', 'true');

  await carousel.hover();
  await page.clock.fastForward(10000);
  await expect(indicators.nth(1)).toHaveAttribute('aria-current', 'true');
  await page.mouse.move(0, 0);
  await page.clock.fastForward(5000);
  await expect(indicators.nth(2 % count)).toHaveAttribute('aria-current', 'true');

  await indicators.first().focus();
  await page.clock.fastForward(10000);
  await expect(indicators.nth(2 % count)).toHaveAttribute('aria-current', 'true');
  await carousel.getByRole('button', { name: '暂停轮播' }).click();
  await page.locator('header a').first().focus();
  await page.mouse.move(0, 0);
  await page.clock.fastForward(10000);
  await expect(indicators.nth(2 % count)).toHaveAttribute('aria-current', 'true');

  await carousel.getByRole('button', { name: '播放轮播' }).click();
  await page.locator('header a').first().focus();
  await page.mouse.move(0, 0);
  await page.clock.fastForward(5000);
  await expect(indicators.nth(3 % count)).toHaveAttribute('aria-current', 'true');
  await page.emulateMedia({ reducedMotion: 'reduce' });
  await expect(carousel.getByRole('button', { name: '暂停轮播' })).toHaveCount(0);
  await page.clock.fastForward(10000);
  await expect(indicators.nth(3 % count)).toHaveAttribute('aria-current', 'true');
});

test('load more appends news, retries a failed page and prevents concurrent requests', async ({ page }) => {
  await page.goto('/');
  const latest = page.getByRole('region', { name: '最新文章' });
  const rows = latest.getByRole('listitem');
  const titles = rows.locator('p > a').first();
  await expect(rows).toHaveCount(10);
  const originalRows = await rows.allTextContents();
  await expect(titles).toBeVisible();

  let fail = true;
  const requestedPages: string[] = [];
  let releaseRequest: () => void = () => {};
  const pendingRequest = new Promise<void>((resolve) => {
    releaseRequest = resolve;
  });
  await page.route('**/api/article/page?**', async (route) => {
    const params = new URL(route.request().url()).searchParams;
    expect(params.get('channel')).toBe('news');
    expect(params.get('isIncludeSubChannel')).toBe('true');
    expect(params.get('orderBy')).toBe('publishDate_desc');
    expect(params.get('pageSize')).toBe('10');
    requestedPages.push(params.get('page')!);
    if (fail) {
      fail = false;
      await route.fulfill({ status: 503, contentType: 'application/json', body: '{}' });
    } else {
      await pendingRequest;
      await route.continue();
    }
  });

  await latest.getByRole('button', { name: '点击加载更多' }).click();
  await expect(latest.getByRole('alert')).toHaveText('加载失败，请重试');
  expect(await rows.allTextContents()).toEqual(originalRows);

  // Two clicks within one tick exercise the handler's guard before the DOM
  // reflects the disabled state.
  await latest.getByRole('button', { name: '点击加载更多' }).evaluate((button: HTMLButtonElement) => {
    button.click();
    button.click();
  });
  await expect(latest.getByRole('button', { name: '加载中...' })).toBeDisabled();
  await expect.poll(() => requestedPages).toEqual(['2', '2']);
  releaseRequest();
  await expect.poll(() => rows.count()).toBeGreaterThan(10);
  await expect(latest.getByRole('alert')).toHaveCount(0);
  expect((await rows.allTextContents()).slice(0, 10)).toEqual(originalRows);

  // The default seed has two pages; keep the check valid if more news is added.
  while (await latest.getByRole('button', { name: '点击加载更多', exact: true }).count()) {
    await latest.getByRole('button', { name: '点击加载更多', exact: true }).click();
    await expect(latest.getByRole('button', { name: '加载中...' })).toHaveCount(0);
  }
  await expect(latest.getByRole('button', { name: '没有更多了' })).toBeDisabled();
  const links = await rows.evaluateAll((items) => items.map((item) => item.querySelector('a')?.getAttribute('href')));
  expect(new Set(links).size).toBe(links.length);
});
