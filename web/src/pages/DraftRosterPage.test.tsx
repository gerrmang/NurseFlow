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

function emptySetup() { const app=setup({draft:false}); app.draft.draft(0); return app }

it('links admins to the draft page from the ward more menu', async () => {
  const app = setup(); act(() => app.navigate(path.replace('/draft-roster', '/more')))
  expect(await screen.findByRole('link', { name: '근무표 만들기' })).toHaveAttribute('href', path)
})

it('applies one daily baseline to the entire month after preview', async()=>{
 const app=setup({draft:false}),user=userEvent.setup()
 await user.click(await screen.findByRole('button',{name:Number(app.draft.month.slice(5,7))+'월 초안 만들기'}))
 const input=await screen.findByRole('spinbutton',{name:'가상 A팀 D 기본 인원'})
 await waitFor(()=>expect(input).toBeEnabled())
 fireEvent.change(input,{target:{value:'2'}})
 await user.click(screen.getByRole('button',{name:'이번 달 적용 미리보기'}))
 await user.click(screen.getByRole('button',{name:'확인하고 이번 달 적용'}))
 expect(await screen.findByRole('region',{name:'자동배치'})).toBeInTheDocument()
 expect(app.draft.savedRequirements).toHaveLength(new Date(Number(app.draft.month.slice(0,4)),Number(app.draft.month.slice(5,7)),0).getDate())
 expect(app.draft.savedRequirements!.every(r=>r.requiredCount===2&&r.teamId==='t-a')).toBe(true)
})

it('blocks baseline counts outside the server range',async()=>{
 const app=emptySetup(),input=await screen.findByRole('spinbutton',{name:'가상 A팀 D 기본 인원'})
 await waitFor(()=>expect(input).toBeEnabled());fireEvent.change(input,{target:{value:'101'}})
 expect(await screen.findByRole('alert')).toHaveTextContent('0~100명')
 expect(screen.getByRole('button',{name:'이번 달 적용 미리보기'})).toBeDisabled()
 expect(app.draft.savedRequirements).toBeNull()
})

it('keeps a date exception when applying the baseline',async()=>{
 const app=emptySetup(),user=userEvent.setup(),input=await screen.findByRole('spinbutton',{name:'가상 A팀 D 기본 인원'})
 await waitFor(()=>expect(input).toBeEnabled());fireEvent.change(input,{target:{value:'2'}})
 await user.click(screen.getByText(/날짜별 예외 ·/))
 fireEvent.change(screen.getByLabelText('가상 A팀 D'),{target:{value:'4'}})
 await user.click(screen.getByRole('button',{name:'이번 달 적용 미리보기'}));await user.click(screen.getByRole('button',{name:'확인하고 이번 달 적용'}))
 await screen.findByRole('region',{name:'자동배치'})
 expect(app.draft.savedRequirements!.find(r=>r.date===app.draft.month+'-01')?.requiredCount).toBe(4)
 expect(app.draft.savedRequirements!.find(r=>r.date===app.draft.month+'-02')?.requiredCount).toBe(2)
})

it('shows candidate reasons and assigns from the calendar', async () => {
  const app = setup(); const user = userEvent.setup()
  app.draft.roster!.slots[1]!.assignment = { nurseId: 'n-2', displayName: '가상 간호사 둘', locked: false }; app.draft.roster!.slots[1]!.status = 'FILLED'; app.draft.bump()
  const month = app.draft.month
  await user.click(await screen.findByRole('button', { name: `${dayLabel(`${month}-01`)} 인원 D 0/1` }))
  const panel = screen.getByRole('region', { name: '선택한 근무 칸' })
  const allowed = await within(panel).findByRole('list', { name: '배치 가능한 간호사' })
  expect(allowed).toHaveTextContent('가상 간호사 하나')
  await user.click(within(panel).getByRole('button', { name: '배치할 수 없는 1명 이유 보기' }))
  expect(within(panel).getByRole('list', { name: '배치할 수 없는 간호사' })).toHaveTextContent('Night 다음 날에는 휴식이 필요합니다.')
  await user.click(within(allowed).getByRole('button', { name: '배치' }))
  expect(await screen.findByLabelText(`${dayLabel(`${month}-01`)} 인원 D 1/1`)).toBeInTheDocument()
  expect(screen.getByRole('button', { name: `가상 간호사 하나 ${dayLabel(`${month}-01`)} D` })).toBeInTheDocument()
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
  // Only the dates with empty slots stay in the grid.
  await user.click(screen.getByRole('button', { name: '미충원 2칸만 보기' }))
  expect(screen.queryByLabelText(`${dayLabel(`${month}-01`)} 인원 D 1/1`)).toBeNull()
  expect(screen.getByRole('button', { name: `${dayLabel(`${month}-02`)} 인원 D 0/1` })).toBeInTheDocument()
})

