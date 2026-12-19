import { fireEvent, render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { FormField } from './FormField'

describe('FormField', () => {
  it('lets the user show and hide a password', () => {
    render(<FormField id="pw" label="Password" type="password" defaultValue="secret-pass-1" />)
    const input = screen.getByLabelText('Password') as HTMLInputElement
    expect(input.type).toBe('password')
    fireEvent.click(screen.getByRole('button', { name: 'Show password' }))
    expect(input.type).toBe('text')
    expect(input.value).toBe('secret-pass-1')
    fireEvent.click(screen.getByRole('button', { name: 'Hide password' }))
    expect(input.type).toBe('password')
  })
  it('adds no toggle to other fields', () => {
    const { container } = render(<FormField id="em" label="Email" type="email" />)
    expect(container.querySelector('button')).toBeNull()
  })
})
