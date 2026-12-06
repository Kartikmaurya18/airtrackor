import { test, expect } from '@playwright/test'

/** Needs the backend running in synthetic mode on :8081. */
test('analytics panel groups the tracked aircraft', async ({ page }, testInfo) => {
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))

  await page.goto('/')
  await expect(page.getByText('Connected')).toBeVisible({ timeout: 20_000 })
  await page.getByRole('button', { name: 'Analytics' }).click()

  const panel = page.getByRole('dialog', { name: 'Aviation analytics' })
  await expect(panel).toBeVisible()
  await expect.poll(async () => Number((await panel.getByTestId('analytics-total').innerText()).replaceAll(',', '')), { timeout: 15_000 }).toBeGreaterThan(20)

  for (const id of ['chart-type', 'chart-altitude', 'chart-country', 'chart-geo', 'chart-activity']) {
    await expect(panel.getByTestId(id)).toBeVisible()
  }
  // Simulated aircraft must never be given a country or a real-looking type mix of "unknown".
  await expect(panel.getByTestId('chart-country')).toContainText('Simulated (no country)')
  await expect(panel.getByText('simulated aircraft, not real')).toBeVisible()
  // The map-square chart has hover text per square.
  await expect(panel.getByTestId('chart-geo').locator('rect title').first()).toBeAttached()

  await page.screenshot({ path: testInfo.outputPath('analytics.png') })
  console.log('SCREENSHOT', testInfo.outputPath('analytics.png'))

  // Only one panel at a time.
  await page.getByRole('button', { name: 'Monitor' }).click()
  await expect(panel).toBeHidden()
  await expect(page.getByRole('dialog', { name: 'System monitoring' })).toBeVisible()
  expect(errors).toEqual([])
})
