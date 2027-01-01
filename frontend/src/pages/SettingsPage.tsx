import { useState, type FormEvent } from 'react'
import { api, ApiError, setAccessToken, type Me, type TokenResponse } from '../api/client'
import { useAuth } from '../auth/AuthContext'
import { Panel } from '../components/Card'
import { FormError, FormField } from '../components/FormField'
import { NotificationSettingsPanel } from '../components/NotificationSettingsPanel'
import { SessionsPanel } from '../components/SessionsPanel'

// The browser's IANA list leaves out "UTC" itself, so it is added first.
const ZONES = ['UTC', ...Intl.supportedValuesOf('timeZone').filter((z) => z !== 'UTC')]

export function SettingsPage() {
  const { user, setUser } = useAuth()
  const [msg, setMsg] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [mail, setMail] = useState<'idle' | 'sending' | 'sent' | 'failed'>('idle')
  const zones = user?.timezone && !ZONES.includes(user.timezone) ? [user.timezone, ...ZONES] : ZONES

  async function save(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const f = new FormData(e.currentTarget)
    setMsg(null)
    setError(null)
    try {
      setUser(await api<Me>('/me', { method: 'PATCH', body: { displayName: f.get('displayName'), timezone: f.get('timezone') } }))
      setMsg('Saved')
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Could not save')
    }
  }

  const [pw, setPw] = useState<{ ok?: string; error?: string; busy?: boolean }>({})

  async function changePassword(e: FormEvent<HTMLFormElement>) {
    e.preventDefault()
    const form = e.currentTarget
    const f = new FormData(form)
    if (f.get('newPassword') !== f.get('confirmPassword')) {
      setPw({ error: 'The new passwords do not match' })
      return
    }
    setPw({ busy: true })
    try {
      const res = await api<TokenResponse>('/me/password', {
        method: 'POST', body: { currentPassword: f.get('currentPassword'), newPassword: f.get('newPassword') },
      })
      setAccessToken(res.accessToken) // the server signed out every session and opened a new one for this device
      setUser(res.user)
      form.reset()
      setPw({ ok: 'Password changed. You were signed out on your other devices.' })
    } catch (err) {
      setPw({ error: err instanceof ApiError ? err.message : 'Could not change the password' })
    }
  }

  async function sendReset() {
    setMail('sending')
    try {
      await api('/auth/password/forgot', { method: 'POST', body: { email: user?.email } })
      setMail('sent')
    } catch {
      setMail('failed')
    }
  }

  return (
    <div className="max-w-lg space-y-6">
      <h1 className="text-2xl font-semibold tracking-tight text-white">Settings</h1>
      <Panel title="Profile">
        <form onSubmit={save} className="space-y-4 p-5">
          <FormError message={error} />
          <FormField id="displayName" name="displayName" label="Name" defaultValue={user?.displayName} maxLength={60} />
          <div>
            <label htmlFor="timezone" className="label">Timezone</label>
            <select id="timezone" name="timezone" className="input" defaultValue={user?.timezone ?? 'UTC'}>
              {zones.map((z) => <option key={z} value={z}>{z.replace(/_/g, ' ')}</option>)}
            </select>
            <p className="mt-1 text-xs text-slate-500">Your daily loss limit resets at midnight in this timezone.</p>
          </div>
          <div className="flex items-center gap-3">
            <button className="btn-primary">Save</button>
            {msg && <span role="status" className="text-sm text-emerald-300">{msg}</span>}
          </div>
        </form>
      </Panel>
      <Panel title="Sign-in">
        <div className="space-y-3 p-5 text-sm">
          <p className="text-slate-400">Email</p>
          <p className="-mt-2 text-white">{user?.email}</p>
        </div>
        <form onSubmit={changePassword} className="space-y-4 border-t border-edge p-5" aria-label="Change password">
          <h3 className="text-sm font-medium text-white">Change password</h3>
          <FormError message={pw.error} />
          <FormField id="currentPassword" name="currentPassword" type="password" label="Current password" autoComplete="current-password" required />
          <FormField id="newPassword" name="newPassword" type="password" label="New password" autoComplete="new-password" minLength={10} maxLength={128} required />
          <FormField id="confirmPassword" name="confirmPassword" type="password" label="Repeat new password" autoComplete="new-password" minLength={10} maxLength={128} required />
          <p className="text-xs text-slate-500">At least 10 characters. Changing it signs you out on your other devices; you stay signed in here.</p>
          <div className="flex flex-wrap items-center gap-3">
            <button className="btn-primary" disabled={pw.busy}>{pw.busy ? 'Changing…' : 'Change password'}</button>
            {pw.ok && <span role="status" className="text-sm text-emerald-300">{pw.ok}</span>}
          </div>
        </form>
        <div className="space-y-3 border-t border-edge p-5 text-sm">
          <p className="text-slate-400">Forgot your current password? We can email you a secure link instead. Using it signs you out on every device, including this one.</p>
          <div className="flex flex-wrap items-center gap-3">
            <button className="btn-ghost text-sm" disabled={mail === 'sending' || mail === 'sent'} onClick={sendReset}>
              Email me a password link
            </button>
            {mail === 'sent' && <span role="status" className="text-emerald-300">Sent. Check your inbox; the link expires in 30 minutes.</span>}
            {mail === 'failed' && <span role="alert" className="text-rose-300">Could not send the email. Try again.</span>}
          </div>
        </div>
      </Panel>
      <SessionsPanel />
      <NotificationSettingsPanel email={user?.email} />
    </div>
  )
}
