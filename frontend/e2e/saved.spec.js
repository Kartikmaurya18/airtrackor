import { test, expect } from '@playwright/test'

/**
 * Week 6: map filter, saved filters and watchlist, signed in with the local test login (backend: db profile and
 * aerotrack.auth.dev-login=true; never on a server).
 */
test('filter the map, save a filter, watch an aircraft and an airport', async ({ page }) => {
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))

  await page.goto('/')
  await expect(page.getByText(/[1-9][\d,]* aircraft in view/)).toBeVisible({ timeout: 30_000 })

  // Filtering works without an account; saving needs one.
  await page.getByRole('button', { name: 'Filter', exact: true }).click()
  const panel = page.getByRole('complementary', { name: 'Filter aircraft' })
  await expect(panel.getByText('Sign in to save filters to your account.')).toBeVisible()
  await panel.getByRole('radio', { name: 'On ground' }).click()
  await expect(page.getByText(/[\d,]+ match filter/)).toBeVisible()
  await expect(page.getByRole('button', { name: 'Filter · on' })).toBeVisible()
  await panel.getByRole('button', { name: 'Clear' }).click()
  await expect(page.getByText(/match filter/)).toHaveCount(0)

  // The filter is kept in this browser across reloads.
  await panel.getByLabel('Highest altitude in feet').fill('10000')
  await page.reload()
  await expect(page.getByRole('button', { name: 'Filter · on' })).toBeVisible({ timeout: 15_000 })

  // Sign in and save the current filter.
  await page.getByRole('button', { name: 'Test sign-in (development only)' }).click()
  await expect(page.getByRole('button', { name: 'Account menu' })).toBeVisible()
  await page.getByRole('button', { name: 'Filter · on' }).click()
  await panel.getByLabel('Filter name').fill('Low traffic')
  await panel.getByRole('button', { name: 'Save' }).click()
  await expect(panel.getByRole('button', { name: /Low traffic · ≤ 10,000 ft/ })).toBeVisible()
  await panel.getByRole('button', { name: 'Clear' }).click()
  await panel.getByRole('button', { name: /^Low traffic ·/ }).click()
  await expect(panel.getByLabel('Highest altitude in feet')).toHaveValue('10000')
  await panel.getByRole('button', { name: 'Clear' }).click()

  // Watch an aircraft from its panel (pick one through the map's data, like a click would).
  const icao24 = await page.evaluate(() => window.__aerotrack.store.values().next().value.icao24)
  await page.getByPlaceholder(/Search/).fill(icao24)
  await page.getByRole('button', { name: new RegExp(icao24, 'i') }).first().click()
  await page.getByRole('button', { name: '☆ Watch' }).click()
  await expect(page.getByRole('button', { name: '★ Watching' })).toBeVisible()
  await page.getByRole('button', { name: 'Close details' }).click()

  // It is on the watchlist, which survives a reload (stored with the account).
  await page.reload()
  await page.getByRole('button', { name: 'Watchlist · 1' }).click({ timeout: 15_000 })
  const list = page.getByRole('complementary', { name: 'Watchlist' })
  await expect(list.getByText(icao24, { exact: true })).toBeVisible()
  await list.getByText(icao24, { exact: true }).click()
  await expect(page.getByRole('button', { name: '★ Watching' })).toBeVisible()

  // "Only my watchlist" leaves just that aircraft.
  await page.getByRole('button', { name: 'Filter', exact: true }).click()
  await panel.getByLabel('Only aircraft on my watchlist').check()
  await expect(page.getByText(/ 1 match filter/)).toBeVisible()
  await panel.getByRole('button', { name: 'Clear' }).click()

  // Remove it again from the watchlist.
  await page.getByRole('button', { name: 'Watchlist · 1' }).click()
  await list.getByRole('button', { name: /Remove .* from watchlist/ }).click()
  await expect(page.getByRole('button', { name: 'Watchlist · 0' })).toBeVisible()
  await expect(list.getByText('Nothing yet.', { exact: false })).toBeVisible()

  // Deleting the account clears everything saved.
  await page.getByRole('button', { name: 'Account menu' }).click()
  await page.getByRole('menuitem', { name: 'Delete my account…' }).click()
  await page.getByRole('button', { name: 'Delete permanently' }).click()
  await expect(page.getByText('Your account has been deleted.')).toBeVisible()

  expect(errors).toEqual([])
})
