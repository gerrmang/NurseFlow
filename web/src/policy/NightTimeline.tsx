import { useState } from 'react'
import type { components } from '../api/schema.gen'

type Term = components['schemas']['NightDedicatedTerm']
const index = (month: string) => Number(month.slice(0, 4)) * 12 + Number(month.slice(5)) - 1
const monthAt = (value: number) => `${String(Math.floor(value / 12)).padStart(4, '0')}-${String(value % 12 + 1).padStart(2, '0')}`

export function NightTimeline({ terms, staff, headcount, onSelect, onVacancy }: { terms: Term[]; staff: { nurseId: string; displayName: string }[]; headcount: number; onSelect: (term: Term) => void; onVacancy: (month: string) => void }) {
  const [anchor, setAnchor] = useState(() => { const now = new Date(); return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}` })
  const first = Math.max(12, Math.min(119988, index(anchor) - 3))
  const months = Array.from({ length: 12 }, (_, i) => monthAt(first + i))
  const active = terms.filter(t => t.status !== 'CANCELLED' && t.endMonth >= months[0]! && t.startMonth <= months[11]!)
  const nurses = [...new Set(active.map(t => t.nurseId))]
  return <section className="night-timeline" aria-label="Night 전담 월별 순환표"><label className="field">순환표 기준 월<input type="month" min="0001-01" max="9999-12" value={anchor} onChange={e => { if (/^\d{4}-(0[1-9]|1[0-2])$/.test(e.target.value) && !e.target.value.startsWith('0000')) setAnchor(e.target.value) }} /></label>
    <div className="night-timeline-scroll" tabIndex={0} role="region" aria-label="전담 기간 타임라인"><div className="night-timeline-grid">
      <strong className="night-timeline-name">간호사</strong>{months.map(m => <span className={m === anchor ? 'current-month' : ''} key={m}>{m}</span>)}
      <strong className="night-timeline-name">전담 필요 {headcount}명</strong>{months.map(m => {
        const assigned = new Set(active.filter(t => t.startMonth <= m && t.endMonth >= m).map(t => t.nurseId)).size
        return <button type="button" key={m} className={assigned < headcount ? 'night-vacancy' : 'secondary'} aria-label={`${m} 전담 ${assigned}명 · 필요 ${headcount}명`} onClick={() => onVacancy(m)}>{assigned < headcount ? `${headcount - assigned}명 미지정` : `${assigned}명`}</button>
      })}
      {nurses.map(nurseId => <NightLane key={nurseId} nurseId={nurseId} name={staff.find(n => n.nurseId === nurseId)?.displayName ?? '현재 명단에 없는 간호사'} terms={active.filter(t => t.nurseId === nurseId)} first={first} onSelect={onSelect} />)}
    </div></div><p className="notice">등록된 기간을 간호사별로 표시해요. 미지정 월을 누르면 시작 월에 채워져요. 기간 지정만으로 실제 근무 형태가 바뀌지는 않아요.</p>
  </section>
}

function NightLane({ name, terms, first, onSelect }: { nurseId: string; name: string; terms: Term[]; first: number; onSelect: (term: Term) => void }) {
  return <><strong className="night-timeline-name">{name}</strong><div className="night-timeline-lane">{terms.map(term => {
    const start = Math.max(0, index(term.startMonth) - first), end = Math.min(11, index(term.endMonth) - first)
    return <button type="button" className={`night-term ${term.status === 'SHORTENED' ? 'shortened' : ''}`} key={term.termId} style={{ gridColumn: `${start + 1} / ${end + 2}` }} onClick={() => onSelect(term)}><strong>{name}</strong><span>{term.startMonth} ~ {term.endMonth}{term.status === 'SHORTENED' ? ' · 조기 종료' : ''}</span></button>
  })}</div></>
}
