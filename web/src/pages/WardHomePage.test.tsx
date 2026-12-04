import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
import { setupApp } from '../test/harness'
import { json, USER_A } from '../test/fakeAuthServer'
import { WARD_1 } from '../test/fakeInvitationBackend'
import { deadlineText, localDate } from '../roster/calendar'
import { moveMonth } from '../roster/PublishedRosterStore'
import { weekOf } from './WardHomePage'

const location = () => screen.getByTestId('location').textContent
const home = `/wards/${WARD_1.wardId}`
const today = localDate(new Date())
const month = today.slice(0, 7)
const staffing = { required: 10, assigned: 7, unfilled: 3, hardRuleViolations: 0 }
const profile = (status: string) => ({ status, hospitalJoinedOn: null })

function setup(options: { admin?: boolean; nurseRecord?: boolean; wards?: number; at?: string } = {}) {
  const requests: string[] = []
  const wards = [{ ...WARD_1, roles: [options.admin ? 'WARD_ADMIN' : 'WARD_MEMBER'], canViewWardCalendar: true }]
  // 두 번째 병동은 병원 정보가 없는 기존 병동이다.
  if ((options.wards ?? 1) > 1) wards.push({ ...wards[0]!, wardId: '10000000-0000-4000-8000-000000000009', wardName: '가상 외과 병동', hospitalName: null as unknown as string })
  const app = setupApp(options.at ?? home, { configure: ({ server, backend }) => {
    server.signInAs(USER_A)
    const base = backend.fetch
    vi.spyOn(backend, 'fetch').mockImplementation(async (input, init) => {
      requests.push(input)
      if (input.endsWith('/wards')) return json(200, { items: wards })
      const url = new URL(input, 'http://local')
      const m = url.searchParams.get('month')
      if (url.pathname.endsWith('/rosters')) {
        return json(200, { items: m === month ? [{ rosterId: 'r1', wardId: WARD_1.wardId, month, status: 'DRAFT', revision: 2, timeZone: 'Asia/Seoul', staffing }] : [] })
      }
      if (url.pathname.endsWith('/off-requests')) {
        return json(200, { items: [{ requestId: 'o1', nurseId: 'n1', date: `${m}-10`, status: 'SUBMITTED', source: 'NURSE', submittedAt: `${month}-01T00:00:00Z`, afterDeadline: false }], deadline: `${m}-20T00:00:00Z`, monthlyLimit: 4 })
      }
      if (url.pathname.endsWith('/invitations')) return json(200, { items: [{ invitationId: 'i1', wardId: WARD_1.wardId, role: 'WARD_MEMBER', status: 'PENDING', createdAt: `${month}-01T00:00:00Z`, expiresAt: `${month}-02T00:00:00Z` }] })
      if (url.pathname.endsWith('/staff')) {
        return json(200, { items: [
          { nurseId: 'n1', displayName: '가상 간호사 가', qualifications: [], active: true, linkedAccount: true, team: null, profile: profile('PENDING'), teamOrder: null, seniorEligible: false, stageOverride: null, rosterStage: null },
          { nurseId: 'n2', displayName: '가상 간호사 나', qualifications: [], active: true, linkedAccount: true, team: { teamId: 't', name: 'A팀' }, profile: profile('CONFIRMED'), teamOrder: 1, seniorEligible: false, stageOverride: null, rosterStage: null },
        ] })
      }
      if (url.pathname.endsWith('/published-rosters/mine')) {
        if (options.nurseRecord === false) return json(403, { code: 'NURSE_IDENTITY_REQUIRED' })
        const start = `${today}T13:00:00Z`, end = `${today}T22:00:00Z`
        return json(200, { wardId: WARD_1.wardId, month, revision: 1, timeZone: 'Asia/Seoul', assignments: [
          { date: today, shiftType: 'N', startsAt: start, endsAt: end },
          { date: `${month}-28`, shiftType: 'D', startsAt: `${month}-27T22:00:00Z`, endsAt: `${month}-28T07:00:00Z` },
        ] })
      }
      if (url.pathname.endsWith('/published-rosters')) {
        return json(200, { wardId: WARD_1.wardId, month, revision: 1, timeZone: 'Asia/Seoul', staffing, slots: [
          { slotId: 's1', date: today, shiftCode: 'D', shiftKind: 'DAY', startAt: `${today}T00:00:00Z`, endAt: `${today}T08:00:00Z`, status: 'FILLED', assignment: { nurseId: 'n1', displayName: '가상 간호사 가', locked: false } },
          { slotId: 's2', date: today, shiftCode: 'D', shiftKind: 'DAY', startAt: `${today}T00:00:00Z`, endAt: `${today}T08:00:00Z`, status: 'FILLED', assignment: { nurseId: 'n2', displayName: '가상 간호사 나', locked: false } },
          { slotId: 's3', date: today, shiftCode: 'E', shiftKind: 'EVENING', startAt: `${today}T08:00:00Z`, endAt: `${today}T16:00:00Z`, status: 'UNFILLED', assignment: null },
        ] })
      }
      return base(input, init)
    })
  } })
  return { ...app, requests }
}

