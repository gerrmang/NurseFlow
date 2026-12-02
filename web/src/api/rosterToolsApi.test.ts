import { describe, expect, it, vi } from 'vitest'
import { createRosterToolsApi } from './rosterToolsApi'

const json = (body: unknown, etag?: string) => new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json', ...(etag ? { ETag: etag } : {}) } })

describe('rosterToolsApi', () => {
  it('reads rest days with the roster ETag and saves them back with If-Match', async () => {
    const fetch = vi.fn()
      .mockResolvedValueOnce(json({ items: [{ nurseId: 'n1', date: '2026-12-01', kind: 'OF' }] }, '"roster-3"'))
      .mockResolvedValueOnce(json({ items: [{ nurseId: 'n1', date: '2026-12-02', kind: 'SOF', suggested: false }] }, '"roster-4"'))
    const api = createRosterToolsApi(fetch)
    const read = await api.restDays('r1')
    expect(read.etag).toBe('"roster-3"')
    const saved = await api.saveRestDays('r1', [{ nurseId: 'n1', date: '2026-12-02', kind: 'SOF', suggested: true }], read.etag)
    expect(saved.etag).toBe('"roster-4"')
    const [path, init] = fetch.mock.calls[1]!
    expect(path).toBe('/rosters/r1/rest-days')
    expect(init.headers['If-Match']).toBe('"roster-3"')
    expect(JSON.parse(init.body)).toEqual({ items: [{ nurseId: 'n1', date: '2026-12-02', kind: 'SOF' }] })
  })

  it('rejects a rest-day response without an ETag', async () => {
    const api = createRosterToolsApi(vi.fn().mockResolvedValue(json({ items: [] })))
    await expect(api.restDays('r1')).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
  })
})
