import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { expect, it, vi } from 'vitest'
import { RevisionPanel } from './RevisionPanel'
import type { RosterResult } from './PublishedRosterStore'

const result: RosterResult = { mode: 'mine', calendar: { wardId: 'w', month: '2026-12', revision: 7, timeZone: 'Asia/Seoul', assignments: [], restDays: [] } }
function show(previous: number | null, changed = false) {
  const shift = { date: '2026-12-09', shiftType: 'N', startsAt: '2026-12-09T14:00:00Z', endsAt: '2026-12-09T22:00:00Z' }
  const api = {
    history: vi.fn().mockResolvedValue({ wardId: 'w', month: '2026-12', items: [{ revision: 7, current: true, publishedAt: '2026-12-01T00:00:00Z' }, ...(previous === null ? [] : [{ revision: previous, current: false, publishedAt: '2026-11-25T00:00:00Z' }])] }),
    mine: vi.fn().mockResolvedValue({ wardId: 'w', month: '2026-12', revision: 7, previousRevision: previous, timeZone: 'Asia/Seoul', changes: changed ? [{ date: shift.date, before: [], after: [shift] }] : [] }), ward: vi.fn(),
  }
  const dates = vi.fn(), select = vi.fn()
  render(<RevisionPanel result={result} api={api} onDates={dates} onSelect={select} onReload={vi.fn()} />)
  return { dates, select }
}
it('shows history and first publication without implying off duty', async () => {
  show(null); await userEvent.click(screen.getByRole('button', { name: /버전 기록/ }))
  expect(await screen.findByText('아직 비교할 이전 공개본이 없어요.')).toBeInTheDocument()
  expect(screen.queryByText('OF')).not.toBeInTheDocument()
})
it('shows unchanged separately from first publication', async () => {
  show(3); await userEvent.click(screen.getByRole('button', { name: /버전 기록/ }))
  expect(await screen.findByText('직전 공개본과 바뀐 근무가 없어요.')).toBeInTheDocument()
})
it('shows before and after with overnight times and navigates to the changed day', async () => {
  const { dates, select } = show(3, true)
  await waitFor(() => expect(dates).toHaveBeenLastCalledWith(['2026-12-09']))
  await userEvent.click(screen.getByRole('button', { name: /버전 기록/ }))
  expect(within(screen.getByLabelText('이전')).getByText('배정 없음')).toBeInTheDocument()
  expect(within(screen.getByLabelText('현재')).getByText(/2026-12-10 07:00/)).toBeInTheDocument()
  await userEvent.click(screen.getByRole('button', { name: '9일 보기' })); expect(select).toHaveBeenCalledWith('2026-12-09')
})
