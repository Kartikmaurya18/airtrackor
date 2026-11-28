import { test, expect } from '@playwright/test'

/**
 * Needs the backend running in synthetic mode on :8081. Checks the MVP path end to end:
 * map loads, aircraft are drawn on the GPU layer, search selects one, panel shows details, no console errors.
 */
test('live map shows synthetic aircraft and details', async ({ page }, testInfo) => {
  const errors = []
  page.on('pageerror', (e) => errors.push(e.message))
  page.on('console', (m) => {
    // Failed requests are reported with their URL by the response listener below.
    if (m.type() === 'error' && !m.text().startsWith('Failed to load resource')) errors.push(m.text())
  })
  page.on('response', (r) => r.status() >= 400 && errors.push(`HTTP ${r.status()} ${r.url()}`))

  const transport = process.env.TRANSPORT ? `?transport=${process.env.TRANSPORT}` : ''
  await page.goto(`/${transport}`)
  await expect(page.getByText('SIMULATED TRAFFIC')).toBeVisible({ timeout: 20_000 })
  await expect(page.getByText('Connected')).toBeVisible({ timeout: 20_000 })

  // Aircraft are rendered as symbols (not DOM nodes): ask MapLibre what it drew.
  await expect
    .poll(
      () => page.evaluate(() => window.__aerotrack?.map.queryRenderedFeatures({ layers: ['aircraft-icons'] }).length ?? 0),
      { timeout: 20_000 },
    )
    .toBeGreaterThan(20)

  // Markers move: the same aircraft has a different position a few seconds later.
  const before = await page.evaluate(() => {
    const a = window.__aerotrack.store.values().next().value
    return { id: a.icao24, lat: a.lat, lon: a.lon }
  })
  await page.waitForTimeout(3000)
  const after = await page.evaluate((id) => window.__aerotrack.store.get(id), before.id)
  expect(after && (after.lat !== before.lat || after.lon !== before.lon)).toBeTruthy()

  // Search and select.
  await page.getByLabel('Search aircraft').fill('SIM1')
  const first = page.locator('ul button').first()
  await expect(first).toBeVisible()
  await first.click()
  await expect(page.getByText('Ground speed')).toBeVisible()
  await expect(page.getByText('Simulated aircraft. Not a real flight.')).toBeVisible()
  await expect(page.getByText('Simulated aircraft: no real airline or route.')).toBeVisible()

  await page.waitForTimeout(1500)
  await page.screenshot({ path: testInfo.outputPath('map.png') })
  expect(errors).toEqual([])
})

test('panning replaces the subscription (WebSocket)', async ({ page }) => {
  test.skip(process.env.TRANSPORT === 'rest', 'WebSocket only')
  await page.goto('/')
  await expect(page.getByText('(websocket)')).toBeVisible({ timeout: 20_000 })
  await expect.poll(() => page.evaluate(() => window.__aerotrack?.store.size() ?? 0), { timeout: 20_000 }).toBeGreaterThan(20)

  // Delhi has no synthetic traffic: the new SNAPSHOT empties the map.
  await page.evaluate(() => window.__aerotrack.map.jumpTo({ center: [77.1, 28.56], zoom: 9 }))
  await expect.poll(() => page.evaluate(() => window.__aerotrack.store.size()), { timeout: 10_000 }).toBe(0)

  // Back to Mumbai: aircraft return.
  await page.evaluate(() => window.__aerotrack.map.jumpTo({ center: [72.8656, 19.0896], zoom: 7 }))
  await expect.poll(() => page.evaluate(() => window.__aerotrack.store.size()), { timeout: 10_000 }).toBeGreaterThan(20)
})

test('airports, airport panel and stored history (needs the backend with the db profile)', async ({ page }) => {
  const health = await page.request.get('/api/v1/airports?q=BOM')
  test.skip(health.status() === 503, 'Backend runs without the db profile')

  await page.goto('/')
  await expect(page.getByText('Connected')).toBeVisible({ timeout: 20_000 })
  await page.getByLabel('Search aircraft and airports').fill('BOM')
  await page.getByRole('button', { name: /Chhatrapati Shivaji Maharaj International Airport/ }).click()
  await expect(page.getByText(/aircraft within 30 nm/)).toBeVisible({ timeout: 10_000 })
  await expect(page.getByText(/OurAirports \(public domain\)/)).toBeVisible()

  // Airports are drawn on the map.
  await expect
    .poll(() => page.evaluate(() => window.__aerotrack?.map.queryRenderedFeatures({ layers: ['airport-points'] }).length ?? 0), { timeout: 10_000 })
    .toBeGreaterThan(0)

  // Pick a nearby aircraft from the airport panel: its track comes from stored history.
  await page.locator('aside ul button').first().click()
  await expect(page.getByText('Ground speed')).toBeVisible()
  await expect(page.getByText(/Track from stored history: \d+ points/)).toBeVisible({ timeout: 10_000 })
})
