import { test, expect } from '@playwright/test'

/**
 * Accounts in the browser, with the local test login (backend: db profile and aerotrack.auth.dev-login=true;
 * never on a server). Google sign-in itself needs a real Google account and is checked by hand.
 */
test('test sign-in, account menu, sign out, delete account', async ({ page }) => {
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))

  await page.goto('/')
  await expect(page.getByText(/[1-9][\d,]* aircraft in view/)).toBeVisible({ timeout: 30_000 })

  // Sign in (test login) and see the account menu.
  await page.getByRole('button', { name: 'Test sign-in (development only)' }).click()
  const menuButton = page.getByRole('button', { name: 'Account menu' })
  await expect(menuButton).toBeVisible()
  await expect(menuButton).toContainText('Test user')

  // Still signed in after a reload (server-side session).
  await page.reload()
  await expect(menuButton).toBeVisible({ timeout: 15_000 })

  // Sign out.
  await menuButton.click()
  await page.getByRole('menuitem', { name: 'Sign out' }).click()
  await expect(page.getByRole('button', { name: 'Test sign-in (development only)' })).toBeVisible()

  // Sign in again and delete the account (with confirmation).
  await page.getByRole('button', { name: 'Test sign-in (development only)' }).click()
  await menuButton.click()
  await page.getByRole('menuitem', { name: 'Delete my account…' }).click()
  await page.getByRole('button', { name: 'Delete permanently' }).click()
  await expect(page.getByText('Your account has been deleted.')).toBeVisible()
  await expect(menuButton).toHaveCount(0)

  // The privacy notice explains accounts and cookies.
  await page.getByRole('button', { name: 'About & privacy' }).click()
  await expect(page.getByText('Accounts are optional.')).toBeVisible()

  expect(errors).toEqual([])
})
