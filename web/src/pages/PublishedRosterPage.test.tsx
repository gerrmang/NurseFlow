import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { setupApp } from '../test/harness'
import { json, USER_A, USER_B } from '../test/fakeAuthServer'
import { WARD_1 } from '../test/fakeInvitationBackend'
import type { OffRequest } from '../api/offRequestApi'
import { OFF_ITEM } from '../test/offRequestFixtures'

const path = `/wards/${WARD_1.wardId}/published-roster`
function setup(options: { admin?: boolean; permission?: boolean; code?: string; status?: number; empty?: boolean; multipleNurses?: boolean; teams?: boolean; teamName?: string; at?: string; offs?: (Pick<OffRequest, 'requestId' | 'date' | 'status'> & Partial<Pick<OffRequest, 'nurseId'>>)[]; offFailure?: boolean } = {}) {
  const requests: string[] = []
  let failure = options.code
  let offFailure = !!options.offFailure
  const offReads: string[] = []
  let reverseSlots = false
  let offs = options.offs ?? []
  const app = setupApp(options.at ?? path, { configure: ({ server, backend }) => {
    server.signInAs(USER_A)
    const base = backend.fetch
    vi.spyOn(backend, 'fetch').mockImplementation(async (input, init) => {
      if (input.endsWith('/wards')) return json(200, { items: [{ ...WARD_1, roles: [options.admin ? 'WARD_ADMIN' : 'WARD_MEMBER'], canViewWardCalendar: options.permission !== false }] })
      if (input.includes('/off-requests?')) {
        offReads.push(input)
        if (offFailure) return json(503, { code: 'SERVICE_UNAVAILABLE' })
        const month = new URL(input, 'http://local').searchParams.get('month')!
        const items = offs.filter(o => o.date.startsWith(`${month}-`)).map(o => ({ ...OFF_ITEM, ...o }))
        return json(200, { items, deadline: `${month}-01T00:00:00Z`, monthlyLimit: 4 })
      }
      if (input.includes('/published-rosters')) {
        requests.push(input)
        if (failure) return json(options.status ?? 404, { code: failure })
        const month = new URL(input, 'http://local').searchParams.get('month')!
        const common = { wardId: WARD_1.wardId, month, revision: 4, timeZone: 'Asia/Seoul' }
        const start = `${month}-01T13:00:00Z`, end = `${month}-01T22:00:00Z`
        const slots = [
            { slotId: '1', date: `${month}-01`, shiftCode: '가상N', shiftKind: 'NIGHT', startAt: start, endAt: end, status: 'FILLED', assignment: { nurseId: 'a', displayName: '가상 간호사', locked: false } },
            { slotId: '2', date: `${month}-01`, shiftCode: '가상N', shiftKind: 'NIGHT', startAt: start, endAt: end, status: 'UNFILLED', assignment: null },
          ]
        if (options.multipleNurses) {
          slots.unshift({ ...slots[0]!, slotId: '3', assignment: { nurseId: 'b', displayName: '가상 나', locked: false } })
          slots.push({ ...slots[0]!, slotId: '4', shiftCode: '가상D', assignment: { nurseId: 'c', displayName: '가상 간호사', locked: false } })
        }
        return input.includes('/mine?') ? json(200, { ...common, assignments: options.empty ? [] : [{ date: `${month}-01`, shiftType: '가상N', startsAt: start, endsAt: end }],
            restDays: options.empty ? [] : [{ date: `${month}-03`, kind: 'OF' }], leaveDays: options.empty ? [] : [{ date: `${month}-04`, kind: 'APPROVED_LEAVE' }] })
          : json(200, { ...common, staffing: { required: slots.length, assigned: slots.length - 1, unfilled: 1, hardRuleViolations: 0 }, slots: reverseSlots ? slots.reverse() : slots,
            restDays: [{ nurseId: 'a', displayName: '가상 간호사', date: `${month}-02`, kind: 'OF' }],
            leaveDays: [{ nurseId: 'a', displayName: '가상 간호사', date: `${month}-04`, kind: 'APPROVED_LEAVE' }],
            ...(options.teams ? { members: [{ nurseId: 'c', displayName: '가상 간호사', teamId: 't-b', teamName: options.teamName ?? '가상 B팀' }, { nurseId: 'b', displayName: '가상 나', teamId: 't-b', teamName: options.teamName ?? '가상 B팀' },
              { nurseId: 'a', displayName: '가상 간호사', teamId: null, teamName: null }, { nurseId: 'd', displayName: '가상 새 간호사', teamId: null, teamName: null }] } : {}) })
      }
      return base(input, init)
    })
  } })
  return { ...app, requests, offReads, recoverOff: () => { offFailure = false }, failOff: () => { offFailure = true }, setOffs: (next: typeof offs) => { offs = next }, recover: () => { failure = undefined }, reverseSlots: () => { reverseSlots = true } }
}

