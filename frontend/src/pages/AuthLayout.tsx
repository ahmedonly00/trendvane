import type { ReactNode } from 'react'

const STEPS = ['Create your account', 'Pick the markets you follow', 'Get your first AI analysis']

function Logo() {
  return (
    <p className="flex items-center justify-center gap-2 text-lg font-semibold tracking-tight text-white">
      <span aria-hidden className="size-4 rounded-full border-[3px] border-white" />
      Trendvane
    </p>
  )
}

/** Split-screen auth shell: gradient brand panel (large screens only) beside the form. */
export function AuthLayout({ title, subtitle, step, children, footer }: {
  title: string; subtitle?: string; step?: number; children: ReactNode; footer?: ReactNode
}) {
  return (
    <main className="flex min-h-full gap-4 p-3 lg:p-4">
      <aside className="hidden flex-1 flex-col items-center justify-end rounded-3xl bg-linear-to-b from-violet-300 via-violet-700 to-black px-10 pb-16 text-center lg:flex">
        <Logo />
        <h2 className="mt-6 text-4xl font-semibold tracking-tight text-white">Read the market with clarity</h2>
        <p className="mt-3 max-w-sm text-slate-300">AI market analysis and risk-free paper trading for forex, gold, indices and crypto.</p>
        <ol className="mt-10 w-full max-w-xs space-y-3 text-left text-sm">
          {STEPS.map((s, i) => {
            const active = step === i + 1
            return (
              <li key={s} aria-current={active ? 'step' : undefined}
                className={`flex items-center gap-3 rounded-xl px-4 py-3 ${active ? 'bg-white font-medium text-black' : 'bg-white/10 text-slate-200'}`}>
                <span className={`flex size-6 items-center justify-center rounded-full text-xs ${active ? 'bg-black text-white' : 'bg-white/15'}`}>{i + 1}</span>
                {s}
              </li>
            )
          })}
        </ol>
      </aside>

      <section className="flex flex-1 items-center justify-center px-4 py-10">
        <div className="w-full max-w-sm">
          <div className="mb-8 lg:hidden"><Logo /></div>
          <div className="mb-8 text-center">
            <h1 className="text-2xl font-semibold tracking-tight text-white">{title}</h1>
            {subtitle && <p className="mt-2 text-sm text-slate-400">{subtitle}</p>}
          </div>
          {children}
          {footer && <div className="mt-6 text-center text-sm text-slate-400">{footer}</div>}
        </div>
      </section>
    </main>
  )
}
