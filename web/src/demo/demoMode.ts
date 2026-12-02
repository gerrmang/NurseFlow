import { API_BASE, browserFetch, type FetchLike } from '../api/http'

/**
 * In-browser demo mode (who: anyone shown the product without a server; why: browse every screen
 * with fictional data). Responses were recorded from the local demo runtime (scripts/demo) into
 * demo-data.json, which holds fictional staff only and no tokens. Writes are refused, so nothing is
 * saved. Real logins never pass through here: the flag is only set by the demo buttons.
 */
export type DemoRole = 'admin' | 'nurse'

const STORAGE_KEY = 'nurseflow.demo-role'
/** Fired on window when demo mode refuses a write, so the shell can say that nothing was saved. */
export const DEMO_WRITE_BLOCKED_EVENT = 'nurseflow:demo-write-blocked'

export interface DemoRecording {
  recordedAt: string
  months: { thisMonth: string; nextMonth: string }
  roles: Record<DemoRole, {
    session: { user: { userId: string; displayName: string; newUser?: boolean } }
    responses: Record<string, { status: number; etag: string | null; body: unknown }>
  }>
}

type StorageLike = Pick<Storage, 'getItem' | 'setItem' | 'removeItem'>

function storage(): StorageLike | null {
  try {
    return typeof window === 'undefined' ? null : window.sessionStorage
  } catch {
    return null
  }
}

export function demoRole(store: StorageLike | null = storage()): DemoRole | null {
  const value = store?.getItem(STORAGE_KEY)
  return value === 'admin' || value === 'nurse' ? value : null
}

export function enterDemo(role: DemoRole, store: StorageLike | null = storage()): void {
  store?.setItem(STORAGE_KEY, role)
}

export function leaveDemo(store: StorageLike | null = storage()): void {
  store?.removeItem(STORAGE_KEY)
}

const json = (status: number, body: unknown, etag?: string | null) =>
  new Response(status === 204 ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...(etag ? { ETag: etag } : {}) },
  })

/** Answers /api/v1 requests from a recording for one role. */
export function createDemoResponder(load: () => Promise<DemoRecording>, store: StorageLike | null = storage()) {
  return async (input: string, init?: RequestInit): Promise<Response> => {
    const role = demoRole(store)
    if (!role) return json(401, { code: 'SESSION_EXPIRED' })
    const recording = (await load()).roles[role]
    const path = input.startsWith(API_BASE) ? input.slice(API_BASE.length) : input
    const method = (init?.method ?? 'GET').toUpperCase()

    if (method === 'POST' && (path === '/auth/web/session/refresh' || path === '/auth/web/kakao/code')) {
      return json(200, {
        accessToken: 'demo-mode',
        accessTokenExpiresAt: new Date(Date.now() + 24 * 3600_000).toISOString(),
        user: recording.session.user,
      })
    }
    if (method === 'POST' && path === '/auth/web/logout') {
      leaveDemo(store)
      return json(204, null)
    }
    if (method !== 'GET') {
      if (typeof window !== 'undefined') window.dispatchEvent(new Event(DEMO_WRITE_BLOCKED_EVENT))
      return json(409, { code: 'DEMO_READ_ONLY' })
    }
    const hit = recording.responses[path]
    if (!hit) return json(404, { code: 'DEMO_NOT_RECORDED' })
    return json(hit.status, hit.body, hit.etag)
  }
}

let recording: Promise<DemoRecording> | null = null
const loadRecording = () => (recording ??= import('./demo-data.json').then(module => module.default as unknown as DemoRecording))

const demoResponder = createDemoResponder(loadRecording)

const REFRESH_PATH = `${API_BASE}/auth/web/session/refresh`

/**
 * The session restore at start-up must not block the login screen when no NurseFlow server answers
 * (web only via `npm run dev`, or a static preview such as Vercel). If the refresh call fails in
 * transport or gets a non-JSON answer (a proxy 502 page, a static 404), it is treated as "no
 * session", so the login screen and its demo buttons still appear. A JSON error from the real
 * server is passed through unchanged.
 */
export function withoutServerFallback(fetchImpl: FetchLike): FetchLike {
  return async (input, init) => {
    if (input !== REFRESH_PATH) return fetchImpl(input, init)
    let response: Response
    try {
      response = await fetchImpl(input, init)
    } catch (error) {
      if ((error as { name?: unknown } | null)?.name === 'AbortError') throw error
      return json(401, { code: 'SERVER_UNAVAILABLE' })
    }
    const fromServer = (response.headers.get('Content-Type') ?? '').includes('json')
    return response.ok || fromServer ? response : json(401, { code: 'SERVER_UNAVAILABLE' })
  }
}

const realFetch = withoutServerFallback(browserFetch)

/** Uses the recording while demo mode is on and the real server otherwise; checked on every call. */
export const appFetch: FetchLike = (input, init) => (demoRole() ? demoResponder(input, init) : realFetch(input, init))
