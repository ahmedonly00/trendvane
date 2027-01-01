import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router'
import { useInbox, useInboxMutations, type AppNotification } from '../api/alerts'

/** Header bell: unread count, the latest notifications, mark as read. */
export function NotificationBell() {
  const inbox = useInbox()
  const { read, readAll } = useInboxMutations()
  const [open, setOpen] = useState(false)
  const box = useRef<HTMLDivElement>(null)
  const navigate = useNavigate()
  const unread = inbox.data?.unread ?? 0

  useEffect(() => {
    if (!open) return
    const close = (e: MouseEvent | KeyboardEvent) => {
      if (e instanceof KeyboardEvent ? e.key === 'Escape' : !box.current?.contains(e.target as Node)) setOpen(false)
    }
    document.addEventListener('mousedown', close)
    document.addEventListener('keydown', close)
    return () => {
      document.removeEventListener('mousedown', close)
      document.removeEventListener('keydown', close)
    }
  }, [open])

  const openItem = (n: AppNotification) => {
    if (!n.readAt) read.mutate(n.id)
    setOpen(false)
    if (n.link) navigate(n.link)
  }

  return (
    <div className="relative" ref={box}>
      <button className="btn-ghost relative px-2 py-1" aria-label={unread ? `Notifications, ${unread} unread` : 'Notifications'}
        aria-expanded={open} aria-haspopup="true" onClick={() => setOpen(!open)} data-testid="bell">
        <span aria-hidden>🔔</span>
        {unread > 0 && (
          <span className="absolute -right-1 -top-1 min-w-5 rounded-full bg-violet-600 px-1 text-center text-[0.7rem] font-semibold text-white" data-testid="unread">
            {unread > 99 ? '99+' : unread}
          </span>
        )}
      </button>
      {open && (
        <div className="absolute right-0 z-30 mt-2 w-80 max-w-[calc(100vw-2rem)] rounded-xl border border-edge bg-surface shadow-xl" role="dialog" aria-label="Notifications">
          <div className="flex items-center justify-between border-b border-edge px-4 py-2">
            <span className="text-sm font-medium text-white">Notifications</span>
            {unread > 0 && <button className="text-xs text-accent hover:underline" onClick={() => readAll.mutate()}>Mark all as read</button>}
          </div>
          <ul className="max-h-96 divide-y divide-edge overflow-y-auto">
            {inbox.data?.items.length === 0 && <li className="px-4 py-6 text-center text-sm text-slate-400">Nothing yet. Price alerts you set will show here.</li>}
            {inbox.data?.items.map((n) => (
              <li key={n.id}>
                <button className={`block w-full px-4 py-3 text-left hover:bg-edge/50 ${n.readAt ? 'opacity-70' : ''}`} onClick={() => openItem(n)}>
                  <span className="flex items-center gap-2 text-sm font-medium text-white">
                    {!n.readAt && <span aria-label="unread" className="size-2 rounded-full bg-violet-500" />}{n.title}
                  </span>
                  <span className="mt-0.5 block text-xs text-slate-400">{n.body}</span>
                  <span className="mt-0.5 block text-[0.7rem] text-slate-500">{new Date(n.createdAt).toLocaleString()}</span>
                </button>
              </li>
            ))}
          </ul>
        </div>
      )}
    </div>
  )
}
