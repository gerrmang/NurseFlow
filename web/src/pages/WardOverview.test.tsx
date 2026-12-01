import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { setupApp } from '../test/harness'
import { json, USER_A } from '../test/fakeAuthServer'
import { WARD_1 } from '../test/fakeInvitationBackend'

const base = `/wards/${WARD_1.wardId}`

it('shows the nurse navigation without administrator actions', async () => {
  setupApp(`${base}/more`, { configure: ({ server, backend }) => {
    server.signInAs(USER_A)
    backend.addMember(WARD_1.wardId, USER_A.userId, ['WARD_MEMBER'])
  } })
  const nav = await screen.findByRole('navigation', { name: '병동 탐색' })
  expect(within(nav).getByRole('link', { name: '근무표' })).toHaveAttribute('href', `${base}/published-roster`)
  expect(within(nav).queryByRole('link', { name: '구성원' })).not.toBeInTheDocument()
  expect(screen.getByRole('link', { name: /내 정보/ })).toHaveAttribute('href', `${base}/profile`)
})

it('does not read administrator readiness when a nurse opens setup directly', async () => {
  let reads = 0
  setupApp(`${base}/setup`, { configure: ({ server, backend }) => {
    server.signInAs(USER_A)
    backend.addMember(WARD_1.wardId, USER_A.userId, ['WARD_MEMBER'])
    const original = backend.fetch
    vi.spyOn(backend, 'fetch').mockImplementation((input, init) => {
      if (input.includes('/setup-readiness')) reads++
      return original(input, init)
    })
  } })
  expect(await screen.findByRole('alert')).toHaveTextContent('관리자만 볼 수 있어요')
  expect(reads).toBe(0)
})

it('reads the actual readiness statuses instead of inferring completion', async () => {
  setupApp(`${base}/setup`, { configure: ({ server, backend }) => {
    server.signInAs(USER_A)
    backend.addMember(WARD_1.wardId, USER_A.userId, ['WARD_ADMIN'])
    const original = backend.fetch
    vi.spyOn(backend, 'fetch').mockImplementation((input, init) => input.includes('/setup-readiness') ? Promise.resolve(json(200, {
      wardId: WARD_1.wardId, ready: false, completedCount: 0, totalCount: 1,
      items: [{ key: 'SHIFT_TYPES', status: 'MISSING', blocking: true, message: '근무 유형을 정해 주세요.', missing: [] }],
    })) : original(input, init))
  } })
  expect(await screen.findByText('미설정')).toBeInTheDocument()
  expect(screen.getByText('1개 중 0개 완료')).toBeInTheDocument()
  expect(screen.getByRole('link', { name: /근무 유형을 정해 주세요/ })).toHaveAttribute('href', `${base}/schedule-settings`)
})

it('locks profile writes after an unanswered save and resolves by reading', async () => {
  let month = '2020-01', writes = 0
  const user = userEvent.setup()
  setupApp(`${base}/profile`, { configure: ({ server, backend }) => {
    server.signInAs(USER_A)
    backend.addMember(WARD_1.wardId, USER_A.userId, ['WARD_MEMBER'])
    const original = backend.fetch
    vi.spyOn(backend, 'fetch').mockImplementation(async (input, init) => {
      if (!input.endsWith('/my-profile')) return original(input, init)
      if (init?.method === 'PUT') {
        writes++
        month = (JSON.parse(String(init.body)) as { hospitalJoinedOn: string }).hospitalJoinedOn
        throw new Error('Response lost')
      }
      return json(200, { nurseId: 'virtual-nurse', displayName: '가상 간호사', qualifications: [], active: true, linkedAccount: true, profile: { status: 'PENDING', hospitalJoinedOn: month }, team: null })
    })
  } })
  const input = await screen.findByLabelText('병원 입사 연월')
  fireEvent.change(input, { target: { value: '2021-02' } })
  await user.click(screen.getByRole('button', { name: '저장' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('최신 정보를 확인')
  expect(screen.getByRole('button', { name: '저장' })).toBeDisabled()
  expect(writes).toBe(1)
  await user.click(screen.getByRole('button', { name: '최신 정보 조회' }))
  await waitFor(() => expect(screen.getByLabelText('병원 입사 연월')).toHaveValue('2021-02'))
  expect(screen.getByRole('button', { name: '저장' })).toBeDisabled()
  expect(writes).toBe(1)
})
