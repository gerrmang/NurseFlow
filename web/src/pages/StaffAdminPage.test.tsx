import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { ApiError } from '../api/http'
import { setupApp } from '../test/harness'
import { json, USER_A, USER_B } from '../test/fakeAuthServer'
import { ADMIN, MEMBER, NURSE_A, NURSE_B, POLICY, TEAM_A, TEAM_B, WARD_1 } from '../test/staffFixtures'

function open(roles: ('WARD_ADMIN' | 'WARD_MEMBER')[] = ['WARD_ADMIN']) {
  const app = setupApp(`/wards/${WARD_1.wardId}/staff`, { configure: ({ server, backend }) => { server.signInAs(USER_A); backend.addMember(WARD_1.wardId, USER_A.userId, roles) } })
  const data = { staff: structuredClone([NURSE_A, NURSE_B]), teams: [TEAM_A, TEAM_B], members: [ADMIN, MEMBER], eligibilityFails: false }
  const writes = vi.fn().mockImplementation(async () => json(200, NURSE_A))
  const base = app.backend.fetch
  vi.spyOn(app.backend, 'fetch').mockImplementation(async (url, init) => {
    if (url.startsWith(`/api/v1/wards/${WARD_1.wardId}/`)) {
      const path = url.slice(`/api/v1/wards/${WARD_1.wardId}`.length)
      if (init?.method && init.method !== 'GET') return writes(path, init)
      if (path === '/teams') return json(200, { items: data.teams })
      if (path === '/staff?includeInactive=true') return json(200, { items: data.staff })
      if (path === '/members') return json(200, { items: data.members })
      if (path === '/career-policy') return json(200, POLICY)
      if (path === '/roster-eligibility') return data.eligibilityFails ? json(503, { code: 'UNAVAILABLE' }) : json(200, { demoMode: false, policyRevision: 0, items: data.staff.map(item => ({ nurseId: item.nurseId, displayName: item.displayName, eligible: item.active, reason: item.active ? 'ELIGIBLE' : 'STAFF_INACTIVE' })) })
      if (path.endsWith('/work-pattern')) return json(200, { workPattern: 'GENERAL' })
      if (path.endsWith('/adjustments')) return json(200, { items: [{ adjustmentId: 'fictional-change', kind: 'STAGE_OVERRIDE', before: '2', after: '4', actorName: '가상 관리자', actorUserId: USER_A.userId, at: '2026-11-16T03:00:00Z' }] })
    }
    return base(url, init)
  })
  return { ...app, user: userEvent.setup(), writes, data }
}
const body = (app: ReturnType<typeof open>, index = 0) => JSON.parse(app.writes.mock.calls[index]![1].body)
it('describes team, order, stage, senior eligibility and account connection on staff rows', async () => {
  const app = open()
  app.data.staff[0]!.seniorEligible = true
  const row = await screen.findByRole('button', { name: NURSE_A.displayName })
  expect(row).toHaveAccessibleDescription(/가상 A팀 · 팀 안 순서 1 ·\s*편성 3단계\s*· 기록 활성\s*· 선임 자격 있음 계정 연결됨/)
  expect(screen.getByRole('button', { name: NURSE_B.displayName })).toHaveAccessibleDescription(/계정 미연결/)
})
it('counts every active nurse as a 자동배치 target, with or without an account, and says how to leave one out', async () => {
  const app = open()
  // NURSE_B has no linked account; the server still places it.
  expect(await screen.findByText(/자동배치 대상 2명 · 직접 등록한 간호사도 초대 수락 여부와 관계없이 배치돼요/)).toHaveTextContent(/간호사 기록을 비활성화/)
  app.data.staff[1]!.active = false
  await app.user.click(screen.getByRole('button', { name: '최신 목록 불러오기' }))
  expect(await screen.findByText(/자동배치 대상 1명/)).toBeInTheDocument()
  expect(screen.queryByText(/테스트 모드/)).not.toBeInTheDocument()
  expect(screen.queryByRole('button', { name: /테스트 모드/ })).not.toBeInTheDocument()
})
it('does not guess the 자동배치 targets when the lookup fails, and recovers on refresh', async () => {
  const app = open()
  await screen.findByText(/자동배치 대상 2명/)
  app.data.eligibilityFails = true
  await app.user.click(screen.getByRole('button', { name: '최신 목록 불러오기' }))
  await screen.findByText(/자동배치 대상 확인 불가/)
  expect(screen.queryByText(/자동배치 대상 2명/)).not.toBeInTheDocument()
  await app.user.click(screen.getByRole('button', { name: /^팀 설정/ })); await app.user.type(screen.getByLabelText('새 팀 이름'), '가상 C팀')
  expect(screen.getByRole('button', { name: '팀 추가' })).toBeEnabled()
  expect(screen.getByRole('button', { name: NURSE_A.displayName, hidden: true })).toBeInTheDocument()
  app.data.eligibilityFails = false
  await app.user.click(screen.getByRole('button', { name: '최신 목록 불러오기' }))
  expect(await screen.findByText(/자동배치 대상 2명/)).toBeInTheDocument()
})
it('keeps management available when only the target lookup fails on entry', async () => {
  const app = open()
  app.data.eligibilityFails = true
  await screen.findByText(/자동배치 대상 확인 불가/)
  expect(screen.getByRole('button', { name: NURSE_A.displayName })).toBeInTheDocument()
  await app.user.click(screen.getByRole('button', { name: /^팀 설정/ })); await app.user.type(screen.getByLabelText('새 팀 이름'), '가상 C팀')
  expect(screen.getByRole('button', { name: '팀 추가' })).toBeEnabled()
})
async function detail(app: ReturnType<typeof open>) { await app.user.click(await screen.findByRole('button', { name: NURSE_A.displayName })) }

