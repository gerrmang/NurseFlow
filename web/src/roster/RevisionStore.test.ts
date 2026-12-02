import { describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/http'
import type { PersonalChanges, RevisionHistory } from '../api/revisionApi'
import { RevisionStore } from './RevisionStore'
import { revisionRows } from './revisionRows'

const history: RevisionHistory = { wardId: 'ward', month: '2026-12', items: [{ revision: 7, current: true, publishedAt: '2026-12-01T00:00:00Z' }, { revision: 3, current: false, publishedAt: '2026-11-25T00:00:00Z' }] }
const changes: PersonalChanges = { wardId: 'ward', month: '2026-12', timeZone: 'Asia/Seoul', revision: 7, previousRevision: 3, changes: [] }
function setup() {
  const api = { history: vi.fn().mockResolvedValue(history), mine: vi.fn().mockResolvedValue(changes), ward: vi.fn() }
  return { api, store: new RevisionStore(api, 'ward', '2026-12', 'mine', 7) }
}
describe('publication comparison', () => {
  it('uses only the personal endpoint and accepts nonconsecutive public revisions', async () => {
    const { api, store } = setup(); await store.load()
    expect(store.getState().status).toBe('ready'); expect(api.ward).not.toHaveBeenCalled()
  })
  it('distinguishes first publication from unchanged publication', async () => {
    const { api, store } = setup()
    api.history.mockResolvedValue({ ...history, items: [history.items[0]] }); api.mine.mockResolvedValue({ ...changes, previousRevision: null })
    await store.load(); expect(store.getState().changes?.previousRevision).toBeNull()
    api.history.mockResolvedValue(history); api.mine.mockResolvedValue(changes)
    await store.load(); expect(store.getState().changes?.previousRevision).toBe(3)
  })
  it.each([{ ...changes, revision: 8 }, { ...changes, previousRevision: 2 }])('rejects reads spanning publications', async value => {
    const { api, store } = setup(); api.mine.mockResolvedValue(value); await store.load()
    expect(store.getState().error?.code).toBe('PUBLICATION_CHANGED'); expect(store.getState().changes).toBeNull()
  })
  it('drops late comparison results after leaving', async () => {
    const { api, store } = setup(); let finish!: (value: PersonalChanges) => void
    api.mine.mockReturnValue(new Promise<PersonalChanges>(resolve => { finish = resolve }))
    const pending = store.load(); await vi.waitFor(() => expect(api.mine).toHaveBeenCalled())
    store.stop(); finish(changes); await pending; expect(store.getState().changes).toBeNull()
  })
  it('clears cached identities when access is revoked', async () => {
    const { api, store } = setup(); await store.load(); api.history.mockRejectedValue(new ApiError(403, 'FORBIDDEN')); await store.load()
    expect(store.getState().history).toBeNull(); expect(store.getState().changes).toBeNull(); expect(api.mine).toHaveBeenCalledTimes(1)
  })
  it('rejects another ward response', async () => {
    const { api, store } = setup(); api.mine.mockResolvedValue({ ...changes, wardId: 'other' }); await store.load()
    expect(store.getState().error?.code).toBe('INVALID_RESPONSE')
  })
  it('excludes unchanged ward assignees while retaining time changes and multiple shifts', () => {
    const s = (id: string, code = 'D', start = '2026-12-01T00:00:00Z') => ({ nurseId: id, displayName: `가상 ${id}`, shiftCode: code, startsAt: start, endsAt: '2026-12-01T08:00:00Z' })
    const rows = revisionRows({ ...changes, changedDates: ['2026-12-01'], changes: [
      { date: '2026-12-01', shiftTypeId: 'd', shiftCode: 'D', before: [s('same'), s('changed')], after: [s('same'), s('changed', 'D', '2026-12-01T01:00:00Z')] },
      { date: '2026-12-01', shiftTypeId: 'e', shiftCode: 'E', before: [], after: [s('changed', 'E')] },
    ] })
    expect(rows).toHaveLength(1); expect(rows[0]!.after).toHaveLength(2); expect(rows[0]!.name).toBe('가상 changed')
  })
})
