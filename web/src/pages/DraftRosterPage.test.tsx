import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { setupApp } from '../test/harness'
import { json, USER_A } from '../test/fakeAuthServer'
import { WARD_1 } from '../test/fakeInvitationBackend'
import { FakeDraftServer } from '../test/draftFixtures'
import { dayLabel } from '../draft/flow'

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

it('links admins to the draft page from the ward more menu', async () => {
  const app = setup(); act(() => app.navigate(path.replace('/draft-roster', '/more')))
  expect(await screen.findByRole('link', { name: '근무표 만들기' })).toHaveAttribute('href', path)
})

it('walks an empty month from preparation to saved requirements', async () => {
  const app = setup({ draft: false }); const user = userEvent.setup()
  const m = Number(app.draft.month.slice(5, 7))
  expect(await screen.findByRole('list', { name: '근무표 만들기 단계' })).toHaveTextContent('대상 월')
  expect(screen.getByText('초안 없음')).toBeInTheDocument()
  await user.click(await screen.findByRole('button', { name: `${m}월 초안 만들기` }))
  const card = await screen.findByRole('region', { name: '필요 인원' })
  expect(screen.getByText('작성 중')).toBeInTheDocument()
  expect(within(card).getByRole('button', { name: '필요 인원 저장' })).toBeDisabled()
  await user.clear(within(card).getByRole('spinbutton', { name: '가상 A팀 평일 데이 필요 인원' }))
  await user.type(within(card).getByRole('spinbutton', { name: '가상 A팀 평일 데이 필요 인원' }), '2')
  await user.click(within(card).getByRole('button', { name: '주말·공휴일도 평일과 같게' }))
  const days = new Date(Date.UTC(Number(app.draft.month.slice(0, 4)), m, 0)).getUTCDate()
  expect(within(card).getByRole('status', { name: '필요 인원 합계' })).toHaveTextContent(`모두 ${days * 2}칸`)
  await user.click(within(card).getByRole('button', { name: '필요 인원 저장' }))
  expect(await screen.findByRole('region', { name: '자동배치' })).toHaveTextContent(`필요 인원 ${days * 2}칸을 자동으로 채워요`)
  expect(app.draft.savedRequirements).toHaveLength(days)
  expect(app.draft.savedRequirements!.every(r => r.teamId === 't-a' && r.shiftTypeId === 't-d' && r.requiredCount === 2)).toBe(true)
  // Like the server, the first slot of each team demand needs a senior nurse.
  expect(app.draft.roster!.slots.filter(x => x.seniorRequired)).toHaveLength(days)
  expect(document.querySelector('[aria-current=step]')).toHaveTextContent('자동배치')
})

it('blocks saving a template larger than the server accepts and says why', async () => {
  const app = setup({ draft: false }); const user = userEvent.setup()
  // 12 teams × D/E/N on every date is over 1,000 entries in any month.
  app.draft.teams = Array.from({ length: 12 }, (_, i) => ({ teamId: `t-${i}`, name: `가상 ${i + 1}팀`, sortOrder: i }))
  await user.click(await screen.findByRole('button', { name: /초안 만들기$/ }))
  const card = await screen.findByRole('region', { name: '필요 인원' })
  for (let i = 1; i <= 12; i++) for (const kind of ['데이', '이브닝', '나이트']) {
    fireEvent.change(within(card).getByRole('spinbutton', { name: `가상 ${i}팀 평일 ${kind} 필요 인원` }), { target: { value: '1' } })
  }
  await user.click(within(card).getByRole('button', { name: '주말·공휴일도 평일과 같게' }))
  expect(within(card).getByRole('alert')).toHaveTextContent('1,000개까지')
  expect(within(card).getByRole('button', { name: '필요 인원 저장' })).toBeDisabled()
  // Leaving four teams on day shifts only (28 entries a date) brings it back under the limit.
  for (let i = 9; i <= 12; i++) for (const type of ['평일', '주말·공휴일']) for (const kind of ['이브닝', '나이트']) {
    fireEvent.change(within(card).getByRole('spinbutton', { name: `가상 ${i}팀 ${type} ${kind} 필요 인원` }), { target: { value: '0' } })
  }
  expect(within(card).queryByRole('alert')).not.toBeInTheDocument()
  await user.click(within(card).getByRole('button', { name: '필요 인원 저장' }))
  await screen.findByRole('region', { name: '자동배치' })
  expect(app.draft.savedRequirements!.length).toBeLessThanOrEqual(1000)
  // 72 inputs and a month of expansion on each change: slower CI runners need more than the default 5s.
}, 20_000)

