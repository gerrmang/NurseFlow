import { API_BASE, browserFetch, type FetchLike } from '../api/http'
import { createDemoWorld, type DemoWorld } from './demoWorld'

/**
 * In-browser demo mode (who: anyone shown the product without a server; why: browse every screen
 * with fictional data). Responses were recorded from the local demo runtime (scripts/demo) into
 * demo-data.json, which holds fictional staff only and no tokens. On top of it a small in-memory ward
 * (demoWorld.ts) answers the demo's core writes (칸 직접 배치, 자동배치, 공개, Night 전담·지원근무·필요 인원·연속근무
 * 설정, 희망 오프 신청·결정) in the browser only; nothing reaches a server and a reload starts over. Other writes
 * are refused. Real logins never pass through here: the flag is only set by the demo buttons.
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
    /** GET responses by stage: 0 next month is an empty draft, 1 after 자동배치, 2 after 공개. */
    stages: Record<string, RecordedResponse>[]
    /** Writes the demo can replay ("POST /rosters/{id}/generation-jobs"), with the stage they lead to. */
    transitions: Record<string, RecordedResponse & { to: number }>
  }>
}

interface RecordedResponse { status: number; etag: string | null; body: unknown }

/** The demo's progress, shared by both roles and kept in memory only: a reload starts over. */
export interface DemoProgress { stage: number; world?: DemoWorld | null }
const progress: DemoProgress = { stage: 0 }

function bodyOf(init?: RequestInit): unknown {
  if (typeof init?.body !== 'string') return undefined
  try { return JSON.parse(init.body) } catch { return undefined }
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
export function createDemoResponder(load: () => Promise<DemoRecording>, store: StorageLike | null = storage(), state: DemoProgress = progress) {
  return async (input: string, init?: RequestInit): Promise<Response> => {
    const role = demoRole(store)
    if (!role) return json(401, { code: 'SESSION_EXPIRED' })
    const loaded = await load()
    const recording = loaded.roles[role]
    const path = input.startsWith(API_BASE) ? input.slice(API_BASE.length) : input
    const method = (init?.method ?? 'GET').toUpperCase()
    if (state.world === undefined) {
      const admin = loaded.roles.admin?.stages[0], nurse = loaded.roles.nurse?.stages[0]
      const prev = loaded.months.thisMonth
      state.world = admin && nurse ? createDemoWorld(admin, nurse, loaded.months.nextMonth, prev) : null
    }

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
    const live = state.world && !path.startsWith('/auth/') ? state.world.handle(role, method, path, bodyOf(init)) : null
    if (live) {
      if (method === 'POST' && /\/generation-jobs$/.test(path) && live.status < 300) state.stage = Math.max(state.stage, 1)
      if (method === 'POST' && /\/confirm$/.test(path) && live.status < 300) state.stage = 2
      return json(live.status, live.body, live.etag)
    }
    if (method !== 'GET') {
      const step = recording.transitions[`${method} ${path}`]
      if (step && step.to >= state.stage) {
        state.stage = step.to
        return json(step.status, step.body, step.etag)
      }
      if (typeof window !== 'undefined') window.dispatchEvent(new Event(DEMO_WRITE_BLOCKED_EVENT))
      return json(409, { code: 'DEMO_READ_ONLY' })
    }
    for (let stage = Math.min(state.stage, recording.stages.length - 1); stage >= 0; stage--) {
      const hit = recording.stages[stage]![path]
      if (hit) return json(hit.status, withRecordedRests(path, hit.body), hit.etag)
    }
    return json(404, { code: 'DEMO_NOT_RECORDED' })
  }
}

type Json = Record<string, unknown>
const daysOf = (month: string) => Array.from({ length: new Date(Date.UTC(Number(month.slice(0, 4)), Number(month.slice(5, 7)), 0)).getUTCDate() }, (_, i) => `${month}-${String(i + 1).padStart(2, '0')}`)
/**
 * The recorded published months come from a server before explicit rest days: like automatic placement does now,
 * each nurse's day without a shift is answered as a stated OF. Recordings that carry `restDays` are left as they are.
 */
export function withRecordedRests(path: string, body: unknown): unknown {
  if (!/\/published-rosters(\/mine)?\?/.test(path) || body === null || typeof body !== 'object' || 'restDays' in body) return body
  const calendar = body as Json, month = String(calendar.month ?? '')
  if (!/^\d{4}-\d{2}$/.test(month)) return body
  if (Array.isArray(calendar.assignments)) {
    const worked = new Set((calendar.assignments as Json[]).map(a => String(a.date)))
    return { ...calendar, restDays: worked.size ? daysOf(month).filter(d => !worked.has(d)).map(date => ({ date, kind: 'OF' })) : [] }
  }
  if (!Array.isArray(calendar.slots)) return body
  const nurses = new Map<string, { name: string; days: Set<string> }>()
  for (const slot of calendar.slots as Json[]) {
    const who = slot.assignment as { nurseId: string; displayName: string } | null
    if (!who) continue
    const nurse = nurses.get(who.nurseId) ?? { name: who.displayName, days: new Set<string>() }
    nurse.days.add(String(slot.date)); nurses.set(who.nurseId, nurse)
  }
  const restDays = daysOf(month).flatMap(date => [...nurses].filter(([, n]) => !n.days.has(date)).map(([nurseId, n]) => ({ nurseId, displayName: n.name, date, kind: 'OF' })))
  return { ...calendar, restDays }
}

let recording: Promise<DemoRecording> | null = null
const loadRecording = () => (recording ??= import('./demo-data.json').then(module => module.default as unknown as DemoRecording))

const demoResponder = createDemoResponder(loadRecording)

const REFRESH_PATH = `${API_BASE}/auth/web/session/refresh`

/**
 * The session restore at start-up must not block the login screen when no NurseFlow server answers
 * (web only via `npm run dev`, or a static preview such as Vercel). If the refresh call fails in
 * transport or gets a non-JSON answer (a proxy 502 page, a static 404), it becomes 503
 * `SERVER_UNAVAILABLE`. Only the start-up restore turns that into the login screen (with its demo
 * buttons); a token renewal during a signed-in session keeps the session and reports the connection
 * error, as before. A JSON error from the real server is passed through unchanged.
 */
export function withoutServerFallback(fetchImpl: FetchLike): FetchLike {
  return async (input, init) => {
    if (input !== REFRESH_PATH) return fetchImpl(input, init)
    let response: Response
    try {
      response = await fetchImpl(input, init)
    } catch (error) {
      if ((error as { name?: unknown } | null)?.name === 'AbortError') throw error
      return json(503, { code: 'SERVER_UNAVAILABLE' })
    }
    const fromServer = (response.headers.get('Content-Type') ?? '').includes('json')
    return response.ok || fromServer ? response : json(503, { code: 'SERVER_UNAVAILABLE' })
  }
}

const realFetch = withoutServerFallback(browserFetch)

/** Uses the recording while demo mode is on and the real server otherwise; checked on every call. */
export const appFetch: FetchLike = (input, init) => (demoRole() ? demoResponder(input, init) : realFetch(input, init))
