import { describe, expect, it } from 'vitest'
import { koreanDay, koreanMonth, localDate, nextRefreshMs, nextShift, shiftTime } from './calendar'

describe('shiftTime', () => {
  it.each(['Z', 'UTC', 'GMT', 'UT', '+00:00', 'UTC-00:00'])(
    '%s 고정 시간대로 자정을 넘는 근무를 표시한다', timeZone => {
      expect(shiftTime('2026-11-01T22:00:00Z', '2026-11-02T07:00:00Z', timeZone))
        .toBe('22:00 → 2026-11-02 07:00')
    },
  )

  it.each(['UTC+09:00', 'GMT+09:00', 'UT+09:00', '+09:00', '+9', '+09', '+0900', '+090000', '+09:00:00', 'Asia/Seoul'])(
    '%s 병동의 현지 날짜로 월 경계를 표시한다', timeZone => {
      expect(shiftTime('2026-11-30T13:00:00Z', '2026-11-30T22:00:00Z', timeZone))
        .toBe('22:00 → 2026-12-01 07:00')
    },
  )

  it('음수 오프셋으로 전날에 시작하는 근무를 표시한다', () => {
    expect(shiftTime('2026-01-01T03:00:00Z', '2026-01-01T12:00:00Z', 'UTC-05:30'))
      .toBe('21:30 → 2026-01-01 06:30')
  })

  it('초 단위 오프셋을 날짜 경계에도 적용한다', () => {
    expect(shiftTime('2026-11-01T14:59:00Z', '2026-11-01T14:59:45Z', 'UTC+09:00:30'))
      .toBe('23:59 → 2026-11-02 00:00')
  })

  it('같은 현지 날짜에 끝나는 근무에는 날짜를 붙이지 않는다', () => {
    expect(shiftTime('2026-11-01T22:00:00Z', '2026-11-02T07:00:00Z', 'UTC+09:00'))
      .toBe('07:00 → 16:00')
  })

  it('지역 시간대의 서머타임 전환을 유지한다', () => {
    expect(shiftTime('2026-03-08T06:30:00Z', '2026-03-08T07:30:00Z', 'America/New_York'))
      .toBe('01:30 → 03:30')
  })
})

describe('Korean labels and next shift', () => {
  it('formats months and days without ISO strings', () => {
    expect(koreanMonth('2027-01')).toBe('2027년 1월')
    expect(koreanDay('2027-01-05')).toBe('1월 5일 (화)')
    expect(koreanDay('bad')).toBe('bad')
  })
  it('picks the shift in progress or the next one by its real start and end', () => {
    const day = { id: 'd', start: '2027-01-05T00:00:00Z', end: '2027-01-05T08:00:00Z' }
    const night = { id: 'n', start: '2027-01-05T13:00:00Z', end: '2027-01-05T22:00:00Z' }
    const later = { id: 'l', start: '2027-01-09T00:00:00Z', end: '2027-01-09T08:00:00Z' }
    const items = [later, night, day]
    // A day shift that already ended today is not "next"; the evening shift is.
    expect(nextShift(items, new Date('2027-01-05T09:00:00Z'))).toEqual({ item: night, inProgress: false })
    expect(nextShift(items, new Date('2027-01-05T03:00:00Z'))).toEqual({ item: day, inProgress: true })
    // A night shift crossing midnight stays current until it ends.
    expect(nextShift(items, new Date('2027-01-05T20:00:00Z'))).toEqual({ item: night, inProgress: true })
    expect(nextShift(items, new Date('2027-01-05T22:00:00Z'))).toEqual({ item: later, inProgress: false })
    expect(nextShift(items, new Date('2027-01-10T00:00:00Z'))).toBeNull()
    expect(localDate(new Date(2027, 0, 5))).toBe('2027-01-05')
  })
})

describe('next refresh', () => {
  it('wakes just after the next shift start or end, at most a minute away', () => {
    const night = { start: '2027-01-05T13:00:00Z', end: '2027-01-05T22:00:00Z' }
    expect(nextRefreshMs([night], new Date('2027-01-05T21:59:30Z'))).toBe(30_001)
    expect(nextRefreshMs([night], new Date('2027-01-05T10:00:00Z'))).toBe(60_000)
    expect(nextRefreshMs([], new Date('2027-01-05T10:00:00Z'))).toBe(60_000)
  })
})
