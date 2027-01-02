// M1 and W1 candles, D1 analyses against W1, and support/resistance zones with open gaps in the UI.
import { chromium } from 'playwright-core'
const b = await chromium.launch({ executablePath: process.env.BROWSER_PATH ?? 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe' })
const p = await b.newPage({ viewport: { width: 1440, height: 1000 } })
const errs = []; p.on('pageerror', e => errs.push(e.message))
const ok = (c, m) => { console.log(c ? 'ok  ' : 'FAIL', m); if (!c) process.exitCode = 1 }
const base = process.env.BASE_URL ?? 'http://localhost:8080'
const email = `z${Date.now()}@example.com`, pw = 'test-password-123'

await p.goto(base + '/register')
await p.fill('#displayName', 'Zones'); await p.fill('#email', email); await p.fill('#password', pw)
await p.click('button:has-text("Create account")'); await p.waitForURL(base + '/')
const login = await (await fetch(`${base}/api/v1/auth/login`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ email, password: pw }) })).json()
const api = (path, opts = {}) => fetch(`${base}/api/v1${path}`, { ...opts, headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${login.accessToken}`, ...opts.headers } })

for (const tf of ['M1', 'W1']) {
  const c = await (await api(`/instruments/BTCUSD/candles?tf=${tf}&limit=300`)).json()
  const bars = c.candles ?? []
  const step = bars.length > 1 ? (bars[1].t - bars[0].t) / 60 : NaN
  ok(bars.length >= 200 && step === (tf === 'M1' ? 1 : 7 * 24 * 60), `${tf} candles: ${bars.length} bars, ${step} minutes apart`)
}

const d1 = await (await api('/analyses', { method: 'POST', body: JSON.stringify({ symbol: 'BTCUSD', timeframe: 'D1' }) })).json()
ok(d1.htfTimeframe === 'W1' && d1.engineVersion === 'ta-1.2.0', `D1 analysis uses W1 as its higher timeframe (${d1.htfTimeframe}, ${d1.engineVersion})`)
const h1 = await (await api('/analyses', { method: 'POST', body: JSON.stringify({ symbol: 'BTCUSD', timeframe: 'H1' }) })).json()
const z = h1.facts.zones
ok(z && (z.support.length + z.resistance.length) > 0, `H1 analysis has zones: ${z.support.length} support, ${z.resistance.length} resistance, ${h1.facts.fairValueGaps.length} open gaps`)
const mid = h1.facts.price ? (+h1.facts.price.bid + +h1.facts.price.ask) / 2 : +h1.facts.indicators.close // zones are placed around the live price
ok(z.support.every(s => +s.high < mid + 1e-9 || +s.low < mid) && z.resistance.every(r => +r.low > mid - 1e-9 || +r.high > mid),
  'support zones sit at or below the price, resistance at or above')
ok(z.support.concat(z.resistance).every(x => +x.low <= +x.high), 'every zone has low ≤ high')
const obs = h1.facts.orderBlocks
ok(Array.isArray(obs) && obs.every(b => +b.low <= +b.high && ['BULLISH', 'BEARISH'].includes(b.type)), `order blocks listed: ${JSON.stringify(obs)}`)

await p.goto(`${base}/analyses/${h1.id}`); await p.waitForSelector('[data-testid=zones]')
await p.click('[data-testid=zones] summary')
const text = await p.textContent('[data-testid=zones]')
ok(/Support|Resistance/.test(text), 'analysis page lists the zones')
ok(obs.length === 0 || /Order block/.test(text), 'analysis page lists the order blocks')

await p.goto(`${base}/markets/BTCUSD`); await p.waitForSelector('[data-testid=price-chart] canvas', { timeout: 20000 })
for (const tf of ['W1', 'M1']) {
  await p.click(`button:text-is("${tf}")`)
  await p.waitForSelector(`button[aria-pressed=true]:text-is("${tf}")`)
  await p.waitForSelector('[data-testid=price-chart] canvas')
  ok(true, `Markets chart switches to ${tf}`)
}
ok(errs.length === 0, 'no page errors ' + errs.join(' | '))
await b.close()
