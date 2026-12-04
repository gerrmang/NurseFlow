import { useMemo, useRef, useState, type KeyboardEvent } from 'react'
import type { Slot } from './draftApi'
import { homeTeam } from './DraftRosterStore'
import { datesOf } from './requirementTemplate'
import { dayLabel } from './flow'
import { ShiftChip } from '../ui/ShiftChip'

export interface GridNurse { nurseId: string; displayName: string; eligible: boolean }
export interface GridAbsence { nurseId: string; kind: 'APPROVED_LEAVE' | 'APPROVED_HALF_DAY'; startsAt: string; endsAt: string }
export interface Cell { nurseId: string; date: string }
export interface GridRest { nurseId: string; date: string; kind: 'OF' | 'SOF' }

const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토']
const KIND_ORDER: Record<Slot['shiftKind'], number> = { DAY: 0, EVENING: 1, NIGHT: 2, OTHER: 3 }
const weekday = (date: string) => new Date(`${date}T00:00:00Z`).getUTCDay()

/** The shift codes of the month in D, E, N, other order; each code's key is its first letter (D, E, N…). */
export function shiftCodes(slots: readonly Slot[]): string[] {
  const kinds = new Map<string, number>()
  for (const s of slots) kinds.set(s.shiftCode, Math.min(kinds.get(s.shiftCode) ?? 9, KIND_ORDER[s.shiftKind]))
  return [...kinds.entries()].sort((a, b) => a[1] - b[1] || a[0].localeCompare(b[0])).map(([code]) => code)
}

/** Which code a key press means: O, Delete and Backspace clear the shift; a letter means the code that starts with it. */
export function codeForKey(event: { code: string; key: string }, codes: readonly string[]): string | null | undefined {
  if (event.code === 'KeyO' || event.key === 'Delete' || event.key === 'Backspace') return null
  const letter = /^Key([A-Z])$/.exec(event.code)?.[1]
  if (!letter) return undefined
  return codes.find(c => c.toUpperCase().startsWith(letter))
}

/** The dates, in the roster's zone, that an approved absence touches. */
function absenceDates(absence: GridAbsence, timeZone: string): string[] {
  const fmt = new Intl.DateTimeFormat('en-CA', { timeZone, year: 'numeric', month: '2-digit', day: '2-digit' })
  const day = (ms: number) => fmt.format(new Date(ms))
  const start = Date.parse(absence.startsAt), end = Date.parse(absence.endsAt) - 1
  if (!(end >= start)) return []
  const out = new Set<string>()
  for (let t = start; t <= end; t += 6 * 3_600_000) out.add(day(t))
  out.add(day(end))
  return [...out]
}

/**
 * The month as a nurse × date grid, the admin's editing surface (desktop web). A cell is picked with the mouse or the
 * arrow keys and changed with D/E/N (the shift code's first letter), O for a stated OFF or Delete for unassigned; the page sends each change to the
 * server, which decides whether it is allowed. Coverage rows on top count placed / required per shift and date.
 * `base` is the published roster: cells that differ from it are marked, so the admin sees what re-confirming changes.
 */
