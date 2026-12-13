import { json } from '../test/fakeAuthServer'
import { WARD_1 } from '../test/fakeInvitationBackend'
import { FakeDraftServer } from '../test/draftFixtures'
import { createDraftApi } from './draftApi'
import { DraftReviewStore } from './DraftReviewStore'
import { DraftRosterStore } from './DraftRosterStore'

const MONTH = '2026-12'
async function setup(options: { draft?: boolean } = {}) {
  const server = new FakeDraftServer(MONTH)
  if (options.draft !== false) server.draft()
  const fetch = async (path: string, init?: RequestInit) => (await server.handle(path, init)) ?? json(404, { code: 'NOT_FOUND' })
  const wards = { getWards: vi.fn(async () => ({ items: [{ ...WARD_1, roles: ['WARD_ADMIN'], canViewWardCalendar: true }] })) } as never
  let n = 0
  const key = () => `key-${++n}`
  const api = createDraftApi(fetch, WARD_1.wardId)
  const store = new DraftRosterStore(WARD_1.wardId, api, wards, { now: new Date('2026-11-15T00:00:00Z'), key, setTimer: () => 0, clearTimer: () => undefined })
  const review = new DraftReviewStore(api, store, key)
  await store.reload()
  const load = async () => { const r = store.getSnapshot().roster!; await review.load(r.value.rosterId, r.etag, r.value.revision) }
  const confirm = () => { const r = store.getSnapshot().roster!; return review.confirm(r.value.rosterId, r.value.month, r.etag, r.value.revision) }
  const confirms = () => server.requests.filter(r => r.path.endsWith('/confirm'))
  return { server, store, review, load, confirm, confirms }
}
const ackAll = (review: DraftReviewStore) => { review.setGroup('general', true); review.setGroup('senior', true); review.setGroup('hours', true) }

it('loads precheck, confirmation check and Night diagnostics for the loaded revision', async () => {
  const { review, load } = await setup()
  await load()
  const s = review.getSnapshot()
  expect(s.failed).toEqual([])
  expect(s.precheck?.seniorCoverage[0]?.shortage).toBe(true)
  expect(s.check?.generalUnfilled.items.map(i => i.slotId)).toEqual(['s-2'])
  expect(s.check?.seniorUnfilled.items.map(i => i.slotId)).toEqual(['s-1'])
  expect(s.check?.hourShortfalls.items[0]?.shortfallMinutes).toBe(480)
  expect(s.night?.dedicatedHeadcount.status).toBe('SHORTAGE')
})

it('enables confirm only after every listed item is acknowledged', async () => {
  const { review, load, confirm, confirms } = await setup()
  await load()
  expect(review.ready).toBe(false)
  review.toggleSlot('s-1'); review.toggleSlot('s-2')
  expect(review.ready).toBe(false)
  expect(await confirm()).toBe(false)
  expect(confirms()).toHaveLength(0)
  review.toggleHour('n-2', 480)
  expect(review.ready).toBe(true)
  review.setGroup('general', false)
  expect(review.ready).toBe(false)
})

it('confirms with the exact acknowledgements, If-Match and a key, then shows the published result', async () => {
  const { server, store, review, load, confirm, confirms } = await setup()
  await load()
  ackAll(review)
  expect(await confirm()).toBe(true)
  const [request] = confirms()
  expect(request!.headers['if-match']).toBe('"roster-r-1-r1"')
  expect(request!.headers['idempotency-key']).toBeTruthy()
  expect(request!.body).toEqual({ acknowledgements: { generalUnfilledSlotIds: ['s-2'], seniorUnfilledSlotIds: ['s-1'], hourShortfalls: [{ nurseId: 'n-2', shortfallMinutes: 480 }] } })
  expect(server.published).toBe(true)
  expect(review.getSnapshot().published).toEqual({ month: MONTH, revision: 2 })
  expect(store.getSnapshot()).toMatchObject({ noDraft: true, publishedExists: true, held: false })
  expect(store.getSnapshot().notice).toContain(`${Number(MONTH.slice(5, 7))}월 근무표를 공개했어요`)
  expect(store.getSnapshot().notice).not.toContain(MONTH)
})

it('refuses to confirm while the server reports a blocking rule violation', async () => {
  const { server, review, load, confirm, confirms } = await setup()
  server.blocking = [{ code: 'REST_AFTER_NIGHT', severity: 'HARD', message: 'Night 다음 날에는 휴식이 필요합니다.' }]
  await load()
  ackAll(review)
  expect(review.ready).toBe(false)
  expect(await confirm()).toBe(false)
  expect(confirms()).toHaveLength(0)
})

it('reloads the check and clears acknowledgements on CONFIRM_ACK_MISMATCH', async () => {
  const { server, review, load, confirm } = await setup()
  await load()
  ackAll(review)
  // Target hours changed on the server after the admin checked (no roster revision change).
  server.hourShortfalls = [{ ...server.hourShortfalls[0]!, shortfallMinutes: 960 }]
  expect(await confirm()).toBe(false)
  const s = review.getSnapshot()
  expect(s.notice).toContain('확인 항목이 달라졌어요')
  expect(s.check?.hourShortfalls.items[0]?.shortfallMinutes).toBe(960)
  expect(s.ackedSlots).toEqual([])
  expect(s.ackedHours).toEqual([])
  expect(server.published).toBe(false)
})

