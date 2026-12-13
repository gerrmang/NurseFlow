import { useEffect, useState, useSyncExternalStore } from 'react'
import { Link, useSearchParams } from 'react-router'
import { createOffRequestApi } from '../api/offRequestApi'
import { createPublishedRosterApi, type WardCalendar } from '../api/publishedRosterApi'
import { errorMessage } from '../messages'
import { koreanDay, koreanMonth, localDate, monthDates, nextRefreshMs, nextShift, shiftTime } from '../roster/calendar'
import { moveMonth, PublishedRosterStore, validMonth, type RosterResult } from '../roster/PublishedRosterStore'
import { useSessionManager } from '../session/SessionContext'
import { ShiftChip } from '../ui/ShiftChip'
import { MyOffRequestsCard } from './MyOffRequests'
import { createRevisionApi, type RevisionApi } from '../api/revisionApi'
import { RevisionPanel } from '../roster/RevisionPanel'

export function PublishedRosterPage({ wardId }: { wardId: string }) {
  const manager = useSessionManager()
  const [revisionApi] = useState(() => createRevisionApi((path, init) => manager.authorizedFetch(path, init)))
  // `?month=YYYY-MM` opens a given month, e.g. the one just published from the draft page.
  const [params] = useSearchParams()
  const [store] = useState(() => new PublishedRosterStore(wardId, createPublishedRosterApi((path, init) => manager.authorizedFetch(path, init)), manager.api, new Date(), params.get('month')))
  const state = useSyncExternalStore(store.subscribe, store.getState)
  const [offApi] = useState(() => createOffRequestApi((path, init) => manager.authorizedFetch(path, init), wardId))
  const [offReload, setOffReload] = useState(0)
  const reload = () => { void store.load(); setOffReload(n => n + 1) }
  const [selectedDates, setSelectedDates] = useState<Record<string, string>>({})
  useEffect(() => { void store.load(); return store.stop }, [store])
  const today = localDate(new Date())
  // Today is selected first when it is in the month on screen, as on a paper roster.
  const selected = selectedDates[state.month] ?? (today.startsWith(`${state.month}-`) ? today : `${state.month}-01`)
  const goToday = () => {
    setSelectedDates(current => ({ ...current, [today.slice(0, 7)]: today }))
    if (state.month !== today.slice(0, 7)) store.selectMonth(today.slice(0, 7))
  }
  return (
    <main className="page roster-page">
      <div className="roster-main">
      <h1 className="sr-only">{state.mode === 'ward' ? '병동 공개 근무표' : '내 근무표'}</h1>
      {/* The ward switch sits in the sidebar on a desktop; a phone shows it above the month. */}
      <Link className="roster-ward" to="/wards" aria-label={`병동 바꾸기${state.ward ? ` (현재 ${state.ward.wardName})` : ''}`}>{state.ward ? `${state.ward.hospitalName ? `${state.ward.hospitalName} · ` : ''}${state.ward.wardName}` : '병동'} <span aria-hidden="true">▾</span></Link>
      <div className="roster-controls"><div className="roster-month">
        <button type="button" className="month-arrow" aria-label="이전 달" disabled={!validMonth(moveMonth(state.month, -1))} onClick={() => store.selectMonth(moveMonth(state.month, -1))}>‹</button>
        {/* The month reads in Korean; the native picker sits over it so a tap still opens it. */}
        <label className="month-picker"><span className="month-title" aria-hidden="true">{koreanMonth(state.month)}</span><input aria-label="대상 월" type="month" min="0001-01" max="9999-12" value={state.month} onChange={event => store.selectMonth(event.target.value)} /></label>
        <button type="button" className="month-arrow" aria-label="다음 달" disabled={!validMonth(moveMonth(state.month, 1))} onClick={() => store.selectMonth(moveMonth(state.month, 1))}>›</button>
        <span className="roster-month-tools">
          <button type="button" className="icon-button" aria-label="새로고침" title="새로고침" onClick={reload} disabled={state.status === 'loading'}>↻</button>
          <button type="button" className="secondary compact-button" onClick={goToday}>오늘</button>
        </span>
      </div>
      {state.ward?.canViewWardCalendar && <div className="segmented" role="group" aria-label="근무표 보기">
        {!state.ward.roles.includes('WARD_ADMIN') && <button type="button" aria-pressed={state.mode === 'mine'} onClick={() => store.selectMode('mine')}>내 근무</button>}
        <button type="button" aria-pressed={state.mode === 'ward'} onClick={() => store.selectMode('ward')}>병동 전체</button>
      </div>}
      </div>
      {state.status === 'loading' && <p role="status">{koreanMonth(state.month)} 근무표를 불러오고 있어요…</p>}
      {state.status === 'error' && <section className="card">
        <p role={state.error?.code === 'PUBLISHED_ROSTER_NOT_FOUND' ? 'status' : 'alert'}>{rosterError(state.error!.code, state.error!.status, state.month)}</p>
        <div className="actions">
          {state.error?.code === 'NURSE_IDENTITY_REQUIRED' && state.ward?.canViewWardCalendar && <button type="button" onClick={() => store.selectMode('ward')}>전체 보기</button>}
          {/* Not published yet: a member can still send preferred days off for this or a later month. */}
          {state.error?.code === 'PUBLISHED_ROSTER_NOT_FOUND' && state.month >= today.slice(0, 7) && <Link className="button" to={`/wards/${encodeURIComponent(wardId)}/off-requests?month=${state.month}`}>희망 오프 내기</Link>}
          {state.error?.code === 'PUBLISHED_ROSTER_NOT_FOUND' && validMonth(moveMonth(state.month, -1)) && <button type="button" className="secondary" onClick={() => store.selectMonth(moveMonth(state.month, -1))}>{Number(moveMonth(state.month, -1).slice(5))}월 근무표 보기</button>}
          <button type="button" className="secondary" onClick={reload}>다시 불러오기</button>
        </div>
      </section>}
      {state.result && <RosterWithChanges key={`${state.month}:${state.mode}:${state.result.calendar.revision}`} result={state.result} crew={state.crew} api={revisionApi} onDenied={store.deny} onReload={() => void store.load()} selected={selected} onSelect={date => setSelectedDates(current => ({ ...current, [state.month]: date }))} />}
      {/* A nurse sees their own preferred days off for this month, published or not; admins review them on the off-request page. */}
      {state.ward && state.ward.roles.includes('WARD_MEMBER') && !state.ward.roles.includes('WARD_ADMIN') && <MyOffRequestsCard api={offApi} wardId={wardId} month={state.month} reloadKey={offReload} />}
      </div>
    </main>
  )
}

