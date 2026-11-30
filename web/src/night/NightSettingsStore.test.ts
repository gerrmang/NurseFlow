import { json } from '../test/fakeAuthServer'
import { FakeNightServer, WARD_1 } from '../test/nightFixtures'
import { createNightSettingsApi } from '../api/nightSettingsApi'
import { NightSettingsStore } from './NightSettingsStore'

function setup(roles = ['WARD_ADMIN']) {
  const server = new FakeNightServer()
  const fetch = async (path: string, init?: RequestInit) => (await server.handle(path, init)) ?? json(404, { code: 'NOT_FOUND' })
  const wards = vi.fn(async () => ({ items: [{ ...WARD_1, roles, canViewWardCalendar: true }] })) as never
  const store = new NightSettingsStore(createNightSettingsApi(fetch, WARD_1.wardId), wards, WARD_1.wardId)
  const writes = () => server.requests.filter(r => r.method !== 'GET')
  return { server, store, writes }
}

it('refuses non-admins before reading protected settings', async () => {
  const { server, store } = setup(['WARD_MEMBER'])
  expect(await store.reload()).toBe(false)
  expect(store.getSnapshot().forbidden).toBe(true)
  expect(server.requests).toHaveLength(0)
})

it('saves the policy with If-Match and keeps the new ETag', async () => {
  const { server, store, writes } = setup()
  await store.reload()
  store.editPolicy({ ...store.getSnapshot().form!, dedicatedHeadcount: 3 })
  expect(await store.savePolicy()).toBe(true)
  expect(writes()[0]!.headers['if-match']).toBe('"policy-1"')
  expect(writes()[0]!.body).toEqual({ sofNightThreshold: 6, sofDays: 1, dedicatedHeadcount: 3, dedicatedRotationMonths: 3, dedicatedMinNights: 15 })
  expect(store.getSnapshot()).toMatchObject({ etag: '"policy-2"', dirty: false })
  expect(server.policy.dedicatedHeadcount).toBe(3)
})

it('blocks invalid policy input before sending', async () => {
  const { store, writes } = setup()
  await store.reload()
  store.editPolicy({ ...store.getSnapshot().form!, dedicatedRotationMonths: 13 })
  expect(store.canSavePolicy).toBe(false)
  store.editPolicy({ ...store.getSnapshot().form!, dedicatedRotationMonths: NaN })
  expect(await store.savePolicy()).toBe(false)
  expect(writes()).toHaveLength(0)
})

it('on 412 keeps the input, shows the latest values and never resends', async () => {
  const { server, store, writes } = setup()
  await store.reload()
  store.editPolicy({ ...store.getSnapshot().form!, sofDays: 2 })
  server.bump({ dedicatedMinNights: 12 })
  expect(await store.savePolicy()).toBe(false)
  expect(writes()).toHaveLength(1)
  const s = store.getSnapshot()
  expect(s).toMatchObject({ conflict: true, dirty: true, etag: '"policy-2"' })
  expect(s.form!.sofDays).toBe(2)
  expect(s.policy!.dedicatedMinNights).toBe(12)
  expect(s.notice).toContain('다른 관리자가 병동 정책을 먼저 바꿨어요')
  // Saving again is the admin's explicit decision, with the newer revision.
  expect(await store.savePolicy()).toBe(true)
  expect(writes()[1]!.headers['if-match']).toBe('"policy-2"')
})

it('locks saving after an unknown policy result until reloaded', async () => {
  const { server, store, writes } = setup()
  await store.reload()
  store.editPolicy({ ...store.getSnapshot().form!, sofDays: 0 })
  server.failures.push({ match: '/night-policy', method: 'PUT', status: 503, body: { code: 'INTERNAL_ERROR' } })
  expect(await store.savePolicy()).toBe(false)
  expect(store.getSnapshot().uncertain).toBe(true)
  expect(await store.savePolicy()).toBe(false)
  expect(writes()).toHaveLength(1)
  await store.reload()
  expect(store.getSnapshot()).toMatchObject({ uncertain: false, dirty: false })
})

