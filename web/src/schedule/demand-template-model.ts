import type { Requirement } from '../api/scheduleSettingsApi'
import type { HolidayCalendar } from '../api/holidaySettingsApi'
import { monthDates } from '../roster/calendar'

export interface DemandPreset { teamId: string | null; shiftTypeId: string; weekday: number; restday: number; requiredQualifications: string[] }
export function buildDemandTemplate(month: string, calendar: HolidayCalendar, presets: DemandPreset[]): Requirement[] {
  if (calendar.month !== month || presets.some(p => ![p.weekday, p.restday].every(n => Number.isSafeInteger(n) && n >= 0 && n <= 100))) throw new Error('월·필요 인원을 확인해 주세요.')
  const overrides = new Map(calendar.days.map(day => [day.date, day.kind]))
  const publicDays = new Set(calendar.publicHolidays.map(day => day.date))
  const rows = monthDates(month).filter(date => date !== null).flatMap(date => {
    const kind = overrides.get(date)
    const rest = kind ? kind !== 'WARD_WORKDAY' : publicDays.has(date) || [0, 6].includes(new Date(`${date}T12:00:00Z`).getUTCDay())
    return presets.map(p => ({ date, teamId: p.teamId, shiftTypeId: p.shiftTypeId, requiredCount: rest ? p.restday : p.weekday, requiredQualifications: [...p.requiredQualifications] }))
  })
  if (rows.reduce((total, row) => total + row.requiredCount, 0) > 10000) throw new Error('총 필요 인원은 10,000명 이하여야 해요.')
  if (rows.length > 1000) throw new Error('수요 항목은 1,000개 이하여야 해요. 팀·근무 범위를 줄여 직접 입력해 주세요.')
  return rows
}
