import { localTime } from '../schedule/timeZone'

/** Half-open instants mapped to ward-local dates, including Java Instant nanoseconds. */
export function absenceDays(absence: { startsAt: string; endsAt: string }, zone: string, dates: string[]): string[] {
  const first = localTime(absence.startsAt, zone).slice(0, 10)
  const fraction = /\.(\d+)(?:Z|[+-]\d{2}:\d{2})$/.exec(absence.endsAt)?.[1] ?? ''
  const subMillisecond = Number(fraction.padEnd(9, '0')) % 1_000_000 > 0
  const finalInstant = new Date(Date.parse(absence.endsAt) - (subMillisecond ? 0 : 1)).toISOString()
  const last = localTime(finalInstant, zone).slice(0, 10)
  return dates.filter(date => date >= first && date <= last)
}
