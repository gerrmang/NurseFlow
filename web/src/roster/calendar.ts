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
/** The first date on or after [today] that has a shift; null when none is left. */
export function nextShiftDate(dates: readonly string[], today: string): string | null {
  return [...dates].filter(date => date >= today).sort()[0] ?? null
}