function rosterError(code: string, status: number, month: string) {
  if (code === 'PUBLISHED_ROSTER_NOT_FOUND') return `${Number(month.slice(5))}월 근무표가 아직 공개되지 않았어요. 관리자가 공개하면 여기에 바로 보여요.`
  if (code === 'NURSE_IDENTITY_REQUIRED') return '계정이 이 병동의 간호사 정보와 연결되지 않아 내 근무를 찾지 못했어요. 병동 관리자에게 연결을 요청해 주세요.'
  if (code === 'WARD_NOT_FOUND') return '소속 병동을 확인하지 못했어요. 내 병동 목록에서 소속을 확인해 주세요.'
  if (status === 403) return '이 근무표를 볼 권한이 없어요. 내 병동 목록에서 권한을 확인해 주세요.'
  return errorMessage(code, status)
}

function RosterWithChanges({ result, crew, api, onReload, onDenied, selected, onSelect }: { result: RosterResult; crew: WardCalendar | null; api: RevisionApi; onReload: () => void; onDenied: () => void; selected: string; onSelect: (date: string) => void }) {
  const [changedDates, setChangedDates] = useState<string[]>([])
  return <><RevisionPanel result={result} api={api} onDates={setChangedDates} onSelect={onSelect} onReload={onReload} onDenied={onDenied} /><RosterContent result={result} crew={crew} selected={selected} onSelect={onSelect} changedDates={changedDates} /></>
}

