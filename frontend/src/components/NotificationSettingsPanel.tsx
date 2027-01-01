import { useEffect, useState } from 'react'
import { ApiError } from '../api/client'
import { disablePush, enablePush, pushSupported, thisBrowserSubscribed, useNotificationSettings, useNotificationSettingsMutations } from '../api/push'
import { Panel } from './Card'

export function NotificationSettingsPanel({ email }: { email?: string }) {
  const { data: s, refetch } = useNotificationSettings()
  const { setEmail, test } = useNotificationSettingsMutations()
  const [emailOn, setEmailOn] = useState<boolean | null>(null) // shown at once; the server's answer follows
  const [here, setHere] = useState<boolean | null>(null)
  const [push, setPush] = useState<{ busy?: boolean; error?: string }>({})
  const supported = pushSupported()

  useEffect(() => {
    thisBrowserSubscribed().then(setHere, () => setHere(false))
  }, [])

  async function toggle() {
    setPush({ busy: true })
    try {
      if (here) await disablePush()
      else await enablePush(s!.vapidPublicKey!)
      setHere(!here)
      setPush({})
    } catch (e) {
      setPush({
        error: e instanceof Error && e.message === 'denied'
          ? 'Notifications are blocked for this site. Allow them in your browser’s site settings, then try again.'
          : e instanceof ApiError ? e.message : 'Could not change browser notifications. Try again.',
      })
    }
    refetch()
  }

  return (
    <Panel title="Notifications">
      <div className="space-y-5 p-5 text-sm">
        <p className="text-slate-400">When a price alert fires you always see it under the bell. You can also get it by email and as a browser notification.</p>
        <label className="flex items-start gap-3">
          <input type="checkbox" className="mt-1" checked={emailOn ?? s?.emailEnabled ?? false} disabled={!s}
            onChange={(e) => {
              setEmailOn(e.target.checked)
              setEmail.mutate(e.target.checked, { onError: () => setEmailOn(null) })
            }} />
          <span>
            <span className="text-white">Email</span>
            <span className="block text-xs text-slate-500">Sent to {email}.</span>
            {setEmail.isError && <span role="alert" className="block text-xs text-rose-300">Could not save. Try again.</span>}
          </span>
        </label>
        <div className="space-y-2">
          <p className="text-white">Browser notifications</p>
          {!s ? null : !s.pushAvailable ? (
            <p className="text-xs text-slate-500">Not set up on this server yet.</p>
          ) : !supported ? (
            <p className="text-xs text-slate-500">This browser does not support notifications.</p>
          ) : (
            <>
              <p className="text-xs text-slate-500">
                {here ? 'On for this browser.' : 'Off for this browser.'} Active on {s.pushDevices} browser{s.pushDevices === 1 ? '' : 's'}.
                Signing out turns them off for that browser.
              </p>
              <button className="btn-ghost text-sm" disabled={push.busy || here === null} onClick={toggle}>
                {push.busy ? 'Working…' : here ? 'Turn off for this browser' : 'Turn on for this browser'}
              </button>
              {push.error && <p role="alert" className="text-rose-300">{push.error}</p>}
            </>
          )}
        </div>
        <div className="flex flex-wrap items-center gap-3 border-t border-edge pt-4">
          <button className="btn-ghost text-sm" disabled={test.isPending} onClick={() => test.mutate()}>Send a test notification</button>
          {test.isSuccess && <span role="status" className="text-emerald-300">Sent. It is under the bell now; email and browser copies follow within about 10 seconds.</span>}
          {test.isError && <span role="alert" className="text-rose-300">{test.error instanceof ApiError ? test.error.message : 'Could not send'}</span>}
        </div>
      </div>
    </Panel>
  )
}
