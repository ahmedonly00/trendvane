import { useState, type FormEvent } from 'react'
import { api, ApiError, type Me } from '../api/client'
import { useAuth } from '../auth/AuthContext'
import { FormError, FormField } from '../components/FormField'

export function SettingsPage() {
  const { user, setUser } = useAuth()
  const [msg, setMsg] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)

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

  return (
    <div className="max-w-lg space-y-4">
      <h1 className="text-2xl font-semibold text-white">Settings</h1>
      <form onSubmit={save} className="card space-y-4">
        <FormError message={error} />
        <FormField id="displayName" name="displayName" label="Name" defaultValue={user?.displayName} maxLength={60} />
        <FormField id="timezone" name="timezone" label="Timezone (IANA, e.g. Africa/Kigali)" defaultValue={user?.timezone} />
        <p className="text-xs text-slate-500">Email: {user?.email}</p>
        <div className="flex items-center gap-3">
          <button className="btn-primary">Save</button>
          {msg && <span role="status" className="text-sm text-green-400">{msg}</span>}
        </div>
      </form>
    </div>
  )
}
