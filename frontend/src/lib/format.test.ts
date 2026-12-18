import { describe, expect, it } from 'vitest'
import { money, pct, returnPct, trend } from './format'

describe('format', () => {
  it('computes return against the starting balance', () => {
    expect(returnPct('10000', '10250')).toBeCloseTo(2.5)
    expect(returnPct('10000', '9900')).toBeCloseTo(-1)
    expect(returnPct('0', '100')).toBeNull()
  })

  it('signs P&L only when asked', () => {
    expect(money('-12.5', 'USD', true)).toContain('-')
    expect(money('12.5', 'USD', true)).toContain('+')
    expect(money('12.5', 'USD')).not.toContain('+')
    expect(pct(2.5)).toContain('+')
  })

  it('pairs every direction with an arrow', () => {
    expect(trend('5').arrow).toBe('▲')
    expect(trend(-1).arrow).toBe('▼')
    expect(trend(null).arrow).toBe('')
  })
})
