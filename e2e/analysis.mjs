import { chromium } from 'playwright-core'
const b = await chromium.launch({ executablePath: process.env.BROWSER_PATH ?? 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe' })
const base = process.env.BASE_URL ?? 'http://localhost:8080'
const ok = (c, m) => { console.log(c ? 'ok  ' : 'FAIL', m); if (!c) process.exitCode = 1 }
const errs = []

async function newUser(name) {
  const ctx = await b.newContext({ viewport: { width: 1440, height: 1000 } })
  const p = await ctx.newPage(); p.on('pageerror', e => errs.push(e.message))
  await p.goto(base + '/register')
  await p.fill('#displayName', name); await p.fill('#email', `a${Date.now()}${name}@example.com`); await p.fill('#password', 'test-password-123')
  await p.click('button:has-text("Create account")'); await p.waitForURL(base + '/')
  return p
}

// Same number rule as the backend guardrail: every number in the AI text must exist in the computed data.
const NUM = /-?\d+(?:[.,]\d+)*/g
const norm = (n) => n.includes(',') && n.includes('.') ? n.replaceAll(',', '') : /^-?\d{1,3}(,\d{3})+$/.test(n) ? n.replaceAll(',', '') : n.replace(',', '.')
const LABELS = new Set(['12', '14', '15', '20', '26', '30', '50', '200', '10'])
function unsupportedNumbers(a) {
  const { interpretation, ...rest } = a
  const allowed = new Set()
  for (const m of JSON.stringify(rest).matchAll(NUM)) { const n = norm(m[0]); allowed.add(n); allowed.add(n.replace(/^-/, '')) }
  const text = Object.values(interpretation).flat().join(' ')
  return [...text.matchAll(NUM)].map(m => norm(m[0])).filter(n => !allowed.has(n) && !LABELS.has(n) && !/^\d$/.test(n))
}

const p = await newUser('Alice')
const made = []
for (const [sym, tf, src] of [['BTCUSD', 'H1', 'BINANCE'], ['EURUSD', 'H1', 'TWELVEDATA'], ['XAUUSD', 'H4', 'TWELVEDATA']]) {
  // Free Twelve Data plan: 8 requests/min. Let the window reset before the second Twelve Data instrument.
  if (sym === 'XAUUSD') await p.waitForTimeout(61000)
  await p.goto(`${base}/markets/${sym}`); await p.waitForSelector('[data-testid=quote]:has-text("Bid")', { timeout: 20000 })
  if (tf !== 'H1') await p.click(`button[aria-pressed]:has-text("${tf}")`)
  const resP = p.waitForResponse(r => r.url().endsWith('/analyses') && r.request().method() === 'POST', { timeout: 60000 })
  // Watch before clicking: a fast reply can clear the busy label before a later check looks.
  const sawBusy = p.waitForSelector('button:has-text("Analysing…")', { timeout: 10000 }).then(() => true, () => false)
  await p.click(`button:has-text("Analyse ${sym} ${tf}")`)
  ok(await sawBusy, `${sym}: button shows "Analysing…" while waiting`)
  const res = await resP; const a = await res.json()
  await p.waitForSelector('[data-testid=analysis-panel]', { timeout: 30000 })
  const panel = await p.textContent('[data-testid=analysis-panel]')
  made.push(a)
  console.log(`     ${sym} ${tf}: ${res.status()} ${a.status} ${a.direction ?? ''} ${a.interpretationSource} ${a.model ?? ''} reasons=${(a.facts?.noTradeReasons ?? []).join(',')}`)
  ok(res.status() === 201, `${sym}: analysis created`)
  ok(!(a.facts.noTradeReasons ?? []).includes('INSUFFICIENT_HISTORY'), `${sym}: enough price history for a full analysis`)
  ok(a.interpretationSource === 'LLM' && panel.includes(`AI explanation · ${a.model}`), `${sym}: screen says "AI explanation · ${a.model}"`)
  ok(panel.includes('Computed'), `${sym}: computed numbers are labelled separately`)
  ok(a.dataSource === src && panel.includes(`Data: ${src}`), `${sym}: data source shown as ${src}`)
  ok(panel.includes(a.disclaimer) && a.disclaimer.length > 20, `${sym}: disclaimer shown`)
  const i = a.interpretation
  ok(['summary', 'trendNarrative', 'setupNarrative', 'bullishScenario', 'bearishScenario'].every(k => i[k]?.length > 10 && panel.includes(i[k])), `${sym}: all explanation sections filled and on screen`)
  ok(i.summary.length <= 400, `${sym}: summary within 400 characters (${i.summary.length})`)
  const bad = unsupportedNumbers(a)
  ok(bad.length === 0, `${sym}: every number in the AI text comes from the computed data ${bad.length ? JSON.stringify(bad) : ''}`)
  const banned = ['guarantee', 'risk-free', 'risk free', 'certain to', '100%', 'sure thing', "can't lose", 'cannot lose'].filter(w => panel.toLowerCase().includes(w))
  ok(banned.length === 0, `${sym}: no promise words ${banned.join(',')}`)
  if (a.status === 'SETUP') {
    ok(panel.includes(a.entry) && panel.includes(a.stopLoss), `${sym}: setup shows entry and stop`)
    await p.click('a:has-text("Paper trade this setup")'); await p.waitForURL(base + '/trading')
    ok(await p.inputValue('input[name=stopLoss], #stopLoss').then(v => v.length > 0, () => false), `${sym}: "Paper trade this setup" prefills the stop`)
  } else {
    ok((a.facts.noTradeReasons ?? []).length > 0 && !panel.includes('Paper trade this setup'), `${sym}: no-trade shows reasons and no trade button`)
  }
  await p.screenshot({ path: `screenshots/analysis-${sym}.png`, fullPage: true })
}

// History and detail
await p.goto(base + '/analyses'); await p.waitForSelector('a[href^="/analyses/"]')
const rows = await p.locator('a[href^="/analyses/"]').allTextContents()
ok(rows.length === made.length && rows.every(r => r.includes('AI explained')), `history lists ${made.length} analyses, all "AI explained"`)
await p.click(`a[href="/analyses/${made[1].id}"]`); await p.waitForSelector('[data-testid=analysis-panel]')
ok((await p.textContent('[data-testid=analysis-panel]')).includes(made[1].interpretation.summary), 'detail page shows the saved explanation unchanged')

// Instrument with no data: must fail safely, no invented analysis
await p.goto(base + '/markets/NAS100'); await p.waitForSelector('[data-testid=unavailable]', { timeout: 20000 })
const btn = p.locator('button:has-text("Analyse")')
if (await btn.count() && await btn.isEnabled()) {
  await btn.click(); await p.waitForSelector('[role=alert]', { timeout: 30000 })
  ok(!(await p.isVisible('[data-testid=analysis-panel]')), `NAS100 (no data): refused with "${(await p.textContent('[role=alert]')).trim()}", no analysis shown`)
} else ok(true, 'NAS100 (no data): Analyse not offered')

// Another user cannot see Alice's analysis
const q = await newUser('Bob')
await q.goto(`${base}/analyses/${made[0].id}`); await q.waitForSelector('text=Analysis not found.', { timeout: 15000 })
ok(!(await q.isVisible('[data-testid=analysis-panel]')), "another user gets \"Analysis not found\" for Alice's analysis")
await q.goto(base + '/analyses'); await q.waitForSelector('text=No analyses yet')
ok(true, "another user's history is empty")

ok(errs.length === 0, 'no page errors ' + JSON.stringify(errs))
await b.close()
