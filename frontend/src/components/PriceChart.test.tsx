import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { line } from './PriceChart'
import { DataBadge } from './DataBadge'

describe('chart helpers', () => {
  it('drops warm-up nulls instead of plotting zeros', () => {
    expect(line([1, 2, 3], [null, 5, 6])).toEqual([{ time: 2, value: 5 }, { time: 3, value: 6 }])
    expect(line([1], undefined)).toEqual([])
  })
  it('labels data provenance', () => {
    render(<DataBadge status="UNAVAILABLE" source="NONE" />)
    expect(screen.getByTestId('data-badge').textContent).toBe('UNAVAILABLE')
  })
})