it('offers published roster entry from the ward home tab bar', async () => {
  const app = setup(); act(() => app.navigate(path.replace('/published-roster', '')))
  expect(await screen.findByRole('link', { name: '내 근무표' })).toHaveAttribute('href', path)
})
it('renders own night shift with ward timezone, selected date details, a stated OF and unassigned days apart', async () => {
  setup()
  const section = await screen.findByRole('region', { name: '본인 공개 근무표' })
  expect(section).not.toHaveTextContent('Asia/Seoul')
  expect(section).not.toHaveTextContent('revision')
  const month = (screen.getByLabelText('대상 월') as HTMLInputElement).value
  // Today is selected first when it falls in the month, so pick the fixture day explicitly.
  await userEvent.setup().click(screen.getByRole('button', { name: `${month}-01 보기` }))
  expect(within(screen.getByRole('region', { name: '선택 날짜 근무' })).getByText(`22:00 → ${month}-02 07:00`)).toBeInTheDocument()
  expect(screen.getByRole('button', { name: `${month}-01 보기` })).not.toHaveTextContent('OF')
  // Only the day the server states as OF shows OF; a day with neither is unassigned, never inferred as OFF.
  expect(screen.getByRole('button', { name: `${month}-03 보기` })).toHaveTextContent('OF')
  expect(screen.getByRole('button', { name: `${month}-02 보기` })).not.toHaveTextContent('OF')
  expect(within(screen.getByRole('button', { name: `${month}-02 보기` })).getByLabelText('미배정')).toBeInTheDocument()
  await userEvent.setup().click(screen.getByRole('button', { name: `${month}-03 보기` }))
  expect(screen.getByRole('region', { name: '선택 날짜 근무' })).toHaveTextContent('오프예요. 쉬는 날이에요.')
  await userEvent.setup().click(screen.getByRole('button', { name: `${month}-02 보기` }))
  expect(screen.getByRole('region', { name: '선택 날짜 근무' })).toHaveTextContent('미배정이에요.')
  // Approved leave shows as VY, not as an unassigned day.
  const leaveDay = screen.getByRole('button', { name: `${month}-04 보기` })
  expect(leaveDay).toHaveTextContent('VY'); expect(within(leaveDay).queryByLabelText('미배정')).toBeNull()
  await userEvent.setup().click(leaveDay)
  expect(screen.getByRole('region', { name: '선택 날짜 근무' })).toHaveTextContent('승인된 휴가(VY)예요.')
  expect(screen.getByRole('region', { name: '선택 날짜 근무' })).not.toHaveTextContent('미배정')
})
it('renders full roster for admin including unfilled slots and supports date selection', async () => {
  const app = setup({ admin: true }); const user = userEvent.setup()
  const section = await screen.findByRole('region', { name: '병동 전체 공개 근무표' })
  expect(section).toHaveTextContent('필요 2 · 배치 1 · 미충원 1')
  const month = (screen.getByLabelText('대상 월') as HTMLInputElement).value
  // The unfilled slot is marked as 미충원, apart from the OFF a nurse has.
  expect(screen.getByRole('button', { name: `${month}-01 보기` })).toHaveTextContent('미충원 1')
  expect(screen.getByRole('button', { name: `${month}-02 보기` })).not.toHaveTextContent('미충원')
  await user.click(screen.getByRole('button', { name: `${month}-01 보기` }))
  expect(screen.getByRole('region', { name: '선택 날짜 근무' })).toHaveTextContent('가상 간호사')
  expect(screen.getByRole('region', { name: '선택 날짜 근무' })).toHaveTextContent('미충원')
  await user.click(screen.getByRole('button', { name: `${month}-02 보기` }))
  const day = screen.getByRole('region', { name: '선택 날짜 근무' })
  expect(day).toHaveTextContent('표시할 근무가 없습니다.')
  expect(within(day).getByLabelText('이날 오프')).toHaveTextContent('오프 1명')
  expect(within(day).getByLabelText('이날 오프')).toHaveTextContent('가상 간호사')
  // The month table shows OF, unassigned and the unfilled count in separate forms.
  const row = within(screen.getByRole('table')).getByRole('rowheader', { name: '가상 간호사' }).parentElement!
  const cells = within(row).getAllByRole('cell')
  expect(cells[0]).toHaveTextContent('가상N'); expect(cells[1]).toHaveTextContent('OF'); expect(within(cells[2]!).getByLabelText('미배정')).toBeInTheDocument()
  expect(cells[3]).toHaveTextContent('VY'); expect(within(cells[3]!).queryByLabelText('미배정')).toBeNull()
  await user.click(screen.getByRole('button', { name: `${month}-04 보기` }))
  expect(within(screen.getByRole('region', { name: '선택 날짜 근무' })).getByLabelText('이날 휴가')).toHaveTextContent('휴가 1명')
  const unfilledRow = within(screen.getByRole('table')).getByRole('rowheader', { name: '미충원' }).parentElement!
  expect(within(unfilledRow).getAllByRole('cell')[0]).toHaveTextContent('1')
  expect(app.requests.every(request => !request.includes('/mine?'))).toBe(true)
})
it('hides ward tab without permission, including for an admin', async () => {
  setup({ permission: false, admin: true, empty: true })
  expect(await screen.findByText(/월에 배정된 근무가 없어요/)).toBeInTheDocument()
  expect(screen.queryByRole('button', { name: '병동 전체' })).not.toBeInTheDocument()
  expect(screen.queryByRole('list', { name: '같은 근무' })).not.toBeInTheDocument()
})
it('keeps nurse rows in name and ID order when the slot response is reversed', async () => {
  const app = setup({ admin: true, multipleNurses: true })
  await screen.findByRole('region', { name: '병동 전체 공개 근무표' })
  // The last row counts unfilled slots, not a nurse.
  const rows = () => within(screen.getByRole('table')).getAllByRole('rowheader').filter(row => row.textContent !== '미충원')
  expect(rows().map(row => row.textContent)).toEqual(['가상 간호사', '가상 간호사', '가상 나'])
  const firstDayCodes = () => rows().map(row => within(row.parentElement!).getAllByRole('cell')[0]!.textContent)
  expect(firstDayCodes()).toEqual(['가상N', '가상D', '가상N'])
  app.reverseSlots()
  await userEvent.click(screen.getByRole('button', { name: '새로고침' }))
  await screen.findByRole('region', { name: '병동 전체 공개 근무표' })
  expect(rows().map(row => row.textContent)).toEqual(['가상 간호사', '가상 간호사', '가상 나'])
  expect(firstDayCodes()).toEqual(['가상N', '가상D', '가상N'])
})
it('groups the ward table by team in the order the server gives', async () => {
  setup({ admin: true, multipleNurses: true, teams: true })
  await screen.findByRole('region', { name: '병동 전체 공개 근무표' })
  const heads = within(screen.getByRole('table')).getAllByRole('rowheader').map(row => row.textContent).filter(text => text !== '미충원')
  // The admin's order inside the team wins over the name; a nurse with nothing published yet still gets a row.
  expect(heads).toEqual(['가상 B팀 2명', '가상 간호사', '가상 나', '팀 없음 2명', '가상 간호사', '가상 새 간호사'])
  const sameNameRows = within(screen.getByRole('table')).getAllByRole('rowheader', { name: '가상 간호사' })
  const ownRow = sameNameRows.at(-1)!.parentElement!
  expect(within(ownRow).getAllByRole('cell')[3]).toHaveTextContent('VY')
  expect(screen.getByText(/팀별로 묶고, 팀 안에서는 관리자가 정한 순서대로/)).toBeInTheDocument()
})
it('keeps a real team named 팀 없음 separate from nurses without a team', async () => {
  setup({ admin: true, multipleNurses: true, teams: true, teamName: '팀 없음' })
  await screen.findByRole('region', { name: '병동 전체 공개 근무표' })
  const table = screen.getByRole('table')
  const heads = within(table).getAllByRole('rowheader').map(row => row.textContent).filter(text => text !== '미충원')
  expect(heads).toEqual(['팀 없음 2명', '가상 간호사', '가상 나', '팀 없음 2명', '가상 간호사', '가상 새 간호사'])
  expect(table.querySelectorAll('.team-row')).toHaveLength(2)
})
it.each([['PUBLISHED_ROSTER_NOT_FOUND', 404, '근무표가 아직 공개되지 않았어요.'], ['WARD_NOT_FOUND', 404, '소속 병동을 확인하지 못했어요.'], ['FORBIDDEN', 403, '이 근무표를 볼 권한이 없어요.'], ['NETWORK', 0, '서버에 연결할 수 없어요.']])('distinguishes %s and retries', async (code, status, message) => {
  // NETWORK uses a synthetic server code to exercise the same user-facing mapping.
  const app = setup({ code, status: status || 500 })
  expect(await screen.findByText(new RegExp(message.replaceAll('.', '\\.')))).toBeInTheDocument()
  app.recover(); await userEvent.click(screen.getByRole('button', { name: '다시 불러오기' }))
  expect(await screen.findByRole('region', { name: '본인 공개 근무표' })).toBeInTheDocument()
})
it('explains missing nurse identity and offers ward view', async () => {
  const app = setup({ code: 'NURSE_IDENTITY_REQUIRED', status: 403 })
  expect(await screen.findByText(/간호사 정보와 연결되지 않아/)).toBeInTheDocument()
  app.recover(); await userEvent.click(screen.getByRole('button', { name: '전체 보기' }))
  expect(await screen.findByRole('region', { name: '병동 전체 공개 근무표' })).toBeInTheDocument()
})
it('moves months, changes mode and refetches when returning from ward list', async () => {
  const app = setup(); await screen.findByRole('region', { name: '본인 공개 근무표' })
  await userEvent.click(screen.getByRole('button', { name: '다음 달' }))
  await waitFor(() => expect(app.requests.at(-1)).toContain((screen.getByLabelText('대상 월') as HTMLInputElement).value))
  await userEvent.click(screen.getByRole('button', { name: '병동 전체' }))
  await screen.findByRole('region', { name: '병동 전체 공개 근무표' })
  const count = app.requests.length
  act(() => app.navigate('/wards')); await screen.findByRole('heading', { name: /작업할 병동을 선택하세요|아직 소속된 병동이 없어요/ })
  act(() => app.navigate(path)); await screen.findByRole('region', { name: '본인 공개 근무표' })
  expect(app.requests.length).toBeGreaterThan(count)
})
it('keeps the selected day when switching roster modes and refreshing', async () => {
  setup()
  await screen.findByRole('region', { name: '본인 공개 근무표' })
  const month = (screen.getByLabelText('대상 월') as HTMLInputElement).value
  await userEvent.click(screen.getByRole('button', { name: `${month}-02 보기` }))
  await userEvent.click(screen.getByRole('button', { name: '병동 전체' }))
  await screen.findByRole('region', { name: '병동 전체 공개 근무표' })
  expect(within(screen.getByRole('region', { name: '선택 날짜 근무' })).getByRole('heading')).toHaveTextContent(`${Number(month.slice(5))}월 2일`)
  await userEvent.click(screen.getByRole('button', { name: '새로고침' }))
  await screen.findByRole('region', { name: '병동 전체 공개 근무표' })
  expect(within(screen.getByRole('region', { name: '선택 날짜 근무' })).getByRole('heading')).toHaveTextContent(`${Number(month.slice(5))}월 2일`)
})
it('removes schedule immediately on logout and never restores it for a signed out visitor', async () => {
  const app = setup(); await screen.findByRole('region', { name: '본인 공개 근무표' })
  await act(() => app.manager.logout())
  expect(screen.queryByRole('region', { name: '본인 공개 근무표' })).not.toBeInTheDocument()
  expect(await screen.findByRole('button', { name: '카카오로 시작하기' })).toBeInTheDocument()
})
it('drops the old schedule across an account change even when the new account cannot load wards', async () => {
  const app = setup(); await screen.findByRole('region', { name: '본인 공개 근무표' })
  const gate = app.server.hold('exchange'); app.server.registerCode('other', USER_B)
  let pending!: Promise<void>
  act(() => { pending = app.manager.completeLogin('other', 'fictional-state') })
  expect(screen.queryByRole('region', { name: '본인 공개 근무표' })).not.toBeInTheDocument()
  vi.spyOn(app.backend, 'fetch').mockResolvedValue(json(500, { code: 'INTERNAL_ERROR' }))
  await act(async () => { gate(); await pending })
  expect(await screen.findByRole('alert')).toHaveTextContent('일시적인 문제')
  expect(screen.queryByText(/공개 revision/)).not.toBeInTheDocument()
})