it('creates a term with the rotation default and reloads the list', async () => {
  const { server, store, writes } = setup()
  await store.reload()
  expect(await store.createTerm('n-1', '2027-01', null)).toBe(true)
  expect(writes()[0]!.body).toEqual({ nurseId: 'n-1', startMonth: '2027-01', endMonth: '2027-03' })
  expect(store.getSnapshot().terms.map(t => [t.startMonth, t.endMonth])).toEqual([['2027-01', '2027-03']])
  expect(store.getSnapshot().notice).toContain('2027-01~2027-03 Night 전담으로 지정했어요')
  expect(server.terms).toHaveLength(1)
})

it('explains an overlapping term', async () => {
  const { server, store } = setup()
  server.term('n-1', '2027-01', '2027-03')
  await store.reload()
  expect(await store.createTerm('n-1', '2027-03', '2027-05')).toBe(false)
  expect(store.getSnapshot().notice).toContain('다른 전담 기간과 겹쳐요')
  expect(server.terms).toHaveLength(1)
})

it('re-reads terms after an unknown create result; a retry returns the same record', async () => {
  const { server, store } = setup()
  await store.reload()
  const handle = server.handle
  server.handle = async (input, init) => {
    const res = await handle(input, init)
    if (init?.method === 'POST') { server.handle = handle; throw new TypeError('network') }
    return res
  }
  expect(await store.createTerm('n-2', '2027-01', '2027-02')).toBe(false)
  expect(store.getSnapshot().notice).toContain('처리 결과가 불명확해요')
  expect(store.getSnapshot().terms).toHaveLength(1)
  expect(await store.createTerm('n-2', '2027-01', '2027-02')).toBe(true)
  expect(server.terms).toHaveLength(1)
})

it('shortens and cancels terms, showing cancelled ones on request', async () => {
  const { server, store } = setup()
  const running = server.term('n-1', '2026-11', '2027-01')
  const future = server.term('n-2', '2027-03', '2027-05')
  await store.reload()
  expect(await store.endTerm(running, '2026-12')).toBe(true)
  expect(store.getSnapshot().notice).toContain('2026-12까지로 줄였어요')
  expect(await store.endTerm(future, '2027-02')).toBe(true)
  expect(store.getSnapshot().notice).toContain('시작 전담을 취소했어요')
  expect(store.getSnapshot().terms.map(t => t.status)).toEqual(['SHORTENED'])
  store.setIncludeCancelled(true)
  await vi.waitFor(() => expect(store.getSnapshot().terms.map(t => t.status)).toEqual(['SHORTENED', 'CANCELLED']))
})

it('reports an end month later than the current end', async () => {
  const { server, store } = setup()
  const t = server.term('n-1', '2027-01', '2027-03')
  await store.reload()
  expect(await store.endTerm(t, '2027-04')).toBe(false)
  expect(store.getSnapshot().notice).toContain('전담 기간을 확인해 주세요')
})

it('after a 412 resave keeps another admins change to a field this admin did not touch', async () => {
  const { server, store, writes } = setup()
  await store.reload()
  store.editPolicy({ ...store.getSnapshot().form!, sofDays: 2 })
  server.bump({ dedicatedMinNights: 12 })
  expect(await store.savePolicy()).toBe(false)
  expect(store.getSnapshot().conflicts).toEqual([])
  expect(await store.savePolicy()).toBe(true)
  expect(writes()[1]!.body).toMatchObject({ sofDays: 2, dedicatedMinNights: 12 })
  expect(server.policy).toMatchObject({ sofDays: 2, dedicatedMinNights: 12 })
})

it('asks which value to keep when both admins changed the same field', async () => {
  const { server, store, writes } = setup()
  await store.reload()
  store.editPolicy({ ...store.getSnapshot().form!, dedicatedHeadcount: 3, sofDays: 2 })
  server.bump({ dedicatedHeadcount: 4 })
  expect(await store.savePolicy()).toBe(false)
  expect(store.getSnapshot().conflicts).toEqual(['dedicatedHeadcount'])
  expect(store.canSavePolicy).toBe(false)
  expect(await store.savePolicy()).toBe(false)
  expect(writes()).toHaveLength(1)
  store.resolveConflict('dedicatedHeadcount', 'theirs')
  expect(store.canSavePolicy).toBe(true)
  expect(await store.savePolicy()).toBe(true)
  expect(server.policy).toMatchObject({ dedicatedHeadcount: 4, sofDays: 2 })
})