/**
 * The current time for "지금·다음 근무": re-read at each shift start or end (at least every minute) while the page is
 * open, and again when the tab becomes visible.
 */
function useNow(items: readonly { start: string; end: string }[]): Date {
  const [now, setNow] = useState(() => new Date())
  useEffect(() => {
    const timer = setTimeout(() => setNow(new Date()), nextRefreshMs(items, new Date()))
    return () => clearTimeout(timer)
  }, [items, now])
  useEffect(() => {
    const onVisible = () => { if (document.visibilityState === 'visible') setNow(new Date()) }
    document.addEventListener('visibilitychange', onVisible)
    return () => document.removeEventListener('visibilitychange', onVisible)
  }, [])
  return now
}

const SHIFT_NAMES: Record<string, string> = { D: 'Day', E: 'Evening', N: 'Night' }
const REST_NAMES: Record<string, string> = { OF: '오프', SOF: 'Night 보상 오프' }
/** Approved absences as the roster shows them: annual leave is VY, a half-day is 반차. */
const LEAVE_CODES: Record<string, string> = { APPROVED_LEAVE: 'VY', APPROVED_HALF_DAY: '반차' }
const leaveCode = (kind: string) => LEAVE_CODES[kind] ?? 'VY'

/** A day with neither a shift nor an explicit rest day: nothing was decided for it, which is not the same as OFF. */
function Unassigned() {
  return <span className="shift-chip shift-unassigned" title="미배정" aria-label="미배정">–</span>
}