it('shows server rule violations on 422 RULE_VIOLATION', async () => {
  const { server, review, load, confirm } = await setup()
  await load()
  ackAll(review)
  server.blocking = [{ code: 'REST_AFTER_NIGHT', severity: 'HARD', message: 'Night 다음 날에는 휴식이 필요합니다.' }]
  expect(await confirm()).toBe(false)
  expect(review.getSnapshot().violations[0]?.message).toContain('Night 다음 날')
  expect(review.getSnapshot().check?.blockingViolations).toHaveLength(1)
})

it('on 412 hands the conflict to the editor, which reloads and waits for acknowledgement', async () => {
  const { server, store, review, load, confirm, confirms } = await setup()
  await load()
  ackAll(review)
  server.bump()
  expect(await confirm()).toBe(false)
  expect(confirms()).toHaveLength(1)
  expect(store.getSnapshot()).toMatchObject({ conflict: true, held: false })
  expect(store.getSnapshot().roster?.value.revision).toBe(2)
  expect(server.published).toBe(false)
})

it('keeps an unknown confirm locked and recovers by resending the same request', async () => {
  const { server, store, review, load, confirm, confirms } = await setup()
  await load()
  ackAll(review)
  const handle = server.handle
  server.handle = async (input, init) => {
    const res = await handle(input, init)
    if (input.endsWith('/confirm')) { server.handle = handle; throw new TypeError('network') }
    return res
  }
  expect(await confirm()).toBe(false)
  expect(review.getSnapshot().pendingConfirm).not.toBeNull()
  expect(review.holding).toBe(true)
  expect(store.locked).toBe(true)
  store.acknowledge()
  expect(store.locked).toBe(true)
  // Published already on the server; the same key replays the first result instead of a stale refusal.
  expect(await review.recoverConfirm()).toBe(true)
  const [first, second] = confirms()
  expect(second!.headers['idempotency-key']).toBe(first!.headers['idempotency-key'])
  expect(second!.headers['if-match']).toBe(first!.headers['if-match'])
  expect(second!.body).toEqual(first!.body)
  expect(review.getSnapshot().pendingConfirm).toBeNull()
  expect(review.getSnapshot().published?.revision).toBe(2)
  expect(store.locked).toBe(false)
})

it('keeps acknowledgements for items that are still listed after the roster changes', async () => {
  const { store, review, load } = await setup()
  await load()
  ackAll(review)
  store.selectSlot('s-2')
  expect(await store.assign('n-1')).toBe(true)
  await load()
  const s = review.getSnapshot()
  expect(s.check?.generalUnfilled.count).toBe(0)
  expect(s.ackedSlots).toEqual(['s-1'])
  expect(review.ready).toBe(true)
})

it('loads ward readiness when the month has no draft', async () => {
  const { review } = await setup({ draft: false })
  await review.loadWard()
  expect(review.getSnapshot().readiness?.items.map(i => i.key)).toContain('NIGHT_POLICY')
})

it('blocks confirm when the check failed to load and reports which section failed', async () => {
  const { server, review, load } = await setup()
  server.failures.push({ match: '/confirmation-check', status: 500, body: { code: 'INTERNAL_ERROR' } })
  await load()
  expect(review.getSnapshot().failed).toEqual(['check'])
  expect(review.getSnapshot().precheck).not.toBeNull()
  ackAll(review)
  expect(review.ready).toBe(false)
})

it('never confirms with earlier acknowledgements while the new revision check is still loading', async () => {
  const { server, store, review, load, confirm, confirms } = await setup()
  await load()
  ackAll(review)
  // Another edit moves the roster to revision 2 but leaves the listed items the same (n-2 hours, both slots unfilled).
  server.bump()
  await store.reload()
  let release!: () => void
  const handle = server.handle
  server.handle = async (input, init) => {
    if (input.endsWith('/confirmation-check')) { await new Promise<void>(r => { release = r }); server.handle = handle }
    return handle(input, init)
  }
  const loading = load()
  await vi.waitFor(() => expect(release).toBeTypeOf('function'))
  expect(review.ready).toBe(false)
  expect(await confirm()).toBe(false)
  expect(confirms()).toHaveLength(0)
  release(); await loading
  expect(review.getSnapshot().check?.revision).toBe(2)
  expect(review.ready).toBe(true)
})

it('refuses a check computed for another revision than the loaded roster', async () => {
  const { server, store, review, confirm, confirms } = await setup()
  const r = store.getSnapshot().roster!
  server.bump() // the check now reports revision 2 while the page still holds revision 1
  await review.load(r.value.rosterId, r.etag, r.value.revision)
  ackAll(review)
  expect(review.getSnapshot().check?.revision).toBe(2)
  expect(review.ready).toBe(false)
  expect(await confirm()).toBe(false)
  expect(confirms()).toHaveLength(0)
})
