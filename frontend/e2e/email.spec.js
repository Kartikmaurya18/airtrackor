import { test, expect } from '@playwright/test'

/**
 * Week 8: the e-mail alerts switch, signed in with the local test login. Needs a backend with mail set up
 * (spring.mail.host plus aerotrack.mail.*, e.g. against a local test mail server); skipped where mail is off,
 * as on the CI stack. That e-mails are really delivered is covered by the backend tests (a real SMTP server).
 */
test('e-mail alerts switch: on, kept after reload, off', async ({ page, request }) => {
  const me = await (await request.get('/api/v1/me')).json()
  test.skip(!me.emailAlertsAvailable, 'this server has no mail set up')

  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))
  await page.goto('/')
  await expect(page.getByText(/[1-9][\d,]* aircraft in view/)).toBeVisible({ timeout: 30_000 })
  await page.getByRole('button', { name: 'Test sign-in (development only)' }).click()
  await expect(page.getByRole('button', { name: 'Account menu' })).toBeVisible()

  await page.getByRole('button', { name: 'Alerts', exact: true }).click()
  const panel = page.getByRole('complementary', { name: 'Alerts' })
  const box = panel.getByLabel('Also e-mail me my alerts')
  await expect(box).not.toBeChecked()
  await expect(panel.getByText('Sent to test.user@example.test')).toBeVisible()

  await box.click()
  await expect(box).toBeChecked()
  await page.reload()
  await page.getByRole('button', { name: 'Alerts', exact: true }).click({ timeout: 15_000 })
  await expect(box).toBeChecked() // stored with the account

  await box.click()
  await expect(box).not.toBeChecked()

  // Clean up the test account.
  await page.getByRole('button', { name: 'Account menu' }).click()
  await page.getByRole('menuitem', { name: 'Delete my account…' }).click()
  await page.getByRole('button', { name: 'Delete permanently' }).click()
  await expect(page.getByText('Your account has been deleted.')).toBeVisible()
  expect(errors).toEqual([])
})
