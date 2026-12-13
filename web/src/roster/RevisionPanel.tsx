import { useEffect, useState, useSyncExternalStore } from 'react'
import type { RevisionApi } from '../api/revisionApi'
import { ShiftChip } from '../ui/ShiftChip'
import { publicationTime, shiftTime } from './calendar'
import { RevisionStore } from './RevisionStore'
import { revisionRows, type RevisionShift } from './revisionRows'
import type { RosterResult } from './PublishedRosterStore'
import './revision.css'

export function RevisionPanel({ result, api, onDates, onSelect, onReload, onDenied }: {
  result: RosterResult; api: RevisionApi; onDates: (dates: string[]) => void; onSelect: (date: string) => void; onReload: () => void; onDenied?: () => void
}) {
  const [store] = useState(() => new RevisionStore(api, result.calendar.wardId, result.calendar.month, result.mode, result.calendar.revision))
  const state = useSyncExternalStore(store.subscribe, store.getState)
  const [open, setOpen] = useState(false)
  const data = state.changes
  const rows = data ? revisionRows(data) : []
  useEffect(() => { void store.load(); return store.stop }, [store])
  useEffect(() => { onDates(state.changes?.changes.map(change => change.date) ?? []) }, [state.changes, onDates])
  useEffect(() => {
    if (state.error && (state.error.status === 401 || state.error.status === 403 || state.error.code === 'WARD_NOT_FOUND')) onDenied?.()
  }, [state.error, onDenied])
  const month = Number(result.calendar.month.slice(-2))
  return <section className="revision-section" aria-label="공개 근무표 변경 비교">
    {!open && <button type="button" className="secondary" aria-expanded={false} onClick={() => setOpen(true)}>버전 기록 · 변경 비교{data && rows.length > 0 ? ` · 변경 ${new Set(rows.map(row => row.date)).size}일` : ''}</button>}
    {open && <div className="revision-view">
      <header className="revision-heading"><button type="button" className="link revision-back" aria-label="근무표로 돌아가기" onClick={() => setOpen(false)}>‹</button><div><h2>{month}월 근무표 버전 기록</h2><p>현재 공개본과 직전 공개본의 바뀐 근무를 보여 줘요. 공개본은 수정할 수 없어요.</p></div></header>
      {state.status === 'loading' && <p role="status">버전 기록을 불러오고 있어요…</p>}
      {state.error && <div role="alert" className="card"><p>{state.error.code === 'PUBLICATION_CHANGED' ? '새 근무표가 공개됐어요. 근무표를 다시 불러와 주세요.' : state.error.status === 403 || state.error.code === 'WARD_NOT_FOUND' ? '변경 기록을 볼 권한을 확인해 주세요.' : '변경 기록을 불러오지 못했어요.'}</p><button type="button" className="secondary" onClick={state.error.code === 'PUBLICATION_CHANGED' || state.error.status === 403 || state.error.code === 'WARD_NOT_FOUND' ? onReload : () => void store.load()}>다시 불러오기</button></div>}
      {state.history && data && <div className="revision-columns">
        <aside className="revision-history"><h3>버전</h3>{state.history.items.map(item => <div key={item.revision} className={`revision-history-row ${item.current ? 'current' : ''}`}>
          <div><strong>공개본 v{item.revision}</strong><time dateTime={item.publishedAt}>{publicationTime(item.publishedAt, data.timeZone)}</time></div>
          <span className={`badge ${item.current ? '' : 'badge-muted'}`}>{item.current ? '현재 공개' : '이전'}</span>
        </div>)}</aside>
        <div className="revision-comparison"><h3>{data.previousRevision == null ? '처음 공개한 근무표예요' : `공개본 v${data.revision} ↔ v${data.previousRevision} 비교`}</h3>
          {data.previousRevision == null ? <p role="status">아직 비교할 이전 공개본이 없어요.</p> : <>
            <div className="revision-summary"><span>바뀐 날짜 {new Set(rows.map(row => row.date)).size}일</span>{result.mode === 'ward' && <span>간호사 {new Set(rows.map(row => row.key.slice(11))).size}명</span>}</div>
            {rows.length === 0 && <p role="status">직전 공개본과 바뀐 근무가 없어요.</p>}
            <ul className="revision-changes">{rows.map(row => <li key={row.key}>
              <span className="revision-name">{row.name}</span><time dateTime={row.date}>{new Intl.DateTimeFormat('ko-KR', { month: 'long', day: 'numeric', weekday: 'short', timeZone: 'UTC' }).format(new Date(`${row.date}T00:00:00Z`))}</time>
              <div className="revision-before-after"><RevisionShifts shifts={row.before} zone={data.timeZone} label="이전" /><span aria-hidden="true">→</span><RevisionShifts shifts={row.after} zone={data.timeZone} label="현재" /></div>
              <button type="button" className="link" onClick={() => { onSelect(row.date); setOpen(false) }}>{Number(row.date.slice(-2))}일 보기</button>
            </li>)}</ul>
          </>}
        </div>
      </div>}
    </div>}
  </section>
}
function RevisionShifts({ shifts, zone, label }: { shifts: RevisionShift[]; zone: string; label: string }) {
  return <div className="revision-shifts" aria-label={label}>{shifts.length === 0 ? <span className="revision-no-shift">배정 없음</span> : shifts.map((shift, i) => <span key={`${shift.start}-${shift.code}-${i}`}><ShiftChip code={shift.code} /><small>{shiftTime(shift.start, shift.end, zone)}</small></span>)}</div>
}
