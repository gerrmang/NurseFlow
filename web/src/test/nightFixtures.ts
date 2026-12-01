import { json } from './fakeAuthServer'
import { WARD_1 } from './fakeInvitationBackend'
import type { NightPolicy, NightPolicyInput, NightTerm } from '../api/nightSettingsApi'
import { moveMonth } from '../roster/PublishedRosterStore'

/** Fictional nurses and an in-memory Night policy/term backend for B7c tests. No real staff data. */
export const NIGHT_NURSES = [
  { nurseId: 'n-1', displayName: '가상 간호사 하나', eligible: true, reason: 'ELIGIBLE' },
  { nurseId: 'n-2', displayName: '가상 간호사 둘', eligible: true, reason: 'ELIGIBLE' },
  { nurseId: 'n-3', displayName: '가상 비활성', eligible: false, reason: 'STAFF_INACTIVE' },
]

export class FakeNightServer {
  policy: NightPolicy = { sofNightThreshold: 6, sofDays: 1, dedicatedHeadcount: 2, dedicatedRotationMonths: 3, dedicatedMinNights: 15, policyRevision: 1 }
  terms: NightTerm[] = []
  requests: { method: string; path: string; headers: Record<string, string>; body?: unknown }[] = []
  failures: { match: string; method?: string; status: number; body: unknown }[] = []
  private n = 0

  etag() { return `"policy-${this.policy.policyRevision}"` }
  /** Another admin saves a policy change. */
  bump(change: Partial<NightPolicyInput> = {}) { this.policy = { ...this.policy, ...change, policyRevision: this.policy.policyRevision + 1 } }
  term(nurseId: string, startMonth: string, endMonth: string): NightTerm {
    const t: NightTerm = { termId: `t-${++this.n}`, nurseId, startMonth, plannedEndMonth: endMonth, endMonth, status: 'ACTIVE', createdAt: '2026-11-01T00:00:00Z', endedAt: null }
    this.terms.push(t)
    return t
  }

  handle = async (input: string, init: RequestInit = {}): Promise<Response | null> => {
    const url = new URL(input, 'http://local'), path = url.pathname.replace('/api/v1', ''), method = init.method ?? 'GET'
    if (!/\/night-policy$|\/night-dedicated-terms|\/roster-eligibility$/.test(path)) return null
    const headers = Object.fromEntries(new Headers(init.headers).entries())
    const body = init.body ? JSON.parse(String(init.body)) as Record<string, unknown> : undefined
    this.requests.push({ method, path, headers, body })
    const failure = this.failures.findIndex(f => path.includes(f.match) && (!f.method || f.method === method))
    if (failure >= 0) { const [f] = this.failures.splice(failure, 1); return json(f!.status, f!.body) }
    const tagged = (status: number, value: unknown) => { const res = json(status, value); res.headers.set('ETag', this.etag()); return res }
    if (path.endsWith('/roster-eligibility')) return json(200, { demoMode: false, policyRevision: this.policy.policyRevision, items: NIGHT_NURSES })
    if (path.endsWith('/night-policy')) {
      if (method === 'GET') return tagged(200, this.policy)
      if (headers['if-match'] !== this.etag()) return json(412, { code: 'STALE_POLICY_REVISION', currentRevision: this.policy.policyRevision })
      this.policy = { ...(body as unknown as NightPolicyInput), policyRevision: this.policy.policyRevision + 1 }
      return tagged(200, this.policy)
    }
    const end = /\/night-dedicated-terms\/([^/]+)\/end$/.exec(path)
    if (end) {
      const t = this.terms.find(x => x.termId === end[1])
      if (!t) return json(404, { code: 'NIGHT_DEDICATED_TERM_NOT_FOUND' })
      const last = String(body!.lastMonth)
      if (last > t.endMonth || last < moveMonth(t.startMonth, -1)) return json(400, { code: 'INVALID_NIGHT_DEDICATED_TERM' })
      if (last !== t.endMonth) Object.assign(t, { endMonth: last, status: last < t.startMonth ? 'CANCELLED' : 'SHORTENED', endedAt: '2026-11-30T00:00:00Z' })
      return json(200, t)
    }
    if (method === 'GET') return json(200, { items: this.terms.filter(t => url.searchParams.get('includeCancelled') === 'true' || t.status !== 'CANCELLED') })
    const nurseId = String(body!.nurseId), startMonth = String(body!.startMonth)
    const endMonth = body!.endMonth == null ? moveMonth(startMonth, this.policy.dedicatedRotationMonths - 1) : String(body!.endMonth)
    if (!NIGHT_NURSES.some(n => n.nurseId === nurseId)) return json(404, { code: 'NURSE_NOT_FOUND' })
    if (!NIGHT_NURSES.find(n => n.nurseId === nurseId)!.eligible || endMonth < startMonth) return json(400, { code: 'INVALID_NIGHT_DEDICATED_TERM' })
    const live = this.terms.filter(t => t.nurseId === nurseId && t.status !== 'CANCELLED')
    const same = live.find(t => t.startMonth === startMonth && t.endMonth === endMonth)
    if (same) return json(200, same)
    if (live.some(t => t.startMonth <= endMonth && startMonth <= t.endMonth)) return json(409, { code: 'NIGHT_DEDICATED_TERM_OVERLAP' })
    return json(201, this.term(nurseId, startMonth, endMonth))
  }
}
export { WARD_1 }
