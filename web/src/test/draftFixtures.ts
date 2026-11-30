import { json } from './fakeAuthServer'
import { WARD_1 } from './fakeInvitationBackend'
import type { Diagnostic, GenerationJob, Roster, Slot } from '../draft/draftApi'

/** Fictional nurses and an in-memory draft backend for B10b-1 tests. No real staff or leave data. */
export const NURSES = [
  { nurseId: 'n-1', displayName: '가상 간호사 하나', eligible: true, reason: 'ELIGIBLE' },
  { nurseId: 'n-2', displayName: '가상 간호사 둘', eligible: true, reason: 'ELIGIBLE' },
  { nurseId: 'n-3', displayName: '가상 비활성', eligible: false, reason: 'STAFF_INACTIVE' },
]

export class FakeDraftServer {
  month: string
  roster: Roster | null = null
  published = false
  job: GenerationJob | null = null
  requests: { method: string; path: string; headers: Record<string, string>; body?: unknown }[] = []
  /** Next response override for a path fragment, used once. */
  failures: { match: string; status: number; body: unknown }[] = []
  blocked: Record<string, Diagnostic[]> = { 'n-2': [{ code: 'REST_AFTER_NIGHT', severity: 'HARD', message: 'Night 다음 날에는 휴식이 필요합니다.' }] }
  admin = true
  replays = new Map<string, GenerationJob>()

  constructor(month: string) { this.month = month }

  draft(slots = 2): Roster {
    const start = (d: number) => `${this.month}-${String(d).padStart(2, '0')}T00:00:00Z`
    const end = (d: number) => `${this.month}-${String(d).padStart(2, '0')}T08:00:00Z`
    const items: Slot[] = Array.from({ length: slots }, (_, i) => ({
      slotId: `s-${i + 1}`, date: `${this.month}-0${i + 1}`, shiftTypeId: 't-d', shiftCode: 'D', shiftKind: 'DAY',
      startAt: start(i + 1), endAt: end(i + 1), teamId: null, seniorRequired: i === 0, status: 'UNFILLED', assignment: null,
    }))
    this.roster = { rosterId: 'r-1', wardId: WARD_1.wardId, month: this.month, status: 'DRAFT', revision: 1, timeZone: 'Asia/Seoul', staffing: this.staffing(items), slots: items, needsRevalidation: false }
    return this.roster
  }
  private staffing(slots: Slot[]) {
    const assigned = slots.filter(s => s.assignment).length
    return { required: slots.length, assigned, unfilled: slots.length - assigned, seniorUnfilled: slots.filter(s => s.seniorRequired && !s.assignment).length, hardRuleViolations: 0 as const }
  }
  bump() { const r = this.roster!; r.revision += 1; r.staffing = this.staffing(r.slots) }
  etag() { return `"roster-${this.roster!.rosterId}-r${this.roster!.revision}"` }
  tagged(status: number, body: unknown) { const res = json(status, body); res.headers.set('ETag', this.etag()); return res }

