import { useEffect, useMemo, useState } from 'react'
import { Link } from 'react-router'
import type { DraftApi, HolidayDay, ShiftType } from '../draft/draftApi'
import { monthLabel } from '../draft/flow'
import { fromDraft } from '../ui/ReturnToDraft'
import { DAY_TYPES, KINDS, dayTypeLabel, datesOf, emptyCounts, expandTemplate, offDays, shiftForKind, templateOverLimit, type DayType, type Kind, type TemplateRow } from '../draft/requirementTemplate'

const kindLabel: Record<Kind, string> = { DAY: '데이', EVENING: '이브닝', NIGHT: '나이트' }

interface Loaded { shifts: ShiftType[]; ward: HolidayDay[]; national: HolidayDay[]; key: string }

/**
 * Step 1 with an empty draft: the admin fills one small table (team × weekday/weekend × D/E/N)
 * instead of entering every date, and it is expanded into the month's demand on save.
 */
export function RequirementTemplateCard({ api, wardId, month, teams, disabled, onSave, reloadTick = 0 }: {
  reloadTick?: number; api: DraftApi; wardId: string; month: string; teams: Record<string, string>; disabled: boolean; onSave: (items: ReturnType<typeof expandTemplate>) => void
}) {
  const [loaded, setLoaded] = useState<Loaded | null>(null)
  const [failed, setFailed] = useState(false)
  // A retry from this card or the page's refresh loads again; counts already entered stay as they are.
  const [attempt, setAttempt] = useState(0)
  const teamIds = useMemo(() => Object.keys(teams), [teams])
  // Counts by team ('' for a ward without teams); rows follow the current team list.
  const [counts, setCounts] = useState<Record<string, TemplateRow['counts']>>({})
  const rows: TemplateRow[] = (teamIds.length ? teamIds : [null]).map(teamId => ({ teamId, counts: counts[teamId ?? ''] ?? emptyCounts() }))
  // Keyed by draft; loads again on a retry or the page refresh.
  const key = `${month}:${reloadTick}:${attempt}`
  useEffect(() => {
    let live = true
    Promise.all([api.shiftTypes(), api.holidays(month)])
      .then(([shifts, calendar]) => { if (live) { setLoaded({ shifts, ward: calendar.days, national: calendar.publicHolidays, key }); setFailed(false) } })
      .catch(() => { if (live) setFailed(true) })
    return () => { live = false }
  }, [api, month, key])
  // Saving expands the counts with the loaded holidays and shift types; until the latest load succeeds they may be
  // stale (a weekday that became a ward holiday would get weekday counts), so the counts stay but saving waits.
  const current = loaded?.key === key

  const shifts = loaded ? shiftForKind(loaded.shifts) : {}
  const off = loaded ? offDays(month, loaded.ward, loaded.national) : new Set<string>()
  const days = datesOf(month)
  const items = loaded ? expandTemplate(month, rows, shifts, off) : []
  const total = items.reduce((sum, i) => sum + i.requiredCount, 0)
  // The server refuses a save over its size limits, so say why before the admin presses save.
  const overLimit = templateOverLimit(items)
  const missingKinds = KINDS.filter(k => !shifts[k])
  const settings = `/wards/${encodeURIComponent(wardId)}/schedule-settings`
  const set = (row: TemplateRow, type: DayType, kind: Kind, value: number) => setCounts(prev => ({ ...prev, [row.teamId ?? '']: { ...row.counts, [type]: { ...row.counts[type], [kind]: value } } }))
  const copyWeekday = () => setCounts(Object.fromEntries(rows.map(r => [r.teamId ?? '', { ...r.counts, OFFDAY: { ...r.counts.WEEKDAY } }])))

  return <section className="card draft-step-card" aria-label="필요 인원">
    <h2>근무마다 몇 명이 필요한지 정해 주세요</h2>
    <p className="draft-lead">평일과 주말·공휴일 기준만 정하면 {monthLabel(month)} 한 달({days.length}일) 모두에 적용돼요. 특정 날짜는 근무 설정에서 따로 고칠 수 있어요.</p>
    {failed && <div role="alert" className="error"><p>근무 유형과 휴일 달력을 불러오지 못했어요. 입력한 숫자는 그대로 두고 다시 불러올게요.</p><button type="button" className="secondary" onClick={() => setAttempt(a => a + 1)}>다시 불러오기</button></div>}
    {!current && !failed && <p role="status">근무 유형과 휴일 달력을 {loaded ? '다시 ' : ''}불러오고 있어요…</p>}
    {loaded && missingKinds.length === KINDS.length && <p role="alert" className="error">사용 중인 데이·이브닝·나이트 근무 유형이 없어요. <Link to={settings} state={fromDraft(month)}>근무 유형 설정하기</Link></p>}
    {loaded && missingKinds.length > 0 && missingKinds.length < KINDS.length && <p className="notice">{missingKinds.map(k => kindLabel[k]).join('·')} 근무 유형이 없어 해당 칸은 비워 둬요. <Link to={settings} state={fromDraft(month)}>근무 유형 설정하기</Link></p>}
    {loaded && <>
      <div className="draft-template-scroll">
        <table className="draft-template">
          <caption className="sr-only">필요 인원 기준표</caption>
          <thead><tr><th scope="col">{teamIds.length ? '팀' : '구분'}</th><th scope="col">날짜</th>{KINDS.map(k => <th scope="col" key={k}>{kindLabel[k]}{shifts[k] && <span className="draft-template-time">{shifts[k]!.code} {shifts[k]!.startTime}~{shifts[k]!.endTime}</span>}</th>)}</tr></thead>
          <tbody>{rows.flatMap(row => DAY_TYPES.map((type, i) => {
            const team = row.teamId ? teams[row.teamId] ?? '삭제된 팀' : '병동 전체'
            return <tr key={`${row.teamId ?? 'all'}-${type}`}>
              {i === 0 && <th scope="row" rowSpan={DAY_TYPES.length}>{team}</th>}
              <td>{dayTypeLabel[type]} <span className="draft-template-days">{days.filter(d => (type === 'OFFDAY') === off.has(d)).length}일</span></td>
              {KINDS.map(kind => <td key={kind}>
                <input type="number" inputMode="numeric" min={0} max={100} className="draft-count" aria-label={`${team} ${dayTypeLabel[type]} ${kindLabel[kind]} 필요 인원`}
                  value={row.counts[type][kind]} disabled={disabled || !shifts[kind]}
                  onChange={e => set(row, type, kind, Math.max(0, Math.min(100, Math.floor(Number(e.target.value) || 0))))} />
              </td>)}
            </tr>
          }))}</tbody>
        </table>
      </div>
      <button type="button" className="link" disabled={disabled} onClick={copyWeekday}>주말·공휴일도 평일과 같게</button>
      <div className="draft-primary-row">
        {!current && <p className="notice">최신 근무 유형과 휴일 달력을 불러온 뒤에 저장할 수 있어요.</p>}
        <p role="status" aria-label="필요 인원 합계">{total > 0 ? `이 달 필요 인원은 모두 ${total}칸이에요.` : '아직 필요 인원이 없어요.'}</p>
        {overLimit && <p role="alert" className="error">{overLimit}</p>}
        <button type="button" disabled={disabled || total === 0 || !current || overLimit !== null} onClick={() => onSave(items)}>필요 인원 저장</button>
      </div>
    </>}
  </section>
}
