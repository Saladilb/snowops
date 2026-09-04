import type { ReactNode } from 'react'

export function MetricCard({ label, value, hint, tone = 'default' }: {
  label: string
  value: ReactNode
  hint?: ReactNode
  tone?: 'default' | 'accent' | 'warning'
}) {
  return <article className={`metric-card metric-${tone}`}>
    <p>{label}</p>
    <strong>{value}</strong>
    {hint && <small>{hint}</small>}
  </article>
}

