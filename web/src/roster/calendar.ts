export function monthDates(month: string): (string | null)[] {
  // ISO date parsing avoids Date's special handling of numeric years below 100.
  const first = new Date(`${month}-01T00:00:00Z`)
  const count = new Date(first.getTime())
  count.setUTCMonth(count.getUTCMonth() + 1)
  count.setUTCDate(0)
  return [...Array<null>(first.getUTCDay()).fill(null), ...Array.from({ length: count.getUTCDate() }, (_, i) => `${month}-${String(i + 1).padStart(2, '0')}`)]
}

function fixedOffsetSeconds(timeZone: string): number | null {
  if (/^(Z|UTC|GMT|UT)$/.test(timeZone)) return 0
  // Java ZoneId also accepts prefixed offsets and offsets with seconds.
  const offset = /^(?:UTC|GMT|UT)?([+-])(\d{1,2})(?::?(\d{2}))?(?::?(\d{2}))?$/.exec(timeZone)
  if (!offset) return null
  const seconds = Number(offset[2]) * 3600 + Number(offset[3] ?? 0) * 60 + Number(offset[4] ?? 0)
  return offset[1] === '-' ? -seconds : seconds
}

/** Same Java ZoneId offset handling as the public calendar's shift labels. */
export function publicationTime(instant: string, timeZone: string): string {
  const offset = fixedOffsetSeconds(timeZone)
  return new Intl.DateTimeFormat('ko-KR', { timeZone: offset === null ? timeZone : 'UTC', month: 'long', day: 'numeric', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(new Date(Date.parse(instant) + (offset ?? 0) * 1000))
}

export function shiftTime(start: string, end: string, timeZone: string): string {
  const offset = fixedOffsetSeconds(timeZone)
  // Format shifted instants in UTC so this works without Intl offset-zone support.
  if (offset !== null) timeZone = 'UTC'
  const time = new Intl.DateTimeFormat('ko-KR', { timeZone, hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })
  const day = new Intl.DateTimeFormat('en-CA', { timeZone, year: 'numeric', month: '2-digit', day: '2-digit' })
  const adjustment = (offset ?? 0) * 1000
  const a = new Date(Date.parse(start) + adjustment), b = new Date(Date.parse(end) + adjustment)
  const parts = day.formatToParts(b)
  const endDate = ['year', 'month', 'day'].map(type => parts.find(part => part.type === type)!.value).join('-')
  return `${time.format(a)} → ${day.format(a) === day.format(b) ? '' : `${endDate} `}${time.format(b)}`
}

const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토']
/** "2027년 1월" from YYYY-MM; anything else is shown as it came. */
export function koreanMonth(month: string): string {
  const m = /^(\d{4})-(\d{2})$/.exec(month)
  return m ? `${Number(m[1])}년 ${Number(m[2])}월` : month
}
/** "1월 5일 (화)" from YYYY-MM-DD; anything else is shown as it came. */
export function koreanDay(date: string): string {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(date)) return date
  const day = new Date(`${date}T00:00:00Z`)
  return `${day.getUTCMonth() + 1}월 ${day.getUTCDate()}일 (${WEEKDAYS[day.getUTCDay()]})`
}
/** Local calendar date YYYY-MM-DD of [now]. */
export function localDate(now: Date): string {
  return `${now.getFullYear().toString().padStart(4, '0')}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`
}
/**
 * The shift in progress at [now], otherwise the first one that starts after it; null when none is left.
 * Uses the shift's own start and end instants, so a shift that already ended today is never "next".
 */
export function nextShift<T extends { start: string; end: string }>(items: readonly T[], now: Date): { item: T; inProgress: boolean } | null {
  const at = now.getTime()
  const sorted = [...items].sort((a, b) => Date.parse(a.start) - Date.parse(b.start))
  const current = sorted.find(item => Date.parse(item.start) <= at && at < Date.parse(item.end))
  if (current) return { item: current, inProgress: true }
  const upcoming = sorted.find(item => Date.parse(item.start) > at)
  return upcoming ? { item: upcoming, inProgress: false } : null
}

/** Milliseconds until "지금·다음 근무" can change: the next start or end after [now], at most a minute. */
export function nextRefreshMs(items: readonly { start: string; end: string }[], now: Date): number {
  const at = now.getTime()
  const next = items.flatMap(item => [Date.parse(item.start), Date.parse(item.end)]).filter(t => t > at).sort((a, b) => a - b)[0]
  return next === undefined ? 60_000 : Math.min(60_000, next - at + 1)
}

/** The last minute before the deadline instant, in the device's zone: "12월 15일 (화) 23:59". */
export function deadlineText(deadline: string): string {
  const last = new Date(Date.parse(deadline) - 60_000)
  const date = `${last.getFullYear()}-${String(last.getMonth() + 1).padStart(2, '0')}-${String(last.getDate()).padStart(2, '0')}`
  return `${koreanDay(date)} ${String(last.getHours()).padStart(2, '0')}:${String(last.getMinutes()).padStart(2, '0')}`
}