it('shows an admin the month cards, to-dos and today’s headcount with links into each flow', async () => {
  setup({ admin: true, nurseRecord: false })
  const thisCard = await screen.findByRole('region', { name: `${Number(month.slice(5))}월 근무표` })
  expect(thisCard).toHaveTextContent('초안')
  expect(thisCard).toHaveTextContent('미충원 3칸 · 필수 규칙 위반 0')
  expect(within(thisCard).getByRole('link', { name: '근무표 편집·확정' })).toHaveAttribute('href', `${home}/draft-roster?month=${month}`)
  const next = moveMonth(month, 1)
  const nextCard = screen.getByRole('region', { name: `${Number(next.slice(5))}월 근무표` })
  expect(nextCard).toHaveTextContent('시작 전')
  expect(nextCard).toHaveTextContent('제출 1/2명')
  // Same last-minute wording as the off-request screen ("… 23:59"), not the deadline instant itself.
  expect(nextCard).toHaveTextContent(`희망 오프 마감 ${deadlineText(`${next}-20T00:00:00Z`)}`)
  expect(within(nextCard).getByRole('link', { name: '근무표 만들기' })).toHaveAttribute('href', `${home}/draft-roster?month=${next}`)
  const todo = screen.getByRole('region', { name: '할 일' })
  expect(within(todo).getByRole('link', { name: /대기 중인 초대\s*1/ })).toHaveAttribute('href', `${home}/invitations`)
  expect(within(todo).getByRole('link', { name: /팀 미지정 간호사\s*1/ })).toHaveAttribute('href', `${home}/staff`)
  expect(within(todo).getByRole('link', { name: /경력 확인 필요\s*1/ })).toHaveAttribute('href', `${home}/staff`)
  expect(screen.getByRole('region', { name: '오늘 근무' })).toHaveTextContent('D 2명')
  // No personal schedule for an admin without a nurse record, and no hours anywhere.
  expect(screen.queryByRole('region', { name: '다음 근무' })).not.toBeInTheDocument()
  expect(document.body).not.toHaveTextContent('시간 /')
  const nav = screen.getByRole('navigation', { name: '병동 메뉴' })
  await waitFor(() => expect(within(nav).getByRole('link', { name: '구성원' })).toHaveAttribute('href', `${home}/staff`))
  expect(within(nav).getByRole('link', { name: '홈' })).toHaveAttribute('aria-current', 'page')
})

it('shows a nurse the next shift, this week and month totals without admin data or hours', async () => {
  const { requests } = setup()
  const next = await screen.findByRole('region', { name: '다음 근무' })
  expect(next).toHaveTextContent(/· [ND]/)
  const week = screen.getByRole('region', { name: '이번 주' })
  expect(within(week).getAllByRole('listitem')).toHaveLength(7)
  expect(within(week).getByText(String(Number(today.slice(8))), { selector: '.week-date' }).closest('li')).toHaveAttribute('aria-current', 'date')
  const totals = screen.getByRole('region', { name: '월 합계' })
  expect(totals).toHaveTextContent('N 1')
  expect(totals).not.toHaveTextContent('시간')
  expect(screen.queryByRole('region', { name: '할 일' })).not.toBeInTheDocument()
  expect(requests.some(r => r.includes('/staff') || r.includes('/invitations') || r.includes('/rosters'))).toBe(false)
  const nav = screen.getByRole('navigation', { name: '병동 메뉴' })
  expect(within(nav).queryByRole('link', { name: '구성원' })).not.toBeInTheDocument()
  expect(within(nav).getByRole('link', { name: '신청' })).toHaveAttribute('href', `${home}/off-requests`)
})

