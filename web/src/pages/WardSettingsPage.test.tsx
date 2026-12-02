import { screen, within } from '@testing-library/react'
import { setupApp } from '../test/harness'
import { json, USER_A } from '../test/fakeAuthServer'
import { WARD_1 } from '../test/fakeInvitationBackend'

const home = `/wards/${WARD_1.wardId}`
function setup(readiness: () => Response) {
  return setupApp(`${home}/settings`, { configure: ({ server, backend }) => {
    server.signInAs(USER_A)
    const base = backend.fetch
    vi.spyOn(backend, 'fetch').mockImplementation(async (input, init) => {
      if (input.endsWith('/wards')) return json(200, { items: [{ ...WARD_1, roles: ['WARD_ADMIN'], canViewWardCalendar: true }] })
      if (input.endsWith('/setup-readiness')) return readiness()
      return base(input, init)
    })
  } })
}
const item = (key: string, status: string, message: string) => ({ key, status, blocking: status === 'MISSING', message, missing: [] })

it('shows how ready the ward is and links every item to the screen that sets it', async () => {
  setup(() => json(200, { wardId: WARD_1.wardId, ready: false, completedCount: 1, totalCount: 3, items: [
    item('SHIFT_TYPES', 'COMPLETE', 'D · E · N 3개'), item('TEAM_SENIORS', 'MISSING', '선임이 없는 팀 1개'), item('OFF_REQUEST_POLICY', 'DEFAULT', '기본 한도 사용'),
  ] }))
  const progress = await screen.findByRole('region', { name: '근무표 만들 준비' })
  expect(progress).toHaveTextContent('3개 중 1개 완료')
  expect(progress).toHaveTextContent('자동 배치를 시작할 수 없어요')
  const list = screen.getByRole('list', { name: '준비 항목' })
  expect(within(list).getByRole('link', { name: /근무 유형.*완료/ })).toHaveAttribute('href', `${home}/schedule-settings`)
  expect(within(list).getByRole('link', { name: /팀 선임.*미설정/ })).toHaveAttribute('href', `${home}/staff`)
  expect(within(list).getByRole('link', { name: /희망 오프 정책.*기본값/ })).toHaveAttribute('href', `${home}/off-requests`)
  expect(within(screen.getByRole('navigation', { name: '병동 메뉴' })).getByRole('link', { name: '설정' })).toHaveAttribute('aria-current', 'page')
})

it('still lists the settings screens when readiness cannot be read', async () => {
  setup(() => json(503, { code: 'SERVICE_UNAVAILABLE' }))
  expect(await screen.findByRole('alert')).toBeInTheDocument()
  expect(screen.getByRole('button', { name: '다시 시도' })).toBeInTheDocument()
  expect(within(screen.getByRole('region', { name: '설정 화면' })).getByRole('link', { name: /Night 설정/ })).toHaveAttribute('href', `${home}/night-settings`)
})

it('shows a nurse no admin screens, only the way back to the ward', async () => {
  setup(() => json(403, { code: 'WARD_ADMIN_REQUIRED' }))
  expect(await screen.findByRole('alert')).toHaveTextContent('병동 관리자만')
  expect(screen.getByRole('link', { name: '병동 홈으로' })).toHaveAttribute('href', home)
  expect(screen.queryByRole('region', { name: '설정 화면' })).not.toBeInTheDocument()
  expect(screen.queryByRole('button', { name: '다시 시도' })).not.toBeInTheDocument()
})
