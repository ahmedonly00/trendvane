// Follow-up questions on an analysis, answered by the configured model from that analysis only.
import { chromium } from 'playwright-core'
const b = await chromium.launch({ executablePath: process.env.BROWSER_PATH ?? 'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe' })
const p = await b.newPage({ viewport: { width: 1440, height: 1000 } })
const errs = []; p.on('pageerror', e => errs.push(e.message))
const ok = (c, m) => { console.log(c ? 'ok  ' : 'FAIL', m); if (!c) process.exitCode = 1 }
const base = process.env.BASE_URL ?? 'http://localhost:8080'
const email = `c${Date.now()}@example.com`, pw = 'test-password-123'

await p.goto(base + '/register')
await p.fill('#displayName', 'Chat'); await p.fill('#email', email); await p.fill('#password', pw)
await p.click('button:has-text("Create account")'); await p.waitForURL(base + '/')
const login = await (await fetch(`${base}/api/v1/auth/login`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ email, password: pw }) })).json()
const api = (path, opts = {}) => fetch(`${base}/api/v1${path}`, { ...opts, headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${login.accessToken}`, ...opts.headers } })

const created = await api('/analyses', { method: 'POST', body: JSON.stringify({ symbol: 'BTCUSD', timeframe: 'H1' }) })
ok(created.status === 201, 'created a BTCUSD analysis')
const a = await created.json()
const thread = await (await api(`/analyses/${a.id}/messages`)).json()
if (!thread.available) {
  console.log('skip  no AI model configured: the chat box is hidden')
  await p.goto(`${base}/analyses/${a.id}`); await p.waitForSelector('[data-testid=analysis-panel]')
  ok(!(await p.isVisible('[data-testid=analysis-chat]')), 'no chat box without a model')
} else {
  await p.goto(`${base}/analyses/${a.id}`); await p.waitForSelector('[data-testid=analysis-chat]')
  ok((await p.textContent('[data-testid=analysis-chat]')).includes('20 questions left'), 'chat box offers 20 questions')
  await p.fill('#analysis-question', 'In simple words, what is the trend on this chart and why?')
  await p.click('[data-testid=analysis-chat] button:has-text("Ask")')
  await p.waitForSelector('[data-testid=analysis-chat] li:nth-child(2)', { timeout: 60000 })
  const answer = await p.textContent('[data-testid=analysis-chat] li:nth-child(2)')
  ok(answer.length > 20, `got an answer: ${answer.slice(0, 120).replace(/\s+/g, ' ')}…`)
  ok((await p.textContent('[data-testid=analysis-chat]')).includes('19 questions left'), 'counter drops to 19')
  // the server guardrail already checked this; recheck that every number in the answer is in the analysis
  const source = JSON.stringify([a.facts, a.interpretation, a.dataAsOf, a.createdAt]).replace(/,(?=\d{3}\b)/g, '')
  const stray = (answer.replace(/(EMA|RSI|MACD|M|H|D|W)\d+/g, '').match(/\d+(?:[.,]\d+)*/g) ?? [])
    .map(n => n.replace(/,(?=\d{3}\b)/g, '')).filter(n => !/^\d$|^10$/.test(n) && !source.includes(n))
  ok(stray.length === 0, `every number in the answer comes from the analysis ${stray.length ? stray.join(' ') : ''}`)
  await p.reload(); await p.waitForSelector('[data-testid=analysis-chat] li:nth-child(2)')
  ok(true, 'the conversation is still there after a reload')
  const other = await api(`/analyses/${a.id}/messages`, { method: 'POST', body: JSON.stringify({ question: ' ' }) })
  ok(other.status === 400, 'a blank question is refused')
}
ok(errs.length === 0, 'no page errors ' + errs.join(' | '))
await b.close()
