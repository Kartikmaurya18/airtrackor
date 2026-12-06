import { test, expect } from '@playwright/test'

/** Needs the backend with the db profile (history stored) running on :8081 for a minute or two before. */
test('selected aircraft shows flight analytics from its stored track', async ({ page }, testInfo) => {
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))

  await page.goto('/')
  await expect(page.getByText('Connected')).toBeVisible({ timeout: 20_000 })
  await page.getByLabel('Search aircraft').fill('SIM1')
  await page.locator('ul button').first().click()

  const section = page.getByTestId('flight-analytics')
  await expect(section).toBeVisible({ timeout: 20_000 })
  for (const id of ['stat-distance', 'stat-duration', 'stat-avg-speed', 'stat-max-speed', 'stat-avg-alt', 'stat-max-alt']) {
    await expect(section.getByTestId(id)).toBeVisible()
  }
  // Real figures from stored positions, and it says they are simulated.
  await expect(section.getByTestId('stat-distance')).toContainText(/\d[\d,]* nm/)
  await expect(section.getByTestId('stat-max-alt')).toContainText(/\d[\d,]* ft/)
  await expect(section).toContainText('simulated positions')
  await page.screenshot({ path: testInfo.outputPath('flight-analytics.png') })
  console.log('SCREENSHOT', testInfo.outputPath('flight-analytics.png'))
  expect(errors).toEqual([])
})