it('explains a conflict in plain words and requires checking the latest roster', async () => {
  const app = setup(); const user = userEvent.setup()
  app.draft.roster!.slots[0]!.assignment = { nurseId: 'n-1', displayName: '가상 간호사 하나', locked: false }; app.draft.roster!.slots[0]!.status = 'FILLED'; app.draft.bump()
  const month = app.draft.month
  await user.click(await screen.findByRole('button', { name: `${dayLabel(`${month}-02`)} 인원 D 0/1` }))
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
  expect(screen.getByRole('button', { name: '자동 배치' })).toHaveClass('secondary')
  expect(screen.getByRole('button', { name: '검토·확정' })).toBeInTheDocument()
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
  const a = await screen.findByRole('button', { name: `${dayLabel(`${month}-01`)} 인원 D 1/2` })
  expect(screen.getByRole('rowheader', { name: /가상 간호사 둘/ })).toHaveTextContent('가상 B팀')
  expect(screen.getByRole('button', { name: '가상 B팀' })).toHaveAttribute('aria-pressed', 'false')
  await user.click(a)
  expect(screen.getByRole('region', { name: '선택한 근무 칸' })).toHaveTextContent('가상 A팀')
})

it('keeps the calendar and publish check when nobody is placed, so the first placement can be made by hand', async () => {
  const app = setup(); const user = userEvent.setup()
  const month = app.draft.month
  expect(await screen.findByRole('region', { name: '자동배치' })).toHaveTextContent('직접 배치할 수도 있어요')
  expect(screen.getByRole('button', { name: '검토·확정' })).toBeInTheDocument()
  await user.click(screen.getByRole('button', { name: `${dayLabel(`${month}-02`)} 인원 D 0/1` }))
  const allowed = await within(screen.getByRole('region', { name: '선택한 근무 칸' })).findByRole('list', { name: '배치 가능한 간호사' })
  await user.click(within(allowed).getByRole('button', { name: '배치' }))
  expect(await screen.findByRole('button', { name: `가상 간호사 하나 ${dayLabel(`${month}-02`)} D` })).toBeInTheDocument()
  // Unassigning the last placement leaves the calendar where it is.
  await user.click(screen.getByRole('button', { name: '배치 해제' }))
  expect(await screen.findByRole('button', { name: `${dayLabel(`${month}-02`)} 인원 D 0/1` })).toBeInTheDocument()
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
  expect(screen.getByRole('button', { name: `${dayLabel(`${app.draft.month}-02`)} 인원 D 0/1` })).toBeEnabled()
}, 10000)

it('saves next month defaults without changing the current draft',async()=>{
 const app=emptySetup(),user=userEvent.setup(),input=await screen.findByRole('spinbutton',{name:'가상 A팀 D 기본 인원'})
 await waitFor(()=>expect(input).toBeEnabled());fireEvent.change(input,{target:{value:'3'}})
 await user.click(screen.getByRole('button',{name:'다음 달 기본값 저장'}))
 expect(await screen.findByText('다음 달부터 사용할 기본값을 저장했어요.')).toBeInTheDocument()
 expect(app.draft.demandTemplate.rows.find(r=>r.shiftTypeId==='t-d')?.requiredCount).toBe(3)
 expect(app.draft.savedRequirements).toBeNull()
})

it('does not allow writes before shift and holiday settings load',async()=>{
 const app=emptySetup();app.draft.shiftTypesDown=true
 expect(await screen.findByText('필요 인원 설정을 불러오지 못했어요.')).toBeInTheDocument()
 expect(screen.getByRole('button',{name:'다음 달 기본값 저장'})).toBeDisabled()
 expect(app.draft.savedRequirements).toBeNull()
})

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

const offRequest = (requestId: string, nurseId: string, date: string, status: 'SUBMITTED' | 'CONFIRMED' = 'SUBMITTED') => ({ requestId, nurseId, date, status, source: 'NURSE' as const, submittedAt: '2026-11-01T00:00:00Z', afterDeadline: false, decidedAt: null })