function RosterContent({ result, crew, selected, onSelect, changedDates }: { result: RosterResult; crew: WardCalendar | null; selected: string; onSelect: (date: string) => void; changedDates: string[] }) {
  const { calendar } = result
  const items = result.mode === 'mine'
    ? result.calendar.assignments.map((item, i) => ({ id: `mine-${i}`, date: item.date, code: item.shiftType, start: item.startsAt, end: item.endsAt, name: null, filled: true }))
    : result.calendar.slots.map(item => ({ id: item.slotId, date: item.date, code: item.shiftCode, start: item.startAt, end: item.endAt, name: item.assignment?.displayName ?? '미충원', filled: item.assignment != null }))
  const sorted = [...items].sort((a, b) => a.start.localeCompare(b.start) || a.id.localeCompare(b.id))
  const now = useNow(items)
  const today = localDate(now)
  const next = nextShift<(typeof items)[number]>(items, now)
  const onDay = sorted.filter(item => item.date === selected)
  // Everyone on the same published shift, the nurse included: the own calendar carries no nurse id to leave out.
  const crewOf = (item: (typeof items)[number]) => crew?.slots.filter(slot => slot.assignment && slot.date === item.date && slot.shiftCode === item.code && slot.startAt === item.start).map(slot => slot.assignment!) ?? null
  const own = result.mode === 'mine' && onDay.length === 1 ? onDay[0]! : null
  // OFF is shown only where the server states it; a day with neither a shift nor a rest day stays unassigned.
  const restDays = result.mode === 'mine' ? result.calendar.restDays : []
  const restOn = (date: string) => restDays.find(rest => rest.date === date)?.kind ?? null
  const leaveDays = result.calendar.leaveDays ?? []
  const leaveOn = (date: string) => result.mode === 'mine' ? (leaveDays.find(leave => leave.date === date)?.kind ?? null) : null
  const decided = items.length > 0 || restDays.length > 0 || leaveDays.length > 0
  const unfilledOn = (date: string) => result.mode === 'ward' ? result.calendar.slots.filter(slot => slot.date === date && !slot.assignment).length : 0
  const offOn = result.mode === 'ward' ? result.calendar.restDays.filter(rest => rest.date === selected).sort((a, b) => a.displayName.localeCompare(b.displayName, 'ko')) : []
  const leaveOff = result.mode === 'ward' ? (result.calendar.leaveDays ?? []).filter(leave => leave.date === selected).sort((a, b) => a.displayName.localeCompare(b.displayName, 'ko')) : []
  const dayCodes = (date: string) => [...new Set(items.filter(item => item.date === date && item.filled).map(item => item.code))]
  const selectedRest = restOn(selected)
  return <section className="roster-content" aria-label={result.mode === 'mine' ? '본인 공개 근무표' : '병동 전체 공개 근무표'}>
    <h2 className="sr-only">{koreanMonth(calendar.month)} 근무표</h2>
    {result.mode === 'mine' && items.length === 0 && <p role="status">{Number(calendar.month.slice(5))}월에 배정된 근무가 없어요. 다르다면 병동 관리자에게 확인해 주세요.</p>}
    {result.mode === 'mine' && next && <p className="roster-next" aria-label="다음 근무"><strong>{next.inProgress ? '지금 근무 중' : next.item.date === today ? '오늘 근무' : '다음 근무'}</strong> {koreanDay(next.item.date)} · {next.item.code} {shiftTime(next.item.start, next.item.end, calendar.timeZone)}</p>}
    {result.mode === 'ward' && <p className="roster-staffing">필요 {result.calendar.staffing.required} · 배치 {result.calendar.staffing.assigned} · 미충원 {result.calendar.staffing.unfilled}</p>}
    <div className={`roster-workspace roster-workspace-${result.mode}`}>
    <div className={result.mode === 'ward' ? 'mobile-roster-calendar' : ''}>
    <div className="roster-calendar" aria-label={`${calendar.month} 날짜 선택`}>
      {['일', '월', '화', '수', '목', '금', '토'].map(day => <span className="roster-weekday" key={day}>{day}</span>)}
      {monthDates(calendar.month).map((date, i) => date === null ? <span key={`blank-${i}`} /> : <button type="button" key={date} className={`roster-day weekday-${new Date(`${date}T00:00:00Z`).getUTCDay()}${date === today ? ' is-today' : ''}${changedDates.includes(date) ? ' revision-changed' : ''}`} aria-label={`${date} 보기${changedDates.includes(date) ? ' · 변경됨' : ''}`} aria-pressed={date === selected} aria-current={date === today ? 'date' : undefined} onClick={() => onSelect(date)}>
        <span className="roster-day-number">{Number(date.slice(-2))}</span>
        {changedDates.includes(date) && <span className="revision-marker">변경</span>}
        <span className="roster-day-code">{dayCodes(date).map(code => <ShiftChip key={code} code={code} />)}
          {leaveOn(date) && <ShiftChip code={leaveCode(leaveOn(date)!)} />}
          {result.mode === 'mine' && dayCodes(date).length === 0 && !leaveOn(date) && (restOn(date) ? <ShiftChip code={restOn(date)!} /> : decided && <Unassigned />)}
          {unfilledOn(date) > 0 && <span className="unfilled-chip" title={`미충원 ${unfilledOn(date)}칸`}>미충원 {unfilledOn(date)}</span>}</span>
        {result.mode === 'mine' && <span className="desktop-shift-times">{items.filter(item => item.date === date).map(item => <span key={item.id}>{shiftTime(item.start, item.end, calendar.timeZone).replace(/\d{4}-\d{2}-\d{2} /, '')}</span>)}</span>}
      </button>)}
    </div>
    <p className="notice roster-note">{result.mode === 'mine' ? 'OF·SOF는 관리자가 정한 오프, VY·반차는 승인된 휴가예요. –는 아직 근무도 오프도 정해지지 않은 미배정 날이에요.' : '미충원은 사람이 배정되지 않은 근무 칸이에요. 오프(OF)는 근무 칸이 아니라서 필요 인원에 들어가지 않아요.'}</p>
    </div>
    {result.mode === 'ward' && <WardMonthTable calendar={result.calendar} selected={selected} onSelect={onSelect} changedDates={changedDates} />}
    <aside className="roster-day-panel">
    <section className="card roster-day-card" aria-label="선택 날짜 근무">
      <h2>{own && <ShiftChip code={own.code} />}{koreanDay(selected)}{own && ` · ${SHIFT_NAMES[own.code] ?? own.code}`}</h2>
      {leaveOn(selected) && <p className="roster-day-off"><ShiftChip code={leaveCode(leaveOn(selected)!)} /> {leaveOn(selected) === 'APPROVED_HALF_DAY' ? '승인된 반차가 있는 날이에요.' : '승인된 휴가(VY)예요.'}</p>}
      {onDay.length === 0 && !leaveOn(selected) && (selectedRest ? <p className="roster-day-off"><ShiftChip code={selectedRest} /> {REST_NAMES[selectedRest] ?? '오프'}예요. 쉬는 날이에요.</p>
        : result.mode === 'mine' && decided ? <p className="roster-day-off"><Unassigned /> 미배정이에요. 근무도 오프도 아직 정해지지 않았어요.</p> : <p>표시할 근무가 없습니다.</p>)}
      {own ? <OwnShift time={shiftTime(own.start, own.end, calendar.timeZone)} crew={crewOf(own)} />
        : <ul className="roster-shifts">{onDay.map(item => <li key={item.id}>
          <ShiftChip code={item.code} />{item.name !== null && <span className={item.filled ? 'person-chip' : 'person-chip unfilled-chip'}>{item.name}</span>}
          <span>{shiftTime(item.start, item.end, calendar.timeZone)}</span>
        </li>)}</ul>}
      {offOn.length > 0 && <div className="roster-day-rests" aria-label="이날 오프">
        <p className="roster-day-rests-title">오프 {offOn.length}명</p>
        <ul className="crew-list">{offOn.map(rest => <li key={rest.nurseId} className="person-chip"><ShiftChip code={rest.kind} /> {rest.displayName}</li>)}</ul>
      </div>}
      {leaveOff.length > 0 && <div className="roster-day-rests" aria-label="이날 휴가">
        <p className="roster-day-rests-title">휴가 {leaveOff.length}명</p>
        <ul className="crew-list">{leaveOff.map(leave => <li key={leave.nurseId} className="person-chip"><ShiftChip code={leaveCode(leave.kind)} /> {leave.displayName}</li>)}</ul>
      </div>}
    </section>
    </aside>
    </div>
  </section>
}

