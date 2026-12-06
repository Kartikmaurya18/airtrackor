import { test, expect } from '@playwright/test'

/** Needs the backend on :8081 (any source). */
test('dark mode: toggle, remembered, map rebuilt with its aircraft layers', async ({ page }, testInfo) => {
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))
  await page.emulateMedia({ colorScheme: 'light' })
  await page.goto('/')
  await expect(page.getByTestId('theme-toggle')).toBeVisible({ timeout: 20_000 })

  const html = page.locator('html')
  await expect(html).not.toHaveClass(/dark/)
  const toggle = page.getByTestId('theme-toggle')
  await expect(toggle).toHaveAttribute('aria-pressed', 'false')

  // Panel colours: the monitor panel is white in light, dark in dark.
  await page.getByRole('button', { name: 'Monitor' }).click()
  const tile = page.getByTestId('tile-incoming')
  await expect(tile).toBeVisible()
  const bg = () => tile.evaluate((el) => getComputedStyle(el).backgroundColor)
  expect(await bg()).toBe('rgb(255, 255, 255)')

  await toggle.click()
  await expect(html).toHaveClass(/dark/)
  await expect(toggle).toHaveAttribute('aria-pressed', 'true')
  expect(await bg()).toBe('rgb(31, 41, 55)')

  // The map reloads its style; our layers and the aircraft come back.
  await expect.poll(() => page.evaluate(() => {
    const m = window.__aerotrack.map
    return m.isStyleLoaded() && Boolean(m.getLayer('aircraft-icons')) && Boolean(m.getLayer('trail-line'))
  }), { timeout: 20_000 }).toBe(true)
  await expect.poll(() => page.evaluate(() => window.__aerotrack.map.querySourceFeatures('aircraft').length), { timeout: 20_000 }).toBeGreaterThan(0)
  const halo = await page.evaluate(() => window.__aerotrack.map.getPaintProperty('aircraft-labels', 'text-halo-color'))
  expect(halo).toBe('#0b1220')
  await page.screenshot({ path: testInfo.outputPath('dark.png') })
  console.log('SCREENSHOT', testInfo.outputPath('dark.png'))

  // Remembered after a reload, and back to light on request.
  await page.reload()
  await expect(page.getByTestId('theme-toggle')).toBeVisible({ timeout: 20_000 })
  await expect(html).toHaveClass(/dark/)
  await page.getByTestId('theme-toggle').click()
  await expect(html).not.toHaveClass(/dark/)
  await expect.poll(() => page.evaluate(() => window.__aerotrack.map.getPaintProperty('aircraft-labels', 'text-halo-color')), { timeout: 20_000 }).toBe('#ffffff')
  expect(errors).toEqual([])
})

test('dark mode follows the system setting the first time', async ({ page }) => {
  await page.emulateMedia({ colorScheme: 'dark' })
  await page.goto('/')
  await expect(page.locator('html')).toHaveClass(/dark/)
})
