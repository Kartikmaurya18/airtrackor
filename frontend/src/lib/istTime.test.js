import { describe, expect, it } from 'vitest'
import { istInputToMs, msToIstInput } from './istTime.js'

describe('IST date-time boxes', () => {
  it('shows a moment in Indian Standard Time, whatever the computer clock says', () => {
    expect(msToIstInput(Date.parse('2026-12-06T05:00:00Z'))).toBe('2026-12-06T10:30')
    expect(msToIstInput(Date.parse('2026-12-31T20:00:00Z'))).toBe('2027-01-01T01:30') // across midnight and new year
  })

  it('reads what was typed as IST', () => {
    expect(istInputToMs('2026-12-06T10:30')).toBe(Date.parse('2026-12-06T05:00:00Z'))
  })

  it('round-trips', () => {
    const ms = Date.parse('2026-12-06T05:00:00Z')
    expect(istInputToMs(msToIstInput(ms))).toBe(ms)
  })

  it('gives nothing for incomplete or missing input', () => {
    expect(istInputToMs('')).toBeNull()
    expect(istInputToMs('2026-12-06')).toBeNull()
    expect(istInputToMs(null)).toBeNull()
    expect(msToIstInput(null)).toBe('')
  })
})
