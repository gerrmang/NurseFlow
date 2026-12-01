import { useEffect, useMemo, useState } from 'react'
import type { Requirement, Shift } from '../api/scheduleSettingsApi'
import type { Team } from '../api/types'
import { createHolidaySettingsApi, type HolidayCalendar } from '../api/holidaySettingsApi'
import { useSessionManager } from '../session/SessionContext'
import { monthDates } from '../roster/calendar'
import { ShiftChip } from '../ui/ShiftChip'
import { buildDemandTemplate } from './demand-template-model'
import './demand-template.css'

export function DemandTemplate({ wardId, month, teams, shifts, rows, onApply, onDate }: { wardId: string; month: string; teams: Team[]; shifts: Shift[]; rows: Requirement[]; onApply: (rows: Requirement[]) => void; onDate: (date: string) => void }) {
  const manager = useSessionManager()
  const [calendar, setCalendar] = useState<HolidayCalendar>()
  const [error, setError] = useState(''), [attempt, setAttempt] = useState(0)
  const [counts, setCounts] = useState<Record<string, number>>({})
  const groups = teams.length ? teams.map(t => ({ id: t.teamId, name: t.name })) : [{ id: '', name: '팀 미지정' }]
  const api = useMemo(() => createHolidaySettingsApi(manager.authorizedFetch.bind(manager), wardId), [manager, wardId])
  useEffect(() => { let active = true; api.calendar(month).then(result => { if (active) { setCalendar(result.value); setError('') } }, () => { if (active) setError('저장된 휴일 달력을 불러오지 못해 기본값 적용을 잠갔어요.') }); return () => { active = false } }, [api, month, attempt])
  const value = (team: string, shift: string, rest: boolean) => counts[`${team}:${shift}:${rest}`] ?? 0
  const count = (team: string, shift: string, rest: boolean) => <label><span className="sr-only">{groups.find(g => g.id === team)?.name} {shifts.find(s => s.shiftTypeId === shift)?.code} {rest ? '주말·공휴일' : '평일'}</span><input type="number" min={0} max={100} step={1} value={Number.isNaN(value(team, shift, rest)) ? '' : value(team, shift, rest)} onChange={e => setCounts({ ...counts, [`${team}:${shift}:${rest}`]: e.target.value === '' ? NaN : Number(e.target.value) })} />{team && value(team, shift, rest) > 0 && <small>선임 1 포함</small>}</label>
  const apply = () => {
    if (!calendar) return
    try {
      const presets = groups.flatMap(team => shifts.map(shift => ({ teamId: team.id || null, shiftTypeId: shift.shiftTypeId, weekday: value(team.id, shift.shiftTypeId, false), restday: value(team.id, shift.shiftTypeId, true), requiredQualifications: [] })))
      const next = buildDemandTemplate(month, calendar, presets)
      if (!next.some(r => r.requiredCount > 0)) { setError('기본값에 필요한 인원을 입력해 주세요.'); return }
      onApply(next); setError('')
    } catch (e) { setError(e instanceof Error ? e.message : '기본값을 확인해 주세요.') }
  }
  return <div className="demand-template"><section><h3>기본값 · 한 번에 채우기</h3><p className="notice">이 달의 새 입력 목록을 작성해요. 저장된 휴일 달력의 병동 지정이 공휴일·주말보다 우선해요.</p><div className="demand-template-scroll"><table><thead><tr><th rowSpan={2}>팀</th><th colSpan={shifts.length}>평일</th><th colSpan={shifts.length}>주말·공휴일</th></tr><tr>{[false, true].flatMap(rest => shifts.map(s => <th key={`${s.shiftTypeId}:${rest}`}><ShiftChip code={s.code} /></th>))}</tr></thead><tbody>{groups.map(t => <tr key={t.id}><th scope="row">{t.name}</th>{[false, true].flatMap(rest => shifts.map(s => <td key={`${s.shiftTypeId}:${rest}`}>{count(t.id, s.shiftTypeId, rest)}</td>))}</tr>)}</tbody></table></div><p className="notice">적용하면 작업 중인 새 목록과 필요 자격 입력을 다시 작성해요. 아직 서버에는 저장하지 않아요. 날짜별 예외와 필요한 자격을 확인한 뒤 전체 교체를 저장해 주세요.</p>{error && <p role="alert" className="error">{error}</p>}{!calendar && <button type="button" className="link" onClick={() => setAttempt(n => n + 1)}>휴일 달력 다시 조회</button>}<button type="button" disabled={!calendar || !shifts.length} onClick={apply}>새 목록을 기본값으로 채우기</button></section><aside><h3>날짜별 예외</h3><p className="notice">날짜를 선택해 그날의 인원·자격을 고쳐요.</p><div className="demand-template-calendar">{['일', '월', '화', '수', '목', '금', '토'].map(day => <span key={day}>{day}</span>)}{monthDates(month).map((date, i) => date ? <button key={date} type="button" className="secondary" onClick={() => onDate(date)}><span>{Number(date.slice(-2))}</span><small>{rows.filter(r => r.date === date).reduce((n, r) => n + r.requiredCount, 0)}명</small></button> : <span key={`blank-${i}`} />)}</div></aside></div>
}
