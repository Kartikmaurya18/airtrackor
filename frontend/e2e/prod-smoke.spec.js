import { test, expect } from '@playwright/test'

/**
 * Smoke test for a deployed (production-build) site. Uses only what a visitor sees: no dev-only hooks.
 * Run against any URL:  AEROTRACK_URL=https://your.site npx playwright test e2e/prod-smoke.spec.js
 * Console errors fail the test, which also catches Content-Security-Policy violations.
 */
test('deployed site: live map, simulated label, search, airport status', async ({ page }) => {
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))
  page.on('console', (m) => {
    if (m.type() === 'error' && !m.text().startsWith('Failed to load resource')) errors.push(m.text())
  })
  page.on('response', (r) => r.status() >= 400 && errors.push(`HTTP ${r.status()} ${r.url()}`))

  await page.goto('/')
  await expect(page.getByText('SIMULATED TRAFFIC')).toBeVisible({ timeout: 30_000 })
  await expect(page.getByText('Connected')).toBeVisible({ timeout: 30_000 })
  await expect(page.locator('canvas.maplibregl-canvas')).toBeVisible()
  await expect(page.getByText(/[1-9][\d,]* aircraft in view/)).toBeVisible({ timeout: 30_000 })

  await page.getByLabel('Search aircraft and airports').fill('BOM')
  await page.getByRole('button', { name: /Chhatrapati Shivaji/ }).click()
  await expect(page.getByText('Runway in use', { exact: true })).toBeVisible({ timeout: 15_000 })
  await expect(page.getByText(/aircraft within 30 nm/)).toBeVisible()

  // About & privacy: credits, simulated notice, boundary notice.
  await page.getByRole('button', { name: 'About & privacy' }).click()
  const about = page.getByRole('dialog', { name: 'About AeroTrack India' })
  await expect(about.getByText('The aircraft on this site are simulated.')).toBeVisible()
  // Either the Survey of India boundary is deployed, or no boundaries are shown at all.
  await expect(about.getByText(/Source: Survey of India, Government of India\. The base map|does not show international, disputed or state boundaries/)).toBeVisible()
  await expect(about.getByText(/OpenStreetMap contributors/)).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(about).toBeHidden()

  expect(errors).toEqual([])
})
