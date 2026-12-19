import { useState, type InputHTMLAttributes } from 'react'

export function FormField({ label, error, id, type, ...input }: InputHTMLAttributes<HTMLInputElement> & { label: string; error?: string; id: string }) {
  const [shown, setShown] = useState(false)
  const isPassword = type === 'password'
  return (
    <div>
      <label htmlFor={id} className="label">{label}</label>
      <div className="relative">
        <input id={id} type={isPassword && shown ? 'text' : type} className={`input ${isPassword ? 'pr-16' : ''}`}
          aria-invalid={!!error} aria-describedby={error ? `${id}-err` : undefined} {...input} />
        {isPassword && (
          <button type="button" onClick={() => setShown(!shown)} aria-pressed={shown} aria-controls={id}
            aria-label={shown ? 'Hide password' : 'Show password'}
            className="absolute inset-y-0 right-0 px-3 text-xs font-medium text-slate-400 hover:text-white focus-visible:text-white focus-visible:outline-none">
            {shown ? 'Hide' : 'Show'}
          </button>
        )}
      </div>
      {error && <p id={`${id}-err`} className="mt-1 text-xs text-red-400">{error}</p>}
    </div>
  )
}

export function FormError({ message }: { message?: string | null }) {
  if (!message) return null
  return <p role="alert" className="rounded-md border border-red-900 bg-red-950/50 px-3 py-2 text-sm text-red-300">{message}</p>
}