export function RosterGrid({ slots, base, nurses, teams, nurseTeams = {}, absences, restDays = [], timeZone, month, editable, busy, onSetCell, onSetOff, onFillOff, onOpenSlot, editHint }: {
  slots: readonly Slot[]
  base: readonly Slot[] | null
  nurses: readonly GridNurse[]
  teams: Record<string, string>
  /** nurseId → own team from the staff list; falls back to the team they work for this month. */
  nurseTeams?: Record<string, string | null>
  absences: readonly GridAbsence[]
  /** Explicit OF/SOF days. OFF shows only where stated; a cell with neither a shift nor one of these is unassigned. */
  restDays?: readonly GridRest[]
  timeZone: string
  month: string
  editable: boolean
  busy: boolean
  onSetCell: (cell: Cell, code: string | null) => void
  /** States OFF for the cell; without it the grid offers no OFF pick. */
  onSetOff?: (cell: Cell) => void
  /** Puts OF on every day of an active nurse that has no shift, rest day or annual leave (the server decides). */
  onFillOff?: () => void
  onOpenSlot: (slotId: string) => void
  editHint?: string
}) {
  const dates = useMemo(() => datesOf(month), [month])
  const codes = useMemo(() => shiftCodes(slots), [slots])
  const [team, setTeam] = useState<string>('all')
  const [query, setQuery] = useState('')
  const [onlyShort, setOnlyShort] = useState(false)
  const [selected, setSelected] = useState<Cell | null>(null)
  const table = useRef<HTMLDivElement>(null)

  const byCell = useMemo(() => {
    const map = new Map<string, Slot>()
    for (const s of slots) if (s.assignment) map.set(`${s.assignment.nurseId}|${s.date}`, s)
    return map
  }, [slots])
  const baseCell = useMemo(() => {
    if (!base) return null
    const map = new Map<string, string>()
    for (const s of base) if (s.assignment) map.set(`${s.assignment.nurseId}|${s.date}`, s.shiftCode)
    return map
  }, [base])
  const rests = useMemo(() => new Map(restDays.map(d => [`${d.nurseId}|${d.date}`, d.kind])), [restDays])
  const leave = useMemo(() => {
    const map = new Map<string, GridAbsence['kind']>()
    for (const a of absences) for (const d of absenceDates(a, timeZone)) if (map.get(`${a.nurseId}|${d}`) !== 'APPROVED_LEAVE') map.set(`${a.nurseId}|${d}`, a.kind)
    return map
  }, [absences, timeZone])
  const coverage = useMemo(() => {
    const map = new Map<string, { required: number; assigned: number; open: Slot[] }>()
    for (const s of slots) {
      const key = `${s.shiftCode}|${s.date}`
      const c = map.get(key) ?? { required: 0, assigned: 0, open: [] }
      c.required++
      if (s.assignment) c.assigned++; else c.open.push(s)
      map.set(key, c)
    }
    return map
  }, [slots])
  const shortDates = useMemo(() => new Set(dates.filter(d => codes.some(c => { const v = coverage.get(`${c}|${d}`); return !!v && v.assigned < v.required }))), [dates, codes, coverage])
  const shortCount = useMemo(() => [...coverage.values()].reduce((n, c) => n + c.required - c.assigned, 0), [coverage])
  const nurseTeam = useMemo(() => new Map(nurses.map(n => [n.nurseId, n.nurseId in nurseTeams ? nurseTeams[n.nurseId]! : homeTeam(slots, n.nurseId) ?? (base ? homeTeam(base, n.nurseId) : null)])), [nurses, slots, base, nurseTeams])
  const teamIds = useMemo(() => [...new Set([...nurseTeam.values()].filter((t): t is string => !!t))].sort((a, b) => (teams[a] ?? '').localeCompare(teams[b] ?? '', 'ko')), [nurseTeam, teams])

  const rows = nurses.filter(n => (n.eligible || slots.some(s => s.assignment?.nurseId === n.nurseId))
    && (team === 'all' || nurseTeam.get(n.nurseId) === team)
    && (!query.trim() || n.displayName.includes(query.trim())))
  const shown = onlyShort ? dates.filter(d => shortDates.has(d)) : dates
  // Undecided nurse-days, e.g. in a roster made before OFF was stated: offered to be filled with OF in one go.
  const blank = useMemo(() => nurses.filter(n => n.eligible).reduce((sum, n) => sum + dates.filter(d => {
    const key = `${n.nurseId}|${d}`
    return !byCell.has(key) && !rests.has(key) && leave.get(key) !== 'APPROVED_LEAVE'
  }).length, 0), [nurses, dates, byCell, rests, leave])
  const changed = baseCell ? rows.reduce((n, r) => n + dates.filter(d => (byCell.get(`${r.nurseId}|${d}`)?.shiftCode ?? null) !== (baseCell.get(`${r.nurseId}|${d}`) ?? null)).length, 0) : 0
  const selectedNurse = selected ? nurses.find(n => n.nurseId === selected.nurseId) : null
  const selectedCode = selected ? byCell.get(`${selected.nurseId}|${selected.date}`)?.shiftCode ?? null : null
  const selectedRest = selected && !selectedCode ? rests.get(`${selected.nurseId}|${selected.date}`) ?? null : null

  const focusCell = (cell: Cell) => {
    setSelected(cell)
    requestAnimationFrame(() => table.current?.querySelector<HTMLButtonElement>(`button[data-cell="${cell.nurseId}|${cell.date}"]`)?.focus())
  }
  const onKey = (event: KeyboardEvent<HTMLButtonElement>, cell: Cell) => {
    const moves: Record<string, [number, number]> = { ArrowLeft: [0, -1], ArrowRight: [0, 1], ArrowUp: [-1, 0], ArrowDown: [1, 0] }
    const move = moves[event.key]
    if (move) {
      event.preventDefault()
      const r = rows.findIndex(n => n.nurseId === cell.nurseId) + move[0], c = shown.indexOf(cell.date) + move[1]
      if (rows[r] && shown[c]) focusCell({ nurseId: rows[r]!.nurseId, date: shown[c]! })
      return
    }
    if (event.metaKey || event.ctrlKey || event.altKey) return
    if (event.code === 'KeyO' && onSetOff) {
      event.preventDefault()
      if (editable && !busy) onSetOff(cell)
      return
    }
    const code = codeForKey(event, codes)
    if (code === undefined) return
    event.preventDefault()
    if (editable && !busy) onSetCell(cell, code)
  }
  const dayClass = (d: string) => weekday(d) === 0 ? ' grid-sun' : weekday(d) === 6 ? ' grid-sat' : ''

  return <section className="card roster-grid" aria-label="근무표 편집">
    <div className="roster-grid-toolbar">
      <label className="roster-grid-search"><span className="sr-only">간호사 검색</span><input type="search" placeholder="간호사 검색" value={query} onChange={e => setQuery(e.target.value)} /></label>
      <div className="roster-grid-chips" role="group" aria-label="팀 보기">
        <button type="button" className="grid-chip" aria-pressed={team === 'all'} onClick={() => setTeam('all')}>팀 전체</button>
        {teamIds.map(t => <button key={t} type="button" className="grid-chip" aria-pressed={team === t} onClick={() => setTeam(t)}>{teams[t] ?? '팀'}</button>)}
        {shortCount > 0 && <button type="button" className="grid-chip grid-chip-warn" aria-pressed={onlyShort} onClick={() => setOnlyShort(v => !v)}><span aria-hidden="true">⚠ </span>미충원 {shortCount}칸만 보기</button>}
        {onFillOff && blank > 0 && <button type="button" className="grid-chip" disabled={!editable || busy} title="근무도 오프도 휴가도 없는 칸에 OF를 넣어요. 이미 정한 근무와 오프는 그대로예요." onClick={onFillOff}>빈 칸 {blank}개 OF로 채우기</button>}
      </div>
      <p className="roster-grid-legend" aria-hidden="true">{codes.map(c => <span key={c}><ShiftChip code={c} /></span>)}<span><ShiftChip code="OF" /> 오프</span><span><ShiftChip code="VY" /> 휴가</span><span><Unassigned /> 미배정</span>{baseCell && <span><i className="grid-changed-dot" /> 공개본과 다름</span>}</p>
    </div>
    {selected && selectedNurse && <div className="roster-grid-picker" role="group" aria-label="선택한 칸 바꾸기">
      <strong>{selectedNurse.displayName} · {Number(selected.date.slice(5, 7))}월 {Number(selected.date.slice(8, 10))}일({WEEKDAYS[weekday(selected.date)]})</strong>
      {codes.map(code => <button key={code} type="button" className={`grid-pick${selectedCode === code ? ' grid-pick-current' : ''}`} disabled={!editable || busy || selectedCode === code}
        onClick={() => onSetCell(selected, code)} aria-label={`${code}(으)로 바꾸기`}><ShiftChip code={code} /></button>)}
      {onSetOff && <button type="button" className={`grid-pick${selectedRest === 'OF' ? ' grid-pick-current' : ''}`} disabled={!editable || busy || selectedRest === 'OF'}
        onClick={() => onSetOff(selected)} aria-label="OFF로 바꾸기"><ShiftChip code="OF" /></button>}
      <button type="button" className={`grid-pick${!selectedCode && !selectedRest ? ' grid-pick-current' : ''}`} disabled={!editable || busy || (!selectedCode && !selectedRest)}
        onClick={() => onSetCell(selected, null)} aria-label="미배정으로 바꾸기"><Unassigned /></button>
      {baseCell && (baseCell.get(`${selected.nurseId}|${selected.date}`) ?? null) !== selectedCode && <span className="grid-was">공개본: {baseCell.get(`${selected.nurseId}|${selected.date}`) ?? '근무 없음'}</span>}
      <button type="button" className="link" onClick={() => setSelected(null)}>선택 해제</button>
    </div>}
    <div className="roster-grid-scroll" ref={table} tabIndex={-1}>
      <table>
        <caption className="sr-only">간호사별 월간 근무표. 칸을 고른 뒤 {codes.join('·')} 키로 근무, O 키로 오프, Delete 키로 미배정으로 바꿔요.</caption>
        <thead><tr><th scope="col" className="grid-name">간호사</th>{shown.map(d => <th key={d} scope="col" className={`grid-date${dayClass(d)}`}><span>{Number(d.slice(8, 10))}</span><small>{WEEKDAYS[weekday(d)]}</small></th>)}</tr></thead>
        <tbody>
          {codes.map(code => <tr key={`cov-${code}`} className="grid-coverage">
            <th scope="row" className="grid-name"><ShiftChip code={code} /> 충원</th>
            {shown.map(d => {
              const c = coverage.get(`${code}|${d}`)
              if (!c) return <td key={d} />
              const short = c.assigned < c.required
              return <td key={d} className={short ? 'grid-short' : ''}>{short
                ? <button type="button" className="link" disabled={busy} onClick={() => onOpenSlot(c.open[0]!.slotId)} aria-label={`${dayLabel(d)} 인원 ${code} ${c.assigned}/${c.required}`} title="빈 칸에 배치할 간호사 보기">!{c.assigned}</button>
                : <span aria-label={`${dayLabel(d)} 인원 ${code} ${c.assigned}/${c.required}`}>{c.assigned}</span>}</td>
            })}
          </tr>)}
          {rows.map(n => <tr key={n.nurseId}>
            <th scope="row" className="grid-name">{n.displayName}{nurseTeam.get(n.nurseId) && <small> {teams[nurseTeam.get(n.nurseId)!] ?? ''}</small>}</th>
            {shown.map(d => {
              const key = `${n.nurseId}|${d}`
              const slot = byCell.get(key)
              const code = slot?.shiftCode ?? null
              const absent = leave.get(key)
              const rest = code ? null : rests.get(key) ?? null
              const label = code ?? (absent === 'APPROVED_LEAVE' ? 'VY' : rest)
              const diff = !!baseCell && (baseCell.get(key) ?? null) !== code
              const isSelected = selected?.nurseId === n.nurseId && selected.date === d
              return <td key={d} className={`${diff ? 'grid-diff' : ''}${isSelected ? ' grid-selected' : ''}`}>
                <button type="button" data-cell={key} className="grid-cell" aria-pressed={isSelected}
                  aria-label={`${n.displayName} ${dayLabel(d)} ${code ?? (absent === 'APPROVED_LEAVE' ? '휴가' : rest ? `${rest} 오프` : '미배정')}${absent === 'APPROVED_HALF_DAY' ? ' 반차' : ''}${slot?.assignment?.locked ? ' 고정' : ''}${diff ? ' 공개본과 다름' : ''}`}
                  onClick={() => setSelected(isSelected ? null : { nurseId: n.nurseId, date: d })} onKeyDown={e => onKey(e, { nurseId: n.nurseId, date: d })}>
                  {label ? <ShiftChip code={label} /> : <Unassigned />}{absent === 'APPROVED_HALF_DAY' && <i className="grid-half" aria-hidden="true">반</i>}{diff && <i className="grid-changed-dot" aria-hidden="true" />}
                </button>
              </td>
            })}
          </tr>)}
        </tbody>
      </table>
    </div>
    <p className="roster-grid-foot"><span>{rows.length}명 표시{baseCell ? ` · 공개본과 다른 칸 ${changed}개` : ''}</span><span>{editHint ?? `칸을 고른 뒤 ${codes.join('·')} 키로 근무, O 키로 오프, Delete 키로 미배정으로 바꿔요`}</span></p>
  </section>
}

/** A nurse-day with neither a shift nor a stated OFF: undecided, not the same as OFF. */
function Unassigned() {
  return <span className="shift-chip shift-unassigned" aria-hidden="true">–</span>
}
