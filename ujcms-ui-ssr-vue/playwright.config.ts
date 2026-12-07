import { defineConfig, devices } from '@playwright/test';

const port = process.env.UJCMS_E2E_PORT ?? '3000';

export default defineConfig({
  testDir: './tests/e2e',
  timeout: 30_000,
  reporter: 'list',
  use: {
    ...devices['Desktop Chrome'],
    baseURL: `http://localhost:${port}`,
    navigationTimeout: 60_000,
    screenshot: 'only-on-failure',
    trace: 'retain-on-failure',
    video: 'retain-on-failure',
  },
  webServer: {
    command: 'pnpm build && pnpm start',
    url: `http://localhost:${port}`,
    env: { PORT: port },
    reuseExistingServer: process.env.UJCMS_E2E_REUSE_SERVER === '1',
    timeout: 300_000,
  },
});
