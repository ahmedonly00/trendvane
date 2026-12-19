import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { Pager } from './Pager'

const page = (p: number, n: number, total: number) => ({ total, page: p, size: 20, items: Array(n).fill(0) })

afterEach(cleanup) // this project's vitest setup does not unmount between tests

describe('Pager', () => {
  it('is hidden when everything fits on the first page', () => {
    const { container } = render(<Pager data={page(0, 7, 7)} onPage={() => {}} label="Orders" />)
    expect(container.innerHTML).toBe('')
  })

  it('shows the range and moves between pages', () => {
    const onPage = vi.fn()
    render(<Pager data={page(1, 20, 73)} onPage={onPage} label="Orders" />)
    expect(screen.getByText('21–40 of 73')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Newer' }))
    fireEvent.click(screen.getByRole('button', { name: 'Older' }))
    expect(onPage.mock.calls).toEqual([[0], [2]])
  })

  it('disables Older on the last page and Newer on the first', () => {
    render(<Pager data={page(3, 13, 73)} onPage={() => {}} label="Orders" />)
    expect(screen.getByText('61–73 of 73')).toBeTruthy()
    expect((screen.getByRole('button', { name: 'Older' }) as HTMLButtonElement).disabled).toBe(true)
    expect((screen.getByRole('button', { name: 'Newer' }) as HTMLButtonElement).disabled).toBe(false)
  })

  it('stays visible on an emptied later page so the user can go back', () => {
    render(<Pager data={page(2, 0, 5)} onPage={() => {}} label="Orders" />)
    expect(screen.getByText('None on this page · 5 in total')).toBeTruthy()
    expect((screen.getByRole('button', { name: 'Newer' }) as HTMLButtonElement).disabled).toBe(false)
  })
})
