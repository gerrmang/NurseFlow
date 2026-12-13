import type { HolidayDay, Requirement, ShiftType } from './draftApi'

export type Kind = 'DAY' | 'EVENING' | 'NIGHT'
export type DayType = 'WEEKDAY' | 'OFFDAY'
export const KINDS: readonly Kind[] = ['DAY', 'EVENING', 'NIGHT']
export const DAY_TYPES: readonly DayType[] = ['WEEKDAY', 'OFFDAY']
export const dayTypeLabel: Record<DayType, string> = { WEEKDAY: '평일', OFFDAY: '주말·공휴일' }

/** Required nurses per day type and shift kind for one team (teamId null: a ward without teams). */
export interface TemplateRow { teamId: string | null; counts: Record<DayType, Record<Kind, number>> }

export const emptyCounts = (): Record<DayType, Record<Kind, number>> => ({ WEEKDAY: { DAY: 0, EVENING: 0, NIGHT: 0 }, OFFDAY: { DAY: 0, EVENING: 0, NIGHT: 0 } })

export function datesOf(month: string): string[] {
  const [y, m] = month.split('-').map(Number) as [number, number]
  const last = new Date(Date.UTC(y, m, 0)).getUTCDate()
  return Array.from({ length: last }, (_, i) => `${month}-${String(i + 1).padStart(2, '0')}`)
}

/**
 * Weekend days plus public, substitute and ward rest days. A ward workday entry overrides the rest,
 * as the ward's own entries win over national holidays on the same date.
 */
export function offDays(month: string, ward: readonly HolidayDay[], national: readonly HolidayDay[]): Set<string> {
  const off = new Set<string>()
  for (const date of datesOf(month)) {
    const day = new Date(`${date}T00:00:00Z`).getUTCDay()
    if (day === 0 || day === 6) off.add(date)
  }
  for (const d of national) off.add(d.date)
  for (const d of ward) { if (d.kind === 'WARD_WORKDAY') off.delete(d.date); else off.add(d.date) }
  return off
}

/** The active shift used for each kind: the one coded D/E/N if present, otherwise the earliest. */
export function shiftForKind(shifts: readonly ShiftType[]): Partial<Record<Kind, ShiftType>> {
  const letter: Record<Kind, string> = { DAY: 'D', EVENING: 'E', NIGHT: 'N' }
  const result: Partial<Record<Kind, ShiftType>> = {}
  for (const kind of KINDS) {
    const active = shifts.filter(s => s.active && s.kind === kind).sort((a, b) => a.startTime.localeCompare(b.startTime) || a.code.localeCompare(b.code))
    const pick = active.find(s => s.code === letter[kind]) ?? active[0]
    if (pick) result[kind] = pick
  }
  return result
}

/** The server takes at most this many (date, shift, team) entries in one requirements save. */
export const MAX_REQUIREMENT_ITEMS = 1000
/** The server's limit on the month's total required slots. */
export const MAX_REQUIRED_SLOTS = 10_000

/** Why the expanded demand cannot be saved as one request, or null when it fits the server's limits. */
export function templateOverLimit(items: readonly Requirement[]): string | null {
  if (items.length > MAX_REQUIREMENT_ITEMS) return `날짜·팀·근무 조합이 ${items.length.toLocaleString('ko-KR')}개예요. 한 번에 저장할 수 있는 조합은 ${MAX_REQUIREMENT_ITEMS.toLocaleString('ko-KR')}개까지라, 필요 없는 팀이나 근무는 0으로 비워 주세요.`
  const total = items.reduce((sum, i) => sum + i.requiredCount, 0)
  if (total > MAX_REQUIRED_SLOTS) return `필요 인원이 모두 ${total.toLocaleString('ko-KR')}칸이에요. 한 달에 저장할 수 있는 칸은 ${MAX_REQUIRED_SLOTS.toLocaleString('ko-KR')}칸까지라 인원을 줄여 주세요.`
  return null
}

/** Expands the template into the full month's demand, one entry per date, team and shift with a positive count. */
export function expandTemplate(month: string, rows: readonly TemplateRow[], shifts: Partial<Record<Kind, ShiftType>>, off: ReadonlySet<string>): Requirement[] {
  const items: Requirement[] = []
  for (const date of datesOf(month)) {
    const type: DayType = off.has(date) ? 'OFFDAY' : 'WEEKDAY'
    for (const row of rows) for (const kind of KINDS) {
      const count = row.counts[type][kind], shift = shifts[kind]
      if (count > 0 && shift) items.push({ date, shiftTypeId: shift.shiftTypeId, teamId: row.teamId, requiredCount: count, requiredQualifications: [] })
    }
  }
  return items
}
