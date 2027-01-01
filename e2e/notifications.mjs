// Email and browser push: turn push on in Settings, send a test, and see it arrive in Mailpit and as a real
// browser notification (through the browser vendor's push service). Needs VAPID keys in .env.
import { chromium } from 'playwright-core'
const base = process.env.BASE_URL ?? 'http://localhost:8080'
const mailpit = process.env.MAILPIT_URL ?? 'http://localhost:8025'
const ctx = await chromium.launchPersistentContext('', {
  executablePath: process.env.BROWSER_PATH ?? 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
  headless: process.env.HEADED ? false : true, viewport: { width: 1440, height: 1000 },
})
await ctx.grantPermissions(['notifications'], { origin: base })
const p = ctx.pages()[0] ?? await ctx.newPage()
const errs = []; p.on('pageerror', e => errs.push(e.message))
const ok = (c, m) => { console.log(c ? 'ok  ' : 'FAIL', m); if (!c) process.exitCode = 1 }
const until = async (fn, ms) => { const end = Date.now() + ms; while (Date.now() < end) { const v = await fn(); if (v) return v; await new Promise(r => setTimeout(r, 1000)) } return null }

const email = `nt${Date.now()}@example.com`
await p.goto(base + '/register')
await p.fill('#displayName', 'Notify'); await p.fill('#email', email); await p.fill('#password', 'test-password-123')
await p.click('button:has-text("Create account")'); await p.waitForURL(base + '/')

await p.goto(base + '/settings')
await p.waitForSelector('text=Off for this browser.') // settings loaded
ok(await p.isChecked('input[type=checkbox]'), 'email is on by default')
await p.click('button:has-text("Turn on for this browser")')
await p.waitForSelector('text=On for this browser.', { timeout: 20000 })
await p.waitForSelector('text=Active on 1 browser.')
ok(true, 'push turned on for this browser')

await p.click('button:has-text("Send a test notification")')
await p.waitForSelector('[role=status]:has-text("Sent.")')
const t0 = Date.now()
const mail = await until(async () => {
  const r = await (await fetch(`${mailpit}/api/v1/search?query=${encodeURIComponent('to:' + email)}`)).json()
  return r.messages?.find(m => m.Subject === 'Trendvane: Test notification')
}, 45000)
ok(mail, `email arrived in Mailpit after ${Math.round((Date.now() - t0) / 1000)} s`)
const shown = await until(() => p.evaluate(async () => {
  const reg = await navigator.serviceWorker.getRegistration('/')
  return (await reg?.getNotifications() ?? []).map(n => n.title).find(t => t === 'Test notification')
}), 60000)
ok(shown, `browser notification shown after ${Math.round((Date.now() - t0) / 1000)} s`)

await p.uncheck('input[type=checkbox]'); await p.waitForTimeout(500)
await p.reload(); await p.waitForSelector('text=On for this browser.')
ok(!(await p.isChecked('input[type=checkbox]')), 'turning email off is saved')

await p.click('button:has-text("Sign out")')
await p.waitForURL(/login/, { timeout: 10000 })
const left = await p.evaluate(async () => !!(await (await navigator.serviceWorker.getRegistration('/'))?.pushManager.getSubscription()))
ok(!left, 'signing out turns push off for this browser')
ok(errs.length === 0, 'no page errors ' + errs.join('; '))
await ctx.close()