function OwnShift({ time, crew }: { time: string; crew: { nurseId: string; displayName: string }[] | null }) {
  return <>
    <p className="roster-day-meta"><span>{time}</span>{crew && <span>같은 근무 {crew.length}명</span>}</p>
    {crew && crew.length > 0 && <ul className="crew-list" aria-label="같은 근무">{crew.map(person => <li key={person.nurseId} className="person-chip">{person.displayName}</li>)}</ul>}
  </>
}

function WardMonthTable({ calendar, selected, onSelect, changedDates }: { calendar: WardCalendar; selected: string; onSelect: (date: string) => void; changedDates: string[] }) {
  const dates = monthDates(calendar.month).filter(date => date !== null)
  const nurses = new Map<string, { name: string; days: Map<string, WardCalendar['slots']> }>()
  for (const slot of calendar.slots) {
    if (!slot.assignment) continue
    const { nurseId, displayName } = slot.assignment
    const nurse = nurses.get(nurseId) ?? { name: displayName, days: new Map<string, WardCalendar['slots']>() }
    nurse.days.set(slot.date, [...(nurse.days.get(slot.date) ?? []), slot])
    nurses.set(nurseId, nurse)
  }
  const rests = new Map<string, string>()
  for (const rest of calendar.restDays) {
    if (!nurses.has(rest.nurseId)) nurses.set(rest.nurseId, { name: rest.displayName, days: new Map<string, WardCalendar['slots']>() })
    rests.set(`${rest.nurseId}:${rest.date}`, rest.kind)
  }
  const leaves = new Map<string, string>()
  for (const leave of calendar.leaveDays ?? []) {
    if (!nurses.has(leave.nurseId)) nurses.set(leave.nurseId, { name: leave.displayName, days: new Map<string, WardCalendar['slots']>() })
    leaves.set(`${leave.nurseId}:${leave.date}`, leaveCode(leave.kind))
  }
  const unfilled = (date: string) => calendar.slots.filter(slot => slot.date === date && !slot.assignment).length
  // Rows follow the server's order (team, then the admin's order in the team); an older server sends no members, so
  // its rows stay in name order without team headers.
  const members = calendar.members ?? []
  for (const member of members) if (!nurses.has(member.nurseId)) nurses.set(member.nurseId, { name: member.displayName, days: new Map<string, WardCalendar['slots']>() })
  const position = new Map(members.map((member, i) => [member.nurseId, i]))
  const ordered = [...nurses].sort(([idA, a], [idB, b]) => (position.get(idA) ?? Infinity) - (position.get(idB) ?? Infinity) || a.name.localeCompare(b.name, 'ko') || idA.localeCompare(idB))
  const teamOf = new Map(members.map(member => [member.nurseId, member.teamId ?? null]))
  const teamNames = new Map(members.map(member => [member.teamId ?? null, member.teamId ? member.teamName ?? '팀' : '팀 없음']))
  const grouped = members.length > 0 && new Set(teamOf.values()).size > 1
  const rows = ordered.flatMap(([id, nurse], i) => {
    const teamId = teamOf.get(id) ?? null
    const team = teamNames.get(teamId) ?? '팀 없음'
    const header = grouped && (i === 0 || (teamOf.get(ordered[i - 1]![0]) ?? null) !== teamId)
    return [...(header ? [{ kind: 'team' as const, teamId, team, count: ordered.filter(([other]) => (teamOf.get(other) ?? null) === teamId).length }] : []), { kind: 'nurse' as const, id, nurse }]
  })
  return <div className="desktop-ward-grid" tabIndex={0} aria-label="병동 월간 근무표 가로 스크롤">
    <table>
      <thead><tr><th scope="col">간호사</th>{dates.map(date => <th key={date} scope="col" className={changedDates.includes(date) ? 'revision-changed' : ''}>
        <button type="button" aria-label={`${date} 선택${changedDates.includes(date) ? ' · 변경됨' : ''}`} aria-pressed={date === selected} onClick={() => onSelect(date)}>{Number(date.slice(-2))}{changedDates.includes(date) && <span className="revision-marker">변경</span>}</button>
      </th>)}</tr></thead>
      <tbody>{rows.map(row => row.kind === 'team' ? <tr key={`team-${row.teamId ?? 'none'}`} className="team-row"><th scope="rowgroup" colSpan={dates.length + 1}>{row.team} <span className="team-row-count">{row.count}명</span></th></tr> : <tr key={row.id}>
        <th scope="row">{row.nurse.name}</th>{dates.map(date => { const id = row.id, nurse = row.nurse; return <td key={date} className={date === selected ? 'selected-column' : ''}>
          {nurse.days.get(date)?.map(slot => <ShiftChip key={slot.slotId} code={slot.shiftCode} />)}
          {leaves.has(`${id}:${date}`) && <ShiftChip code={leaves.get(`${id}:${date}`)!} />}
          {!nurse.days.has(date) && !leaves.has(`${id}:${date}`) && (rests.has(`${id}:${date}`) ? <ShiftChip code={rests.get(`${id}:${date}`)!} /> : <Unassigned />)}
        </td> })}
      </tr>)}
      <tr className="unfilled-row"><th scope="row">미충원</th>{dates.map(date => <td key={date} className={date === selected ? 'selected-column' : ''}>
        {unfilled(date) > 0 && <span className="unfilled-chip" title={`미충원 ${unfilled(date)}칸`}>{unfilled(date)}</span>}
      </td>)}</tr></tbody>
    </table>
    <p className="notice">{grouped ? '팀별로 묶고, 팀 안에서는 관리자가 정한 순서대로 표시합니다.' : '근무나 오프가 공개된 간호사를 이름순으로 표시합니다.'} OF·SOF는 오프, VY·반차는 승인 휴가, –는 미배정, 마지막 줄은 사람이 없는 근무 칸(미충원) 수예요.</p>
  </div>
}
