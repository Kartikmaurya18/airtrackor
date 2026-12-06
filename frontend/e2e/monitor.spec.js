import { test, expect } from '@playwright/test'

/** Needs the backend running in synthetic mode on :8081. */
test('monitoring panel shows live server numbers', async ({ page }) => {
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))

  await page.goto('/')
  await expect(page.getByText('Connected')).toBeVisible({ timeout: 20_000 })
  await page.getByRole('button', { name: 'Monitor' }).click()

  const panel = page.getByRole('dialog', { name: 'System monitoring' })
  await expect(panel).toBeVisible()
  for (const title of [
    'Incoming messages',
    'Active aircraft',
    'WebSocket connections',
    'API response time',
    'Processing failures',
    'Data freshness',
  ]) {
    await expect(panel.getByText(title, { exact: false }).first()).toBeVisible({ timeout: 10_000 })
  }

  // Real numbers: aircraft are tracked, this page holds a WebSocket, and data is fresh.
  const aircraft = panel.getByTestId('tile-aircraft')
  await expect(aircraft).not.toContainText(/^Active aircraft\s*–/, { timeout: 15_000 })
  await expect.poll(async () => Number((await aircraft.innerText()).match(/\d[\d,]*/)?.[0].replaceAll(',', '')), { timeout: 15_000 }).toBeGreaterThan(20)
  await expect(panel.getByTestId('tile-websockets')).toContainText(/\b[1-9]\b/)
  await expect(panel.getByTestId('tile-freshness')).toContainText(/\d/)

  await panel.getByRole('button', { name: 'Close monitoring' }).click()
  await expect(panel).toBeHidden()
  expect(errors).toEqual([])
})
