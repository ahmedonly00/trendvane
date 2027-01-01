// Trendvane browser notifications: shows what the server pushes and opens its page when clicked.
// Kept tiny on purpose: no caching, no fetch handler, so it never changes how the app loads.
self.addEventListener('push', (event) => {
  let msg = { title: 'Trendvane', body: '', link: '/' }
  try {
    msg = { ...msg, ...event.data.json() }
  } catch {
    /* no or unreadable payload: show the default */
  }
  event.waitUntil(
    self.registration.showNotification(msg.title, { body: msg.body, tag: msg.id, icon: '/favicon.svg', data: { link: msg.link } }),
  )
})

self.addEventListener('notificationclick', (event) => {
  event.notification.close()
  const url = new URL(event.notification.data?.link || '/', self.location.origin)
  if (url.origin !== self.location.origin) return // only ever open this app's own pages
  event.waitUntil(self.clients.openWindow(url.href))
})
