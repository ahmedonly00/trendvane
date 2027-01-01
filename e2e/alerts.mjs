// Price alerts on live BTCUSD: set from the market page, fire within the 30 s check, notify via the bell.
import { chromium } from 'playwright-core'
const b = await chromium.launch({ executablePath: process.env.BROWSER_PATH ?? 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe' })
const p = await b.newPage({ viewport: { width: 1440, height: 1000 } })
const errs = []; p.on('pageerror', e => errs.push(e.message))
const ok = (c, m) => { console.log(c ? 'ok  ' : 'FAIL', m); if (!c) process.exitCode = 1 }
const base = process.env.BASE_URL ?? 'http://localhost:8080'

await p.goto(base + '/register')
await p.fill('#displayName', 'Alerts'); await p.fill('#email', `al${Date.now()}@example.com`); await p.fill('#password', 'test-password-123')
await p.click('button:has-text("Create account")'); await p.waitForURL(base + '/')
ok(!(await p.isVisible('[data-testid=unread]')), 'a new user has no unread notifications')

await p.goto(base + '/markets/BTCUSD'); await p.waitForSelector('[data-testid=quote]:has-text("Bid")', { timeout: 20000 })
await p.click('a:has-text("Set price alert")'); await p.waitForURL(/\/alerts\?symbol=BTCUSD/)
const form = 'form[aria-label="New price alert"]'
ok(await p.inputValue(`${form} select`) === 'BTCUSD', 'the market page opens the form for its instrument')
await p.waitForFunction(() => /\d/.test(document.querySelector('form[aria-label="New price alert"] p.font-mono')?.textContent ?? ''))
const mid = parseFloat((await p.textContent(`${form} p.font-mono`)).replace(/[^0-9.]/g, ''))

// a level the price is already past is refused (it would fire at once)
await p.fill(`${form} label:has-text("Price") input`, String((mid - 1000).toFixed(2)))
await p.click(`${form} button:has-text("Set alert")`)
await p.waitForSelector(`${form} [role=alert]:has-text("already at or above")`)
ok(true, 'an already-met level is refused')

// just above and just below: whichever way the price moves, one fires
// prices stream in and move, so read the price right before each try and try again if it passed the level meanwhile
const setNear = async (offset) => {
  for (let i = 0; i < 5; i++) {
    const now = parseFloat((await p.textContent(`${form} p.font-mono`)).replace(/[^0-9.]/g, ''))
    await p.fill(`${form} label:has-text("Price") input`, String((now + offset).toFixed(2)))
    await p.click(`${form} button:has-text("Set alert")`)
    const r = await Promise.race([p.waitForSelector(`${form} [role=status]:has-text("Alert set")`).then(() => 'set'),
      p.waitForSelector(`${form} [role=alert]`).then(() => 'moved')])
    if (r === 'set') return
  }
  throw new Error('price kept moving past the alert level')
}
await p.fill(`${form} label:has-text("Note") input`, 'e2e up')
await setNear(0.02)
await p.click(`${form} button:has-text("Falls to")`)
await setNear(-0.02)
await p.waitForSelector('[data-testid=active-alerts] li:has-text("falls to")')
ok(await p.locator('[data-testid=active-alerts] li').count() === 2, 'two active alerts listed')

const t0 = Date.now()
await p.waitForSelector('[data-testid=unread]', { timeout: 180000 })
ok(true, `an alert fired and the bell shows it after ${Math.round((Date.now() - t0) / 1000)} s`)
await p.click('[data-testid=bell]')
const item = (await p.textContent('[role=dialog][aria-label=Notifications] li')).replace(/\s+/g, ' ')
console.log('    ', item)
ok(/BTCUSD (rose|fell) to \d/.test(item) && /Price \d.* UTC\./.test(item), 'the notification names the level and the price')
await p.click('[role=dialog][aria-label=Notifications] li button')
await p.waitForURL(base + '/markets/BTCUSD')
ok(true, 'clicking it opens the market')

await p.goto(base + '/alerts')
await p.waitForSelector('[data-testid=alert-history] li:has-text("reached at")')
ok(await p.locator('[data-testid=active-alerts] li button:has-text("Cancel")').count() === 1, 'the other alert is still active')
await p.click('[data-testid=active-alerts] li button:has-text("Cancel")')
await p.waitForSelector('[data-testid=active-alerts] li:has-text("No active alerts.")')
ok(await p.locator('[data-testid=alert-history] li').count() === 2, 'history holds the reached and the cancelled alert')
ok(!(await p.isVisible('[data-testid=unread]')), 'the opened notification is no longer unread')

ok(errs.length === 0, 'no page errors ' + JSON.stringify(errs))
await b.close()
