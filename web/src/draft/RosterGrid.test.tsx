import { fireEvent, render, screen, within } from '@testing-library/react'
import type { Slot } from './draftApi'
import { RosterGrid, codeForKey, shiftCodes } from './RosterGrid'
import { pickOpenSlot } from './DraftRosterStore'

const slot = (id: string, date: string, code: string, kind: Slot['shiftKind'], nurseId: string | null, teamId: string | null = null): Slot => ({
  slotId: id, date, shiftTypeId: `t-${code}`, shiftCode: code, shiftKind: kind, startAt: `${date}T00:00:00Z`, endAt: `${date}T08:00:00Z`, teamId,
  status: nurseId ? 'FILLED' : 'UNFILLED', assignment: nurseId ? { nurseId, displayName: nurseId, locked: false } : null,
})
const SLOTS = [slot('a', '2027-01-01', 'D', 'DAY', 'n-1', 't-a'), slot('b', '2027-01-01', 'E', 'EVENING', null, 't-a'), slot('c', '2027-01-01', 'N', 'NIGHT', null), slot('d', '2027-01-02', 'D', 'DAY', null, 't-a')]
const NURSES = [{ nurseId: 'n-1', displayName: '가상 하나', eligible: true }, { nurseId: 'n-2', displayName: '가상 둘', eligible: true }]

it('orders shift codes D, E, N and reads D/E/N/O keys, also in Hangul input mode', () => {
  expect(shiftCodes(SLOTS)).toEqual(['D', 'E', 'N'])
  expect(codeForKey({ code: 'KeyE', key: 'ㄷ' }, ['D', 'E', 'N'])).toBe('E')
  expect(codeForKey({ code: 'KeyO', key: 'ㅐ' }, ['D', 'E', 'N'])).toBeNull()
  expect(codeForKey({ code: 'Backspace', key: 'Backspace' }, ['D', 'E', 'N'])).toBeNull()
  expect(codeForKey({ code: 'KeyX', key: 'x' }, ['D', 'E', 'N'])).toBeUndefined()
})

it('picks an empty slot of the nurse\'s team first', () => {
  const slots = [slot('x', '2027-01-01', 'E', 'EVENING', null, 't-b'), slot('y', '2027-01-01', 'E', 'EVENING', null, 't-a')]
  expect(pickOpenSlot(slots, '2027-01-01', 'E', 't-a')?.slotId).toBe('y')
  expect(pickOpenSlot(slots, '2027-01-01', 'N', 't-a')).toBeNull()
})

it('changes the selected cell with a key, shows coverage and marks cells that differ from the published roster', () => {
  const onSetCell = vi.fn(), onSetOff = vi.fn(), onOpenSlot = vi.fn()
  const base = [slot('a', '2027-01-01', 'D', 'DAY', 'n-2'), slot('d', '2027-01-02', 'D', 'DAY', null)]
  render(<RosterGrid slots={SLOTS} base={base} nurses={NURSES} teams={{ 't-a': '가상 A팀' }} absences={[{ nurseId: 'n-2', kind: 'APPROVED_LEAVE', startsAt: '2027-01-01T15:00:00Z', endsAt: '2027-01-02T15:00:00Z' }]}
    timeZone="Asia/Seoul" month="2027-01" editable busy={false} onSetCell={onSetCell} onSetOff={onSetOff} onOpenSlot={onOpenSlot}
    restDays={[{ nurseId: 'n-1', date: '2027-01-03', kind: 'OF' }]} />)
  const cell = screen.getByRole('button', { name: /^가상 하나 1월 1일 \(금\) D 공개본과 다름$/ })
  fireEvent.click(cell)
  fireEvent.keyDown(cell, { code: 'KeyN', key: 'n' })
  expect(onSetCell).toHaveBeenLastCalledWith({ nurseId: 'n-1', date: '2027-01-01' }, 'N')
  const picker = screen.getByRole('group', { name: '선택한 칸 바꾸기' })
  expect(picker).toHaveTextContent('공개본: 근무 없음')
  // OFF is stated like a shift type; clearing the cell is a separate choice that leaves it unassigned.
  fireEvent.click(within(picker).getByRole('button', { name: 'OFF로 바꾸기' }))
  expect(onSetOff).toHaveBeenLastCalledWith({ nurseId: 'n-1', date: '2027-01-01' })
  fireEvent.click(within(picker).getByRole('button', { name: '미배정으로 바꾸기' }))
  expect(onSetCell).toHaveBeenLastCalledWith({ nurseId: 'n-1', date: '2027-01-01' }, null)
  fireEvent.keyDown(cell, { code: 'KeyO', key: 'o' })
  expect(onSetOff).toHaveBeenCalledTimes(2)
  // Only the stated day shows OF; a day with neither a shift nor OFF is unassigned.
  expect(screen.getByRole('button', { name: /^가상 하나 1월 3일 \(일\) OF 오프$/ })).toHaveTextContent('OF')
  expect(screen.getByRole('button', { name: /^가상 하나 1월 4일 \(월\) 미배정$/ })).not.toHaveTextContent('OF')
  // Leave on the 2nd in Seoul time; an empty E slot on the 1st opens its candidates.
  expect(screen.getByRole('button', { name: /^가상 둘 1월 2일 \(토\) 휴가/ })).toHaveTextContent('VY')
  fireEvent.click(screen.getByRole('button', { name: '1월 1일 (금) 인원 E 0/1' }))
  expect(onOpenSlot).toHaveBeenCalledWith('b')
  fireEvent.click(screen.getByRole('button', { name: '가상 A팀' }))
  expect(screen.queryByRole('rowheader', { name: /가상 둘/ })).toBeNull()
})

it('offers to fill undecided days with OF, not counting shifts, rest days or annual leave', () => {
  const onFillOff = vi.fn()
  const props = { slots: SLOTS, base: null, nurses: NURSES, teams: {}, timeZone: 'Asia/Seoul', month: '2027-01', busy: false, onSetCell: vi.fn(), onOpenSlot: vi.fn(),
    absences: [{ nurseId: 'n-2', kind: 'APPROVED_LEAVE' as const, startsAt: '2027-01-01T15:00:00Z', endsAt: '2027-01-02T15:00:00Z' }],
    restDays: [{ nurseId: 'n-1', date: '2027-01-03', kind: 'OF' as const }] }
  const { rerender } = render(<RosterGrid {...props} editable onFillOff={onFillOff} />)
  // 31 days × 2 nurses, less n-1's shift and OF and n-2's leave day.
  fireEvent.click(screen.getByRole('button', { name: '빈 칸 59개 OF로 채우기' }))
  expect(onFillOff).toHaveBeenCalledTimes(1)
  rerender(<RosterGrid {...props} editable={false} onFillOff={onFillOff} />)
  expect(screen.getByRole('button', { name: '빈 칸 59개 OF로 채우기' })).toBeDisabled()
  rerender(<RosterGrid {...props} editable />)
  expect(screen.queryByRole('button', { name: /OF로 채우기/ })).toBeNull()
})
