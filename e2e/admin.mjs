// Needs an account whose email is in ADMIN_EMAILS: ADMIN_EMAIL=... ADMIN_PASSWORD=... node admin.mjs (skipped otherwise).
import { chromium } from 'playwright-core'
const { ADMIN_EMAIL, ADMIN_PASSWORD } = process.env
if (!ADMIN_EMAIL || !ADMIN_PASSWORD) { console.log('skip admin checks: set ADMIN_EMAIL and ADMIN_PASSWORD'); process.exit(0) }
const b = await chromium.launch({ executablePath: process.env.BROWSER_PATH ?? 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe' })
const base = process.env.BASE_URL ?? 'http://localhost:8080'
const ok = (c, m) => { console.log(c ? 'ok  ' : 'FAIL', m); if (!c) process.exitCode = 1 }
const errs = []

// A normal user sees no Admin link and the page refuses
const u = await (await b.newContext()).newPage(); u.on('pageerror', e => errs.push(e.message))
await u.goto(base + '/register')
await u.fill('#displayName', 'Plain'); await u.fill('#email', `p${Date.now()}@example.com`); await u.fill('#password', 'test-password-123')
await u.click('button:has-text("Create account")'); await u.waitForURL(base + '/')
ok(!(await u.isVisible('nav a:has-text("Admin")')), 'normal user has no Admin link')
await u.goto(base + '/admin'); await u.waitForSelector('text=Admins only.')
ok(true, 'normal user opening /admin sees "Admins only."')

const p = await (await b.newContext({ viewport: { width: 1440, height: 1000 } })).newPage(); p.on('pageerror', e => errs.push(e.message))
await p.goto(base + '/login')
await p.fill('#email', ADMIN_EMAIL); await p.fill('#password', ADMIN_PASSWORD)
await p.click('button:has-text("Sign in")'); await p.waitForURL(base + '/')
await p.click('nav[aria-label=Main] a:has-text("Admin")'); await p.waitForSelector('h1:has-text("Admin")')
ok(true, 'admin reaches the Admin page from the nav')

await p.waitForSelector('td:has-text("@")', { timeout: 10000 })
ok(await p.locator('tbody tr').count() >= 2, `user list shows ${await p.locator('tbody tr').count()} users`)
const providers = (await p.textContent('section:has(h2:has-text("Market data providers"))')).replace(/\s+/g, ' ')
ok(/BINANCE\s*(ok|no calls yet)/.test(providers) && /TWELVEDATA\s*(ok|no calls yet)/.test(providers), `providers healthy: ${providers}`)
ok(/requests this minute/.test(providers) && /live stream: connected/.test(providers), 'Twelve Data budget and Binance stream shown')

await p.click('button:has-text("Run now")')
await p.waitForSelector('section:has(h2:has-text("Ledger check")) :is([role=status],[role=alert])', { timeout: 10000 })
const ledger = (await p.textContent('section:has(h2:has-text("Ledger check")) :is([role=status],[role=alert])')).trim()
ok(ledger === 'All accounts match their ledgers.', `ledger check: ${ledger}`)

await p.click('button:has-text("Halt all trading")'); await p.waitForSelector('button:has-text("Resume trading")')
await u.goto(base + '/trading'); await u.waitForSelector('[role=alert]:has-text("halted platform-wide")', { timeout: 10000 })
ok(true, "halt shows on another user's trading page")
await p.click('button:has-text("Resume trading")'); await p.waitForSelector('button:has-text("Halt all trading")')
await u.reload(); await u.waitForSelector('text=SIMULATED ACCOUNT')
ok(!(await u.isVisible('text=halted platform-wide')), 'resume clears it')
await p.screenshot({ path: 'screenshots/admin.png', fullPage: true })

ok(errs.length === 0, 'no page errors ' + JSON.stringify(errs))
await b.close()
