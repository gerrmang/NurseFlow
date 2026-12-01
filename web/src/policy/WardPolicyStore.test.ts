import { ApiError } from '../api/http'
import { WardPolicyStore } from './WardPolicyStore'
import { json } from '../test/fakeAuthServer'

const wards = async () => ({ items: [{ wardId: 'virtual-ward', wardName: '가상 병동', roles: ['WARD_ADMIN' as const], canViewWardCalendar: true }] })
it('rejects malformed policy values even with a matching revision ETag', async () => {
  const fetch = vi.fn(async () => { const response = json(200, { maxConsecutiveWorkDays: null, policyRevision: 1 }); response.headers.set('ETag', '"policy-1"'); return response })
  const store = new WardPolicyStore('rules', fetch, wards, 'virtual-ward')
  await store.reload()
  expect(store.editable).toBe(false)
  expect(store.getSnapshot().data).toBeUndefined()
  expect(store.getSnapshot().error).toBe(true)
})
function fixture() {
  let revision = 0, days = 5, writes = 0, lose = false
  const fetch = vi.fn(async (_path: string, init?: RequestInit) => {
    if (init?.method === 'PUT') {
      writes++
      if (new Headers(init.headers).get('If-Match') !== `"policy-${revision}"`) return json(412, { code: 'STALE_POLICY_REVISION' })
      days = (JSON.parse(String(init.body)) as { maxConsecutiveWorkDays: number }).maxConsecutiveWorkDays
      revision++
      if (lose) throw new ApiError(0, 'NETWORK')
    }
    const response = json(200, { maxConsecutiveWorkDays: days, policyRevision: revision })
    response.headers.set('ETag', `"policy-${revision}"`)
    return response
  })
  const store = new WardPolicyStore('rules', fetch, wards, 'virtual-ward')
  return { store, fetch, loseNext: () => { lose = true }, writes: () => writes }
}
it('does not call an administrator policy endpoint for a nurse', async () => {
  const fetch = vi.fn()
  const store = new WardPolicyStore('rules', fetch, async () => ({ items: [{ wardId: 'virtual-ward', wardName: '가상 병동', roles: ['WARD_MEMBER'], canViewWardCalendar: true }] }), 'virtual-ward')
  await store.reload()
  expect(fetch).not.toHaveBeenCalled()
  expect(store.getSnapshot().denied).toBe(true)
})
it('uses the server ETag and reads the saved value after a write', async () => {
  const app = fixture(); await app.store.reload()
  const tag = app.store.getSnapshot().data!.etag
  await app.store.run(async () => { await app.store.request('consecutive-work-policy', 'PUT', { maxConsecutiveWorkDays: 4 }, tag) })
  expect(app.writes()).toBe(1)
  expect(app.store.getSnapshot().data!.etag).toBe('"policy-1"')
  expect(app.store.getSnapshot().data!.value).toMatchObject({ maxConsecutiveWorkDays: 4 })
})
it('locks an unanswered write and resolves it by reading without automatically replaying', async () => {
  const app = fixture(); await app.store.reload(); app.loseNext()
  await app.store.run(async () => { await app.store.request('consecutive-work-policy', 'PUT', { maxConsecutiveWorkDays: 4 }, app.store.getSnapshot().data!.etag) })
  expect(app.store.getSnapshot().uncertain).toBe(true)
  await app.store.run(async () => { throw new Error('Must not run') })
  expect(app.writes()).toBe(1)
  await app.store.reload()
  expect(app.store.getSnapshot().uncertain).toBe(false)
  expect(app.store.getSnapshot().data!.value).toMatchObject({ maxConsecutiveWorkDays: 4 })
  expect(app.writes()).toBe(1)
})
it('requires re-reading after a stale policy and never overwrites the latest setting', async () => {
  const app = fixture(); await app.store.reload()
  await app.store.run(async () => { await app.store.request('consecutive-work-policy', 'PUT', { maxConsecutiveWorkDays: 3 }, '"policy-99"') })
  expect(app.store.getSnapshot().uncertain).toBe(true)
  expect(app.store.canRecover).toBe(false)
  await app.store.reload()
  expect(app.store.getSnapshot().data!.value).toMatchObject({ maxConsecutiveWorkDays: 5 })
})
