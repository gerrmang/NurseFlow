import { buildDemandTemplate } from './demand-template-model'
import { HOLIDAY_CALENDAR } from '../test/holidayFixtures'

it('applies ward work/rest overrides before national holidays and weekends', () => {
  const calendar = { ...HOLIDAY_CALENDAR, days: [{ date: '2026-11-07', kind: 'WARD_WORKDAY' as const }, { date: '2026-11-04', kind: 'WARD_REST_DAY' as const }] }
  const rows = buildDemandTemplate('2026-11', calendar, [{ teamId: 'virtual-team', shiftTypeId: 'virtual-day', weekday: 3, restday: 2, requiredQualifications: ['가상 자격'] }])
  const day = (date: string) => rows.find(row => row.date === date)!
  expect(day('2026-11-03').requiredCount).toBe(2)
  expect(day('2026-11-04').requiredCount).toBe(2)
  expect(day('2026-11-07').requiredCount).toBe(3)
  expect(day('2026-11-08').requiredCount).toBe(2)
  expect(rows).toHaveLength(30)
  expect(day('2026-11-03').requiredQualifications).not.toBe(day('2026-11-04').requiredQualifications)
})
it('rejects a calendar for another month and demand beyond the server total limit', () => {
  const preset = { teamId: 'virtual-team', shiftTypeId: 'virtual-day', weekday: 100, restday: 100, requiredQualifications: [] }
  expect(() => buildDemandTemplate('2026-12', HOLIDAY_CALENDAR, [preset])).toThrow('월')
  expect(() => buildDemandTemplate('2026-11', HOLIDAY_CALENDAR, Array.from({ length: 4 }, (_, i) => ({ ...preset, shiftTypeId: `virtual-${i}` })))).toThrow('10,000')
})