it('rejects direct management navigation for a member without loading staff lists', async () => {
  const app = open(['WARD_MEMBER'])
  expect(await screen.findByRole('alert')).toHaveTextContent('관리 권한이 없거나')
  expect(screen.queryByLabelText('새 팀 이름')).not.toBeInTheDocument()
  expect(vi.mocked(app.backend.fetch).mock.calls.some(([url]) => url.includes('/staff?'))).toBe(false)
})

it('shows active records by default and separates inactive records from membership status', async () => {
  const app = open()
  app.data.staff[1]!.active = false
  await screen.findByRole('button', { name: /^팀 설정/ })
  expect(screen.queryByRole('button', { name: NURSE_B.displayName })).not.toBeInTheDocument()
  await app.user.click(screen.getByLabelText('비활성 기록 포함'))
  expect(screen.getByRole('button', { name: NURSE_B.displayName })).toBeInTheDocument()
})

it('preserves all active team members when saving an order while a search hides one record', async () => {
  const app = open()
  await app.user.type(await screen.findByLabelText('간호사 이름 찾기'), NURSE_A.displayName)
  await app.user.click(await screen.findByRole('button', { name: '팀 안 경력순 편집' }))
  const section = screen.getByRole('region', { name: `${TEAM_A.name} 경력순` })
  await app.user.click(within(section).getByRole('button', { name: `${NURSE_B.displayName} 위로` }))
  await app.user.click(within(section).getByRole('button', { name: '경력순 저장' }))
  await waitFor(() => expect(app.writes).toHaveBeenCalledOnce())
  expect(body(app)).toEqual({ nurseIds: [NURSE_B.nurseId, NURSE_A.nurseId] })
})

