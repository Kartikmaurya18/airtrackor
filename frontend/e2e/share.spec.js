import { test, expect } from '@playwright/test'

/** Shareable links: opening an aircraft or airport from a link, the address bar following, and the copy button. */
test('links open an aircraft or an airport, and can be copied', async ({ page, context }) => {
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))

  // An airport link opens its panel.
  await page.goto('/?airport=bom')
  await expect(page.getByRole('heading', { name: /Chhatrapati Shivaji/ })).toBeVisible({ timeout: 30_000 })
  await expect(page.getByText(/[1-9][\d,]* aircraft in view/)).toBeVisible({ timeout: 30_000 })

  // Find an aircraft through search; the address bar follows the selection.
  await page.getByRole('button', { name: 'Close airport' }).click()
  await expect(page).not.toHaveURL(/airport=/)
  await page.getByLabel('Search aircraft and airports').fill('SIM')
  const first = page.getByRole('button', { name: /^SIM\d+/ }).first()
  const callsign = (await first.textContent()).match(/SIM\d+/)[0]
  await first.click()
  await expect(page).toHaveURL(/[?&]aircraft=[0-9a-f]{6}/)

  // Copy the link and open it in a new tab: the same aircraft's panel appears.
  await context.grantPermissions(['clipboard-read', 'clipboard-write'])
  await page.getByRole('button', { name: '🔗 Share' }).click()
  await expect(page.getByRole('button', { name: 'Link copied' })).toBeVisible()
  const link = await page.evaluate(() => navigator.clipboard.readText())
  expect(link).toMatch(/\?aircraft=[0-9a-f]{6}$/)

  const other = await context.newPage()
  await other.goto(link)
  await expect(other.getByRole('heading', { name: callsign })).toBeVisible({ timeout: 30_000 })

  // A link to an aircraft that is not tracked says so instead of showing nothing.
  await other.goto('/?aircraft=ffffff')
  await expect(other.getByText('FFFFFF is not being tracked right now.')).toBeVisible({ timeout: 30_000 })

  expect(errors).toEqual([])
})
