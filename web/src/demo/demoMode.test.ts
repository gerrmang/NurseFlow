import { describe, expect, it } from 'vitest'
import { createDemoResponder, demoRole, enterDemo, withoutServerFallback, type DemoRecording } from './demoMode'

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
      responses: { '/wards': { status: 200, etag: '"v3"', body: [{ wardId: 'w1' }] } },
    },
    nurse: {
      session: { user: { userId: 'u-nurse', displayName: '가상 간호사 A2' } },
      responses: { '/wards/w1/published-rosters/mine?month=2027-01': { status: 404, etag: null, body: { code: 'ROSTER_NOT_FOUND' } } },
    },
  },
}

describe('demo responder', () => {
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
    const respond = createDemoResponder(async () => recording, store)
    const write = await respond('/api/v1/wards/w1/off-requests', { method: 'POST', body: '{}' })
    expect(write.status).toBe(409)
    expect((await write.json()).code).toBe('DEMO_READ_ONLY')
    expect((await respond('/api/v1/auth/web/logout', { method: 'POST' })).status).toBe(204)
    expect(demoRole(store)).toBeNull()
  })
})

describe('restore without a server', () => {
  const refresh = '/api/v1/auth/web/session/refresh'

  it('treats a missing server as signed out so the login screen appears', async () => {
    const proxyError = withoutServerFallback(async () => new Response('Bad Gateway', { status: 502, headers: { 'Content-Type': 'text/plain' } }))
    expect((await proxyError(refresh, { method: 'POST' })).status).toBe(401)
    const offline = withoutServerFallback(async () => { throw new TypeError('Failed to fetch') })
    expect((await offline(refresh, { method: 'POST' })).status).toBe(401)
  })

  it('passes real server errors and other calls through unchanged', async () => {
    const serverError = withoutServerFallback(async () => new Response('{"code":"INTERNAL_ERROR"}', { status: 500, headers: { 'Content-Type': 'application/json' } }))
    expect((await serverError(refresh, { method: 'POST' })).status).toBe(500)
    const other = withoutServerFallback(async () => new Response('x', { status: 502 }))
    expect((await other('/api/v1/wards')).status).toBe(502)
  })
})