it('opens the month given in the link, such as the one just published', async () => {
  const app = setup({ admin: true, at: `${path}?month=2031-07` })
  await waitFor(() => expect(screen.getByLabelText('대상 월')).toHaveValue('2031-07'))
  await waitFor(() => expect(app.requests.some(r => r.includes('month=2031-07'))).toBe(true))
})
it('leads an unpublished month to preferred days off and the previous month', async () => {
  const app = setup({ code: 'PUBLISHED_ROSTER_NOT_FOUND', status: 404 })
  expect(await screen.findByText(/근무표가 아직 공개되지 않았어요/)).toBeInTheDocument()
  const month = (screen.getByLabelText('대상 월') as HTMLInputElement).value
  // The month on screen goes along, so the request lands on the month the nurse was looking at.
  expect(screen.getByRole('link', { name: '희망 오프 내기' })).toHaveAttribute('href', `/wards/${WARD_1.wardId}/off-requests?month=${month}`)
  const [y, m] = month.split('-').map(Number) as [number, number]
  const previous = m === 1 ? `${y - 1}-12` : `${y}-${String(m - 1).padStart(2, '0')}`
  app.recover()
  await userEvent.click(screen.getByRole('button', { name: `${Number(previous.slice(5))}월 근무표 보기` }))
  expect(await screen.findByRole('region', { name: '본인 공개 근무표' })).toBeInTheDocument()
  expect(app.requests.at(-1)).toContain(`month=${previous}`)
  // A past month that was never published offers no preferred days off.
  expect(screen.queryByRole('link', { name: '희망 오프 내기' })).not.toBeInTheDocument()
})
it('shows the next own shift without internal values', async () => {
  setup()
  const section = await screen.findByRole('region', { name: '본인 공개 근무표' })
  const month = (screen.getByLabelText('대상 월') as HTMLInputElement).value
  expect(within(section).getByRole('heading', { level: 2, name: `${Number(month.slice(0, 4))}년 ${Number(month.slice(5))}월 근무표` })).toBeInTheDocument()
  // The fixture's shift is in the past by now or still ahead; never one that already ended.
  const card = screen.queryByLabelText('다음 근무')
  if (card) expect(card).not.toHaveTextContent(/revision|Asia\/Seoul/)
})
it('keeps a running shift on top and drops it once it has ended', async () => {
  vi.useFakeTimers({ toFake: ['Date'] })
  try {
    // The fixture's night shift runs 13:00–22:00 UTC on the 1st.
    vi.setSystemTime(new Date('2031-07-01T14:00:00Z'))
    setup({ at: `${path}?month=2031-07` })
    expect(await screen.findByLabelText('다음 근무')).toHaveTextContent('지금 근무 중')
  } finally { vi.useRealTimers() }
})
it('does not keep a shift that already ended as the next one', async () => {
  vi.useFakeTimers({ toFake: ['Date'] })
  try {
    vi.setSystemTime(new Date('2031-07-01T23:00:00Z'))
    setup({ at: `${path}?month=2031-07` })
    await screen.findByRole('region', { name: '본인 공개 근무표' })
    expect(screen.queryByLabelText('다음 근무')).not.toBeInTheDocument()
  } finally { vi.useRealTimers() }
})