it('supports drag sorting and discards the edit when the server reports stale team membership', async () => {
  const app = open()
  app.writes.mockResolvedValueOnce(json(409, { code: 'TEAM_ORDER_STALE' }))
  await app.user.click(await screen.findByRole('button', { name: '팀 안 경력순 편집' }))
  const section = await screen.findByRole('region', { name: `${TEAM_A.name} 경력순` })
  const rows = within(section).getAllByRole('listitem')
  fireEvent.dragStart(rows[1]!, { dataTransfer: { setData: vi.fn() } })
  fireEvent.dragOver(rows[0]!)
  fireEvent.drop(rows[0]!)
  await app.user.click(within(section).getByRole('button', { name: '경력순 저장' }))
  expect(await screen.findByText(/다른 화면에서 팀 구성이 바뀌었어요/)).toBeInTheDocument()
  await app.user.click(await screen.findByRole('button', { name: '팀 안 경력순 편집' }))
  const fresh = screen.getByRole('region', { name: `${TEAM_A.name} 경력순` })
  expect(within(fresh).getAllByRole('listitem')[0]).toHaveTextContent(NURSE_A.displayName)
  expect(within(fresh).getByRole('button', { name: '경력순 저장' })).toBeDisabled()
})

it('sends senior eligibility together with the current stage override and explicitly clears to null', async () => {
  const app = open()
  await detail(app)
  await app.user.click(screen.getByLabelText('선임 자격 있음'))
  await app.user.click(screen.getByRole('button', { name: '변경사항 저장' }))
  await waitFor(() => expect(app.writes).toHaveBeenCalledOnce())
  expect(body(app).value).toMatchObject({ seniorEligible: true, stageOverride: 3 })
  await waitFor(() => expect(screen.getByLabelText('편성 단계 조정')).toBeEnabled())
  await app.user.selectOptions(screen.getByLabelText('편성 단계 조정'), '')
  await app.user.click(screen.getByRole('button', { name: '변경사항 저장' }))
  await waitFor(() => expect(app.writes).toHaveBeenCalledTimes(2))
  expect(body(app, 1).value).toMatchObject({ seniorEligible: false, stageOverride: null })
})

it('keeps record name and qualifications when toggling activation after confirmation', async () => {
  const app = open()
  await detail(app)
  await app.user.click(screen.getByText('기록 활성 상태 관리'))
  await app.user.click(screen.getByRole('button', { name: '기록 비활성화' }))
  expect(app.writes).not.toHaveBeenCalled()
  expect(screen.getByRole('region', { name: '변경 확인' })).toHaveTextContent('간호사 기록의 활성 상태')
  await app.user.click(screen.getByRole('button', { name: '확인하고 실행' }))
  await waitFor(() => expect(app.writes).toHaveBeenCalledOnce())
  expect(body(app)).toEqual({ displayName: NURSE_A.displayName, qualifications: NURSE_A.qualifications, active: false })
})

it('edits actual career without overwriting the hospital join month and displays history', async () => {
  const app = open()
  await detail(app)
  await app.user.click(screen.getByText(/실제 경력·자격/))
  expect(screen.getByText(/병원 입사 2024-01/)).toBeInTheDocument()
  const input = screen.getByLabelText('실제 경력 시작 연월')
  fireEvent.change(input, { target: { value: '2019-02' } })
  await app.user.click(screen.getByRole('button', { name: '변경사항 저장' }))
  await waitFor(() => expect(app.writes).toHaveBeenCalledOnce())
  expect(body(app).value.profile).toEqual({ careerStartedOn: '2019-02', rank: '가상 직급' })
  expect(screen.queryByRole('region', { name: '조정 이력' })).not.toBeInTheDocument()

})

it('sends teamId null when unassigning a nurse', async () => {
  const app = open()
  await detail(app)
  await app.user.selectOptions(screen.getByLabelText('소속 팀'), '')
  await app.user.click(screen.getByRole('button', { name: '변경사항 저장' }))
  await waitFor(() => expect(app.writes).toHaveBeenCalledOnce())
  expect(body(app).value).toMatchObject({ teamId: null })
})

it('explains member reactivation independently of nurse record reactivation', async () => {
  const app = open()
  app.data.members = [ADMIN, { ...MEMBER, active: false }]
  await app.user.click(await screen.findByRole('link', { name: '권한' }))
  await app.user.click(screen.getByRole('button', { name: '접근 재활성화' }))
  expect(screen.getByRole('region', { name: '변경 확인' })).toHaveTextContent('병동 접근만 복구')
  await app.user.click(screen.getByRole('button', { name: '확인하고 실행' }))
  await waitFor(() => expect(app.writes).toHaveBeenCalledOnce())
  expect(body(app)).toEqual({ active: true })
})

