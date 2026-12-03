import { act, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { setupApp } from '../test/harness'
import { json, USER_A } from '../test/fakeAuthServer'
import { FakeNightServer, WARD_1 } from '../test/nightFixtures'
import { moveMonth } from '../roster/PublishedRosterStore'

const path = `/wards/${WARD_1.wardId}/night-settings`
const thisMonth = () => { const d = new Date(); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}` }
function setup(admin = true, configureNight: (night: FakeNightServer) => void = () => {}) {
  const night = new FakeNightServer()
  configureNight(night)
  const app = setupApp(path, { configure: ({ server, backend }) => {
    server.signInAs(USER_A)
    const base = backend.fetch
    vi.spyOn(backend, 'fetch').mockImplementation(async (input, init) => {
      if (input.endsWith('/wards')) return json(200, { items: [{ ...WARD_1, roles: [admin ? 'WARD_ADMIN' : 'WARD_MEMBER'], canViewWardCalendar: true }] })
      return (await night.handle(input, init)) ?? base(input, init)
    })
  } })
  return { ...app, night }
}

it('counts only nurses whose non-cancelled term includes the current month in the summary', async () => {
  const now = thisMonth()
  setup(true, night => {
    night.term('n-1', moveMonth(now, -3), moveMonth(now, -1))
    night.term('n-1', now, now)
    night.term('n-2', moveMonth(now, 1), moveMonth(now, 3))
  })
  const summary = await screen.findByRole('region', { name: '지금 적용 중인 설정' })
  expect(summary).toHaveTextContent(`Night 전담 ${now} · 1명 적용 중`)
})

it('saves the Night policy and explains a conflict with the latest values', async () => {
  const app = setup(); const user = userEvent.setup()
  const card = await screen.findByRole('region', { name: 'Night 정책' })
  const save = within(card).getByRole('button', { name: 'Night 정책 저장' })
  expect(save).toBeDisabled()
  const headcount = within(card).getByLabelText('Night 전담 인원 (명)')
  await user.clear(headcount); await user.type(headcount, '3')
  app.night.bump({ dedicatedHeadcount: 4 })
  await user.click(save)
  expect(await screen.findByRole('alert')).toHaveTextContent('다른 관리자가 병동 정책을 먼저 바꿨어요')
  expect(within(card).getByLabelText('Night 전담 인원 (명)')).toHaveValue(3)
  expect(card).toHaveTextContent('최신 저장값 4명')
  expect(within(card).getByRole('button', { name: 'Night 정책 저장' })).toBeDisabled()
  await user.click(within(within(card).getByRole('group', { name: 'Night 전담 인원 값 선택' })).getByRole('button', { name: '내 값 3명 쓰기' }))
  await user.click(within(card).getByRole('button', { name: 'Night 정책 저장' }))
  expect(await screen.findByText(/Night 정책을 저장했어요/)).toBeInTheDocument()
  expect(app.night.policy).toMatchObject({ dedicatedHeadcount: 3, policyRevision: 3 })
})

it('assigns a dedicated term and lists only eligible nurses', async () => {
  const app = setup(); const user = userEvent.setup()
  const card = await screen.findByRole('region', { name: 'Night 전담 기간' })
  const select = within(card).getByLabelText('간호사')
  expect(within(select).queryByRole('option', { name: '가상 비활성' })).toBeNull()
  await user.selectOptions(select, 'n-1')
  await user.click(within(card).getByRole('button', { name: '전담 지정' }))
  const list = await within(card).findByRole('list', { name: '전담 기록' })
  const start = thisMonth()
  expect(list).toHaveTextContent(`가상 간호사 하나${start}~${moveMonth(start, 2)}`)
  expect(app.night.terms).toHaveLength(1)
})

it('shows an overlap error', async () => {
  const app = setup(); const user = userEvent.setup()
  const start = moveMonth(thisMonth(), 1)
  app.night.term('n-2', moveMonth(start, 1), moveMonth(start, 3))
  const card = await screen.findByRole('region', { name: 'Night 전담 기간' })
  await user.selectOptions(within(card).getByLabelText('간호사'), 'n-2')
  await user.click(within(card).getByRole('button', { name: '전담 지정' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('다른 전담 기간과 겹쳐요')
})

it('ends a running term early and cancels a future one', async () => {
  const app = setup(); const user = userEvent.setup()
  const now = thisMonth()
  app.night.term('n-1', now, moveMonth(now, 2))
  const future = moveMonth(now, 3)
  app.night.term('n-2', future, moveMonth(future, 2))
  const card = await screen.findByRole('region', { name: 'Night 전담 기간' })
  await user.click(within(card).getByRole('button', { name: `${now}~${moveMonth(now, 2)} 조기 종료` }))
  const form = within(card).getByRole('form', { name: `${now}~${moveMonth(now, 2)} 마지막 전담 월 변경` })
  const last = within(form).getByLabelText('마지막 전담 월')
  await user.clear(last); await user.type(last, now)
  await user.click(within(form).getByRole('button', { name: '종료 월 저장' }))
  expect(await screen.findByText(new RegExp(`${now}까지로 줄였어요`))).toBeInTheDocument()
  await user.click(within(card).getByRole('button', { name: `${future}~${moveMonth(future, 2)} 시작 전 취소` }))
  expect(await screen.findByText(/시작 전담을 취소했어요/)).toBeInTheDocument()
  expect(app.night.terms.map(t => t.status)).toEqual(['SHORTENED', 'CANCELLED'])
})

it('refuses non-admins', async () => {
  setup(false)
  expect(await screen.findByRole('alert')).toHaveTextContent('관리 권한 또는 세션이 변경됐어요')
  expect(screen.queryByRole('region', { name: 'Night 정책' })).toBeNull()
})

it('is linked from schedule settings', async () => {
  const app = setup()
  await screen.findByRole('region', { name: 'Night 정책' })
  act(() => app.navigate(`/wards/${WARD_1.wardId}/holiday-settings`))
  expect(await screen.findByRole('link', { name: 'Night 설정' })).toHaveAttribute('href', path)
})
