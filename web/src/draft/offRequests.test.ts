import { describe, expect, it } from 'vitest'
import type { OffRequest } from '../api/offRequestApi'
import { awaitingException, dayTotals, pendingOffRequests, unmetOffRequests } from './offRequests'

const req = (requestId: string, nurseId: string, date: string, status: string) => ({ requestId, nurseId, date, status, source: 'NURSE', submittedAt: '2027-01-01T00:00:00Z', afterDeadline: false, decidedAt: null }) as never
const slot = (slotId: string, date: string, code: string, kind: string, nurseId: string | null) =>
  ({ slotId, date, shiftCode: code, shiftKind: kind, assignment: nurseId ? { nurseId, displayName: nurseId, locked: false } : null }) as never

describe('preferred days off against the draft', () => {
  it('lists undecided requests by date', () => {
    const list = pendingOffRequests([req('b', 'n-2', '2027-01-05', 'SUBMITTED'), req('a', 'n-1', '2027-01-03', 'SUBMITTED'), req('c', 'n-1', '2027-01-04', 'CONFIRMED')])
    expect(list.map(r => (r as { requestId: string }).requestId)).toEqual(['a', 'b'])
  })
  it('finds requests the draft places the nurse against, confirmed first, ignoring decided-away ones', () => {
    const slots = [slot('s1', '2027-01-03', 'D', 'DAY', 'n-1'), slot('s2', '2027-01-04', 'N', 'NIGHT', 'n-2'), slot('s3', '2027-01-05', 'E', 'EVENING', null)]
    const unmet = unmetOffRequests([
      req('kept', 'n-1', '2027-01-02', 'SUBMITTED'), req('broken', 'n-1', '2027-01-03', 'SUBMITTED'),
      req('hard', 'n-2', '2027-01-04', 'CONFIRMED'), req('rejected', 'n-1', '2027-01-03', 'REJECTED'), req('empty', 'n-3', '2027-01-05', 'SUBMITTED'),
    ], slots)
    expect(unmet.map(u => `${(u.request as { requestId: string }).requestId}:${(u.slot as { slotId: string }).slotId}`)).toEqual(['hard:s2', 'broken:s1'])
  })
  it('counts placed and required per shift code in day, evening, night order', () => {
    const slots = [slot('a', '2027-01-03', 'N', 'NIGHT', 'n-1'), slot('b', '2027-01-03', 'D', 'DAY', 'n-2'), slot('c', '2027-01-03', 'D', 'DAY', null), slot('d', '2027-01-03', 'E', 'EVENING', 'n-3'), slot('e', '2027-01-04', 'D', 'DAY', 'n-1')]
    expect(dayTotals(slots, '2027-01-03')).toEqual([{ code: 'D', assigned: 1, required: 2 }, { code: 'E', assigned: 1, required: 1 }, { code: 'N', assigned: 1, required: 1 }])
    expect(dayTotals(slots, '2027-01-09')).toEqual([])
  })
})

it('leaves a nurse\'s late request out until confirmed, but not an admin\'s late entry', () => {
  const slot = { slotId: 's', date: '2027-01-02', assignment: { nurseId: 'n', displayName: '가상', locked: false } } as never
  const late: OffRequest = { ...(req('a', 'n', '2027-01-02', 'SUBMITTED') as OffRequest), afterDeadline: true }
  expect(unmetOffRequests([late], [slot])).toHaveLength(0)
  expect(unmetOffRequests([{ ...late, source: 'ADMIN' }], [slot])).toHaveLength(1)
  expect(unmetOffRequests([{ ...late, status: 'CONFIRMED' }], [slot])).toHaveLength(1)
  expect(awaitingException(late)).toBe(true)
})
