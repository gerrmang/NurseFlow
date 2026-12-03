import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { setupApp } from '../test/harness'
import { json, USER_A } from '../test/fakeAuthServer'
import { WARD_1 } from '../test/fakeInvitationBackend'
import { FakeDraftServer } from '../test/draftFixtures'
import { dayLabel } from '../draft/flow'

const path = `/wards/${WARD_1.wardId}/draft-roster`
function nextMonth() { const d = new Date(); d.setDate(1); d.setMonth(d.getMonth() + 1); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}` }
/** One nurse placed so the page is on the problem-slot step. */
function placeFirst(draft: FakeDraftServer) {
  const r = draft.roster!
  r.slots.push({ ...r.slots[1]!, slotId: 's-placed', assignment: { nurseId: 'n-1', displayName: '가상 간호사 하나', locked: false }, status: 'FILLED' })
  draft.bump()
}
function setup(options: { draft?: boolean } = {}) {
  const draft = new FakeDraftServer(nextMonth())
  if (options.draft !== false) { draft.draft(); placeFirst(draft) }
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

async function openConfirm(user: ReturnType<typeof userEvent.setup>) {
  const open = await screen.findByRole('button', { name: '공개 전 확인' })
  await waitFor(() => expect(open).toBeEnabled())
  await user.click(open)
  return screen.getByRole('dialog', { name: '확정 전 확인' })
}
async function ackAll(user: ReturnType<typeof userEvent.setup>, dialog: HTMLElement) {
  for (const name of [/^빈 칸 모두 확인/, /선임 빈 칸 모두 확인/, /목표 시간 부족 모두 확인/]) await user.click(within(dialog).getByRole('checkbox', { name }))
}
function failNextConfirm(app: { draft: FakeDraftServer }) {
  const handle = app.draft.handle
  app.draft.handle = async (input, init) => {
    const res = await handle(input, init)
    if (input.endsWith('/confirm')) { app.draft.handle = handle; return json(503, { code: 'INTERNAL_ERROR' }) }
    return res
  }
}

it('shows what to set up first, with a link, and keeps the rest folded', async () => {
  const app = setup({ draft: false }); const user = userEvent.setup()
  app.draft.readinessItems = [...app.draft.readinessItems, { key: 'STAFF', status: 'MISSING', blocking: true, message: '편성 대상 간호사가 없어요.', missing: [] }]
  const card = await screen.findByRole('region', { name: '설정 준비 상태' })
  const must = within(card).getByRole('list', { name: '먼저 설정할 항목' })
  expect(must).toHaveTextContent('편성 대상 간호사가 없어요.')
  expect(within(must).getByRole('link', { name: '구성원 관리로 가기' })).toHaveAttribute('href', `/wards/${WARD_1.wardId}/staff`)
  expect(screen.getByRole('button', { name: /초안 만들기$/ })).toBeDisabled()
  expect(card).not.toHaveTextContent('Night 정책을 저장하지 않아 기본값을 써요.')
  await user.click(within(card).getByRole('button', { name: '참고할 항목 2개 보기' }))
  expect(within(card).getByRole('list', { name: '참고할 항목' })).toHaveTextContent('Night 정책을 저장하지 않아 기본값을 써요.')
  expect(card).not.toHaveTextContent('D/E/N 근무 유형이 있어요.')
})

it('lets the admin create a draft when only demand is missing', async () => {
  const app = setup({ draft: false })
  app.draft.readinessItems = [...app.draft.readinessItems, { key: 'REQUIREMENTS', status: 'MISSING', blocking: true, message: '필요 인원이 없어요.', missing: [] }]
  const card = await screen.findByRole('region', { name: '설정 준비 상태' })
  expect(card).toHaveTextContent('초안을 만들 준비가 됐어요.')
  expect(screen.getByRole('button', { name: /초안 만들기$/ })).toBeEnabled()
})

it('folds senior shortage and Night diagnostics behind one toggle', async () => {
  setup(); const user = userEvent.setup()
  const details = await screen.findByRole('region', { name: '자세한 점검' })
  expect(within(details).queryByRole('region', { name: 'Night 진단' })).toBeNull()
  await user.click(within(details).getByRole('button', { name: '자세한 점검 보기' }))
  const precheck = within(details).getByRole('region', { name: '자동배치 전 점검' })
  expect(within(precheck).getByRole('list', { name: '선임 부족 예상' })).toHaveTextContent('가상 A팀 Night')
  const night = within(details).getByRole('region', { name: 'Night 진단' })
  expect(night).toHaveTextContent('Night 전담 인원 1/2명 · 부족')
  expect(within(night).getByRole('list', { name: 'Night 확인 필요 간호사' })).toHaveTextContent('전담 최소 Night까지 3회 부족')
  expect(night).toHaveTextContent('SOF 0/1일')
})

it('publishes only after each item is checked and then shows the published result', async () => {
  const app = setup(); const user = userEvent.setup()
  const m = Number(app.draft.month.slice(5, 7))
  const dialog = await openConfirm(user)
  expect(document.querySelector('[aria-current=step]')).toHaveTextContent('확정·공개')
  const publish = within(dialog).getByRole('button', { name: `${m}월 근무표 공개하기` })
  expect(publish).toBeDisabled()
  await user.click(within(dialog).getByRole('checkbox', { name: /^빈 칸 모두 확인/ }))
  await user.click(within(dialog).getByRole('checkbox', { name: /선임 필수 칸이 비어 있어요/ }))
  expect(publish).toBeDisabled()
  await user.click(within(dialog).getByRole('checkbox', { name: /가상 간호사 둘 목표 160시간 · 환산 152시간 · 8시간 부족/ }))
  expect(publish).toBeEnabled()
  await user.click(publish)
  const result = await screen.findByRole('region', { name: '공개 완료' })
  expect(result).toHaveTextContent('간호사 달력에 바로 보여요')
  expect(result).not.toHaveTextContent('revision')
  expect(within(result).getByRole('link', { name: '공개 근무표 보기' })).toHaveAttribute('href', `/wards/${WARD_1.wardId}/published-roster?month=${app.draft.month}`)
  expect(screen.queryByRole('dialog')).toBeNull()
  expect(screen.getByText('공개됨')).toBeInTheDocument()
  expect(app.draft.published).toBe(true)
  expect(app.draft.requests.filter(r => r.path.endsWith('/confirm'))).toHaveLength(1)
})

it('explains a blocking rule violation and keeps publishing disabled', async () => {
  const app = setup(); const user = userEvent.setup()
  app.draft.blocking = [{ code: 'REST_AFTER_NIGHT', severity: 'HARD', message: 'Night 다음 날에는 휴식이 필요합니다.', affectedDate: `${app.draft.month}-02` }]
  const dialog = await openConfirm(user)
  expect(within(dialog).getByRole('alert')).toHaveTextContent('지켜야 하는 근무 규칙을 어긴 곳이 1곳')
  expect(within(dialog).getByRole('alert')).toHaveTextContent(dayLabel(`${app.draft.month}-02`))
  expect(within(dialog).getByRole('button', { name: /근무표 공개하기/ })).toBeDisabled()
})

it('keeps a refused publish inside the dialog with a way back to the problem slots', async () => {
  const app = setup(); const user = userEvent.setup()
  const dialog = await openConfirm(user)
  await ackAll(user, dialog)
  app.draft.blocking = [{ code: 'REST_AFTER_NIGHT', severity: 'HARD', message: 'Night 다음 날에는 휴식이 필요합니다.', affectedDate: `${app.draft.month}-02` }]
  await user.click(within(dialog).getByRole('button', { name: /근무표 공개하기/ }))
  const failure = await within(screen.getByRole('dialog')).findByText(/공개하지 못했어요/)
  expect(failure).toBeInTheDocument()
  await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: '문제 칸으로 돌아가기' }))
  expect(screen.queryByRole('dialog')).toBeNull()
  expect(screen.getByRole('region', { name: '문제 칸' })).toBeInTheDocument()
})

it('locks editing after an unknown publish and recovers with the same request', async () => {
  const app = setup(); const user = userEvent.setup()
  const dialog = await openConfirm(user)
  await ackAll(user, dialog)
  failNextConfirm(app)
  await user.click(within(dialog).getByRole('button', { name: /근무표 공개하기/ }))
  const recover = await screen.findByRole('button', { name: '확정 결과 다시 확인' })
  expect(screen.queryByRole('dialog')).toBeNull()
  expect(screen.getByRole('button', { name: '다음 달' })).toBeDisabled()
  await user.click(recover)
  expect(await screen.findByRole('region', { name: '공개 완료' })).toBeInTheDocument()
  const [first, second] = app.draft.requests.filter(r => r.path.endsWith('/confirm'))
  expect(second!.headers['idempotency-key']).toBe(first!.headers['idempotency-key'])
  await waitFor(() => expect(screen.getByRole('button', { name: '다음 달' })).toBeEnabled())
})

it('keeps the publish recovery after a reload shows the draft already published', async () => {
  const app = setup(); const user = userEvent.setup()
  const dialog = await openConfirm(user)
  await ackAll(user, dialog)
  failNextConfirm(app)
  await user.click(within(dialog).getByRole('button', { name: /근무표 공개하기/ }))
  await screen.findByRole('region', { name: '공개 결과 확인 필요' })
  await user.click(screen.getByRole('button', { name: '새로고침' }))
  // The server already published, so the draft is gone; the recovery must stay and creating a new draft must wait.
  expect(await screen.findByRole('region', { name: '준비 확인' })).toBeInTheDocument()
  const pending = screen.getByRole('region', { name: '공개 결과 확인 필요' })
  expect(screen.getByRole('button', { name: /초안 만들기$/ })).toBeDisabled()
  await user.click(within(pending).getByRole('button', { name: '확정 결과 다시 확인' }))
  expect(await screen.findByRole('region', { name: '공개 완료' })).toBeInTheDocument()
  expect(screen.queryByRole('region', { name: '공개 결과 확인 필요' })).toBeNull()
  await waitFor(() => expect(screen.getByRole('button', { name: '다음 달' })).toBeEnabled())
})

it('re-reads a failed confirmation check on refresh even when the revision is unchanged', async () => {
  const app = setup(); const user = userEvent.setup()
  app.draft.failures.push({ match: '/confirmation-check', status: 500, body: { code: 'INTERNAL_ERROR' } })
  expect(await screen.findByText('공개 전 확인 항목을 불러오지 못했어요. 새로고침해 주세요.')).toBeInTheDocument()
  expect(screen.getByRole('button', { name: '공개 전 확인' })).toBeDisabled()
  await user.click(screen.getByRole('button', { name: '새로고침' }))
  const dialog = await openConfirm(user)
  expect(within(dialog).getByRole('checkbox', { name: /^빈 칸 모두 확인/ })).toBeInTheDocument()
})

it('lists the slot the server names for a rule violation as a problem slot, also under the filter', async () => {
  const app = setup(); const user = userEvent.setup()
  // The placed slot is on day 2; an approved leave there makes the server block publishing.
  app.draft.blocking = [{ code: 'REST_DAY_CONFLICT', severity: 'HARD', message: '승인된 연차와 겹치는 배치예요.', affectedDate: `${app.draft.month}-02` }]
  app.draft.ruleSlots = { 's-placed': app.draft.blocking }
  const problems = await screen.findByRole('region', { name: '문제 칸' })
  const rules = await within(problems).findByRole('list', { name: '규칙 위반 칸' })
  expect(problems).toHaveTextContent('꼭 고쳐야 할 규칙 위반 1건')
  const row = within(rules).getByRole('button', { name: /가상 간호사 하나.*규칙 위반/ })
  await user.click(screen.getByRole('checkbox', { name: '문제 칸만 보기' }))
  expect(screen.getByRole('button', { name: `${dayLabel(`${app.draft.month}-02`)} D 가상 간호사 하나` })).toBeInTheDocument()
  await user.click(row)
  const panel = screen.getByRole('region', { name: '선택한 근무 칸' })
  expect(panel).toHaveTextContent(dayLabel(`${app.draft.month}-02`))
  expect(within(panel).getByRole('alert')).toHaveTextContent('승인된 연차와 겹치는 배치예요.')
  expect(within(panel).getByRole('button', { name: '배치 해제' })).toBeInTheDocument()
})

it('goes from a refused publish straight to the slot to fix', async () => {
  const app = setup(); const user = userEvent.setup()
  const dialog = await openConfirm(user)
  await ackAll(user, dialog)
  app.draft.blocking = [{ code: 'REST_DAY_CONFLICT', severity: 'HARD', message: '승인된 연차와 겹치는 배치예요.', affectedDate: `${app.draft.month}-02` }]
  app.draft.ruleSlots = { 's-placed': app.draft.blocking }
  await user.click(within(dialog).getByRole('button', { name: /근무표 공개하기/ }))
  const go = await within(screen.getByRole('dialog')).findByRole('button', { name: `${dayLabel(`${app.draft.month}-02`)} 칸 고치러 가기` })
  await user.click(go)
  expect(screen.queryByRole('dialog')).toBeNull()
  expect(screen.getByRole('region', { name: '선택한 근무 칸' })).toHaveTextContent('지금 배치: 가상 간호사 하나')
})

it('shows the published state only for the month it was published, and leads on to the next month', async () => {
  const app = setup(); const user = userEvent.setup()
  const m = Number(app.draft.month.slice(5, 7))
  const dialog = await openConfirm(user)
  await ackAll(user, dialog)
  await user.click(within(dialog).getByRole('button', { name: `${m}월 근무표 공개하기` }))
  const done = await screen.findByRole('region', { name: '공개 완료' })
  await user.click(within(done).getByRole('button', { name: `${m % 12 + 1}월 근무표 만들기` }))
  expect(await screen.findByRole('region', { name: '준비 확인' })).toBeInTheDocument()
  expect(screen.queryByRole('region', { name: '공개 완료' })).toBeNull()
  expect(screen.getByText('초안 없음')).toBeInTheDocument()
  expect(screen.getByRole('button', { name: /초안 만들기$/ })).toBeEnabled()
  // Coming back to the published month still shows what happened there.
  await user.click(screen.getByRole('button', { name: '이전 달' }))
  expect(await screen.findByRole('region', { name: '공개 완료' })).toBeInTheDocument()
})

it('sends a readiness fix back to the same month of the roster flow', async () => {
  const app = setup({ draft: false }); const user = userEvent.setup()
  app.draft.readinessItems = [...app.draft.readinessItems, { key: 'STAFF', status: 'MISSING', blocking: true, message: '편성 대상 간호사가 없어요.', missing: [] }]
  await user.click(await screen.findByRole('button', { name: '다음 달' }))
  const later = (() => { const [y, m] = app.draft.month.split('-').map(Number) as [number, number]; const d = new Date(Date.UTC(y, m, 1)); return `${d.getUTCFullYear()}-${String(d.getUTCMonth() + 1).padStart(2, '0')}` })()
  await waitFor(() => expect(screen.getByLabelText('대상 월')).toHaveValue(later))
  await user.click(await screen.findByRole('link', { name: '구성원 관리로 가기' }))
  const back = await screen.findByRole('button', { name: '설정 닫기' })
  expect(screen.getByRole('dialog')).toHaveTextContent(`${later.slice(0, 4)}년 ${Number(later.slice(5, 7))}월 근무표 설정`)
  // Closing does not ask again: the panel closes at once and the roster stays on the same month.
  await user.click(back)
  expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  await waitFor(() => expect(screen.getByLabelText('대상 월')).toHaveValue(later))
})

it('never marks a slot as breaking a rule from the date alone', async () => {
  const app = setup(); const user = userEvent.setup()
  // The server blocks publishing for day 2 but names no slot (e.g. a rule about the day, not one assignment).
  app.draft.blocking = [{ code: 'REST_DAY_CONFLICT', severity: 'HARD', message: '승인된 연차와 겹치는 배치예요.', affectedDate: `${app.draft.month}-02` }]
  const problems = await screen.findByRole('region', { name: '문제 칸' })
  expect(await within(problems).findByText('꼭 고쳐야 할 규칙 위반 1건')).toBeInTheDocument()
  expect(within(problems).queryByRole('list', { name: '규칙 위반 칸' })).toBeNull()
  expect(problems).toHaveTextContent('어느 칸이 어긋났는지 불러오지 못했어요.')
  const dialog = await openConfirm(user)
  expect(within(dialog).queryByRole('button', { name: /칸 고치러 가기/ })).toBeNull()
})

it('drops the admin-only draft when a review read is refused for access', async () => {
  const app = setup(); const user = userEvent.setup()
  await screen.findByRole('region', { name: '문제 칸' })
  // Admin access is revoked: the server refuses the change check on the next read.
  app.draft.failures.push({ match: '/changes', status: 403, body: { code: 'WARD_ADMIN_REQUIRED' } })
  await user.click(screen.getByRole('button', { name: '새로고침' }))
  expect(await screen.findByText('초안 편집은 병동 관리자만 할 수 있어요.')).toBeInTheDocument()
  expect(screen.queryByRole('region', { name: '문제 칸' })).toBeNull()
  expect(screen.queryByRole('button', { name: /가상 간호사 하나/ })).toBeNull()
  expect(screen.queryByRole('button', { name: '공개 전 확인' })).toBeNull()
})

it.each([['희망 오프 검토하기'], ['휴일 달력 확인하기']])('opens monthly settings (%s) on the draft month, not the page default', async link => {
  const app = setup({ draft: false }); const user = userEvent.setup()
  app.draft.readinessItems = [...app.draft.readinessItems, { key: 'HOLIDAY_CALENDAR', status: 'WARNING', blocking: false, message: '휴일 달력을 확인해 주세요.', missing: [] }]
  await user.click(await screen.findByRole('button', { name: '다음 달' }))
  const later = (() => { const [y, m] = app.draft.month.split('-').map(Number) as [number, number]; const d = new Date(Date.UTC(y, m, 1)); return `${d.getUTCFullYear()}-${String(d.getUTCMonth() + 1).padStart(2, '0')}` })()
  await waitFor(() => expect(screen.getByLabelText('대상 월')).toHaveValue(later))
  await user.click(await screen.findByRole('button', { name: /참고할 항목 \d+개 보기/ }))
  await user.click(await screen.findByRole('link', { name: link }))
  await screen.findByRole('dialog', { name: /설정$/ })
  // The settings page asks for the draft's month first (the holiday page reads its calendar by month).
  if (link === '휴일 달력 확인하기') await waitFor(() => expect(app.draft.requests.filter(r => r.path.endsWith('/holiday-calendar')).at(-1)?.month).toBe(later))
  else await waitFor(() => expect(screen.getAllByLabelText('대상 월').every(input => (input as HTMLInputElement).value === later)).toBe(true))
})
