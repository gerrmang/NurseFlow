import { useId } from 'react'

/** The NurseFlow cross mark, drawn inline so it follows the theme (a light variant sits on the dark sidebar). */
export function BrandMark({ size = 40, light = false }: { size?: number; light?: boolean }) {
  const id = useId()
  const cells = [[14.8, 3.2], [3.2, 14.8], [14.8, 14.8], [26.4, 14.8], [14.8, 26.4]]
  return <svg width={size} height={size} viewBox="0 0 40 40" aria-hidden="true" className="nf-mark">
    <defs><linearGradient id={id} x1="0" y1="0" x2="1" y2="1"><stop offset="0" stopColor={light ? '#c7d2fe' : '#6366f1'} /><stop offset="1" stopColor={light ? '#a5b4fc' : '#8b5cf6'} /></linearGradient></defs>
    {cells.map(([x, y], i) => <rect key={i} x={x} y={y} width="10.4" height="10.4" rx="2.6" fill={i === 2 ? (light ? '#fff' : '#4338ca') : `url(#${id})`} />)}
  </svg>
}

export function Brand({ compact = false, light = false }: { compact?: boolean; light?: boolean }) {
  return <span className={`nf-brand${compact ? ' nf-brand-compact' : ''}${light ? ' nf-brand-light' : ''}`}>
    <BrandMark size={compact ? 32 : 40} light={light} />
    {!compact && <span className="nf-brand-copy"><span className="nf-wordmark">Nurse<span>Flow</span></span><span className="nf-brand-caption">너스플로우 · 병동 근무표</span></span>}
  </span>
}
