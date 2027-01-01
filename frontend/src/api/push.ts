import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from './client'

export interface NotificationSettings {
  emailEnabled: boolean
  pushAvailable: boolean
  vapidPublicKey: string | null
  pushDevices: number
}

export const useNotificationSettings = () =>
  useQuery({ queryKey: ['notification-settings'], queryFn: () => api<NotificationSettings>('/notifications/settings') })

export function useNotificationSettingsMutations() {
  const qc = useQueryClient()
  return {
    setEmail: useMutation({
      mutationFn: (emailEnabled: boolean) => api<NotificationSettings>('/notifications/settings', { method: 'PUT', body: { emailEnabled } }),
      onSuccess: (s) => qc.setQueryData(['notification-settings'], s),
    }),
    test: useMutation({
      mutationFn: () => api('/notifications/test', { method: 'POST' }),
      onSuccess: () => qc.invalidateQueries({ queryKey: ['notifications'] }),
    }),
  }
}

export const pushSupported = () => 'serviceWorker' in navigator && 'PushManager' in window && 'Notification' in window

const fromB64 = (s: string) => Uint8Array.from(atob(s.replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0))
const toB64 = (b: ArrayBuffer) => btoa(String.fromCharCode(...new Uint8Array(b))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')

async function subscription() {
  if (!pushSupported()) return null
  const reg = await navigator.serviceWorker.getRegistration('/')
  return (await reg?.pushManager.getSubscription()) ?? null
}

export const thisBrowserSubscribed = async () => (await subscription()) !== null

/** Asks permission, subscribes this browser and registers it with the server. Throws 'denied' when refused. */
export async function enablePush(vapidPublicKey: string) {
  if ((await Notification.requestPermission()) !== 'granted') throw new Error('denied')
  const reg = await navigator.serviceWorker.register('/sw.js')
  await navigator.serviceWorker.ready
  let sub = await reg.pushManager.getSubscription()
  const key = sub?.options.applicationServerKey
  if (sub && (!key || toB64(key) !== vapidPublicKey)) {
    await sub.unsubscribe() // made with another server key: it could never receive our messages
    sub = null
  }
  sub ??= await reg.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: fromB64(vapidPublicKey) })
  const { endpoint, keys } = sub.toJSON()
  await api('/notifications/push-subscriptions', { method: 'POST', body: { endpoint, keys } })
}

/** Stops push on this browser: the server forgets it, then the browser drops the subscription. */
export async function disablePush() {
  const sub = await subscription()
  if (!sub) return
  try {
    await api('/notifications/push-subscriptions/remove', { method: 'POST', body: { endpoint: sub.endpoint } })
  } finally {
    await sub.unsubscribe()
  }
}