  handle = async (input: string, init: RequestInit = {}): Promise<Response | null> => {
    const url = new URL(input, 'http://local'), path = url.pathname.replace('/api/v1', ''), method = init.method ?? 'GET'
    if (!/\/rosters|\/generation-jobs|\/roster-eligibility|\/teams$/.test(path)) return null
    const headers = Object.fromEntries(new Headers(init.headers).entries())
    const body = init.body ? JSON.parse(String(init.body)) as unknown : undefined
    this.requests.push({ method, path, headers, body })
    const failure = this.failures.findIndex(f => path.includes(f.match))
    if (failure >= 0) { const [f] = this.failures.splice(failure, 1); return json(f!.status, f!.body) }
    if (!this.admin) return json(403, { code: 'WARD_ADMIN_REQUIRED' })
    const stale = () => headers['if-match'] !== this.etag() ? json(412, { code: 'STALE_ROSTER_REVISION', currentRevision: this.roster!.revision }) : null
    if (path.endsWith('/teams')) return json(200, { items: [{ teamId: 't-a', name: '가상 A팀', sortOrder: 0 }, { teamId: 't-b', name: '가상 B팀', sortOrder: 1 }] })
    if (path.endsWith('/roster-eligibility')) return json(200, { demoMode: false, policyRevision: 1, items: NURSES })
    if (path.endsWith('/rosters') && method === 'GET') {
      const summaries: unknown[] = []
      if (this.roster) { const { slots: _slots, ...summary } = this.roster; void _slots; summaries.push(summary) }
      if (this.published) summaries.push({ rosterId: 'p-1', wardId: WARD_1.wardId, month: this.month, status: 'PUBLISHED', revision: 3, timeZone: 'Asia/Seoul', staffing: { required: 0, assigned: 0, unfilled: 0, hardRuleViolations: 0 } })
      return json(200, { items: summaries })
    }
    if (path.endsWith('/rosters') && method === 'POST') {
      if (this.roster) return json(409, { code: 'DRAFT_EXISTS' })
      return this.tagged(201, this.draft(0))
    }
    const r = this.roster
    if (!r) return json(404, { code: 'ROSTER_NOT_FOUND' })
    if (path === `/rosters/${r.rosterId}` && method === 'GET') return this.tagged(200, r)
    if (path.endsWith('/assignments/validate')) {
      const s = stale(); if (s) return s
      const { nurseId } = body as { nurseId: string }
      const hard = this.blocked[nurseId] ?? []
      return json(200, { allowed: hard.length === 0, hardViolations: hard, softWarnings: [], rosterRevision: r.revision })
    }
    const slotMatch = /\/slots\/([^/]+)\/assignment$/.exec(path)
    if (slotMatch) {
      const s = stale(); if (s) return s
      const slot = r.slots.find(x => x.slotId === slotMatch[1])!
      if (method === 'PUT') {
        const { nurseId, locked } = body as { nurseId: string; locked: boolean }
        if (this.blocked[nurseId]) return json(422, { code: 'RULE_VIOLATION', ruleViolations: this.blocked[nurseId] })
        slot.assignment = { nurseId, displayName: NURSES.find(n => n.nurseId === nurseId)!.displayName, locked }; slot.status = 'FILLED'
        this.bump(); return this.tagged(200, r)
      }
      slot.assignment = null; slot.status = 'UNFILLED'; this.bump()
      const res = new Response(null, { status: 204 }); res.headers.set('ETag', this.etag()); return res
    }
    if (path.endsWith('/generation-jobs') && method === 'POST') {
      // Like the server, a repeated Idempotency-Key replays the first result before the revision check.
      const replay = this.replays.get(headers['idempotency-key'] ?? '')
      if (replay) return json(202, replay)
      const s = stale(); if (s) return s
      if (this.job && ['QUEUED', 'RUNNING'].includes(this.job.status)) return json(429, { code: 'GENERATION_ALREADY_RUNNING' })
      this.job = { jobId: 'j-1', rosterId: r.rosterId, status: 'QUEUED', progressPercent: 0, sourceRosterRevision: r.revision, createdAt: '2026-11-30T00:00:00Z' }
      this.replays.set(headers['idempotency-key'] ?? '', this.job)
      return json(202, this.job)
    }
    if (path.endsWith('/cancel')) {
      if (!this.job || !['QUEUED', 'RUNNING'].includes(this.job.status)) return json(409, { code: 'GENERATION_NOT_CANCELLABLE' })
      this.job = { ...this.job, status: 'CANCELLED', finishedAt: '2026-11-30T00:00:05Z' }
      return json(202, this.job)
    }
    if (path.startsWith('/generation-jobs/')) return this.job ? json(200, this.job) : json(404, { code: 'GENERATION_JOB_NOT_FOUND' })
    return json(404, { code: 'NOT_FOUND' })
  }

  /** Simulates the server finishing the queued job by filling every slot it can. */
  completeJob() {
    const r = this.roster!
    r.slots.forEach(s => { if (!s.assignment) { s.assignment = { nurseId: 'n-1', displayName: NURSES[0]!.displayName, locked: false }; s.status = 'FILLED' } })
    this.bump()
    this.job = { ...this.job!, status: 'COMPLETED', progressPercent: 100, resultRosterRevision: r.revision, staffing: r.staffing, finishedAt: '2026-11-30T00:00:10Z' }
  }
}
