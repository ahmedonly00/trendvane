import { useState, type FormEvent } from 'react'
import { Link, useNavigate } from 'react-router'
import { ApiError } from '../api/client'
import { useAuth } from '../auth/AuthContext'
import { FormError, FormField } from '../components/FormField'
import { AuthLayout } from './AuthLayout'

export function RegisterPage() {
  const { register } = useAuth()
  const navigate = useNavigate()
  const [error, setError] = useState<string | null>(null)
  const [fields, setFields] = useState<Record<string, string>>({})
  const [busy, setBusy] = useState(false)

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const f = new FormData(e.currentTarget)
    setBusy(true)
    setError(null)
    setFields({})
    try {
      await register(String(f.get('email')), String(f.get('password')), String(f.get('displayName')))
      navigate('/', { replace: true })
    } catch (err) {
      if (err instanceof ApiError) {
        setFields(err.fieldErrors())
        setError(err.code === 'VALIDATION_FAILED' ? 'Please fix the highlighted fields.' : err.message)
      } else setError('Could not reach the server')
    } finally {
      setBusy(false)
    }
  }

  return (
    <AuthLayout title="Create your account" subtitle="Free to start. No card required." step={1} footer={<>Have an account? <Link className="text-accent hover:underline" to="/login">Sign in</Link></>}>
      <form onSubmit={submit} className="space-y-4" noValidate>
        <FormError message={error} />
        <FormField id="displayName" name="displayName" label="Name" autoComplete="name" required maxLength={60} error={fields.displayName} />
        <FormField id="email" name="email" type="email" label="Email" autoComplete="email" required error={fields.email} />
        <FormField id="password" name="password" type="password" label="Password (min 10 characters)" autoComplete="new-password" required minLength={10} error={fields.password} />
        <p className="text-xs text-slate-500">Trading involves risk. This platform provides educational analysis and simulated trading only; it is not investment advice.</p>
        <button className="btn-primary w-full" disabled={busy}>{busy ? 'Creating…' : 'Create account'}</button>
      </form>
    </AuthLayout>
  )
}
