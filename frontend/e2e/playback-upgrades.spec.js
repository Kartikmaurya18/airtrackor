import { test, expect } from '@playwright/test'

/**
 * Needs the backend with the db profile and a couple of minutes of recordings (set AEROTRACK_HISTORY_SAMPLEINTERVAL=5s
 * for a quick local run). Covers: time range, rewind, trail up to now, and replaying one aircraft on its own.
 */
test('playback: time range, rewind, trail and single-aircraft mode', async ({ page }, testInfo) => {
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))

  await page.goto('/')
  await expect(page.getByText(/[1-9][\d,]* aircraft in view/)).toBeVisible({ timeout: 30_000 })
  await page.getByRole('button', { name: /Playback/ }).click()
  const slider = page.getByLabel('Playback time')
  await expect(slider).toBeVisible({ timeout: 20_000 })
  await expect(page.getByText(/[1-9][\d,]* aircraft in view/)).toBeVisible({ timeout: 20_000 })

  // 1. Time range: "Last 15 min" limits the slider to the recorded part of that window.
  const picker = page.getByTestId('range-picker')
  await expect(picker).toBeVisible()
  const newest = Number(await slider.getAttribute('max'))
  await picker.getByRole('button', { name: 'Last 15 min' }).click()
  await expect.poll(async () => Number(await slider.getAttribute('min'))).toBeGreaterThanOrEqual(newest - 15 * 60_000 - 1000)
  await expect(picker.getByLabel('Range start (IST)')).not.toHaveValue('')
  await picker.getByRole('button', { name: 'Whole recording' }).click()

  // A start after the end is refused with a message, and nothing changes.
  const min = Number(await slider.getAttribute('min'))
  await picker.getByLabel('Range end (IST)').fill('2020-01-01T00:00')
  await picker.getByLabel('Range end (IST)').blur()
  await expect(picker.getByRole('alert')).toBeVisible()
  await picker.getByRole('button', { name: 'Whole recording' }).click()
  await expect(picker.getByLabel('Range end (IST)')).not.toHaveValue('2020-01-01T00:00')
  await expect(picker.getByRole('alert')).toHaveCount(0)

  // 2. Rewind: time goes backwards, and Pause stops it.
  const time = page.getByTestId('playback-time')
  await picker.getByRole('button', { name: 'Whole recording' }).click()
  await slider.evaluate((el, v) => {
    const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set
    set.call(el, v)
    el.dispatchEvent(new Event('input', { bubbles: true }))
  }, String(Number(await slider.getAttribute('max')) - 20_000))
  await page.getByLabel('Playback speed').selectOption('10')
  const before = await time.textContent()
  await page.getByRole('button', { name: 'Rewind' }).click()
  await expect(page.getByRole('button', { name: 'Rewind' })).toHaveAttribute('aria-pressed', 'true')
  await expect(time).not.toHaveText(before, { timeout: 10_000 })
  const sliderBefore = Number(await slider.inputValue())
  await expect.poll(async () => Number(await slider.inputValue())).toBeLessThan(sliderBefore)
  await page.getByRole('button', { name: 'Pause' }).click()
  await expect(page.getByRole('button', { name: 'Rewind' })).toHaveAttribute('aria-pressed', 'false')

  // 3. Select an aircraft: its trail is drawn up to the playback time, from its own recorded track.
  await page.getByLabel('Search aircraft').fill('SIM1')
  await page.locator('ul button').first().click()
  await expect(page.getByText(/Show only /)).toBeVisible()
  await expect(page.getByText('loading its recorded track')).toHaveCount(0, { timeout: 20_000 })
  // Points of the trail line as MapLibre holds them (public query; tiles may split a line, so this can over-count).
  const trailPoints = () => page.evaluate(() => {
    const feats = window.__aerotrack.map.querySourceFeatures('trail')
    let n = 0
    for (const f of feats) {
      const c = f.geometry.coordinates
      n += f.geometry.type === 'MultiLineString' ? c.reduce((k, l) => k + l.length, 0) : c.length
    }
    return n
  })
  await expect.poll(trailPoints, { timeout: 15_000 }).toBeGreaterThan(1)

  // The trail never runs ahead of the playback time: seeking to the very start leaves (almost) none.
  await slider.evaluate((el, v) => {
    const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set
    set.call(el, v)
    el.dispatchEvent(new Event('input', { bubbles: true }))
  }, String(min))
  await expect.poll(trailPoints, { timeout: 10_000 }).toBeLessThanOrEqual(3)

  // 4. Single-aircraft mode: only the selected aircraft stays on the map.
  await slider.evaluate((el, v) => {
    const set = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set
    set.call(el, v)
    el.dispatchEvent(new Event('input', { bubbles: true }))
  }, String(Number(await slider.getAttribute('max')) - 10_000))
  await page.getByLabel(/Show only/).check()
  await expect(page.getByText(/^1 aircraft in view/)).toBeVisible({ timeout: 10_000 })
  // ... and the map itself draws just that one, not only the counter.
  await expect.poll(() => page.evaluate(() => window.__aerotrack.map.queryRenderedFeatures({ layers: ['aircraft-icons'] }).length), { timeout: 10_000 }).toBe(1)
  await page.screenshot({ path: testInfo.outputPath('playback-focus.png') })
  console.log('SCREENSHOT', testInfo.outputPath('playback-focus.png'))
  await page.getByLabel(/Show only/).uncheck()
  await expect(page.getByText(/[2-9]\d* aircraft in view|[1-9]\d{2,} aircraft in view/)).toBeVisible({ timeout: 15_000 })

  await page.getByRole('button', { name: 'Back to live' }).first().click()
  await expect(page.getByText('Connected')).toBeVisible({ timeout: 20_000 })
  expect(errors).toEqual([])
})
