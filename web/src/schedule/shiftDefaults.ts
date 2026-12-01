import type { Shift, ShiftInput } from '../api/scheduleSettingsApi'

type Kind = ShiftInput['kind']

/** Common ward D/E/N hours. Admins can edit every value after creating them. */
export const DEFAULT_SHIFTS: readonly ShiftInput[] = [
  { code: 'D', displayName: '데이', kind: 'DAY', startTime: '07:00', endTime: '15:00', spansMidnight: false, breakMinutes: 0 },
  { code: 'E', displayName: '이브닝', kind: 'EVENING', startTime: '15:00', endTime: '23:00', spansMidnight: false, breakMinutes: 0 },
  { code: 'N', displayName: '나이트', kind: 'NIGHT', startTime: '23:00', endTime: '07:00', spansMidnight: true, breakMinutes: 0 },
]

export const defaultFor = (kind: Kind) => DEFAULT_SHIFTS.find(shift => shift.kind === kind)!

/**
 * Defaults that can be created without touching existing data: the ward has no active shift of that kind
 * and no shift (active or not) already uses the default code.
 */
export function missingDefaults(shifts: readonly Shift[]): { create: ShiftInput[]; reactivate: Shift[] } {
  const create: ShiftInput[] = [], reactivate: Shift[] = []
  for (const shift of DEFAULT_SHIFTS) {
    if (shifts.some(s => s.active && s.kind === shift.kind)) continue
    const sameCode = shifts.find(s => s.code === shift.code)
    if (sameCode) { if (!sameCode.active) reactivate.push(sameCode) } else create.push(shift)
  }
  return { create, reactivate }
}

const minutes = (time: string) => Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5))

/** An end at or before the start ends on the next day. */
export const spansMidnight = (start: string, end: string) => minutes(end) <= minutes(start)

export function durationMinutes(start: string, end: string) {
  const diff = minutes(end) - minutes(start)
  return diff > 0 ? diff : diff + 1440
}

/** Hours credited per shift when the admin does not set them: worked time minus the break. */
export const autoRecognized = (start: string, end: string, breakMinutes: number) => durationMinutes(start, end) - breakMinutes

export function hoursLabel(total: number) {
  const h = Math.floor(total / 60), m = total % 60
  return m === 0 ? `${h}시간` : h === 0 ? `${m}분` : `${h}시간 ${m}분`
}
