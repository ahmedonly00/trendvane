import { useEffect, useRef } from 'react'
import { ColorType, createChart, LineSeries, type UTCTimestamp } from 'lightweight-charts'
import type { EquityPoint } from '../api/backtest'

const labelPx = () => Math.round((parseFloat(getComputedStyle(document.documentElement).fontSize) || 16) * 0.75)

/** Balance after each closed trade. */
export function EquityChart({ points }: { points: EquityPoint[] }) {
  const el = useRef<HTMLDivElement>(null)
  useEffect(() => {
    const chart = createChart(el.current!, {
      autoSize: true,
      layout: { background: { type: ColorType.Solid, color: 'transparent' }, textColor: '#94a3b8', attributionLogo: true, fontSize: labelPx() },
      grid: { vertLines: { color: '#1c1c24' }, horzLines: { color: '#1c1c24' } },
      timeScale: { timeVisible: true, secondsVisible: false },
      rightPriceScale: { borderColor: '#334155' },
    })
    const series = chart.addSeries(LineSeries, { color: '#8b5cf6', lineWidth: 2, priceFormat: { type: 'price', precision: 2, minMove: 0.01 } })
    // the chart needs strictly increasing times: keep the last balance per second
    const bySecond = new Map<number, number>()
    for (const p of points) bySecond.set(Math.floor(Date.parse(p.time) / 1000), Number(p.balance))
    series.setData([...bySecond].sort((a, b) => a[0] - b[0]).map(([t, v]) => ({ time: t as UTCTimestamp, value: v })))
    chart.timeScale().fitContent()
    return () => chart.remove()
  }, [points])
  return <div ref={el} className="h-64 w-full" data-testid="equity-chart" />
}