describe('own preferred days off', () => {
  it('shows each own request with its status, withdrawn ones left out', async () => {
    setup({ at: `${path}?month=2031-07`, offs: [
      { requestId: 'r3', date: '2031-07-20', status: 'REJECTED' },
      { requestId: 'r1', date: '2031-07-05', status: 'CONFIRMED' },
      { requestId: 'r2', date: '2031-07-12', status: 'SUBMITTED' },
      { requestId: 'r4', date: '2031-07-25', status: 'WITHDRAWN' },
    ] })
    const card = await screen.findByRole('region', { name: '내 희망 오프' })
    await waitFor(() => expect(within(card).getAllByRole('listitem')).toHaveLength(3))
    expect(within(card).getAllByRole('listitem').map(li => li.textContent)).toEqual(['7월 5일 (토)확정됨', '7월 12일 (토)검토 중', '7월 20일 (일)반려됨'])
    expect(card).toHaveTextContent('관리자가 확정해야')
    expect(within(card).getByRole('link', { name: '희망 오프 화면에서 보기' })).toHaveAttribute('href', `/wards/${WARD_1.wardId}/off-requests?month=2031-07`)
  })
  it('follows the month and shows none for an empty one', async () => {
    const app = setup({ at: `${path}?month=2031-07`, offs: [{ requestId: 'r1', date: '2031-07-05', status: 'CONFIRMED' }] })
    const card = await screen.findByRole('region', { name: '내 희망 오프' })
    await within(card).findByText('확정됨')
    await userEvent.click(screen.getByRole('button', { name: '다음 달' }))
    await waitFor(() => expect(screen.getByRole('region', { name: '내 희망 오프' })).toHaveTextContent('8월에 낸 희망 오프가 없어요.'))
    expect(app.offReads.at(-1)).toContain('month=2031-08')
    expect(screen.queryByText('확정됨')).not.toBeInTheDocument()
  })
  it('offers a retry when the status could not be loaded', async () => {
    const app = setup({ at: `${path}?month=2031-07`, offFailure: true, offs: [{ requestId: 'r1', date: '2031-07-05', status: 'SUBMITTED' }] })
    const card = await screen.findByRole('region', { name: '내 희망 오프' })
    expect(await within(card).findByRole('alert')).toHaveTextContent('불러오지 못했어요')
    app.recoverOff()
    await userEvent.click(within(card).getByRole('button', { name: '다시 불러오기' }))
    expect(await within(card).findByText('검토 중')).toBeInTheDocument()
  })
  it('reloads the status with the page so a decision made meanwhile shows up', async () => {
    const app = setup({ at: `${path}?month=2031-07`, offs: [{ requestId: 'r1', date: '2031-07-05', status: 'SUBMITTED' }] })
    const card = await screen.findByRole('region', { name: '내 희망 오프' })
    await within(card).findByText('검토 중')
    app.setOffs([{ requestId: 'r1', date: '2031-07-05', status: 'CONFIRMED' }])
    await userEvent.click(screen.getByRole('button', { name: '새로고침' }))
    expect(await within(screen.getByRole('region', { name: '내 희망 오프' })).findByText('확정됨')).toBeInTheDocument()
    expect(screen.queryByText('검토 중')).not.toBeInTheDocument()
  })
  it('says a failed reload happened instead of passing the earlier list off as current', async () => {
    const app = setup({ at: `${path}?month=2031-07`, offs: [{ requestId: 'r1', date: '2031-07-05', status: 'CONFIRMED' }] })
    const card = await screen.findByRole('region', { name: '내 희망 오프' })
    await within(card).findByText('확정됨')
    app.failOff()
    await userEvent.click(screen.getByRole('button', { name: '새로고침' }))
    expect(await within(card).findByRole('alert')).toHaveTextContent('이전에 불러온 상태라 지금과 다를 수 있어요')
    app.recoverOff(); app.setOffs([{ requestId: 'r1', date: '2031-07-05', status: 'REJECTED' }])
    await userEvent.click(within(card).getByRole('button', { name: '다시 불러오기' }))
    expect(await within(card).findByText('반려됨')).toBeInTheDocument()
    expect(within(card).queryByRole('alert')).not.toBeInTheDocument()
  })
  it('shows nothing as the nurse\'s own when the answer spans the whole ward after a role change', async () => {
    const app = setup({ at: `${path}?month=2031-07`, offs: [{ requestId: 'r1', date: '2031-07-05', status: 'CONFIRMED' }] })
    const card = await screen.findByRole('region', { name: '내 희망 오프' })
    await within(card).findByText('확정됨')
    // Made an admin meanwhile: the server now answers with every nurse's requests.
    app.setOffs([{ requestId: 'r1', date: '2031-07-05', status: 'CONFIRMED' }, { requestId: 'r9', date: '2031-07-09', status: 'SUBMITTED', nurseId: 'another-nurse' }])
    await userEvent.click(screen.getByRole('button', { name: '새로고침' }))
    await waitFor(() => expect(screen.queryByRole('region', { name: '내 희망 오프' })).not.toBeInTheDocument())
  })
  it('is not shown to an admin, who reviews requests on the off-request page', async () => {
    const app = setup({ admin: true, at: `${path}?month=2031-07` })
    await screen.findByRole('region', { name: '병동 전체 공개 근무표' })
    expect(screen.queryByRole('region', { name: '내 희망 오프' })).not.toBeInTheDocument()
    expect(app.offReads).toHaveLength(0)
  })
})

