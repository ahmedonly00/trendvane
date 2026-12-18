import { useState, type FormEvent } from 'react'
import { Link, useLocation, useNavigate } from 'react-router'
import { ApiError } from '../api/client'
import { useAuth } from '../auth/AuthContext'
import { FormError, FormField } from '../components/FormField'
import { AuthLayout } from './AuthLayout'

export function LoginPage() {
  const { login } = useAuth()
  const navigate = useNavigate()
  const from = (useLocation().state as { from?: string } | null)?.from ?? '/'
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const f = new FormData(e.currentTarget)
    setBusy(true)
    setError(null)
    try {
      await login(String(f.get('email')), String(f.get('password')))
      navigate(from, { replace: true })
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Could not reach the server')
    } finally {
      setBusy(false)
    }
  }

  return (
    <AuthLayout title="Welcome back" subtitle="Sign in to your Trendvane account." footer={<>No account? <Link className="text-accent hover:underline" to="/register">Create one</Link></>}>
      <form onSubmit={submit} className="space-y-4" noValidate>
        <FormError message={error} />
        <FormField id="email" name="email" type="email" label="Email" autoComplete="email" required />
        <FormField id="password" name="password" type="password" label="Password" autoComplete="current-password" required />
        <button className="btn-primary w-full" disabled={busy}>{busy ? 'Signing in…' : 'Sign in'}</button>
        <Link to="/forgot-password" className="block text-center text-sm text-slate-400 hover:text-slate-200">Forgot password?</Link>
      </form>
    </AuthLayout>
  )
}
