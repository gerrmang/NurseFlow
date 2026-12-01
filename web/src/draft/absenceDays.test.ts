import { absenceDays } from './absenceDays'

it('uses ward-local dates and excludes an exact ending midnight', () => {
  expect(absenceDays({ startsAt: '2026-11-30T15:00:00Z', endsAt: '2026-12-02T15:00:00Z' }, 'Asia/Seoul', ['2026-12-01', '2026-12-02', '2026-12-03'])).toEqual(['2026-12-01', '2026-12-02'])
})
it('keeps the final date when an absence ends a nanosecond after midnight', () => {
  expect(absenceDays({ startsAt: '2026-11-30T15:00:00Z', endsAt: '2026-12-01T15:00:00.000000001Z' }, 'Asia/Seoul', ['2026-12-01', '2026-12-02'])).toEqual(['2026-12-01', '2026-12-02'])
})
