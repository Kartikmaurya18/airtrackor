import { defineConfig } from '@playwright/test'

// Uses the locally installed Microsoft Edge (no browser download).
// Local development: start the backend (db profile) first; Vite is started here if it is not running.
// Deployed site:     AEROTRACK_URL=https://your.site npx playwright test e2e/prod-smoke.spec.js
//                    (CI uses Playwright's own Chromium: set PW_CHANNEL=chromium)
const target = process.env.AEROTRACK_URL

export default defineConfig({
  testDir: './e2e',
  timeout: 60_000,
  use: {
    baseURL: target ?? 'http://localhost:5173',
    channel: process.env.PW_CHANNEL === 'chromium' ? undefined : 'msedge',
    viewport: { width: 1400, height: 860 },
    // A password-protected deployment (SITE_PASSWORD=on): AEROTRACK_USER / AEROTRACK_PASSWORD
    httpCredentials: process.env.AEROTRACK_PASSWORD
      ? { username: process.env.AEROTRACK_USER ?? 'aerotrack', password: process.env.AEROTRACK_PASSWORD }
      : undefined,
    launchOptions: { args: ['--enable-unsafe-swiftshader', '--use-angle=swiftshader'] },
  },
  webServer: target
    ? undefined
    : {
        command: 'npm run dev',
        url: 'http://localhost:5173',
        reuseExistingServer: true,
      },
})
