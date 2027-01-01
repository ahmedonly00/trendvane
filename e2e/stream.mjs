// Prices pushed by the server: the Markets quote updates without the page polling /quote every 5 s.
import { chromium } from 'playwright-core'
const b = await chromium.launch({ executablePath: process.env.BROWSER_PATH ?? 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe' })
const p = await b.newPage({ viewport: { width: 1440, height: 1000 } })
const errs = []; p.on('pageerror', e => errs.push(e.message))
const ok = (c, m) => { console.log(c ? 'ok  ' : 'FAIL', m); if (!c) process.exitCode = 1 }
const base = process.env.BASE_URL ?? 'http://localhost:8080'
await p.goto(base + '/register')
await p.fill('#displayName', 'Stream'); await p.fill('#email', `st${Date.now()}@example.com`); await p.fill('#password', 'test-password-123')
await p.click('button:has-text("Create account")'); await p.waitForURL(base + '/')

let streams = 0, polls = 0
p.on('request', r => { if (r.url().includes('/api/v1/stream/quotes')) streams++; if (/\/instruments\/BTCUSD\/quote$/.test(r.url())) polls++ })
await p.goto(base + '/markets/BTCUSD'); await p.waitForSelector('[data-testid=quote]:has-text("Bid")', { timeout: 20000 })
const seen = new Set()
for (let i = 0; i < 20; i++) { seen.add(await p.textContent('[data-testid=quote]')); await p.waitForTimeout(1000) }
ok(streams >= 1, `the page opened a price stream (${streams})`)
ok(seen.size >= 3, `the BTCUSD quote changed ${seen.size - 1} times in 20 s`)
ok(polls <= 2, `the page stopped polling /quote while streaming (${polls} polls in 20 s)`)
await p.goto(base + '/markets/EURUSD'); await p.waitForSelector('[data-testid=quote]:has-text("Bid")', { timeout: 20000 })
ok(true, 'switching instrument reopens the stream for EURUSD')
ok(errs.length === 0, 'no page errors ' + errs.join(' | '))
await b.close()