it('opens the only ward’s home right after sign-in, and asks again among several wards until one was opened', async () => {
  window.localStorage.clear()
  setup({ at: '/', wards: 2 })
  expect(await screen.findByRole('heading', { name: /작업할 병동을 선택하세요/ })).toBeInTheDocument()
  expect(within(screen.getByRole('list', { name: '소속 병동' })).getAllByRole('link')).toHaveLength(2)
  // 병원이 한 곳이어도 병원 선택이 보이고, 검색은 병원 이름으로도 찾는다. 계속 남는 선택 강조는 없다.
  // 기본은 '모든 병원'이라 병원 정보가 없는 기존 병동도 가려지지 않는다.
  const hospitalSelect = screen.getByRole('combobox', { name: '병원' })
  expect(hospitalSelect).toHaveValue('')
  expect(within(hospitalSelect).getAllByRole('option').map(o => o.textContent)).toEqual(['모든 병원', WARD_1.hospitalName])
  expect(document.querySelector('.chooser-card-active')).toBeNull()
  const search = screen.getByRole('searchbox')
  fireEvent.change(search, { target: { value: '외과' } })
  expect(within(screen.getByRole('list', { name: '소속 병동' })).getAllByRole('link')).toHaveLength(1)
  fireEvent.change(search, { target: { value: WARD_1.hospitalName } })
  expect(within(screen.getByRole('list', { name: '소속 병동' })).getAllByRole('link')).toHaveLength(1)
  fireEvent.change(search, { target: { value: '' } })
  expect(within(screen.getByRole('list', { name: '소속 병동' })).getAllByRole('link')).toHaveLength(2)
  expect(location()).toBe('/wards')
  cleanup()
  const one = setup({ at: '/' })
  await waitFor(() => expect(location()).toBe(home))
  await screen.findByRole('region', { name: '다음 근무' })
  one.unmount()
  // The ward opened last is opened first next time, even with several wards.
  setup({ at: '/', wards: 2 })
  await waitFor(() => expect(location()).toBe(home))
})

it('keeps the ward list when it is opened on purpose', async () => {
  const app = setup({ at: home })
  await screen.findByRole('region', { name: '다음 근무' })
  act(() => app.navigate('/wards'))
  expect(await screen.findByRole('link', { name: /가상 내과 병동/ })).toHaveAttribute('href', home)
  expect(location()).toBe('/wards')
})

it('lists Monday-start weeks across month edges', () => {
  expect(weekOf('2026-12-01')).toEqual(['2026-11-30', '2026-12-01', '2026-12-02', '2026-12-03', '2026-12-04', '2026-12-05', '2026-12-06'])
  expect(weekOf('2026-12-06')[0]).toBe('2026-11-30')
})

it('shows a nurse who is signed in where on 더보기, with ward switch and logout but no admin links', async () => {
  setup({ at: `${home}/more` })
  const profile = await screen.findByRole('region', { name: '내 계정' })
  expect(profile).toHaveTextContent(USER_A.displayName)
  await waitFor(() => expect(profile).toHaveTextContent(WARD_1.wardName))
  expect(screen.getByRole('link', { name: '병동 바꾸기 · 초대 링크로 가입' })).toHaveAttribute('href', '/wards')
  expect(screen.queryByRole('region', { name: '병동 관리' })).not.toBeInTheDocument()
  expect(screen.getByRole('button', { name: '로그아웃' })).toBeInTheDocument()
  expect(within(screen.getByRole('navigation', { name: '병동 메뉴' })).getByRole('link', { name: '더보기' })).toHaveAttribute('aria-current', 'page')
})