it('saves the end month shown on screen even if the rotation changed on the server', async () => {
  const { server, store } = setup()
  await store.reload()
  server.bump({ dedicatedRotationMonths: 6 })
  expect(await store.createTerm('n-1', '2027-01', null)).toBe(true)
  expect(server.terms[0]).toMatchObject({ startMonth: '2027-01', endMonth: '2027-03' })
})

it('does not leave the screen loading when the cancelled filter is toggled during a reload', async () => {
  const { server, store } = setup()
  await store.reload()
  let release!: () => void
  const handle = server.handle
  server.handle = async (input, init) => {
    if (input.endsWith('/night-policy') && (init?.method ?? 'GET') === 'GET') { await new Promise<void>(r => { release = r }); server.handle = handle }
    return handle(input, init)
  }
  const reloading = store.reload()
  await vi.waitFor(() => expect(release).toBeTypeOf('function'))
  store.setIncludeCancelled(true)
  release(); await reloading
  expect(store.getSnapshot().loading).toBe(false)
  expect(store.locked).toBe(false)
})

/** Holds the next matching GET with the response computed now, so it arrives later carrying old data. */
function holdStale(server: FakeNightServer, match: (input: string) => boolean) {
  let release!: () => void
  const handle = server.handle
  server.handle = async (input, init) => {
    if ((init?.method ?? 'GET') !== 'GET' || !match(input)) return handle(input, init)
    server.handle = handle
    const res = await handle(input, init)
    await new Promise<void>(r => { release = r })
    return res
  }
  return () => vi.waitFor(() => expect(release).toBeTypeOf('function')).then(() => release)
}

it('a late filtered list read does not overwrite the list a newer full reload loaded', async () => {
  const { server, store } = setup()
  await store.reload()
  const held = holdStale(server, input => input.includes('includeCancelled=true'))
  store.setIncludeCancelled(true)
  const release = await held()
  server.term('n-1', '2027-01', '2027-03')
  expect(await store.reload()).toBe(true)
  expect(store.getSnapshot().terms).toHaveLength(1)
  release()
  await new Promise(r => setTimeout(r, 10))
  expect(store.getSnapshot().terms).toHaveLength(1)
})

it('when the reload after a 412 fails, the manual reload keeps the input and merges it', async () => {
  const { server, store, writes } = setup()
  await store.reload()
  store.editPolicy({ ...store.getSnapshot().form!, sofDays: 2 })
  server.bump({ dedicatedMinNights: 12 })
  server.failures.push({ match: '/night-policy', method: 'GET', status: 500, body: { code: 'INTERNAL_ERROR' } })
  expect(await store.savePolicy()).toBe(false)
  expect(store.getSnapshot()).toMatchObject({ conflict: true, dirty: true })
  expect(store.getSnapshot().form!.sofDays).toBe(2)
  expect(await store.reload()).toBe(true)
  expect(store.getSnapshot().form).toMatchObject({ sofDays: 2, dedicatedMinNights: 12 })
  expect(store.getSnapshot()).toMatchObject({ conflict: true, dirty: true, conflicts: [] })
  expect(await store.savePolicy()).toBe(true)
  expect(writes()).toHaveLength(2)
  expect(server.policy).toMatchObject({ sofDays: 2, dedicatedMinNights: 12 })
})

it('a manual reload during a conflict keeps an unresolved choice open', async () => {
  const { server, store } = setup()
  await store.reload()
  store.editPolicy({ ...store.getSnapshot().form!, dedicatedHeadcount: 3 })
  server.bump({ dedicatedHeadcount: 4 })
  expect(await store.savePolicy()).toBe(false)
  expect(store.getSnapshot().conflicts).toEqual(['dedicatedHeadcount'])
  expect(await store.reload()).toBe(true)
  expect(store.getSnapshot().conflicts).toEqual(['dedicatedHeadcount'])
  expect(store.getSnapshot().form!.dedicatedHeadcount).toBe(3)
  expect(store.canSavePolicy).toBe(false)
})

it('stays locked until the list is re-read after a term write', async () => {
  const { server, store } = setup()
  await store.reload()
  const held = holdStale(server, input => input.includes('night-dedicated-terms'))
  const creating = store.createTerm('n-1', '2027-01', '2027-03')
  const release = await held()
  expect(store.locked).toBe(true)
  release()
  expect(await creating).toBe(true)
  expect(store.locked).toBe(false)
  expect(store.getSnapshot().error).toBe(false)
})