it('moves on from a shift once it ends while the page stays open', async () => {
  vi.useFakeTimers({ toFake: ['Date', 'setTimeout', 'clearTimeout'], shouldAdvanceTime: true })
  try {
    // The fixture's night shift runs 13:00–22:00 UTC on the 1st; open the page 30 seconds before it ends.
    vi.setSystemTime(new Date('2031-07-01T21:59:30Z'))
    setup({ at: `${path}?month=2031-07` })
    expect(await screen.findByLabelText('다음 근무')).toHaveTextContent('지금 근무 중')
    await act(async () => { await vi.advanceTimersByTimeAsync(31_000) })
    expect(screen.queryByLabelText('다음 근무')).not.toBeInTheDocument()
  } finally { vi.useRealTimers() }
})

it('names who works the same published shift on the chosen day, and nothing when the ward view is not allowed', async () => {
  setup({ at: `${path}?month=2031-07`, multipleNurses: true })
  const day = await screen.findByRole('region', { name: '선택 날짜 근무' })
  expect(within(day).getByRole('heading')).toHaveTextContent('7월 1일 (화)')
  const crew = await within(day).findByRole('list', { name: '같은 근무' })
  // Only filled slots of the same shift: the D slot and the empty one are left out.
  expect(within(crew).getAllByRole('listitem').map(li => li.textContent)).toEqual(['가상 나', '가상 간호사'])
  expect(day).toHaveTextContent('같은 근무 2명')
})
it('reads the month in Korean and jumps back to today', async () => {
  setup({ at: `${path}?month=2031-07` })
  await screen.findByRole('region', { name: '본인 공개 근무표' })
  expect(screen.getByText('2031년 7월')).toBeInTheDocument()
  await userEvent.click(screen.getByRole('button', { name: '오늘' }))
  const today = new Date()
  await waitFor(() => expect(screen.getByLabelText('대상 월')).toHaveValue(`${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}`))
})
