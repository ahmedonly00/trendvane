import { Link } from 'react-router'

export function NotFoundPage() {
  return (
    <div className="mx-auto max-w-md py-16 text-center">
      <p className="font-mono text-5xl font-semibold text-accent">404</p>
      <h1 className="mt-3 text-2xl font-semibold text-white">Page not found</h1>
      <p className="mt-2 text-sm text-slate-400">The link may be old or mistyped.</p>
      <Link to="/" className="btn-primary mt-6 inline-block">Back to dashboard</Link>
    </div>
  )
}
