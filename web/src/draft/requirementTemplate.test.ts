import type { ShiftType } from './draftApi'
import { emptyCounts, expandTemplate, offDays, shiftForKind, templateOverLimit } from './requirementTemplate'
import { currentStep, problemSlots, slotForViolation } from './flow'

const shift = (id: string, code: string, kind: ShiftType['kind'], start: string, active = true): ShiftType => ({
  shiftTypeId: id, code, displayName: code, kind, startTime: start, endTime: start, spansMidnight: false, breakMinutes: 0, recognizedMinutes: 480, targetCreditMinutes: 480, durationMinutes: 480, active,
})

it('treats weekends, public and ward rest days as off days, and a ward workday as a weekday', () => {
  // 2027-01: the 1st is a Friday, the 2nd a Saturday.
  const off = offDays('2027-01', [{ date: '2027-01-02', kind: 'WARD_WORKDAY' }, { date: '2027-01-05', kind: 'WARD_REST_DAY' }], [{ date: '2027-01-01', kind: 'PUBLIC_HOLIDAY' }])
  expect(off.has('2027-01-01')).toBe(true)
  expect(off.has('2027-01-02')).toBe(false)
  expect(off.has('2027-01-03')).toBe(true)
  expect(off.has('2027-01-05')).toBe(true)
  expect(off.has('2027-01-04')).toBe(false)
})

it('prefers the D/E/N codes and skips inactive shifts', () => {
  const picked = shiftForKind([shift('a', 'D1', 'DAY', '06:00'), shift('b', 'D', 'DAY', '07:00'), shift('c', 'E', 'EVENING', '15:00', false), shift('d', 'E2', 'EVENING', '15:30')])
  expect(picked.DAY?.shiftTypeId).toBe('b')
  expect(picked.EVENING?.shiftTypeId).toBe('d')
  expect(picked.NIGHT).toBeUndefined()
})

it('expands one row into every date with the matching day type and leaves zeros out', () => {
  const counts = emptyCounts(); counts.WEEKDAY.DAY = 3; counts.OFFDAY.DAY = 2
  const items = expandTemplate('2027-02', [{ teamId: 't-a', counts }], { DAY: shift('d', 'D', 'DAY', '07:00') }, new Set(['2027-02-06']))
  expect(items).toHaveLength(28)
  expect(items.find(i => i.date === '2027-02-06')!.requiredCount).toBe(2)
  expect(items.find(i => i.date === '2027-02-08')!.requiredCount).toBe(3)
  expect(items.every(i => i.teamId === 't-a' && i.requiredQualifications.length === 0)).toBe(true)
})

it('derives the step from the roster and orders senior gaps first on each date', () => {
  const slot = (assigned: boolean) => ({ assignment: assigned ? {} : null })
  expect(currentStep({ roster: null, running: false, confirming: false, published: false })).toBe(1)
  expect(currentStep({ roster: { slots: [slot(false)] } as never, running: false, confirming: false, published: false })).toBe(2)
  expect(currentStep({ roster: { slots: [slot(true)] } as never, running: true, confirming: false, published: false })).toBe(2)
  expect(currentStep({ roster: { slots: [slot(true)] } as never, running: false, confirming: true, published: false })).toBe(4)
  expect(currentStep({ roster: null, running: false, confirming: false, published: true })).toBe(5)
  const item = (slotId: string, date: string) => ({ slotId, date, shiftTypeId: 't', shiftCode: 'D', teamId: null, reason: 'UNFILLED_SLOT' as const, message: '' })
  const check = { blockingViolations: [] as unknown[], generalUnfilled: { count: 2, items: [item('g1', '2027-01-02'), item('g2', '2027-01-01')] }, seniorUnfilled: { count: 1, items: [item('s1', '2027-01-02')] } }
  expect(problemSlots(check as never).map(p => p.slotId)).toEqual(['g2', 's1', 'g1'])
  // Only the slot the server names breaks the rule; another placed slot on the same date is not marked.
  const placed = { slotId: 'p1', date: '2027-01-03', shiftCode: 'N', teamId: 't-a', assignment: { nurseId: 'n', displayName: '가상 간호사', locked: false } }
  const sibling = { ...placed, slotId: 'p2', shiftCode: 'D', assignment: { nurseId: 'm', displayName: '가상 둘', locked: false } }
  const violation = { code: 'REST_DAY_CONFLICT', severity: 'HARD', message: '연차와 겹쳐요.', affectedDate: '2027-01-03' }
  const withRule = { ...check, blockingViolations: [violation] }
  const affected = [{ slotId: 'p1', date: '2027-01-03', shiftTypeId: 't', shiftCode: 'N', nurseId: 'n', displayName: '가상 간호사', violations: [violation] }]
  const list = problemSlots(withRule as never, affected as never, [placed, sibling] as never)
  expect(list.map(p => `${p.kind}:${p.slotId}`)).toEqual(['rule:p1', 'general:g2', 'senior:s1', 'general:g1'])
  expect(list[0]).toMatchObject({ teamId: 't-a', nurse: '가상 간호사', message: '연차와 겹쳐요.' })
  expect(problemSlots(withRule as never, null, [placed, sibling] as never).some(p => p.kind === 'rule')).toBe(false)
  expect(slotForViolation(affected as never, violation as never)).toBe('p1')
  expect(slotForViolation(affected as never, { ...violation, code: 'OTHER' } as never)).toBeNull()
  expect(slotForViolation(null, violation as never)).toBeNull()
})

it('reports a demand over the server limits on entries and total slots', () => {
  const item = (n: number, count = 1) => ({ date: `2027-01-${String(n % 28 + 1).padStart(2, '0')}`, shiftTypeId: `s-${n}`, teamId: null, requiredCount: count, requiredQualifications: [] })
  expect(templateOverLimit(Array.from({ length: 1000 }, (_, n) => item(n)))).toBeNull()
  expect(templateOverLimit(Array.from({ length: 1001 }, (_, n) => item(n)))).toContain('1,001개')
  expect(templateOverLimit(Array.from({ length: 101 }, (_, n) => item(n, 100)))).toContain('10,100칸')
})
