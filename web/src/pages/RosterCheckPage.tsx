import { useEffect, useMemo, useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { asApiError, ClientErrorCode } from '../api/http'
import { createRosterToolsApi, type HourDiagnostics, type RestDay } from '../api/rosterToolsApi'
import type { StaffMember } from '../api/types'
import { createDraftApi, type RosterSummary } from '../draft/draftApi'
import { errorMessage } from '../messages'
import { koreanMonth, localDate } from '../roster/calendar'
import { moveMonth } from '../roster/PublishedRosterStore'
import { useSessionManager } from '../session/SessionContext'
import { ShiftChip } from '../ui/ShiftChip'
import { wardPath } from '../ui/WardNav'

type Tab = 'rest' | 'hours'
type Kind = RestDay['kind']
interface Loaded { roster: RosterSummary; staff: StaffMember[]; rest: Map<string, Kind>; etag: string; hours: HourDiagnostics | null; hoursError: string | null }
type State = { status: 'loading' } | { status: 'none' } | { status: 'error'; code: string } | ({ status: 'ready' } & Loaded)

const key = (nurseId: string, date: string) => `${nurseId}|${date}`
const WEEKDAY = '일월화수목금토'

function datesOf(month: string): string[] {
  const [y, m] = month.split('-').map(Number)
  const last = new Date(Date.UTC(y!, m!, 0)).getUTCDate()
  return Array.from({ length: last }, (_, i) => `${month}-${String(i + 1).padStart(2, '0')}`)
}
const weekday = (date: string) => new Date(`${date}T00:00:00Z`).getUTCDay()
const hours = (minutes: number) => `${Math.round(minutes / 6) / 10}시간`

/**
 * 휴식일·근무시간 점검 (who: ward admin; why: before auto-assign and confirm). OF/SOF are the only days that reset the
 * consecutive-work count, so the admin marks them here; the hour table compares each nurse's credited time with the
 * month target. Hours stay admin-only (design decision 4). The server validates every change.
 */
export function RosterCheckPage({ wardId }: { wardId: string }) {
  const manager = useSessionManager()
  const [params, setParams] = useSearchParams()
  const month = params.get('month') ?? localDate(new Date()).slice(0, 7)
  const tab: Tab = params.get('tab') === 'hours' ? 'hours' : 'rest'
  const [state, setState] = useState<State>({ status: 'loading' })
  const [edits, setEdits] = useState<Map<string, Kind | null>>(new Map())
  const [attempt, setAttempt] = useState(0)
  const [saving, setSaving] = useState(false)
  const [notice, setNotice] = useState<{ text: string; error: boolean } | null>(null)
  const fetch = useMemo(() => (path: string, init?: RequestInit) => manager.authorizedFetch(path, init), [manager])

  useEffect(() => {
    let active = true
    const tools = createRosterToolsApi(fetch)
    const load = async (): Promise<State> => {
      const rosters = await createDraftApi(fetch, wardId).rosters(month)
      const roster = rosters.find(r => r.status === 'DRAFT') ?? rosters.find(r => r.status === 'PUBLISHED')
      if (!roster) return { status: 'none' }
      const [staff, rest, hourResult] = await Promise.all([
        manager.api.listActiveStaff(wardId),
        tools.restDays(roster.rosterId),
        tools.hourDiagnostics(roster.rosterId).then(value => ({ value, code: null }), (e: unknown) => ({ value: null, code: asApiError(e).code })),
      ])
      return {
        status: 'ready', roster, etag: rest.etag, hours: hourResult.value, hoursError: hourResult.code,
        staff: [...staff].sort((a, b) => (a.team?.name ?? '힣').localeCompare(b.team?.name ?? '힣') || (a.teamOrder ?? 999) - (b.teamOrder ?? 999)),
        rest: new Map(rest.value.items.map(d => [key(d.nurseId, d.date), d.kind])),
      }
    }
    load().then(next => { if (active) { setState(next); setEdits(new Map()) } }, (e: unknown) => {
      const error = asApiError(e)
      if (active && error.code !== ClientErrorCode.ABORTED && error.code !== ClientErrorCode.SESSION_EXPIRED) setState({ status: 'error', code: error.code })
    })
    return () => { active = false }
  }, [fetch, manager, wardId, month, attempt])

  const go = (next: Partial<{ month: string; tab: Tab }>) => {
    setState({ status: 'loading' }); setNotice(null)
    setParams(new URLSearchParams({ month: next.month ?? month, tab: next.tab ?? tab }), { replace: true })
  }
  const dates = datesOf(month)
  const editable = state.status === 'ready' && state.roster.status === 'DRAFT'
  const current = (nurseId: string, date: string): Kind | null => {
    const k = key(nurseId, date)
    if (edits.has(k)) return edits.get(k) ?? null
    return state.status === 'ready' ? state.rest.get(k) ?? null : null
  }
  const cycle = (nurseId: string, date: string) => {
    const next = ({ none: 'OF', OF: 'SOF', SOF: null } as const)[current(nurseId, date) ?? 'none']
    setEdits(prev => new Map(prev).set(key(nurseId, date), next))
  }
  const save = async () => {
    if (state.status !== 'ready') return
    const merged = new Map(state.rest)
    for (const [k, v] of edits) if (v) merged.set(k, v); else merged.delete(k)
    const items = [...merged].map(([k, kind]) => { const [nurseId, date] = k.split('|'); return { nurseId: nurseId!, date: date!, kind } })
    setSaving(true); setNotice(null)
    try {
      const saved = await createRosterToolsApi(fetch).saveRestDays(state.roster.rosterId, items, state.etag)
      setState({ ...state, etag: saved.etag, rest: new Map(saved.value.items.map(d => [key(d.nurseId, d.date), d.kind])) })
      setEdits(new Map())
      setNotice({ text: `휴식일 ${saved.value.items.length}일을 저장했어요. 자동배치를 다시 돌리면 반영돼요.`, error: false })
    } catch (e) {
      const error = asApiError(e)
      setNotice({ text: error.status === 412 ? '다른 곳에서 근무표가 바뀌었어요. 새로고침한 뒤 다시 저장해 주세요.' : errorMessage(error.code, error.status), error: true })
    } finally { setSaving(false) }
  }
  const changed = [...edits].filter(([k, v]) => (state.status === 'ready' ? state.rest.get(k) ?? null : null) !== v).length

  return <main className="page roster-check">
    <header className="check-header">
      <div>
        <h1>휴식일·근무시간 점검</h1>
        <p className="page-subtitle">자동배치 전에 OF·SOF 휴식일을 정하고, 확정 전에 간호사별 근무시간을 확인해요. 관리자에게만 보여요.</p>
      </div>
      <div className="roster-month check-month">
        <button type="button" className="month-arrow" aria-label="이전 달" onClick={() => go({ month: moveMonth(month, -1) })}>‹</button>
        <span className="month-title">{koreanMonth(month)}</span>
        <button type="button" className="month-arrow" aria-label="다음 달" onClick={() => go({ month: moveMonth(month, 1) })}>›</button>
        <button type="button" className="icon-button" aria-label="새로고침" onClick={() => { setState({ status: 'loading' }); setAttempt(n => n + 1) }}>↻</button>
      </div>
    </header>
    <div className="segmented check-tabs" role="group" aria-label="점검 화면">
      <button type="button" className="secondary" aria-pressed={tab === 'rest'} onClick={() => go({ tab: 'rest' })}>휴식일 OF·SOF</button>
      <button type="button" className="secondary" aria-pressed={tab === 'hours'} onClick={() => go({ tab: 'hours' })}>근무시간 점검</button>
    </div>
    {notice && <p role={notice.error ? 'alert' : 'status'} className={notice.error ? 'error' : 'notice'}>{notice.text}</p>}
    {state.status === 'loading' && <p role="status">불러오고 있어요…</p>}
    {state.status === 'error' && <section className="card"><p role="alert" className="error">{errorMessage(state.code)}</p></section>}
    {state.status === 'none' && <section className="card">
      <h2>{koreanMonth(month)} 근무표가 아직 없어요</h2>
      <p className="notice">근무표 초안을 만들면 휴식일과 근무시간을 점검할 수 있어요.</p>
      <div className="actions"><Link className="button" to={`${wardPath(wardId, 'draft-roster')}?${new URLSearchParams({ month })}`}>근무표 만들기로 가기</Link></div>
    </section>}
    {state.status === 'ready' && tab === 'rest' && <section className="card check-card" aria-label="휴식일">
      <div className="check-card-head">
        <div>
          <h2>간호사별 휴식일 <span className={`badge${editable ? ' badge-warning' : ''}`}>{editable ? '초안' : '공개됨 · 읽기 전용'}</span></h2>
          <p className="notice">칸을 누를 때마다 OF → SOF → 비움 순서로 바뀌어요. 연속 근무 일수는 여기서 정한 휴식일에서만 끊겨요.</p>
        </div>
        {editable && <button type="button" disabled={saving || changed === 0} onClick={() => void save()}>{saving ? '저장하는 중…' : changed ? `변경 ${changed}칸 저장` : '저장할 변경 없음'}</button>}
      </div>
      <div className="check-grid-scroll" role="region" aria-label="휴식일 표" tabIndex={0}>
        <table className="check-grid">
          <thead><tr><th scope="col">간호사</th>{dates.map(d => <th key={d} scope="col" className={`wd-${weekday(d)}`}><span>{Number(d.slice(8))}</span><small>{WEEKDAY[weekday(d)]}</small></th>)}<th scope="col">합계</th></tr></thead>
          <tbody>{state.staff.map(nurse => {
            const total = dates.filter(d => current(nurse.nurseId, d)).length
            return <tr key={nurse.nurseId}>
              <th scope="row"><span>{nurse.displayName}</span><small>{nurse.team?.name ?? '팀 없음'}</small></th>
              {dates.map(d => {
                const kind = current(nurse.nurseId, d)
                const dirty = edits.has(key(nurse.nurseId, d))
                return <td key={d} className={`wd-${weekday(d)}${dirty ? ' dirty' : ''}`}>
                  <button type="button" className="check-cell" disabled={!editable || saving} aria-label={`${nurse.displayName} ${d} ${kind ?? '휴식일 없음'}`} onClick={() => cycle(nurse.nurseId, d)}>
                    {kind ? <ShiftChip code={kind} /> : <span aria-hidden="true">·</span>}
                  </button>
                </td>
              })}
              <td className="check-total">{total}</td>
            </tr>
          })}</tbody>
        </table>
      </div>
    </section>}
    {state.status === 'ready' && tab === 'hours' && <HourTable diagnostics={state.hours} errorCode={state.hoursError} />}
  </main>
}

function HourTable({ diagnostics, errorCode }: { diagnostics: HourDiagnostics | null; errorCode: string | null }) {
  if (!diagnostics) return <section className="card"><p role="alert" className="error">{errorMessage(errorCode ?? '')}</p></section>
  const { target, items } = diagnostics
  const short = items.filter(i => i.status === 'SHORTFALL').length
  const over = items.filter(i => i.status === 'OVER').length
  return <>
    <section className="check-stats" aria-label="월 목표 요약">
      <div className="card"><span>월 목표</span><strong>{hours(target.generalTargetMinutes)}</strong><small>목표일 {target.targetDays}일 · 휴식일 {target.restDays}일</small></div>
      <div className="card"><span>목표 충족</span><strong>{items.length - short - over}명</strong><small>전체 {items.length}명</small></div>
      <div className="card"><span>부족</span><strong className="stat-warn">{short}명</strong><small>확정 때 확인 필요</small></div>
      <div className="card"><span>초과</span><strong className="stat-info">{over}명</strong><small>목표보다 많이 배치</small></div>
    </section>
    <section className="card check-card" aria-label="근무시간 점검">
      <h2>간호사별 근무시간</h2>
      <div className="check-grid-scroll">
        <table className="hour-table">
          <thead><tr><th scope="col">간호사</th><th scope="col">근무</th><th scope="col">휴가·반차·SOF</th><th scope="col">인정 시간</th><th scope="col">목표</th><th scope="col">차이</th><th scope="col">상태</th></tr></thead>
          <tbody>{items.map(item => {
            const diff = item.creditMinutes - item.targetMinutes
            const ratio = item.targetMinutes ? Math.min(1, item.creditMinutes / item.targetMinutes) : 1
            return <tr key={item.nurseId}>
              <th scope="row">{item.displayName}{item.workPattern !== 'GENERAL' && <small> · Night 전담</small>}</th>
              <td>{item.shiftCount}회</td>
              <td>{item.leaveDays} · {item.halfDays} · {item.sofDays}</td>
              <td><span className="hour-bar" aria-hidden="true"><span style={{ width: `${ratio * 100}%` }} /></span>{hours(item.creditMinutes)}</td>
              <td>{hours(item.targetMinutes)}</td>
              <td className={diff < 0 ? 'stat-warn' : diff > 0 ? 'stat-info' : undefined}>{diff > 0 ? '+' : ''}{hours(diff)}</td>
              <td><span className={`badge hour-${item.status.toLowerCase()}`}>{({ SHORTFALL: '부족', MET: '충족', OVER: '초과' } as const)[item.status]}</span></td>
            </tr>
          })}</tbody>
        </table>
      </div>
    </section>
  </>
}
