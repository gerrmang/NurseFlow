import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { setupApp } from '../test/harness'
import { json, USER_A } from '../test/fakeAuthServer'
import { WARD_1 } from '../test/fakeInvitationBackend'
import { FakeDraftServer } from '../test/draftFixtures'

const path = `/wards/${WARD_1.wardId}/draft-roster`
function nextMonth() { const d = new Date(); d.setDate(1); d.setMonth(d.getMonth() + 1); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}` }
function setup(options: { admin?: boolean; draft?: boolean } = {}) {
  const draft = new FakeDraftServer(nextMonth())
  if (options.draft !== false) draft.draft()
  const app = setupApp(path, { configure: ({ server, backend }) => {
    server.signInAs(USER_A)
    const base = backend.fetch
    vi.spyOn(backend, 'fetch').mockImplementation(async (input, init) => {
      if (input.endsWith('/wards')) return json(200, { items: [{ ...WARD_1, roles: [options.admin === false ? 'WARD_MEMBER' : 'WARD_ADMIN'], canViewWardCalendar: true }] })
      return (await draft.handle(input, init)) ?? base(input, init)
    })
  } })
  return { ...app, draft }
}

it('links admins to the draft page from the ward list', async () => {
  const app = setup(); act(() => app.navigate('/wards'))
  expect(await screen.findByRole('link', { name: '근무표 초안' })).toHaveAttribute('href', path)
})

it('creates a draft when the month has none', async () => {
  const app = setup({ draft: false }); const user = userEvent.setup()
  await user.click(await screen.findByRole('button', { name: '초안 만들기' }))
  expect(await screen.findByRole('region', { name: '초안 요약' })).toHaveTextContent('필요 0 · 배정 0 · 미충원 0')
  expect(screen.getByRole('region', { name: '초안 요약' })).toHaveTextContent('근무 설정')
  expect(app.draft.requests.filter(r => r.method === 'POST')).toHaveLength(1)
})

it('shows candidate reasons and assigns from the calendar', async () => {
  const app = setup(); const user = userEvent.setup()
  const month = app.draft.month
  await user.click(await screen.findByRole('button', { name: `${month}-01 D 미충원 선임 필수` }))
  const panel = screen.getByRole('region', { name: '선택한 근무 칸' })
  const allowed = await within(panel).findByRole('list', { name: '배치 가능한 간호사' })
  expect(allowed).toHaveTextContent('가상 간호사 하나')
  await user.click(within(panel).getByRole('button', { name: '배치 불가 1명 사유 보기' }))
  expect(within(panel).getByRole('list', { name: '배치 불가 간호사' })).toHaveTextContent('Night 다음 날에는 휴식이 필요합니다.')
  await user.click(within(allowed).getByRole('button', { name: '배치' }))
  expect(await screen.findByRole('button', { name: `${month}-01 D 가상 간호사 하나 선임 필수` })).toBeInTheDocument()
  expect(screen.getByRole('region', { name: '초안 요약' })).toHaveTextContent('배정 1')
})

it('explains a revision conflict and requires checking the latest roster', async () => {
  const app = setup(); const user = userEvent.setup()
  const month = app.draft.month
  await user.click(await screen.findByRole('button', { name: `${month}-02 D 미충원` }))
  const panel = screen.getByRole('region', { name: '선택한 근무 칸' })
  const allowed = await within(panel).findByRole('list', { name: '배치 가능한 간호사' })
  app.draft.bump()
  await user.click(within(allowed).getByRole('button', { name: '배치' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('다른 관리자나 자동배치가 근무표를 먼저 바꿨어요')
  expect(screen.getByRole('region', { name: '초안 요약' })).toHaveTextContent('revision 2')
  await user.click(screen.getByRole('button', { name: '최신 근무표를 확인했어요' }))
  await waitFor(() => expect(screen.queryByRole('region', { name: '최신 근무표 확인' })).not.toBeInTheDocument())
})

it('starts generation after confirmation, shows progress and cancels', async () => {
  const app = setup(); const user = userEvent.setup()
  await user.click(await screen.findByRole('button', { name: '자동배치 시작' }))
  expect(screen.getByRole('group', { name: '자동배치 시작 확인' })).toHaveTextContent('고정한 0칸을 제외한 기존 배정을 지우고')
  await user.click(screen.getByRole('button', { name: '시작' }))
  expect(await screen.findByRole('progressbar', { name: '자동배치 진행률' })).toBeInTheDocument()
  expect(screen.getByRole('button', { name: `${app.draft.month}-01 D 미충원 선임 필수` })).toBeDisabled()
  await user.click(screen.getByRole('button', { name: '자동배치 취소' }))
  expect(await screen.findByText(/자동배치를 취소했어요/)).toBeInTheDocument()
  expect(app.draft.requests.some(r => r.path.endsWith('/cancel'))).toBe(true)
})

it('lists what to check after a finished run, such as suggested SOF days', async () => {
  const app = setup(); const user = userEvent.setup()
  await user.click(await screen.findByRole('button', { name: '자동배치 시작' }))
  await user.click(screen.getByRole('button', { name: '시작' }))
  await screen.findByRole('progressbar', { name: '자동배치 진행률' })
  app.draft.completeJob([{ code: 'SOF_SUGGESTED', severity: 'SOFT', message: 'Night 근무가 많은 간호사 1명에게 이날 SOF 휴무를 넣었습니다.', affectedDate: `${app.draft.month}-03` }])
  const review = await screen.findByRole('region', { name: '자동배치 결과에서 확인할 내용' }, { timeout: 5000 })
  expect(review).toHaveTextContent('확정하기 전에 아래 날짜를 달력에서 한 번 살펴봐 주세요.')
  expect(review).toHaveTextContent(`${app.draft.month}-03`)
  expect(review).toHaveTextContent('SOF 휴무를 넣었습니다')
}, 10000)

it('tells non-admins the page is admin only', async () => {
  setup({ admin: false })
  expect(await screen.findByRole('alert')).toHaveTextContent('초안 편집은 병동 관리자만 할 수 있어요.')
})

it('shows team names on slots, the panel and accessible labels', async () => {
  const app = setup()
  const month = app.draft.month
  app.draft.roster!.slots[1]!.date = `${month}-01`
  app.draft.roster!.slots[0]!.teamId = 't-a'
  app.draft.roster!.slots[1]!.teamId = 't-b'
  app.draft.roster!.slots[0]!.seniorRequired = false
  const user = userEvent.setup()
  const a = await screen.findByRole('button', { name: `${month}-01 가상 A팀 D 미충원` })
  expect(screen.getByRole('button', { name: `${month}-01 가상 B팀 D 미충원` })).toHaveTextContent('가상 B팀')
  await user.click(a)
  expect(screen.getByRole('region', { name: '선택한 근무 칸' })).toHaveTextContent('가상 A팀')
})
