import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { expect, it, vi } from 'vitest'
import { setupApp } from '../test/harness'
import { json, USER_A } from '../test/fakeAuthServer'
import { WARD_1 } from '../test/fakeInvitationBackend'

function setup(denied = false, wardMode = false) {
  const calls: string[] = []
  setupApp(`/wards/${WARD_1.wardId}/published-roster?month=2026-12`, { configure: ({ server, backend }) => {
    server.signInAs(USER_A); const base = backend.fetch
    vi.spyOn(backend, 'fetch').mockImplementation(async (input, init) => {
      if (input.endsWith('/wards')) return json(200, { items: [{ ...WARD_1, roles: [wardMode ? 'WARD_ADMIN' : 'WARD_MEMBER'], canViewWardCalendar: wardMode }] })
      if (!input.includes('/published-rosters')) return base(input, init)
      calls.push(input)
      const common = { wardId: WARD_1.wardId, month: '2026-12', revision: 7, timeZone: 'Asia/Seoul' }
      if (input.includes('/history?')) return denied ? json(403, { code: 'FORBIDDEN' }) : json(200, { ...common, items: [{ revision: 7, current: true, publishedAt: '2026-12-01T00:00:00Z' }, { revision: 3, current: false, publishedAt: '2026-11-25T00:00:00Z' }] })
      if (input.includes('/mine/changes?')) return json(200, { ...common, previousRevision: 3, changes: [{ date: '2026-12-09', before: [], after: [{ date: '2026-12-09', shiftType: 'N', startsAt: '2026-12-09T14:00:00Z', endsAt: '2026-12-09T22:00:00Z' }] }] })
      if (input.includes('/changes?')) return json(200, { ...common, previousRevision: 3, changedDates: ['2026-12-09'], changes: [{ date: '2026-12-09', shiftTypeId: 'n', shiftCode: 'N', before: [], after: [{ nurseId: 'a', displayName: '가상 간호사', shiftCode: 'N', startsAt: '2026-12-09T14:00:00Z', endsAt: '2026-12-09T22:00:00Z' }] }] })
      if (wardMode) return json(200, { ...common, staffing: { required: 1, assigned: 1, unfilled: 0 }, slots: [{ slotId: 's', date: '2026-12-09', shiftCode: 'N', startAt: '2026-12-09T14:00:00Z', endAt: '2026-12-09T22:00:00Z', assignment: { nurseId: 'a', displayName: '가상 간호사' } }] })
      return json(200, { ...common, assignments: [] })
    })
  } })
  return calls
}
it('marks the changed day and opens and closes version comparison through the real route', async () => {
  const calls = setup()
  expect(await screen.findByRole('button', { name: '2026-12-09 보기 · 변경됨' })).toBeInTheDocument()
  await userEvent.click(screen.getByRole('button', { name: /버전 기록/ }))
  expect(await screen.findByText('공개본 v7 ↔ v3 비교')).toBeInTheDocument()
  await userEvent.click(screen.getByRole('button', { name: '9일 보기' }))
  expect(screen.getByRole('button', { name: '2026-12-09 보기 · 변경됨' })).toHaveAttribute('aria-pressed', 'true')
  expect(calls.some(path => path.includes('/published-rosters/changes?'))).toBe(false)
})
it('removes the calendar as well as comparison details when comparison detects lost access', async () => {
  setup(true)
  await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('이 근무표를 볼 권한이 없어요.'))
  expect(screen.queryByLabelText('본인 공개 근무표')).not.toBeInTheDocument()
  expect(screen.queryByRole('button', { name: /버전 기록/ })).not.toBeInTheDocument()
})
it('marks changed dates in the desktop ward grid header and selects that date', async () => {
  setup(false, true)
  const changedHeader = await screen.findByRole('button', { name: '2026-12-09 선택 · 변경됨' })
  expect(changedHeader).toHaveTextContent('변경')
  expect(screen.getByRole('button', { name: '2026-12-08 선택' })).not.toHaveTextContent('변경')
  await userEvent.click(changedHeader)
  expect(changedHeader).toHaveAttribute('aria-pressed', 'true')
})
