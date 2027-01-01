import { ApiError } from '../api/client'
import { useSessionMutations, useSessions } from '../api/sessions'
import { deviceName } from '../lib/device'
import { Panel } from './Card'

const when = (iso: string) => new Date(iso).toLocaleString(undefined, { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' })

export function SessionsPanel() {
  const { data, isLoading, isError } = useSessions()
  const { signOut, signOutOthers } = useSessionMutations()
  const others = data?.filter((s) => !s.current).length ?? 0
  const error = [signOut.error, signOutOthers.error].find((e) => e instanceof ApiError)
  return (
    <Panel title="Signed-in devices">
      <div className="space-y-3 p-5 text-sm">
        <p className="text-slate-400">Every browser where you are signed in. Signing one out takes effect at once. If you do not recognise one, sign it out and change your password.</p>
        {isLoading && <p className="text-slate-400">Loading…</p>}
        {isError && <p role="alert" className="text-rose-300">Could not load your devices.</p>}
        <ul className="divide-y divide-edge" data-testid="sessions">
          {data?.map((s) => (
            <li key={s.id} className="flex flex-wrap items-center gap-x-3 gap-y-1 py-2.5">
              <span className="text-white">{deviceName(s.userAgent) ?? 'Unknown device'}</span>
              {s.current && <span className="rounded bg-emerald-900/60 px-1.5 py-0.5 text-xs text-emerald-300">This device</span>}
              <span className="w-full text-xs text-slate-500">
                {s.ipAddress && <>{s.ipAddress} · </>}signed in {when(s.signedInAt)} · last active {when(s.lastActiveAt)}
              </span>
              {!s.current && (
                <button className="btn-ghost ml-auto text-xs" disabled={signOut.isPending} onClick={() => signOut.mutate(s.id)}>Sign out</button>
              )}
            </li>
          ))}
        </ul>
        {others > 0 && (
          <button className="btn-ghost text-sm" disabled={signOutOthers.isPending} onClick={() => signOutOthers.mutate()}>
            Sign out all other devices
          </button>
        )}
        {signOutOthers.isSuccess && <p role="status" className="text-emerald-300">Signed out {signOutOthers.data.signedOut} other device{signOutOthers.data.signedOut === 1 ? '' : 's'}.</p>}
        {error && <p role="alert" className="text-rose-300">{error.message}</p>}
      </div>
    </Panel>
  )
}
