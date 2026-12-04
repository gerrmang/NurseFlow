import { describe, expect, it } from 'vitest'
import { createDemoResponder, demoRole, enterDemo, withoutServerFallback, withRecordedRests, type DemoRecording } from './demoMode'

function memoryStore() {
  const map = new Map<string, string>()
  return {
    getItem: (key: string) => map.get(key) ?? null,
    setItem: (key: string, value: string) => void map.set(key, value),
    removeItem: (key: string) => void map.delete(key),
  }
}

const recording: DemoRecording = {
  recordedAt: '2026-12-02T00:00:00Z',
  months: { thisMonth: '2026-12', nextMonth: '2027-01' },
  roles: {
    admin: {
      session: { user: { userId: 'u-admin', displayName: '가상 병동 관리자' } },
      stages: [
        { '/wards': { status: 200, etag: '"v3"', body: [{ wardId: 'w1' }] }, '/rosters/r1': { status: 200, etag: '"r0"', body: { assigned: 0 } } },
        { '/rosters/r1': { status: 200, etag: '"r1"', body: { assigned: 549 } } },
        {},
      ],
      transitions: { 'POST /rosters/r1/generation-jobs': { status: 202, etag: null, body: { jobId: 'j1' }, to: 1 } },
    },
    nurse: {
      session: { user: { userId: 'u-nurse', displayName: '가상 간호사 A2' } },
      stages: [{ '/wards/w1/published-rosters/mine?month=2027-01': { status: 404, etag: null, body: { code: 'ROSTER_NOT_FOUND' } } }, {}, {}],
      transitions: {},
    },
  },
}

describe('demo responder', () => {
  it('replays a recorded write and moves every later read to its stage', async () => {
    const store = memoryStore()
    enterDemo('admin', store)
    const state = { stage: 0 }
    const respond = createDemoResponder(async () => recording, store, state)
    expect(await (await respond('/api/v1/rosters/r1')).json()).toEqual({ assigned: 0 })
    const job = await respond('/api/v1/rosters/r1/generation-jobs', { method: 'POST', body: '{}' })
    expect(job.status).toBe(202)
    expect(state.stage).toBe(1)
    expect(await (await respond('/api/v1/rosters/r1')).json()).toEqual({ assigned: 549 })
    // Earlier stages still answer what the later stage did not change.
    expect((await respond('/api/v1/wards')).status).toBe(200)
  })

  it('answers 401 when demo mode is off, so the app stays signed out', async () => {
    const respond = createDemoResponder(async () => recording, memoryStore())
    expect((await respond('/api/v1/auth/web/session/refresh', { method: 'POST' })).status).toBe(401)
  })

  it('restores a session for the chosen role and serves recorded GETs with ETag', async () => {
    const store = memoryStore()
    enterDemo('admin', store)
    const respond = createDemoResponder(async () => recording, store)
    const session = await (await respond('/api/v1/auth/web/session/refresh', { method: 'POST' })).json()
    expect(session.user.displayName).toBe('가상 병동 관리자')
    const wards = await respond('/api/v1/wards')
    expect(wards.status).toBe(200)
    expect(wards.headers.get('ETag')).toBe('"v3"')
    expect(await wards.json()).toEqual([{ wardId: 'w1' }])
  })

  it('keeps recorded error statuses and reports unrecorded paths', async () => {
    const store = memoryStore()
    enterDemo('nurse', store)
    const respond = createDemoResponder(async () => recording, store)
    expect((await respond('/api/v1/wards/w1/published-rosters/mine?month=2027-01')).status).toBe(404)
    const missing = await respond('/api/v1/wards/w1/teams')
    expect(missing.status).toBe(404)
    expect((await missing.json()).code).toBe('DEMO_NOT_RECORDED')
  })

  it('refuses every write and leaves demo mode on logout', async () => {
    const store = memoryStore()
    enterDemo('nurse', store)
    const respond = createDemoResponder(async () => recording, store, { stage: 0 })
    const write = await respond('/api/v1/wards/w1/off-requests', { method: 'POST', body: '{}' })
    expect(write.status).toBe(409)
    expect((await write.json()).code).toBe('DEMO_READ_ONLY')
    expect((await respond('/api/v1/auth/web/logout', { method: 'POST' })).status).toBe(204)
    expect(demoRole(store)).toBeNull()
  })
})

describe('restore without a server', () => {
  const refresh = '/api/v1/auth/web/session/refresh'

  it('reports a missing server as SERVER_UNAVAILABLE (not 401, so a signed-in session is never expired by it)', async () => {
    const proxyError = withoutServerFallback(async () => new Response('Bad Gateway', { status: 502, headers: { 'Content-Type': 'text/plain' } }))
    const answer = await proxyError(refresh, { method: 'POST' })
    expect(answer.status).toBe(503)
    expect(await answer.json()).toEqual({ code: 'SERVER_UNAVAILABLE' })
    const offline = withoutServerFallback(async () => { throw new TypeError('Failed to fetch') })
    expect((await offline(refresh, { method: 'POST' })).status).toBe(503)
  })

  it('passes real server errors and other calls through unchanged', async () => {
    const serverError = withoutServerFallback(async () => new Response('{"code":"INTERNAL_ERROR"}', { status: 500, headers: { 'Content-Type': 'application/json' } }))
    expect((await serverError(refresh, { method: 'POST' })).status).toBe(500)
    const other = withoutServerFallback(async () => new Response('x', { status: 502 }))
    expect((await other('/api/v1/wards')).status).toBe(502)
  })
})

it('answers a recorded published month without rest days with an OF on each nurse day without a shift', () => {
  const slot = (date: string, nurseId: string | null) => ({ date, assignment: nurseId ? { nurseId, displayName: `가상 ${nurseId}` } : null })
  const ward = withRecordedRests('/wards/w/published-rosters?month=2027-02', { month: '2027-02', slots: [slot('2027-02-01', 'a'), slot('2027-02-02', null)] }) as { restDays: { nurseId: string; date: string; kind: string }[] }
  // The unfilled slot is not a nurse's day: only nurse a gets OF, on the 27 days without a shift.
  expect(ward.restDays).toHaveLength(27)
  expect(ward.restDays.every(r => r.nurseId === 'a' && r.kind === 'OF' && r.date !== '2027-02-01')).toBe(true)
  const mine = withRecordedRests('/wards/w/published-rosters/mine?month=2027-02', { month: '2027-02', assignments: [{ date: '2027-02-03' }] }) as { restDays: { date: string }[] }
  expect(mine.restDays.map(r => r.date)).not.toContain('2027-02-03')
  const stated = { month: '2027-02', assignments: [], restDays: [] }
  expect(withRecordedRests('/wards/w/published-rosters/mine?month=2027-02', stated)).toBe(stated)
})