it('uses weekend counts on weekends and ward rest days but not on ward workdays', async () => {
  const app = setup({ draft: false }); const user = userEvent.setup()
  app.draft.teams = []
  const month = app.draft.month
  const dates = Array.from({ length: 28 }, (_, i) => `${month}-${String(i + 1).padStart(2, '0')}`)
  const weekday = dates.find(d => ![0, 6].includes(new Date(`${d}T00:00:00Z`).getUTCDay()))!
  const saturday = dates.find(d => new Date(`${d}T00:00:00Z`).getUTCDay() === 6)!
  app.draft.wardHolidays = [{ date: weekday, kind: 'WARD_REST_DAY' }, { date: saturday, kind: 'WARD_WORKDAY' }]
  await user.click(await screen.findByRole('button', { name: /초안 만들기$/ }))
  const card = await screen.findByRole('region', { name: '필요 인원' })
  await user.type(within(card).getByRole('spinbutton', { name: '병동 전체 주말·공휴일 나이트 필요 인원' }), '1')
  await user.click(within(card).getByRole('button', { name: '필요 인원 저장' }))
  await screen.findByRole('region', { name: '자동배치' })
  const saved = app.draft.savedRequirements!.map(r => r.date)
  expect(saved).toContain(weekday)
  expect(saved).not.toContain(saturday)
  expect(app.draft.savedRequirements!.every(r => r.teamId === null && r.shiftTypeId === 't-n')).toBe(true)
})

it('shows candidate reasons and assigns from the calendar', async () => {
  const app = setup(); const user = userEvent.setup()
  app.draft.roster!.slots[1]!.assignment = { nurseId: 'n-2', displayName: '가상 간호사 둘', locked: false }; app.draft.roster!.slots[1]!.status = 'FILLED'; app.draft.bump()
  const month = app.draft.month
  await user.click(await screen.findByRole('button', { name: `${dayLabel(`${month}-01`)} D 빈 칸 선임 필요` }))
  const panel = screen.getByRole('region', { name: '선택한 근무 칸' })
  const allowed = await within(panel).findByRole('list', { name: '배치 가능한 간호사' })
  expect(allowed).toHaveTextContent('가상 간호사 하나')
  await user.click(within(panel).getByRole('button', { name: '배치할 수 없는 1명 이유 보기' }))
  expect(within(panel).getByRole('list', { name: '배치할 수 없는 간호사' })).toHaveTextContent('Night 다음 날에는 휴식이 필요합니다.')
  await user.click(within(allowed).getByRole('button', { name: '배치' }))
  expect(await screen.findByRole('button', { name: `${dayLabel(`${month}-01`)} D 가상 간호사 하나 선임 필요` })).toBeInTheDocument()
  expect(screen.getByRole('region', { name: '초안 요약' })).toHaveTextContent('배치 2')
  expect(document.querySelector('[aria-current=step]')).toHaveTextContent('문제 칸 수정')
})

it('lists problem slots and moves to the next one', async () => {
  const app = setup({ draft: false }); const user = userEvent.setup()
  app.draft.draft(3)
  const r = app.draft.roster!
  r.slots[0]!.assignment = { nurseId: 'n-1', displayName: '가상 간호사 하나', locked: false }; r.slots[0]!.status = 'FILLED'; app.draft.bump()
  const month = app.draft.month
  const problems = await screen.findByRole('region', { name: '문제 칸' })
  expect(problems).toHaveTextContent('문제 칸 2개')
  await user.click(within(problems).getByRole('button', { name: new RegExp(dayLabel(`${month}-02`).replace(/[()]/g, '\\$&')) }))
  expect(screen.getByRole('region', { name: '선택한 근무 칸' })).toHaveTextContent(dayLabel(`${month}-02`))
  await user.click(screen.getByRole('button', { name: '다음 문제 칸' }))
  expect(screen.getByRole('region', { name: '선택한 근무 칸' })).toHaveTextContent(dayLabel(`${month}-03`))
  await user.click(screen.getByRole('checkbox', { name: '문제 칸만 보기' }))
  expect(screen.queryByRole('button', { name: `${dayLabel(`${month}-01`)} D 가상 간호사 하나 선임 필요` })).toBeNull()
})

