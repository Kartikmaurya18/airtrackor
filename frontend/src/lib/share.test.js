import { describe, expect, it } from 'vitest'
import { readShare, shareUrl } from './share.js'

describe('shareable links', () => {
  it('reads an aircraft or an airport', () => {
    expect(readShare('?aircraft=800ABC')).toEqual({ aircraft: '800abc', airport: null })
    expect(readShare('?airport=bom')).toEqual({ aircraft: null, airport: 'BOM' })
    expect(readShare('?airport=BOM&aircraft=~1a2b3c')).toEqual({ aircraft: '~1a2b3c', airport: null })
  })

  it('ignores anything else', () => {
    for (const bad of ['', '?aircraft=hello', '?airport=<script>', '?airport=../..', '?aircraft=800abcd']) {
      expect(readShare(bad)).toEqual({ aircraft: null, airport: null })
    }
  })

  it('builds links that keep other parameters and drop the fragment', () => {
    const base = 'https://aerotrack.example/?transport=rest&airport=DEL#about'
    expect(shareUrl(base, { aircraft: '800abc' })).toBe('https://aerotrack.example/?transport=rest&aircraft=800abc')
    expect(shareUrl(base, { airport: 'BOM' })).toBe('https://aerotrack.example/?transport=rest&airport=BOM')
    expect(shareUrl(base)).toBe('https://aerotrack.example/?transport=rest')
  })

  it('round trips', () => {
    expect(readShare(new URL(shareUrl('https://a.example/', { airport: 'VABB' })).search).airport).toBe('VABB')
  })
})
