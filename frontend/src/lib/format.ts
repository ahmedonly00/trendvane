/** Locale-aware money, e.g. "$10,250.00" or "10.250,00 US$" depending on the browser locale. */
export function money(value: string | number, currency: string, signed = false): string {
  return new Intl.NumberFormat(undefined, {
    style: 'currency', currency, signDisplay: signed ? 'exceptZero' : 'auto',
  }).format(Number(value))
}

/** Percentage change from start to now; null when there is no baseline. */
export function returnPct(start: string | number, now: string | number): number | null {
  const s = Number(start)
  return s ? ((Number(now) - s) / s) * 100 : null
}

export function pct(value: number): string {
  return new Intl.NumberFormat(undefined, { maximumFractionDigits: 2, minimumFractionDigits: 2, signDisplay: 'exceptZero' }).format(value) + '%'
}

/** Arrow plus colour class, so direction never depends on colour alone. */
export function trend(value: number | string | null | undefined): { arrow: string; cls: string } {
  const n = Number(value ?? 0)
  if (n > 0) return { arrow: '▲', cls: 'text-emerald-400' }
  if (n < 0) return { arrow: '▼', cls: 'text-rose-400' }
  return { arrow: '', cls: 'text-slate-300' }
}
