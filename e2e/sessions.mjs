// Signed-in devices: two browsers sign in as the same user; one sees both and signs the other out, which is then
// sent to the sign-in page on its next request.
import { chromium } from 'playwright-core'
const b = await chromium.launch({ executablePath: process.env.BROWSER_PATH ?? 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe' })
const ok = (c, m) => { console.log(c ? 'ok  ' : 'FAIL', m); if (!c) process.exitCode = 1 }
const base = process.env.BASE_URL ?? 'http://localhost:8080'
const email = `se${Date.now()}@example.com`
const a = await (await b.newContext({ viewport: { width: 1280, height: 900 } })).newPage()
const errs = []; a.on('pageerror', e => errs.push(e.message))
await a.goto(base + '/register')
await a.fill('#displayName', 'Sessions'); await a.fill('#email', email); await a.fill('#password', 'test-password-123')
await a.click('button:has-text("Create account")'); await a.waitForURL(base + '/')

const phone = await (await b.newContext({ viewport: { width: 390, height: 844 },
  userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1' })).newPage()
await phone.goto(base + '/login')
await phone.fill('#email', email); await phone.fill('#password', 'test-password-123')
await phone.click('button:has-text("Sign in")'); await phone.waitForURL(base + '/')

await a.goto(base + '/settings')
await a.waitForSelector('[data-testid=sessions] li:has-text("Safari on iOS")')
ok(await a.isVisible('[data-testid=sessions] li:has-text("This device")'), 'both devices are listed, this one marked')
await a.click('[data-testid=sessions] li:has-text("Safari on iOS") button:has-text("Sign out")')
await a.waitForSelector('[data-testid=sessions] li:has-text("Safari on iOS")', { state: 'detached' })
ok(true, 'the phone was signed out from the laptop')
await phone.goto(base + '/trading')
await phone.waitForURL(/\/login/, { timeout: 15000 })
ok(true, 'the phone is sent to the sign-in page at once')
await a.reload(); await a.waitForSelector('[data-testid=sessions] li:has-text("This device")')
ok(!(await a.isVisible('button:has-text("Sign out all other devices")')), 'no other devices left')
ok(errs.length === 0, 'no page errors ' + errs.join('; '))
await b.close()
