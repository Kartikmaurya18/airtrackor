import { test, expect } from '@playwright/test'

/**
 * Playback on a deployed site with a database (db profile) and a few minutes of recordings.
 * AEROTRACK_URL=https://your.site npx playwright test e2e/playback.spec.js
 */
test('playback: replays recorded aircraft, moves with the slider, returns to live', async ({ page }) => {
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))
  page.on('console', (m) => {
    if (m.type() === 'error' && !m.text().startsWith('Failed to load resource')) errors.push(m.text())
  })

  await page.goto('/')
  await expect(page.getByText(/[1-9][\d,]* aircraft in view/)).toBeVisible({ timeout: 30_000 })

  await page.getByRole('button', { name: /Playback/ }).click()
  await expect(page.getByText(/^PLAYBACK · /)).toBeVisible()
  const slider = page.getByLabel('Playback time')
  await expect(slider).toBeVisible({ timeout: 20_000 })
  await expect(page.getByText(/playback\)/)).toBeVisible() // status bar transport
  await expect(page.getByText(/[1-9][\d,]* aircraft in view/)).toBeVisible({ timeout: 20_000 })

  // Seek to the start: the time shown changes and aircraft are still replayed.
  const time = page.getByTestId('playback-time')
  const before = await time.textContent()
  const min = await slider.getAttribute('min')
  await slider.evaluate((el, v) => {
    const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set
    set.call(el, v)
    el.dispatchEvent(new Event('input', { bubbles: true }))
  }, String(Number(min) + 60_000))
  await expect(time).not.toHaveText(before)
  await expect(page.getByText(/[1-9][\d,]* aircraft in view/)).toBeVisible({ timeout: 20_000 })

  // Play at 60x: time advances.
  await page.getByLabel('Playback speed').selectOption('60')
  const t1 = await time.textContent()
  await page.getByRole('button', { name: 'Play' }).click()
  await expect(time).not.toHaveText(t1, { timeout: 10_000 })
  await page.getByRole('button', { name: 'Pause' }).click()

  // Back to live.
  await page.getByRole('button', { name: 'Back to live' }).first().click()
  await expect(page.getByText(/^PLAYBACK · /)).toHaveCount(0)
  await expect(page.getByText('Connected')).toBeVisible({ timeout: 20_000 })
  await expect(page.getByText(/websocket\)/)).toBeVisible()

  expect(errors).toEqual([])
})
