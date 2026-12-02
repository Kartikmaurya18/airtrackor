import { test, expect } from '@playwright/test'

/**
 * Week 7 alerts in the browser, signed in with the local test login (backend: db profile and
 * aerotrack.auth.dev-login=true; never on a server). Creating and deleting rules goes to the real backend; that
 * the server fires alerts is covered by the backend tests, so here one new alert is fed into the app's polling
 * to check the pop-up.
 */
test('alerts: create from an aircraft, airport alert, pop-up for a new alert, delete', async ({ page }) => {
  test.setTimeout(90_000)
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))

  await page.goto('/')
  await expect(page.getByText(/[1-9][\d,]* aircraft in view/)).toBeVisible({ timeout: 30_000 })

  // Signed out: the panel explains that alerts need an account.
  await page.getByRole('button', { name: 'Alerts', exact: true }).click()
  await expect(page.getByText('Sign in to get alerts', { exact: false })).toBeVisible()
  await page.getByRole('button', { name: 'Close alerts' }).click()

  await page.getByRole('button', { name: 'Test sign-in (development only)' }).click()
  await expect(page.getByRole('button', { name: 'Account menu' })).toBeVisible()

  // Open an aircraft and ask for an alert from its panel.
  const icao24 = await page.evaluate(() => window.__aerotrack.store.values().next().value.icao24)
  await page.getByPlaceholder(/Search/).fill(icao24)
  await page.getByRole('button', { name: new RegExp(icao24, 'i') }).first().click()
  await page.getByRole('button', { name: '🔔 Alert' }).click()
  const panel = page.getByRole('complementary', { name: 'Alerts' })
  await expect(panel.getByLabel('Aircraft')).toHaveValue(icao24)
  // Demo traffic says where to find aircraft that are about to take off.
  await expect(panel.getByText('Demo traffic: aircraft wait on the ground')).toBeVisible()

  await panel.getByLabel('Event').selectOption('landing')
  await panel.getByRole('button', { name: 'Create alert' }).click()
  await expect(panel.getByText('· Lands')).toBeVisible()

  // An airport alert; an unknown airport is refused with a clear message.
  await panel.getByLabel('Event').selectOption('near_airport')
  await panel.getByLabel('Airport code').fill('XXX')
  await panel.getByRole('button', { name: 'Create alert' }).click()
  await expect(panel.getByText('Unknown airport XXX')).toBeVisible()
  await panel.getByLabel('Airport code').fill('BOM')
  await panel.getByLabel('Radius in nautical miles').fill('15')
  await panel.getByRole('button', { name: 'Create alert' }).click()
  await expect(panel.getByText('· Within 15 nm of BOM')).toBeVisible()

  // Rules are stored with the account.
  await page.reload()
  await page.getByRole('button', { name: 'Alerts', exact: true }).click({ timeout: 15_000 })
  await expect(panel.getByText('· Lands')).toBeVisible()
  await expect(panel.getByText('· Within 15 nm of BOM')).toBeVisible()
  await page.getByRole('button', { name: 'Close alerts' }).click()

  // A new alert arrives on the next poll (every 20 s): pop-up and a "new" badge.
  await page.route('**/api/v1/me/alerts/events?after=*', (route) =>
    route.fulfill({
      json: {
        events: [{ id: 900001, ruleId: null, kind: 'landing', icao24, message: 'TEST123 landed (simulated)', lat: null, lon: null, createdAt: new Date().toISOString(), read: false }],
        unread: 1,
      },
    }),
  )
  await expect(page.getByRole('status').getByText('TEST123 landed (simulated)')).toBeVisible({ timeout: 30_000 })
  await page.unroute('**/api/v1/me/alerts/events?after=*')
  await expect(page.getByRole('button', { name: 'Alerts · 1 new' })).toBeVisible()

  // Opening the panel shows it and marks it read.
  await page.getByRole('button', { name: 'Alerts · 1 new' }).click()
  await expect(panel.getByText('TEST123 landed (simulated)')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Alerts', exact: true })).toBeVisible()

  // Delete both rules.
  await panel.getByRole('button', { name: /Delete alert .*Lands/ }).click()
  await panel.getByRole('button', { name: /Delete alert .*Within 15 nm of BOM/ }).click()
  await expect(panel.getByText('None yet.')).toBeVisible()

  // Clean up: delete the test account (and with it everything saved).
  await page.getByRole('button', { name: 'Account menu' }).click()
  await page.getByRole('menuitem', { name: 'Delete my account…' }).click()
  await page.getByRole('button', { name: 'Delete permanently' }).click()
  await expect(page.getByText('Your account has been deleted.')).toBeVisible()

  expect(errors).toEqual([])
})
