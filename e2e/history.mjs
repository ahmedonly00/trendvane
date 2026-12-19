// Paged order log, analyses filter and the Settings password change, through the UI.
import { chromium } from 'playwright-core'
const b = await chromium.launch({ executablePath: process.env.BROWSER_PATH ?? 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe' })
const p = await b.newPage({ viewport: { width: 1440, height: 1000 } })
const errs = []; p.on('pageerror', e => errs.push(e.message))
const ok = (c, m) => { console.log(c ? 'ok  ' : 'FAIL', m); if (!c) process.exitCode = 1 }
const base = process.env.BASE_URL ?? 'http://localhost:8080'
const email = `h${Date.now()}@example.com`, oldPw = 'test-password-123', newPw = 'new-password-456'

await p.goto(base + '/register')
await p.fill('#displayName', 'History'); await p.fill('#email', email); await p.fill('#password', oldPw)
await p.click('button:has-text("Create account")'); await p.waitForURL(base + '/')

// API helper for setting up data quickly (same user)
const login = await (await fetch(`${base}/api/v1/auth/login`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ email, password: oldPw }) })).json()
const api = (path, opts = {}) => fetch(`${base}/api/v1${path}`, { ...opts, headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${login.accessToken}`, ...opts.headers } })

// --- order log paging: 21 orders, rejected by the risk engine (stop on the wrong side), so no positions are opened
const q = await (await api('/instruments/BTCUSD/quote')).json()
for (let i = 0; i < 21; i++) {
  await api('/trading/orders', { method: 'POST', headers: { 'Idempotency-Key': `hist-${Date.now()}-${i}` },
    body: JSON.stringify({ symbol: 'BTCUSD', side: 'BUY', volume: 0.01, stopLoss: Math.round(+q.ask * 1.5) }) })
}
await p.goto(base + '/trading')
const log = 'section:has(h2:has-text("Order log"))'
await p.waitForSelector(`${log} nav:has-text("1–20 of 21")`, { timeout: 30000 }) // first load after a backend restart can be slow
ok(await p.locator(`${log} li`).count() === 20, 'order log shows 20 orders and "1–20 of 21"')
ok(/\d{1,2}\/\d{1,2}\/\d{4}/.test(await p.textContent(`${log} li span`)), 'order log rows show the date, not only the time')
await p.click(`${log} button:has-text("Older")`)
await p.waitForSelector(`${log} nav:has-text("21–21 of 21")`)
ok(await p.locator(`${log} li`).count() === 1, 'Older shows the 21st order')
await p.click(`${log} button:has-text("Newer")`); await p.waitForSelector(`${log} nav:has-text("1–20 of 21")`)
ok(true, 'Newer goes back to the first page')
ok(!(await p.isVisible('section:has(h2:has-text("Closed positions")) nav')), 'no pager where everything fits on one page')

// --- analyses filter
for (const symbol of ['BTCUSD', 'ETHUSD']) {
  const r = await api('/analyses', { method: 'POST', body: JSON.stringify({ symbol, timeframe: 'H1' }) })
  ok(r.status === 201, `created a ${symbol} analysis`)
}
await p.goto(base + '/analyses'); await p.waitForSelector('a[href^="/analyses/"]')
ok(await p.locator('a[href^="/analyses/"]').count() === 2, 'All instruments lists both analyses')
await p.selectOption('label:has-text("Instrument") select', 'ETHUSD')
await p.waitForFunction(() => document.querySelectorAll('a[href^="/analyses/"]').length === 1)
ok((await p.textContent('a[href^="/analyses/"]')).includes('ETHUSD'), 'filter ETHUSD shows only the ETHUSD analysis')
await p.selectOption('label:has-text("Instrument") select', 'XAUUSD')
await p.waitForSelector('text=No analyses for XAUUSD yet')
ok(true, 'filter with no analyses says so and offers the market')

// --- change password in Settings
await p.goto(base + '/settings'); await p.waitForSelector('form[aria-label="Change password"]')
const form = 'form[aria-label="Change password"]'
const fill = async (cur, n1, n2) => {
  await p.fill('#currentPassword', cur); await p.fill('#newPassword', n1); await p.fill('#confirmPassword', n2)
  await p.click(`${form} button:has-text("Change password")`)
}
await fill(oldPw, newPw, newPw + 'x')
await p.waitForSelector(`${form} [role=alert]:has-text("do not match")`)
ok(true, 'mismatched new passwords are caught before sending')
await fill('wrong-password-0', newPw, newPw)
await p.waitForSelector(`${form} [role=alert]:has-text("current password is not correct")`)
ok(true, 'a wrong current password is refused')
await fill(oldPw, newPw, newPw)
await p.waitForSelector(`${form} [role=status]:has-text("Password changed")`)
ok(true, 'password changed')
await p.goto(base + '/trading'); await p.waitForSelector('text=SIMULATED ACCOUNT', { timeout: 10000 })
ok(p.url() === base + '/trading', 'still signed in on this device after the change (also after a page reload)')
const oldLogin = await fetch(`${base}/api/v1/auth/login`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ email, password: oldPw }) })
ok(oldLogin.status === 401, 'the old password no longer works')
await p.click('button:has-text("Sign out")'); await p.waitForURL(/\/login/)
await p.fill('#email', email); await p.fill('#password', newPw); await p.click('button:has-text("Sign in")')
await p.waitForURL(base + '/'); ok(true, 'signs in with the new password')

ok(errs.length === 0, 'no page errors ' + JSON.stringify(errs))
await b.close()