it('removes all management controls after the caller relinquishes admin rights', async () => {
  const app = open()
  app.writes.mockImplementationOnce(async () => { app.backend.addMember(WARD_1.wardId, USER_A.userId, ['WARD_MEMBER']); return json(200, { ...ADMIN, roles: ['WARD_MEMBER'] }) })
  await app.user.click(await screen.findByRole('link', { name: '권한' }))
  await app.user.click(screen.getByRole('button', { name: '관리자 해제' }))
  expect(screen.getByRole('region', { name: '변경 확인' })).toHaveTextContent('본인의 관리 권한을 잃으면')
  await app.user.click(screen.getByRole('button', { name: '확인하고 실행' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('관리 권한이 없거나')
  expect(screen.queryByRole('region', { name: '구성원 목록' })).not.toBeInTheDocument()
})

it('requires a fresh list and acknowledgement after a lost creation response, without resending', async () => {
  const app = open()
  app.writes.mockRejectedValueOnce(new ApiError(0, 'NETWORK'))
  await app.user.click(await screen.findByRole('button', { name: /^팀 설정/ }))
  await app.user.type(await screen.findByLabelText('새 팀 이름'), '가상 C팀')
  await app.user.click(screen.getByRole('button', { name: '팀 추가' }))
  await screen.findByRole('region', { name: '결과 확인' })
  await waitFor(() => expect(screen.getByRole('button', { name: '목록에서 결과를 확인했어요' })).toBeEnabled())
  // The editor closed with the reload; editing stays locked until the admin has checked the list.
  expect(screen.queryByLabelText('새 팀 이름')).not.toBeInTheDocument()
  expect(screen.getByRole('button', { name: /^팀 설정/ })).toBeDisabled()
  expect(app.writes).toHaveBeenCalledOnce()
  await app.user.click(screen.getByRole('button', { name: '목록에서 결과를 확인했어요' }))
  expect(screen.getByRole('button', { name: /^팀 설정/ })).toBeEnabled()
  expect(app.writes).toHaveBeenCalledOnce()
})

it('drops the previous account screen during an identity-changing refresh', async () => {
  const app = open()
  await detail(app)
  app.server.signInAs(USER_B)
  app.server.expireAllAccessTokens()
  await act(async () => { await app.manager.api.getMe().catch(() => undefined) })
  expect(await screen.findByRole('alert')).toHaveTextContent('관리 권한이 없거나')
  expect(screen.queryByLabelText('실제 경력 시작 연월')).not.toBeInTheDocument()
})

it('preserves the complete edit after a concurrent update and never loads adjustment history', async () => {
 const app=open();await detail(app)
 const name=screen.getByLabelText('간호사 이름');fireEvent.change(name,{target:{value:'가상 수정 이름'}})
 await app.user.selectOptions(screen.getByLabelText('소속 팀'),TEAM_B.teamId)
 app.writes.mockResolvedValueOnce(json(409,{code:'STAFF_EDIT_STALE'}))
 await app.user.click(await screen.findByRole('button',{name:'변경사항 저장'}))
 expect(await screen.findByRole('alert')).toHaveTextContent('다른 화면에서 정보가 바뀌었어요')
 expect(name).toHaveValue('가상 수정 이름');expect(screen.getByLabelText('소속 팀')).toHaveValue(TEAM_B.teamId)
 expect(vi.mocked(app.backend.fetch).mock.calls.some(([url])=>url.endsWith('/adjustments'))).toBe(false)
 expect(body(app).expected.displayName).toBe(NURSE_A.displayName)
 expect(body(app).value).toMatchObject({displayName:'가상 수정 이름',teamId:TEAM_B.teamId})
})
