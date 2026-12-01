import { Fragment, useEffect, useState } from 'react'
import { Link } from 'react-router'
import { readJson } from '../api/http'
import type { StaffMember } from '../api/types'
import type { components } from '../api/schema.gen'
import { createStaffAdminApi } from '../api/staffAdminApi'
import { useSessionManager } from '../session/SessionContext'
import { monthDates } from '../roster/calendar'
import { ShiftChip } from '../ui/ShiftChip'
import { ConfirmDialog } from '../ui/ConfirmDialog'
import type { DraftRosterStore, DraftState } from './DraftRosterStore'
import type { Slot } from './draftApi'
import { hours } from '../pages/DraftReviewPanel'
import { absenceDays } from './absenceDays'

type HourDiagnostics = components['schemas']['RosterHourDiagnostics']
export function DraftRosterGrid({ state, store, running }: { state: DraftState; store: DraftRosterStore; running: boolean }) {
  const manager = useSessionManager()
  const roster = state.roster!.value
  const etag = state.roster!.etag
  const [staff, setStaff] = useState<StaffMember[]>([])
  const [hourResult, setHours] = useState<{ etag: string; value: HourDiagnostics }>()
  const [tab, setTab] = useState<'grid' | 'hours'>('grid')
  const activeTab = state.focusedNurseId ? 'hours' : tab
  useEffect(() => { if (state.focusedNurseId) document.getElementById('draft-nurse-view')?.scrollIntoView?.({ block: 'center' }) }, [state.focusedNurseId])
  const [collapsed, setCollapsed] = useState<string[]>([])
  const [onlyEmpty, setOnlyEmpty] = useState(false)
  const [notice, setNotice] = useState('')
  useEffect(() => { if (!state.loading) void store.loadRestDays() }, [store, roster.rosterId, etag, state.loading])
  useEffect(() => { if (!state.loading) void store.loadAbsences() }, [store, roster.rosterId, etag, state.loading])
  const [restTarget, setRestTarget] = useState<{ nurseId: string; name: string; date: string; kind: 'OF' | 'SOF' | ''; etag: string }>()
  useEffect(() => {
    let active = true
    const fetch = manager.authorizedFetch.bind(manager)
    createStaffAdminApi(fetch, roster.wardId).staff().then(items => { if (active) setStaff(items) }, () => { if (active) setNotice('간호사 팀·선임 정보를 불러오지 못했어요. 배정 이름과 슬롯 정보만 표시해요.') })
    fetch(`/rosters/${encodeURIComponent(roster.rosterId)}/hour-diagnostics`).then(readJson<HourDiagnostics>).then(value => {
      if (!value || !Array.isArray(value.items) || value.rosterId !== roster.rosterId || value.revision !== roster.revision ||
        !value.items.every(item => item && typeof item.nurseId === 'string' && typeof item.displayName === 'string' &&
          [item.actualMinutes, item.creditMinutes, item.targetMinutes, item.shortfallMinutes, item.overtimeMinutes, item.carriedInShifts, item.carriedOutShifts].every(n => Number.isSafeInteger(n) && n >= 0) && Number.isSafeInteger(item.remainingMinutes))) throw new Error('Invalid or stale diagnostics')
      if (active) setHours({ etag, value })
    }, () => { if (active) setNotice('시간 진단을 불러오지 못했어요. 새로고침해 주세요.') }).catch(() => { if (active) setNotice('현재 초안과 시간 진단의 revision이 달라요. 새로고침해 주세요.') })
    return () => { active = false }
  }, [manager, roster.wardId, roster.rosterId, roster.revision, etag])
  const diagnostics = hourResult?.etag === etag ? hourResult.value : undefined
  const restDays = state.restDays?.etag === etag ? state.restDays.value.items : undefined
  const restByNurseDate = new Map(restDays?.map(d => [`${d.nurseId}:${d.date}`, d.kind]))
  const restLocked = store.locked || state.conflict || !restDays
  const dates = monthDates(roster.month).filter(d => d !== null)
  const absences = state.absences?.etag === etag ? state.absences.value.items : undefined
  const absenceByNurseDate = new Map<string, typeof absences>()
  for (const absence of absences ?? []) for (const date of absenceDays(absence, roster.timeZone, dates)) {
    const key = `${absence.nurseId}:${date}`
    absenceByNurseDate.set(key, [...(absenceByNurseDate.get(key) ?? []), absence])
  }
  const byNurseDate = new Map<string, Slot[]>()
  const emptyByDate = new Map<string, Slot[]>()
  const coverage = new Map<string, { assigned: number; required: number }>()
  const assignedIds = new Set<string>()
  for (const slot of roster.slots) {
    const key = `${slot.shiftCode}:${slot.date}`
    const counts = coverage.get(key) ?? { assigned: 0, required: 0 }
    counts.required += 1
    if (slot.assignment) {
      counts.assigned += 1
      assignedIds.add(slot.assignment.nurseId)
      const nurseDate = `${slot.assignment.nurseId}:${slot.date}`
      byNurseDate.set(nurseDate, [...(byNurseDate.get(nurseDate) ?? []), slot])
    } else emptyByDate.set(slot.date, [...(emptyByDate.get(slot.date) ?? []), slot])
    coverage.set(key, counts)
  }
  const hourByNurse = new Map(diagnostics?.items.map(item => [item.nurseId, item]))
  const rows = new Map<string, { id: string; name: string; team: string; senior: boolean; order: number }>()
  for (const nurse of state.nurses) if (nurse.eligible || restDays?.some(d => d.nurseId === nurse.nurseId)) rows.set(nurse.nurseId, { id: nurse.nurseId, name: nurse.displayName, team: '', senior: false, order: Number.MAX_SAFE_INTEGER })
  for (const nurse of staff) if (rows.has(nurse.nurseId) || assignedIds.has(nurse.nurseId)) rows.set(nurse.nurseId, { id: nurse.nurseId, name: nurse.displayName, team: nurse.team?.teamId ?? '', senior: nurse.seniorEligible, order: nurse.teamOrder ?? Number.MAX_SAFE_INTEGER })
  for (const absence of absences ?? []) if (!rows.has(absence.nurseId)) { const nurse = staff.find(n => n.nurseId === absence.nurseId); rows.set(absence.nurseId, { id: absence.nurseId, name: nurse?.displayName ?? '현재 명단에 없는 간호사', team: nurse?.team?.teamId ?? '', senior: nurse?.seniorEligible ?? false, order: nurse?.teamOrder ?? Number.MAX_SAFE_INTEGER }) }
  for (const slot of roster.slots) if (slot.assignment && !rows.has(slot.assignment.nurseId)) rows.set(slot.assignment.nurseId, { id: slot.assignment.nurseId, name: slot.assignment.displayName, team: slot.teamId ?? '', senior: false, order: Number.MAX_SAFE_INTEGER })
  const groups = [...new Set([...Object.keys(state.teams), ...[...rows.values()].map(n => n.team)])]
  const button = (slot: Slot) => <button key={slot.slotId} type="button" className={`grid-slot${slot.assignment ? '' : ' grid-slot-empty'}`} aria-pressed={slot.slotId === state.selectedSlotId}
    aria-label={`${slot.date} ${slot.teamId ? `${state.teams[slot.teamId] ?? '삭제된 팀'} ` : ''}${slot.shiftCode} ${slot.assignment ? slot.assignment.displayName : '미충원'}${slot.seniorRequired ? ' 선임 필수' : ''}${slot.assignment?.locked ? ' 고정' : ''}`}
    disabled={running} onClick={() => store.selectSlot(slot.slotId === state.selectedSlotId ? null : slot.slotId)}><ShiftChip code={slot.shiftCode} />{!slot.assignment && slot.teamId && <span className="grid-team-label">{state.teams[slot.teamId] ?? '삭제된 팀'}</span>}{slot.assignment?.locked && <span className="sr-only">고정</span>}{!slot.assignment && slot.seniorRequired && <span className="grid-senior">★</span>}</button>
  return <div id="draft-nurse-view" className="draft-grid-area">
    <nav className="actions" aria-label="초안 보기"><button className="secondary compact-button" aria-pressed={activeTab === 'grid'} onClick={() => { store.focusNurse(null); setTab('grid') }}>격자</button><button className="secondary compact-button" aria-pressed={activeTab === 'hours'} onClick={() => setTab('hours')}>시간</button><button className="secondary compact-button" aria-pressed={onlyEmpty} onClick={() => { store.focusNurse(null); setOnlyEmpty(v => !v); setTab('grid') }}>미충원 {roster.staffing.unfilled}칸만 보기</button><Link to={`/wards/${encodeURIComponent(roster.wardId)}/published-roster?month=${roster.month}`}>공개본 보기</Link></nav>
    {state.focusedNurseId && <p role="status">선택한 간호사의 시간 진단 <button type="button" className="link" onClick={() => { setTab('hours'); store.focusNurse(null) }}>전체 간호사 보기</button></p>}
    {notice && <p className="notice" role="status">{notice}</p>}
    {state.restDaysError && <p role="alert" className="error">휴식일을 확인하지 못해 OF/SOF 편집을 잠갔어요. <button className="link" disabled={store.locked} onClick={() => void store.loadRestDays()}>휴식일 다시 조회</button></p>}
    {state.absencesError && <p role="alert" className="error">현재 revision의 승인 부재를 확인하지 못했어요. <button className="link" disabled={store.locked} onClick={() => void store.loadAbsences()}>승인 부재 다시 조회</button></p>}
    <p className="notice">빈 날짜를 선택해 OF/SOF를 지정해요. 근무 배정 해제는 근무 칸에서 별도로 처리해요.</p>
    {activeTab === 'grid' ? <div className="nurse-grid-scroll" tabIndex={0} role="region" aria-label="간호사별 월간 초안 가로 스크롤"><table className="nurse-grid" style={{ width: 204 + dates.length * 30 }}>
      <thead><tr><th scope="col">이름</th>{dates.map(d => { const day = new Date(`${d}T12:00:00Z`).getUTCDay(); return <th scope="col" key={d} className={day === 0 ? 'grid-sunday' : day === 6 ? 'grid-saturday' : undefined}><span>{Number(d.slice(-2))}</span><small>{['일', '월', '화', '수', '목', '금', '토'][day]}</small></th> })}<th scope="col">환산</th></tr></thead>
      <tbody>
        {[...new Set(roster.slots.map(s => s.shiftCode))].map(code => <tr className="grid-coverage" key={code}><th scope="row"><ShiftChip code={code} /> 충원</th>{dates.map(d => { const counts = coverage.get(`${code}:${d}`); return <td key={d} className={counts && counts.assigned < counts.required ? 'grid-shortage' : ''}>{counts ? `${counts.assigned}/${counts.required}` : '—'}</td> })}<td /></tr>)}
        <tr className="grid-unfilled"><th scope="row">미충원</th>{dates.map(d => <td key={d}>{emptyByDate.get(d)?.map(button)}</td>)}<td>{roster.staffing.unfilled}칸</td></tr>
        {!onlyEmpty && groups.map(team => {
          const nurses = [...rows.values()].filter(n => n.team === team).sort((a, b) => a.order - b.order)
          if (nurses.length === 0) return null
          const closed = collapsed.includes(team)
          return <Fragment key={team}><tr className="grid-team"><th colSpan={dates.length + 2}><button className="link" aria-expanded={!closed} onClick={() => setCollapsed(v => closed ? v.filter(t => t !== team) : [...v, team])}>{closed ? '▸' : '▾'} {state.teams[team] ?? (staff.length ? '팀 미지정' : '팀 정보 확인 필요')} · {nurses.length}명{staff.length > 0 ? ` · 선임 ${nurses.filter(n => n.senior).length} · 경력순` : ''}</button></th></tr>
            {!closed && nurses.map(nurse => <tr key={nurse.id}><th scope="row">{nurse.name}{nurse.senior && <span className="senior-mark"> ★</span>}</th>{dates.map(d => { const slots = byNurseDate.get(`${nurse.id}:${d}`), kind = restByNurseDate.get(`${nurse.id}:${d}`), leaves = absenceByNurseDate.get(`${nurse.id}:${d}`); return <td key={d}>{slots?.map(button)}{leaves?.map(a => <Link key={a.absenceId} aria-label={`${nurse.name} ${d} ${a.kind === 'APPROVED_LEAVE' ? '승인 VY' : '승인 반차'} 확인`} to={`/wards/${encodeURIComponent(roster.wardId)}/schedule-settings?tab=absences&month=${roster.month}`}><ShiftChip leave code={a.kind === 'APPROVED_LEAVE' ? 'VY' : '반차'} /></Link>)}{!slots?.length && !leaves?.length && <button type="button" className="grid-rest" disabled={restLocked || !absences} aria-label={`${nurse.name} ${d} ${kind ?? '휴식일 지정'}`} onClick={() => setRestTarget({ nurseId: nurse.id, name: nurse.name, date: d, kind: kind ?? '', etag })}>{kind ? <ShiftChip code={kind} /> : <span aria-hidden="true">+</span>}</button>}</td> })}<td>{hourByNurse.has(nurse.id) ? `${Math.round(hourByNurse.get(nurse.id)!.creditMinutes / 6) / 10}h` : '—'}</td></tr>)}</Fragment>
        })}
      </tbody>
    </table></div> : <section className="card" aria-label="개인별 시간 진단"><h2>시간 · 관리자 전용</h2>{diagnostics ? <>
      <p className="notice">Night 시간은 끝나는 날의 달로 계산해요.{!diagnostics.previousMonthPublished && ' 이전 달 공개본이 없어 이월 근무는 포함되지 않았어요.'}</p>
      <div className="nurse-grid-scroll"><table className="hour-grid"><thead><tr>{['간호사', '실제', '환산', '목표', '잔여', '부족', '초과', '이월 입/출'].map(h => <th key={h}>{h}</th>)}</tr></thead><tbody>{diagnostics.items.filter(n => !state.focusedNurseId || n.nurseId === state.focusedNurseId).sort((a, b) => b.shortfallMinutes - a.shortfallMinutes).map(n => <tr key={n.nurseId}><th scope="row">{n.displayName}</th><td>{hours(n.actualMinutes)}</td><td>{hours(n.creditMinutes)}</td><td>{hours(n.targetMinutes)}</td><td>{n.remainingMinutes < 0 ? '−' : '+'}{hours(Math.abs(n.remainingMinutes))}</td><td>{hours(n.shortfallMinutes)}</td><td>{hours(n.overtimeMinutes)}</td><td>{n.carriedInShifts}/{n.carriedOutShifts}</td></tr>)}</tbody></table></div>
    </> : <p>시간 진단을 확인할 수 없어요. 최신 근무표를 다시 조회해 주세요.</p>}</section>}
    {restTarget && <ConfirmDialog title={`${restTarget.name} · ${restTarget.date}`} confirmDisabled={restLocked || restTarget.etag !== etag} onClose={() => setRestTarget(undefined)} onConfirm={() => { const target = restTarget; setRestTarget(undefined); void store.setRestDay(target.nurseId, target.date, target.kind || null) }}><label>휴식일<select value={restTarget.kind} onChange={e => setRestTarget({ ...restTarget, kind: e.target.value as 'OF' | 'SOF' | '' })}><option value="">지정 해제</option><option value="OF">OF · 일반 휴식</option><option value="SOF">SOF · Night 보상 휴식</option></select></label><p className="notice">미배정 날짜는 휴식일로 계산되지 않아요. SOF는 같은 달 안에서만 지정하며 서버가 근무·승인 부재와의 중복을 검사해요.</p>{restTarget.etag !== etag && <p role="alert">초안이 바뀌었어요. 닫고 날짜를 다시 선택해 주세요.</p>}</ConfirmDialog>}
  </div>
}
