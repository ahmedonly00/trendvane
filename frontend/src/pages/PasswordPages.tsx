import { useState, type FormEvent } from 'react'
import { Link, useSearchParams } from 'react-router'
import { api, ApiError } from '../api/client'
import { FormError, FormField } from '../components/FormField'
import { AuthLayout } from './AuthLayout'

export function ForgotPasswordPage() {
  const [sent, setSent] = useState(false)
  const [error, setError] = useState<string | null>(null)

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    setError(null)
    try {
      await api('/auth/password/forgot', { method: 'POST', body: { email: String(new FormData(e.currentTarget).get('email')) } })
      setSent(true)
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Could not reach the server')
    }
  }

  return (
    <AuthLayout title="Reset password" footer={<Link className="text-accent hover:underline" to="/login">Back to sign in</Link>}>
      {sent ? (
        <p className="text-sm text-slate-300">If an account exists for that email, a reset link is on its way. It expires in 30 minutes.</p>
      ) : (
        <form onSubmit={submit} className="space-y-4" noValidate>
          <FormError message={error} />
          <FormField id="email" name="email" type="email" label="Email" autoComplete="email" required />
          <button className="btn-primary w-full">Send reset link</button>
        </form>
      )}
    </AuthLayout>
  )
}

export function ResetPasswordPage() {
  const [params] = useSearchParams()
  const [done, setDone] = useState(false)
  const [error, setError] = useState<string | null>(null)

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    setError(null)
    try {
      await api('/auth/password/reset', {
        method: 'POST',
        body: { token: params.get('token') ?? '', newPassword: String(new FormData(e.currentTarget).get('password')) },
      })
      setDone(true)
    } catch (err) {
      setError(err instanceof ApiError ? (err.fieldErrors().newPassword ?? err.message) : 'Could not reach the server')
    }
  }

  return (
    <AuthLayout title="Choose a new password" footer={<Link className="text-accent hover:underline" to="/login">Sign in</Link>}>
      {done ? (
        <p className="text-sm text-slate-300">Password updated. All other sessions were signed out.</p>
      ) : (
        <form onSubmit={submit} className="space-y-4" noValidate>
          <FormError message={error} />
          <FormField id="password" name="password" type="password" label="New password (min 10 characters)" autoComplete="new-password" required minLength={10} />
          <button className="btn-primary w-full">Update password</button>
        </form>
      )}
    </AuthLayout>
  )
}
