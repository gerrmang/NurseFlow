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