it('explains a conflict in plain words and requires checking the latest roster', async () => {
  const app = setup(); const user = userEvent.setup()
  app.draft.roster!.slots[0]!.assignment = { nurseId: 'n-1', displayName: '가상 간호사 하나', locked: false }; app.draft.roster!.slots[0]!.status = 'FILLED'; app.draft.bump()
  const month = app.draft.month
  await user.click(await screen.findByRole('button', { name: `${dayLabel(`${month}-02`)} D 빈 칸` }))
  const panel = screen.getByRole('region', { name: '선택한 근무 칸' })
  const allowed = await within(panel).findByRole('list', { name: '배치 가능한 간호사' })
  app.draft.bump()
  await user.click(within(allowed).getByRole('button', { name: '배치' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('다른 관리자나 자동배치가 근무표를 먼저 바꿨어요')
  const banner = screen.getByRole('region', { name: '최신 근무표 확인' })
  expect(banner).toHaveTextContent('다른 곳에서 근무표가 먼저 바뀌었어요')
  expect(document.body).not.toHaveTextContent(/revision|Asia\/Seoul/)
  await user.click(within(banner).getByRole('button', { name: '최신 근무표를 확인했어요' }))
  await waitFor(() => expect(screen.queryByRole('region', { name: '최신 근무표 확인' })).not.toBeInTheDocument())
})

it('starts generation, shows progress and cancels', async () => {
  const app = setup(); const user = userEvent.setup()
  const card = await screen.findByRole('region', { name: '자동배치' })
  expect(card).toHaveTextContent('필요 인원 2칸을 자동으로 채워요')
  await user.click(within(card).getByRole('button', { name: '자동배치 시작' }))
  await user.click(within(screen.getByRole('group', { name: '자동배치 시작 확인' })).getByRole('button', { name: '시작' }))
  expect(await screen.findByRole('progressbar', { name: '자동배치 진행률' })).toBeInTheDocument()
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
  expect(review).toHaveTextContent('공개하기 전에 아래 날짜를 한 번 살펴봐 주세요.')
  expect(review).toHaveTextContent(dayLabel(`${app.draft.month}-03`))
  expect(review).toHaveTextContent('SOF 휴무를 넣었습니다')
  expect(screen.getByRole('button', { name: '다시 자동배치' })).toHaveClass('secondary')
  expect(screen.getByRole('button', { name: '공개 전 확인' })).toBeInTheDocument()
}, 10000)

it('tells non-admins the page is admin only', async () => {
  setup({ admin: false })
  expect(await screen.findByRole('alert')).toHaveTextContent('초안 편집은 병동 관리자만 할 수 있어요.')
})

it('shows team names on slots, the panel and accessible labels', async () => {
  const app = setup()
  const month = app.draft.month
  const r = app.draft.roster!
  r.slots[1]!.date = `${month}-01`
  r.slots[0]!.teamId = 't-a'
  r.slots[1]!.teamId = 't-b'
  r.slots[0]!.seniorRequired = false
  r.slots[1]!.assignment = { nurseId: 'n-2', displayName: '가상 간호사 둘', locked: false }; r.slots[1]!.status = 'FILLED'; app.draft.bump()
  const user = userEvent.setup()
  const a = await screen.findByRole('button', { name: `${dayLabel(`${month}-01`)} 가상 A팀 D 빈 칸` })
  expect(screen.getByRole('button', { name: `${dayLabel(`${month}-01`)} 가상 B팀 D 가상 간호사 둘` })).toHaveTextContent('가상 B팀')
  await user.click(a)
  expect(screen.getByRole('region', { name: '선택한 근무 칸' })).toHaveTextContent('가상 A팀')
})

it('keeps the calendar and publish check when nobody is placed, so the first placement can be made by hand', async () => {
  const app = setup(); const user = userEvent.setup()
  const month = app.draft.month
  expect(await screen.findByRole('region', { name: '자동배치' })).toHaveTextContent('직접 배치할 수도 있어요')
  expect(screen.getByRole('button', { name: '공개 전 확인' })).toBeInTheDocument()
  await user.click(screen.getByRole('button', { name: `${dayLabel(`${month}-02`)} D 빈 칸` }))
  const allowed = await within(screen.getByRole('region', { name: '선택한 근무 칸' })).findByRole('list', { name: '배치 가능한 간호사' })
  await user.click(within(allowed).getByRole('button', { name: '배치' }))
  expect(await screen.findByRole('button', { name: `${dayLabel(`${month}-02`)} D 가상 간호사 하나` })).toBeInTheDocument()
  // Unassigning the last placement leaves the calendar where it is.
  await user.click(screen.getByRole('button', { name: '배치 해제' }))
  expect(await screen.findByRole('button', { name: `${dayLabel(`${month}-02`)} D 빈 칸` })).toBeInTheDocument()
  expect(screen.getByRole('region', { name: '문제 칸' })).toHaveTextContent('문제 칸 2개')
})

it('keeps the calendar after an auto placement that fills nobody', async () => {
  const app = setup(); const user = userEvent.setup()
  await user.click(await screen.findByRole('button', { name: '자동배치 시작' }))
  await user.click(screen.getByRole('button', { name: '시작' }))
  await screen.findByRole('progressbar', { name: '자동배치 진행률' })
  const r = app.draft.roster!
  r.revision += 1
  app.draft.job = { ...app.draft.job!, status: 'PARTIAL', progressPercent: 100, resultRosterRevision: r.revision, staffing: r.staffing, finishedAt: '2026-11-30T00:00:10Z' }
  expect(await screen.findByText(/채우지 못한 칸이 있어요/, undefined, { timeout: 5000 })).toBeInTheDocument()
  expect(screen.getByRole('region', { name: '문제 칸' })).toHaveTextContent('문제 칸 2개')
  expect(screen.getByRole('button', { name: `${dayLabel(`${app.draft.month}-02`)} D 빈 칸` })).toBeEnabled()
}, 10000)

it('loads the requirement template again after a failure, keeping the numbers already entered', async () => {
  const app = setup({ draft: false }); const user = userEvent.setup()
  app.draft.shiftTypesDown = true
  await user.click(await screen.findByRole('button', { name: /초안 만들기$/ }))
  const card = await screen.findByRole('region', { name: '필요 인원' })
  expect(await within(card).findByRole('alert')).toHaveTextContent('근무 유형과 휴일 달력을 불러오지 못했어요')
  app.draft.shiftTypesDown = false
  await user.click(within(card).getByRole('button', { name: '다시 불러오기' }))
  await user.type(await within(card).findByRole('spinbutton', { name: '가상 A팀 평일 데이 필요 인원' }), '3')
  // The page refresh loads it again too, and what was typed stays.
  const before = app.draft.requests.filter(r => r.path.endsWith('/shift-types')).length
  await user.click(screen.getByRole('button', { name: '새로고침' }))
  await waitFor(() => expect(app.draft.requests.filter(r => r.path.endsWith('/shift-types')).length).toBeGreaterThan(before))
  expect(within(screen.getByRole('region', { name: '필요 인원' })).getByRole('spinbutton', { name: '가상 A팀 평일 데이 필요 인원' })).toHaveValue(3)
})

it('locks saving after a failed reload so stale holidays never shape the demand, and keeps the numbers', async () => {
  const app = setup({ draft: false }); const user = userEvent.setup()
  await user.click(await screen.findByRole('button', { name: /초안 만들기$/ }))
  const card = await screen.findByRole('region', { name: '필요 인원' })
  await user.type(await within(card).findByRole('spinbutton', { name: '가상 A팀 평일 데이 필요 인원' }), '3')
  const save = within(card).getByRole('button', { name: '필요 인원 저장' })
  expect(save).toBeEnabled()
  // A weekday becomes a ward holiday, then the refresh fails: the old calendar would count it as a weekday.
  app.draft.wardHolidays = [{ date: `${app.draft.month}-04`, kind: 'WARD_REST_DAY', name: '가상 병동 휴무' }]
  app.draft.shiftTypesDown = true
  await user.click(screen.getByRole('button', { name: '새로고침' }))
  expect(await within(card).findByRole('alert')).toHaveTextContent('근무 유형과 휴일 달력을 불러오지 못했어요')
  expect(within(card).getByRole('button', { name: '필요 인원 저장' })).toBeDisabled()
  expect(card).toHaveTextContent('최신 근무 유형과 휴일 달력을 불러온 뒤에 저장할 수 있어요.')
  expect(within(card).getByRole('spinbutton', { name: '가상 A팀 평일 데이 필요 인원' })).toHaveValue(3)
  // After a successful reload the new holiday is used.
  app.draft.shiftTypesDown = false
  await user.click(within(card).getByRole('button', { name: '다시 불러오기' }))
  await waitFor(() => expect(within(card).getByRole('button', { name: '필요 인원 저장' })).toBeEnabled())
  await user.click(within(card).getByRole('button', { name: '필요 인원 저장' }))
  await waitFor(() => expect(app.draft.savedRequirements).not.toBeNull())
  expect(app.draft.savedRequirements!.some(i => i.date === `${app.draft.month}-04` && i.requiredCount === 3)).toBe(false)
})

const offRequest = (requestId: string, nurseId: string, date: string, status: 'SUBMITTED' | 'CONFIRMED' = 'SUBMITTED') =>
  ({ requestId, nurseId, date, status, source: 'NURSE' as const, submittedAt: '2026-11-01T00:00:00Z', afterDeadline: false, decidedAt: null })

it('settles undecided preferred days off in the readiness step before placing', async () => {
  const app = setup(); const user = userEvent.setup()
  app.draft.offRequests = [offRequest('o-1', 'n-1', `${app.draft.month}-03`), offRequest('o-2', 'n-2', `${app.draft.month}-04`)]
  const card = await screen.findByRole('region', { name: '검토할 희망 오프' })
  expect(card).toHaveTextContent('검토할 희망 오프 2건')
  expect(card).toHaveTextContent(`가상 간호사 하나 · ${dayLabel(`${app.draft.month}-03`)}`)
  await user.click(within(card).getByRole('button', { name: `가상 간호사 하나 ${dayLabel(`${app.draft.month}-03`)} 희망 오프 확정` }))
  await waitFor(() => expect(card).toHaveTextContent('검토할 희망 오프 1건'))
  expect(app.draft.offRequests[0]!.status).toBe('CONFIRMED')
  await user.click(within(card).getByRole('button', { name: `가상 간호사 둘 ${dayLabel(`${app.draft.month}-04`)} 희망 오프 반려` }))
  await waitFor(() => expect(screen.queryByRole('region', { name: '검토할 희망 오프' })).toBeNull())
  expect(app.draft.offRequests[1]!.status).toBe('REJECTED')
  // The decision refreshes the readiness and draft so the next run uses it.
  expect(app.draft.requests.filter(r => r.path.endsWith('/generation-precheck')).length).toBeGreaterThan(1)
})

it('locks placing, publishing and the month until a decision is saved and the draft read again', async () => {
  const app = setup(); const user = userEvent.setup()
  app.draft.offRequests = [offRequest('o-1', 'n-1', `${app.draft.month}-03`)]
  let release!: () => void
  app.draft.decisionGate = new Promise(resolve => { release = resolve })
  const card = await screen.findByRole('region', { name: '검토할 희망 오프' })
  const start = within(screen.getByRole('region', { name: '자동배치' })).getByRole('button', { name: '자동배치 시작' })
  expect(start).toBeEnabled()
  await user.click(within(card).getByRole('button', { name: `가상 간호사 하나 ${dayLabel(`${app.draft.month}-03`)} 희망 오프 확정` }))
  // The decision is still on its way: nothing can start from the undecided request.
  expect(within(screen.getByRole('region', { name: '자동배치' })).getByRole('button', { name: '자동배치 시작' })).toBeDisabled()
  expect(screen.getByRole('button', { name: '다음 달' })).toBeDisabled()
  expect(screen.getByRole('button', { name: '새로고침' })).toBeDisabled()
  release()
  await waitFor(() => expect(screen.queryByRole('region', { name: '검토할 희망 오프' })).toBeNull())
  await waitFor(() => expect(within(screen.getByRole('region', { name: '자동배치' })).getByRole('button', { name: '자동배치 시작' })).toBeEnabled())
  expect(app.draft.requests.some(r => r.path.endsWith('/generation-jobs') && r.method === 'POST')).toBe(false)
})

it('does not list a nurse\'s late request awaiting approval as a day off the placement missed', async () => {
  const app = setup()
  const r = app.draft.roster!
  r.slots[0]!.assignment = { nurseId: 'n-1', displayName: '가상 간호사 하나', locked: false }; r.slots[0]!.status = 'FILLED'
  r.slots[1]!.assignment = { nurseId: 'n-2', displayName: '가상 간호사 둘', locked: false }; r.slots[1]!.status = 'FILLED'; app.draft.bump()
  app.draft.offRequests = [{ ...offRequest('o-1', 'n-1', r.slots[0]!.date), afterDeadline: true }, offRequest('o-2', 'n-2', r.slots[1]!.date)]
  const card = await screen.findByRole('region', { name: '반영하지 못한 희망 오프' })
  expect(card).toHaveTextContent('반영하지 못한 희망 오프 1건')
  expect(card).not.toHaveTextContent('가상 간호사 하나')
})

it('lists preferred days off the placement could not keep and opens the slot', async () => {
  const app = setup(); const user = userEvent.setup()
  const r = app.draft.roster!
  r.slots[1]!.assignment = { nurseId: 'n-1', displayName: '가상 간호사 하나', locked: false }; r.slots[1]!.status = 'FILLED'; app.draft.bump()
  app.draft.offRequests = [offRequest('o-1', 'n-1', `${app.draft.month}-02`), offRequest('o-2', 'n-2', `${app.draft.month}-02`)]
  const card = await screen.findByRole('region', { name: '반영하지 못한 희망 오프' })
  expect(card).toHaveTextContent('반영하지 못한 희망 오프 1건')
  // Placed already: the undecided-request card belongs to the readiness step only.
  expect(screen.queryByRole('region', { name: '검토할 희망 오프' })).toBeNull()
  await user.click(within(card).getByRole('button', { name: /가상 간호사 하나/ }))
  expect(screen.getByRole('region', { name: '선택한 근무 칸' })).toHaveTextContent('지금 배치: 가상 간호사 하나')
})

it('says when preferred days off could not be loaded after placement instead of hiding the card', async () => {
  const app = setup(); const user = userEvent.setup()
  const r = app.draft.roster!
  r.slots[1]!.assignment = { nurseId: 'n-1', displayName: '가상 간호사 하나', locked: false }; r.slots[1]!.status = 'FILLED'; app.draft.bump()
  app.draft.offRequests = [offRequest('o-1', 'n-1', `${app.draft.month}-02`)]
  // Every read on first load fails (StrictMode mounts twice).
  const fail = () => app.draft.failures.push({ match: '/off-requests', status: 503, body: { code: 'INTERNAL_ERROR' } })
  fail(); fail()
  const card = await screen.findByRole('region', { name: '반영하지 못한 희망 오프' })
  expect(await within(card).findByRole('alert')).toHaveTextContent('배치에 반영됐는지 확인할 수 없어요')
  await user.click(within(card).getByRole('button', { name: '다시 불러오기' }))
  await waitFor(() => expect(screen.getByRole('region', { name: '반영하지 못한 희망 오프' })).toHaveTextContent('반영하지 못한 희망 오프 1건'))
  expect(within(screen.getByRole('region', { name: '반영하지 못한 희망 오프' })).queryByRole('alert')).toBeNull()
})

it('marks the last list as possibly out of date when a refresh of preferred days off fails', async () => {
  const app = setup(); const user = userEvent.setup()
  const r = app.draft.roster!
  r.slots[1]!.assignment = { nurseId: 'n-1', displayName: '가상 간호사 하나', locked: false }; r.slots[1]!.status = 'FILLED'; app.draft.bump()
  app.draft.offRequests = [offRequest('o-1', 'n-1', `${app.draft.month}-02`)]
  const card = await screen.findByRole('region', { name: '반영하지 못한 희망 오프' })
  expect(card).toHaveTextContent('반영하지 못한 희망 오프 1건')
  app.draft.failures.push({ match: '/off-requests', status: 503, body: { code: 'INTERNAL_ERROR' } })
  await user.click(screen.getByRole('button', { name: '새로고침' }))
  expect(await within(screen.getByRole('region', { name: '반영하지 못한 희망 오프' })).findByRole('alert')).toHaveTextContent('이전에 불러온 목록이라 지금과 다를 수 있어요')
})

it('shows placed and required counts per shift under each day', async () => {
  const app = setup()
  const r = app.draft.roster!
  r.slots[1]!.assignment = { nurseId: 'n-1', displayName: '가상 간호사 하나', locked: false }; r.slots[1]!.status = 'FILLED'; app.draft.bump()
  expect(await screen.findByLabelText(`${dayLabel(`${app.draft.month}-02`)} 인원 D 1/1`)).toBeInTheDocument()
  expect(screen.getByLabelText(`${dayLabel(`${app.draft.month}-01`)} 인원 D 0/1`)).toBeInTheDocument()
})
