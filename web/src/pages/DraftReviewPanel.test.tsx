import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { setupApp } from '../test/harness'
import { json, USER_A } from '../test/fakeAuthServer'
import { WARD_1 } from '../test/fakeInvitationBackend'
import { FakeDraftServer } from '../test/draftFixtures'

const path = `/wards/${WARD_1.wardId}/draft-roster`
it('opens the current slot and filters nurse hours from their diagnosis actions', async () => {
  setup(); const user = userEvent.setup()
  const check = await screen.findByRole('region', { name: '확정 전 확인' })
  const slotActions = within(check).getAllByRole('button', { name: /현재 칸 보기/ })
  await user.click(slotActions[0]!)
  expect(await screen.findByRole('region', { name: '선택한 근무 칸' })).toHaveTextContent('배치')
  await user.click(within(check).getByRole('button', { name: /시간 진단 보기/ }))
  expect(await screen.findByRole('region', { name: '개인별 시간 진단' })).toBeInTheDocument()
  expect(screen.getByRole('button', { name: '전체 간호사 보기' })).toBeInTheDocument()
  await user.click(screen.getByRole('button', { name: '전체 간호사 보기' }))
  expect(screen.getByRole('region', { name: '개인별 시간 진단' })).toBeInTheDocument()
})
function nextMonth() { const d = new Date(); d.setDate(1); d.setMonth(d.getMonth() + 1); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}` }
function setup(options: { draft?: boolean } = {}) {
  const draft = new FakeDraftServer(nextMonth())
  if (options.draft !== false) draft.draft()
  const app = setupApp(path, { configure: ({ server, backend }) => {
    server.signInAs(USER_A)
    const base = backend.fetch
    vi.spyOn(backend, 'fetch').mockImplementation(async (input, init) => {
      if (input.endsWith('/wards')) return json(200, { items: [{ ...WARD_1, roles: ['WARD_ADMIN'], canViewWardCalendar: true }] })
      return (await draft.handle(input, init)) ?? base(input, init)
    })
  } })
  return { ...app, draft }
}

it('shows setup readiness when the month has no draft', async () => {
  setup({ draft: false })
  const card = await screen.findByRole('region', { name: '설정 준비 상태' })
  expect(card).toHaveTextContent('Night 정책을 저장하지 않아 기본값을 써요.')
  expect(card).toHaveTextContent('기본값 사용')
  expect(card).not.toHaveTextContent('D/E/N 근무 유형이 있어요.')
})

it('shows precheck, senior shortage and Night diagnostics as guidance', async () => {
  setup()
  const precheck = await screen.findByRole('region', { name: '자동배치 전 점검' })
  expect(precheck).toHaveTextContent('확정하지 않은 희망 오프가 1건 있어요.')
  expect(within(precheck).getByRole('list', { name: '선임 부족 예상' })).toHaveTextContent('가상 A팀 Night')
  const night = screen.getByRole('region', { name: 'Night 진단' })
  expect(night).toHaveTextContent('Night 전담 인원 1/2명 · 부족')
  expect(within(night).getByRole('list', { name: 'Night 확인 필요 간호사' })).toHaveTextContent('전담 최소 Night까지 3회 부족')
  expect(night).toHaveTextContent('SOF 0/1일')
})

it('confirms only after each item is checked and then shows the published result', async () => {
  const app = setup(); const user = userEvent.setup()
  const card = await screen.findByRole('region', { name: '확정 전 확인' })
  const confirm = within(card).getByRole('button', { name: '확정하고 공개' })
  expect(confirm).toBeDisabled()
  await user.click(within(card).getByRole('checkbox', { name: /일반 미충원 모두 확인/ }))
  await user.click(within(card).getByRole('checkbox', { name: /선임 필수 칸이 비어 있어요/ }))
  expect(confirm).toBeDisabled()
  await user.click(within(card).getByRole('checkbox', { name: /가상 간호사 둘 목표 160시간 · 환산 152시간 · 8시간 부족/ }))
  expect(confirm).toBeEnabled()
  await user.click(confirm)
  await user.click(within(screen.getByRole('dialog', { name: '확정 확인' })).getByRole('button', { name: '확정' }))
  const result = await screen.findByRole('region', { name: '확정 결과' })
  expect(result).toHaveTextContent('공개 revision 2')
  expect(within(result).getByRole('link', { name: '공개 근무표 보기' })).toHaveAttribute('href', `/wards/${WARD_1.wardId}/published-roster?month=${app.draft.month}`)
  expect(app.draft.published).toBe(true)
  expect(app.draft.requests.filter(r => r.path.endsWith('/confirm'))).toHaveLength(1)
})

it('explains a blocking rule violation and keeps confirm disabled', async () => {
  const app = setup()
  app.draft.blocking = [{ code: 'REST_AFTER_NIGHT', severity: 'HARD', message: 'Night 다음 날에는 휴식이 필요합니다.', affectedDate: `${app.draft.month}-02` }]
  const card = await screen.findByRole('region', { name: '확정 전 확인' })
  expect(within(card).getByRole('alert')).toHaveTextContent('필수 근무 규칙 위반 1건')
  expect(within(card).getByRole('button', { name: '확정하고 공개' })).toBeDisabled()
})

it('locks editing after an unknown confirm and recovers with the same request', async () => {
  const app = setup(); const user = userEvent.setup()
  const card = await screen.findByRole('region', { name: '확정 전 확인' })
  for (const name of [/일반 미충원 모두 확인/, /선임 미충원 모두 확인/, /목표시간 미달 모두 확인/]) await user.click(within(card).getByRole('checkbox', { name }))
  const handle = app.draft.handle
  app.draft.handle = async (input, init) => {
    const res = await handle(input, init)
    if (input.endsWith('/confirm')) { app.draft.handle = handle; return json(503, { code: 'INTERNAL_ERROR' }) }
    return res
  }
  await user.click(within(card).getByRole('button', { name: '확정하고 공개' }))
  await user.click(within(screen.getByRole('dialog', { name: '확정 확인' })).getByRole('button', { name: '확정' }))
  const recover = await screen.findByRole('button', { name: '같은 확정 요청으로 확인' })
  expect(screen.getByRole('button', { name: '다음 달' })).toBeDisabled()
  await user.click(recover)
  expect(await screen.findByRole('region', { name: '확정 결과' })).toHaveTextContent('공개 revision 2')
  const [first, second] = app.draft.requests.filter(r => r.path.endsWith('/confirm'))
  expect(second!.headers['idempotency-key']).toBe(first!.headers['idempotency-key'])
  await waitFor(() => expect(screen.getByRole('button', { name: '다음 달' })).toBeEnabled())
})

it('keeps the confirm recovery after a reload shows the draft already published', async () => {
  const app = setup(); const user = userEvent.setup()
  const card = await screen.findByRole('region', { name: '확정 전 확인' })
  for (const name of [/일반 미충원 모두 확인/, /선임 미충원 모두 확인/, /목표시간 미달 모두 확인/]) await user.click(within(card).getByRole('checkbox', { name }))
  const handle = app.draft.handle
  app.draft.handle = async (input, init) => {
    const res = await handle(input, init)
    if (input.endsWith('/confirm')) { app.draft.handle = handle; return json(503, { code: 'INTERNAL_ERROR' }) }
    return res
  }
  await user.click(within(card).getByRole('button', { name: '확정하고 공개' }))
  await user.click(within(screen.getByRole('dialog', { name: '확정 확인' })).getByRole('button', { name: '확정' }))
  await screen.findByRole('region', { name: '확정 결과 확인 필요' })
  await user.click(screen.getByRole('button', { name: '새로고침' }))
  // The server already published, so the draft is gone; the recovery must stay.
  expect(await screen.findByRole('region', { name: '초안 만들기' })).toBeInTheDocument()
  expect(screen.queryByRole('region', { name: '확정 전 확인' })).toBeNull()
  const pending = screen.getByRole('region', { name: '확정 결과 확인 필요' })
  expect(screen.getByRole('button', { name: '초안 만들기' })).toBeDisabled()
  await user.click(within(pending).getByRole('button', { name: '같은 확정 요청으로 확인' }))
  expect(await screen.findByRole('region', { name: '확정 결과' })).toHaveTextContent('공개 revision 2')
  expect(screen.queryByRole('region', { name: '확정 결과 확인 필요' })).toBeNull()
  await waitFor(() => expect(screen.getByRole('button', { name: '다음 달' })).toBeEnabled())
})

it('re-reads a failed confirmation check on refresh even when the revision is unchanged', async () => {
  const app = setup(); const user = userEvent.setup()
  app.draft.failures.push({ match: '/confirmation-check', status: 500, body: { code: 'INTERNAL_ERROR' } })
  expect(await screen.findByText('확정 전 확인 항목을 불러오지 못해 확정할 수 없어요. 새로고침해 주세요.')).toBeInTheDocument()
  await user.click(screen.getByRole('button', { name: '새로고침' }))
  const card = await screen.findByRole('region', { name: '확정 전 확인' })
  expect(within(card).getByRole('button', { name: '확정하고 공개' })).toBeDisabled()
  expect(within(card).getByRole('checkbox', { name: /일반 미충원 모두 확인/ })).toBeInTheDocument()
})
