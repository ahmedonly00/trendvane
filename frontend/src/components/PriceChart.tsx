import { useEffect, useRef } from 'react'
import {
  CandlestickSeries,
  ColorType,
  createChart,
  HistogramSeries,
  LineSeries,
  type IChartApi,
  type UTCTimestamp,
} from 'lightweight-charts'
import type { CandleDto, IndicatorsDto } from '../api/market'

export interface Overlays { ema: boolean; bb: boolean; rsi: boolean; macd: boolean }
export interface ChartLine { price: number; color: string; title: string; dashed?: boolean; dotted?: boolean }

export const line = (times: number[], values: (number | null)[] | undefined) =>
  (values ?? []).flatMap((v, i) => (v == null ? [] : [{ time: times[i] as UTCTimestamp, value: v }]))

// the chart draws in px; follow the page's rem scale so axis labels stay readable on 4K
const labelPx = () => Math.round((parseFloat(getComputedStyle(document.documentElement).fontSize) || 16) * 0.75)

export function PriceChart({ candles, indicators, precision, overlays, lines = [] }: {
  candles: CandleDto[]
  indicators?: IndicatorsDto
  precision: number
  overlays: Overlays
  lines?: ChartLine[]
}) {
  const el = useRef<HTMLDivElement>(null)
  const chartRef = useRef<IChartApi | null>(null)
  const fitted = useRef(false)

  useEffect(() => {
    const chart = createChart(el.current!, {
      autoSize: true,
      layout: { background: { type: ColorType.Solid, color: 'transparent' }, textColor: '#94a3b8', attributionLogo: true,
        fontSize: labelPx() },
      grid: { vertLines: { color: '#1c1c24' }, horzLines: { color: '#1c1c24' } },
      timeScale: { timeVisible: true, secondsVisible: false },
      rightPriceScale: { borderColor: '#334155' },
    })
    chartRef.current = chart
    fitted.current = false
    // moving the window to another monitor can change the root size
    const onResize = () => chart.applyOptions({ layout: { fontSize: labelPx() } })
    window.addEventListener('resize', onResize)
    return () => {
      window.removeEventListener('resize', onResize)
      chart.remove()
      chartRef.current = null
    }
  }, [])

  useEffect(() => {
    const chart = chartRef.current
    if (!chart) return
    const fmt = { type: 'price' as const, precision, minMove: 1 / 10 ** precision }
    const added = [] as ReturnType<IChartApi['addSeries']>[]
    const add: IChartApi['addSeries'] = (def, opts, pane) => {
      const s = chart.addSeries(def, opts, pane)
      added.push(s as never)
      return s
    }

    const candleSeries = add(CandlestickSeries, {
      priceFormat: fmt,
      upColor: '#10b981', downColor: '#f43f5e', borderVisible: false, wickUpColor: '#10b981', wickDownColor: '#f43f5e',
    })
    candleSeries.setData(candles.map((c) => ({ time: c.t as UTCTimestamp, open: +c.o, high: +c.h, low: +c.l, close: +c.c })))
    for (const l of lines) candleSeries.createPriceLine({ price: l.price, color: l.color, title: l.title, lineWidth: 1, lineStyle: l.dotted ? 1 : l.dashed ? 2 : 0, axisLabelVisible: true })

    if (indicators) {
      const { times, series } = indicators
      const ov = { priceFormat: fmt, lineWidth: 1 as const, priceLineVisible: false, lastValueVisible: false }
      if (overlays.ema) {
        add(LineSeries, { ...ov, color: '#38bdf8' }).setData(line(times, series.ema20))
        add(LineSeries, { ...ov, color: '#a78bfa' }).setData(line(times, series.ema50))
        add(LineSeries, { ...ov, color: '#f59e0b' }).setData(line(times, series.ema200))
      }
      if (overlays.bb) {
        for (const k of ['bbUpper', 'bbMiddle', 'bbLower']) add(LineSeries, { ...ov, color: '#64748b', lineStyle: 2 }).setData(line(times, series[k]))
      }
      let pane = 1
      if (overlays.rsi) {
        const rsi = add(LineSeries, { color: '#e879f9', lineWidth: 1, priceLineVisible: false }, pane++)
        rsi.setData(line(times, series.rsi14))
        rsi.createPriceLine({ price: 70, color: '#475569', lineWidth: 1, lineStyle: 2, axisLabelVisible: false })
        rsi.createPriceLine({ price: 30, color: '#475569', lineWidth: 1, lineStyle: 2, axisLabelVisible: false })
      }
      if (overlays.macd) {
        const p = pane++
        add(HistogramSeries, { priceLineVisible: false }, p).setData(
          line(times, series.macdHist).map((d) => ({ ...d, color: d.value >= 0 ? '#10b98199' : '#f43f5e99' })))
        add(LineSeries, { color: '#38bdf8', lineWidth: 1, priceLineVisible: false }, p).setData(line(times, series.macd))
        add(LineSeries, { color: '#f59e0b', lineWidth: 1, priceLineVisible: false }, p).setData(line(times, series.macdSignal))
      }
      chart.panes().forEach((pn, i) => pn.setStretchFactor(i === 0 ? 3 : 1))
    }
    if (!fitted.current && candles.length) {
      chart.timeScale().fitContent()
      fitted.current = true
    }
    return () => {
      if (chartRef.current !== chart) return // chart already disposed on unmount
      added.forEach((s) => chart.removeSeries(s))
      // drop now-empty indicator panes so toggling does not leave gaps
      for (let i = chart.panes().length - 1; i > 0; i--) chart.removePane(i)
    }
  }, [candles, indicators, precision, overlays, lines])

  return <div ref={el} className="h-[clamp(22rem,62vh,60rem)] w-full" data-testid="price-chart" />
}
