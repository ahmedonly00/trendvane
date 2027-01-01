// Strategy form, run on real candles, result, history, validation, no-data refusal, delete.
import { chromium } from 'playwright-core'
const b = await chromium.launch({ executablePath: process.env.BROWSER_PATH ?? 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe' })
const p = await b.newPage({ viewport: { width: 1600, height: 1000 } })
const errs = []; p.on('pageerror', e => errs.push(e.message))
const ok = (c, m) => { console.log(c ? 'ok  ' : 'FAIL', m); if (!c) process.exitCode = 1 }
const base = process.env.BASE_URL ?? 'http://localhost:8080'

await p.goto(base + '/register')
await p.fill('#displayName', 'Quant'); await p.fill('#email', `bt${Date.now()}@example.com`); await p.fill('#password', 'test-password-123')
await p.click('button:has-text("Create account")'); await p.waitForURL(base + '/')
await p.click('nav[aria-label=Main] a:has-text("Backtests")'); await p.waitForSelector('h1:has-text("Backtests")')
ok(await p.isVisible('text=Save a strategy first.'), 'a new user is asked to save a strategy first')

// invalid first: risk 9% is above the 5% maximum
const form = 'form[aria-label="Strategy"]'
await p.fill(`${form} label:has-text("Risk per trade") input`, '9')
await p.click(`${form} button:has-text("Check")`)
await p.waitForSelector(`${form} [role=alert]:has-text("riskPct")`)
ok(true, 'an out-of-range risk is caught with the field named')
await p.click(`${form} button:has-text("EMA 20/50 cross")`) // resets to the example
ok(await p.locator(`${form} [data-testid=condition]`).count() === 2, 'the example has one buy and one sell condition')
await p.click(`${form} button:has-text("Check")`); await p.waitForSelector(`${form} [role=status]:has-text("valid")`)
ok(true, 'the example strategy is valid')
await p.click(`${form} button:has-text("Save strategy")`); await p.waitForSelector(`${form} [role=status]:has-text("Saved")`)
ok(true, 'strategy saved')

// run on real BTCUSD candles: 2000 H1 bars means paging Binance (1000 per request)
const run = 'form[aria-label="Run backtest"]'
await p.waitForSelector(`${run} select >> nth=0`)
ok((await p.textContent(`${run} select >> nth=0`)).includes('EMA 20/50 cross (H1)'), 'the saved strategy is selected for the run')
await p.click(`${run} button:has-text("Run backtest")`)
await p.waitForSelector('[data-testid=backtest-result]', { timeout: 90000 })
ok(/\/backtests\/[0-9a-f-]{36}$/.test(p.url()), 'the result has its own address')
const head = (await p.textContent('[data-testid=backtest-result] h2')).trim()
const sub = (await p.textContent('[data-testid=backtest-result] p')).replace(/\s+/g, ' ')
console.log('    ', head, '|', sub.slice(0, 190))
ok(head === 'EMA 20/50 cross · BTCUSD H1', 'result names the strategy, instrument and timeframe')
ok(/\b(1,9\d\d|2,000) bars\b/.test(sub) && sub.includes('data BINANCE'), 'about 2000 real bars from Binance')
const stats = (await p.textContent('[data-testid=backtest-result] .grid')).replace(/\s+/g, ' ')
console.log('    ', stats)
ok(/Net P&L \(USD\)/.test(stats) && /Trades\s*\d+/.test(stats) && /Max drawdown/.test(stats), 'metrics are shown')
ok(await p.isVisible('[data-testid=equity-chart] canvas'), 'equity curve drawn')
const rows = await p.locator('[data-testid=backtest-result] tbody tr').count()
ok(rows > 0 && rows <= 20, `trade list shows ${rows} rows (at most 20 per page)`)
await p.screenshot({ path: 'screenshots/backtest-result.png', fullPage: true })
ok(await p.isVisible('section:has(h2:has-text("Past backtests")) a:has-text("EMA 20/50 cross")'), 'run appears in past backtests')

// no data: refused, nothing invented
await p.selectOption(`${run} label:has-text("Instrument") select`, 'NAS100')
await p.click(`${run} button:has-text("Run backtest")`)
await p.waitForSelector(`${run} [role=alert]:has-text("No market data for NAS100")`, { timeout: 30000 })
ok(true, 'an instrument without data is refused')

// delete keeps the result
p.on('dialog', d => d.accept())
await p.click(`${run} button:has-text("Delete this strategy")`)
await p.waitForSelector('text=Save a strategy first.')
ok(await p.isVisible('[data-testid=backtest-result]'), 'deleting the strategy keeps the backtest on screen')
await p.reload(); await p.waitForSelector('[data-testid=backtest-result]')
ok(true, 'and it still loads from its address afterwards')

ok(errs.length === 0, 'no page errors ' + JSON.stringify(errs))
await b.close()
