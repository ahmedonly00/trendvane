// Limit and stop orders on live BTCUSD: one far away waits and is cancelled; two just beside the market, one each
// side, so whichever way the price moves one fills within the 5 s check and a notification says so.
import { chromium } from 'playwright-core'
const b = await chromium.launch({ executablePath: process.env.BROWSER_PATH ?? 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe' })
const p = await b.newPage({ viewport: { width: 1440, height: 1000 } })
const errs = []; p.on('pageerror', e => errs.push(e.message))
const ok = (c, m) => { console.log(c ? 'ok  ' : 'FAIL', m); if (!c) process.exitCode = 1 }
const base = process.env.BASE_URL ?? 'http://localhost:8080'
await p.goto(base + '/register')
await p.fill('#displayName', 'Orders'); await p.fill('#email', `or${Date.now()}@example.com`); await p.fill('#password', 'test-password-123')
await p.click('button:has-text("Create account")'); await p.waitForURL(base + '/')
await p.goto(base + '/trading'); await p.waitForSelector('text=SIMULATED ACCOUNT')
await p.waitForFunction(() => [...document.querySelectorAll('button[aria-pressed]')].some((b) => /SELL \d/.test(b.textContent ?? '')), null, { timeout: 20000 })
const num = async (s) => parseFloat((await p.textContent(`button[aria-pressed]:has-text("${s}")`)).replace(/[^0-9.]/g, ''))
const ticket = 'form[aria-label="Order ticket"]'
const place = async (side, type, price, sl, vol) => {
  await p.click(`${ticket} button:has-text("${side}")`)
  await p.click(`${ticket} [aria-label="Order type"] button:has-text("${type}")`)
  await p.fill(`${ticket} label:has-text("price") input`, price.toFixed(2))
  await p.fill(`${ticket} label:has-text("Volume") input`, vol)
  await p.fill(`${ticket} label:has-text("Stop loss") input`, sl.toFixed(2))
  await p.click(`${ticket} button:has-text("Place simulated ${side} ${type.toUpperCase()}")`)
}

let ask = await num('BUY')
await place('BUY', 'Limit', ask + 50, ask - 800, '0.01')
await p.waitForSelector(`${ticket} [role=alert]:has-text("must be below the current ask")`)
ok(true, 'a buy limit above the market is refused with a reason')
await place('BUY', 'Limit', ask * 0.9, ask * 0.9 - 800, '0.01')
await p.waitForSelector(`${ticket} [role=status]:has-text("is waiting")`)
const log = '[data-testid=order-log]'
await p.waitForSelector(`${log} li:has-text("waiting")`)
await p.click(`${log} li:has-text("waiting") button:has-text("Cancel")`)
await p.waitForSelector(`${log} li:has-text("cancelled")`)
ok(true, 'a far buy limit waits, then is cancelled')

ask = await num('BUY'); const bid = await num('SELL')
await place('BUY', 'Limit', ask - 0.01, ask - 800, '0.02')
await p.waitForSelector(`${ticket} [role=status]:has-text("is waiting")`)
await place('SELL', 'Limit', bid + 0.01, bid + 800, '0.03')
await p.waitForSelector(`${ticket} [role=status]:has-text("SELL limit 0.03")`)
const t0 = Date.now()
await p.waitForSelector('section:has(h2:has-text("Open positions")) td:has-text("BTCUSD")', { timeout: 120000 })
ok(true, `a limit beside the market filled after ${Math.round((Date.now() - t0) / 1000)} s`)
const comm = await p.textContent('section:has(h2:has-text("Open positions")) tbody tr td:nth-child(9)')
ok(+comm > 0, `commission charged: ${comm} USD`)
await p.waitForSelector('[data-testid=unread]', { timeout: 40000 })
await p.click('[data-testid=bell]')
ok(await p.isVisible('text=/Your (BUY|SELL) limit 0.0[23] BTCUSD filled at/'), 'the bell says the order filled')
ok(errs.length === 0, 'no page errors ' + errs.join('; '))
await b.close()
