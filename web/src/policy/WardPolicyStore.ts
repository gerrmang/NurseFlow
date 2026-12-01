import { ApiError, asApiError, readJson } from '../api/http'
import type { AuthorizedFetch } from '../api/nurseflowApi'
import type { components } from '../api/schema.gen'
import type { StaffMember, Team, WardMembership } from '../api/types'
import { createScheduleSettingsApi, type Shift } from '../api/scheduleSettingsApi'

type S = components['schemas']
export type PolicyKind = 'rules' | 'night' | 'career' | 'support' | 'eligibility'
export const policyPaths = { rules: 'consecutive-work-policy', night: 'night-policy', career: 'career-policy', support: 'support-allowances', eligibility: 'roster-eligibility' } as const
export type PolicyValue = S['ConsecutiveWorkPolicy'] | S['NightPolicy'] | S['CareerPolicy'] | S['RosterEligibility']
export interface PolicyData {
  value?: PolicyValue; etag?: string; staff: StaffMember[]; teams: Team[]; shifts: Shift[]
  support: S['SupportAllowance'][]; terms: S['NightDedicatedTerm'][]
}
export interface PolicyState { loading: boolean; busy: boolean; denied: boolean; uncertain: boolean; error: boolean; notice: string; version: number; data?: PolicyData }
const object = (v: unknown): v is Record<string, unknown> => v !== null && typeof v === 'object' && !Array.isArray(v)
const integer = (v: unknown, min: number, max: number) => Number.isSafeInteger(v) && Number(v) >= min && Number(v) <= max
const strings = (v: unknown): v is string[] => Array.isArray(v) && v.every(s => typeof s === 'string')
function validPolicy(kind: PolicyKind, v: unknown): boolean {
  if (!object(v)) return false
  switch (kind) {
    case 'rules': return integer(v.maxConsecutiveWorkDays, 1, 31)
    case 'night': return integer(v.sofNightThreshold, 1, 31) && integer(v.sofDays, 0, 31) && integer(v.dedicatedHeadcount, 0, 50) && integer(v.dedicatedRotationMonths, 1, 12) && integer(v.dedicatedMinNights, 0, 31)
    case 'career': return Array.isArray(v.stageThresholdMonths) && v.stageThresholdMonths.length === 4 && v.stageThresholdMonths.every((n, i, all) => integer(n, 1, 600) && (i === 0 || n > Number(all[i - 1]))) && strings(v.ranks) && v.ranks.length > 0 && v.ranks.length <= 20 && v.ranks.every(r => r.trim().length > 0 && r.length <= 30) && new Set(v.ranks).size === v.ranks.length && typeof v.isDefault === 'boolean'
    case 'eligibility': return typeof v.demoMode === 'boolean' && Array.isArray(v.items) && v.items.every(i => object(i) && typeof i.nurseId === 'string' && typeof i.displayName === 'string' && typeof i.eligible === 'boolean' && typeof i.reason === 'string')
    case 'support': return true
  }
}
export class WardPolicyStore {
  private state: PolicyState = { loading: true, busy: false, denied: false, uncertain: false, error: false, notice: '', version: 0 }
  private listeners = new Set<() => void>()
  private active = true
  private ticket = 0
  private pending: (() => Promise<string | void>) | null = null
  readonly base: string
  constructor(readonly kind: PolicyKind, private fetch: AuthorizedFetch, private memberships: () => Promise<{ items: WardMembership[] }>, readonly wardId: string) {
    this.base = `/wards/${encodeURIComponent(wardId)}`
  }
  subscribe = (f: () => void) => { this.listeners.add(f); return () => this.listeners.delete(f) }
  getSnapshot = () => this.state
  private update(patch: Partial<PolicyState>) { this.state = { ...this.state, ...patch }; this.listeners.forEach(f => f()) }
  activate() { this.active = true; void this.reload() }
  dispose() { this.active = false; ++this.ticket }
  get editable() { return !this.state.loading && !this.state.busy && !this.state.denied && !this.state.uncertain && !!this.state.data }
  get canRecover() { return this.pending !== null && this.state.uncertain }
  private async get<T>(path: string) { return readJson<T>(await this.fetch(`${this.base}/${path}`)) }
  async reload(notice = '') {
    if (this.state.busy || !this.active) return
    const mine = ++this.ticket
    this.update({ loading: true, data: undefined, notice, error: false })
    try {
      const wards = await this.memberships()
      if (!this.active || mine !== this.ticket) return
      if (!wards.items.some(w => w.wardId === this.wardId && w.roles.includes('WARD_ADMIN'))) throw new ApiError(403, 'WARD_ADMIN_REQUIRED')
      const data: PolicyData = { staff: [], teams: [], shifts: [], support: [], terms: [] }
      if (this.kind === 'support') data.support = (await this.get<S['SupportAllowanceItems']>('support-allowances?includeRevoked=true')).items
      else {
        const response = await this.fetch(`${this.base}/${policyPaths[this.kind]}`)
        data.value = await readJson<PolicyValue>(response)
        if (!validPolicy(this.kind, data.value)) throw new ApiError(0, 'INVALID_RESPONSE')
        if (this.kind !== 'career') {
          const revision = (data.value as { policyRevision: number }).policyRevision
          const etag = response.headers.get('ETag')
          if (!Number.isSafeInteger(revision) || revision < 0 || etag !== `"policy-${revision}"`) throw new ApiError(0, 'INVALID_RESPONSE')
          data.etag = etag
        }
      }
      if (['night', 'career', 'support'].includes(this.kind)) {
        const [staff, teams] = await Promise.all([this.get<{ items: StaffMember[] }>('staff?includeInactive=true'), this.get<{ items: Team[] }>('teams')])
        if (!Array.isArray(staff.items) || !Array.isArray(teams.items)) throw new ApiError(0, 'INVALID_RESPONSE')
        data.staff = staff.items; data.teams = teams.items
      }
      if (this.kind === 'night') data.terms = (await this.get<S['NightDedicatedTermItems']>('night-dedicated-terms?includeCancelled=true')).items
      if (!Array.isArray(data.support) || !data.support.every(i => object(i) && (['allowanceId', 'nurseId', 'teamId', 'startDate', 'endDate'] as const).every(k => typeof i[k] === 'string') && ['ACTIVE', 'REVOKED'].includes(String(i.status)) && strings(i.shiftTypeIds))) throw new ApiError(0, 'INVALID_RESPONSE')
      if (!Array.isArray(data.terms) || !data.terms.every(i => object(i) && (['termId', 'nurseId', 'startMonth', 'endMonth', 'plannedEndMonth'] as const).every(k => typeof i[k] === 'string') && ['ACTIVE', 'SHORTENED', 'CANCELLED'].includes(String(i.status)))) throw new ApiError(0, 'INVALID_RESPONSE')
      if (this.kind === 'support') data.shifts = (await createScheduleSettingsApi(this.fetch, this.wardId).shifts()).value.items.filter(s => s.active)
      if (this.active && mine === this.ticket) { this.pending = null; this.update({ data, loading: false, busy: false, denied: false, uncertain: false, version: this.state.version + 1 }) }
    } catch (error) {
      if (!this.active || mine !== this.ticket) return
      const e = asApiError(error)
      this.update({ loading: false, denied: e.status === 401 || e.status === 403 || e.code === 'WARD_NOT_FOUND', error: true, notice: e.status === 403 ? '관리자만 볼 수 있어요. 병동 목록에서 역할을 확인해 주세요.' : '최신 설정을 불러오지 못했어요. 다시 조회해 주세요.' })
    }
  }
  async request<T>(path: string, method: 'PUT' | 'POST', body?: unknown, etag?: string, key?: string): Promise<T> {
    return readJson<T>(await this.fetch(`${this.base}/${path}`, { method, headers: { ...(body === undefined ? {} : { 'Content-Type': 'application/json' }), ...(etag ? { 'If-Match': etag } : {}), ...(key ? { 'Idempotency-Key': key } : {}) }, ...(body === undefined ? {} : { body: JSON.stringify(body) }) }))
  }
  async run(operation: () => Promise<string | void>, recovery = false) {
    if ((!this.editable && !recovery) || this.state.busy || this.state.denied || this.state.loading || !this.active) return
    this.pending = operation
    this.update({ busy: true, notice: '', error: false })
    try {
      const wards = await this.memberships()
      if (!this.active) return
      if (!wards.items.some(w => w.wardId === this.wardId && w.roles.includes('WARD_ADMIN'))) throw new ApiError(403, 'WARD_ADMIN_REQUIRED')
      const notice = await operation()
      if (!this.active) return
      this.update({ busy: false })
      await this.reload(notice ?? '저장했어요. 최신 설정을 표시해요.')
    } catch (error) {
      if (!this.active) return
      const e = asApiError(error)
      const denied = e.status === 401 || e.status === 403 || e.code === 'WARD_NOT_FOUND'
      const uncertain = e.status === 0 || e.status >= 500 || e.code === 'INVALID_RESPONSE'
      const conflict = e.status === 409 || e.status === 412
      this.update({ busy: false, denied, uncertain, data: denied ? undefined : this.state.data, error: true,
        notice: denied ? '관리 권한이 바뀌었어요. 병동 목록에서 확인해 주세요.' : conflict ? '다른 변경이 먼저 저장됐어요. 최신 설정을 조회한 뒤 다시 확인해 주세요.' : uncertain ? '저장됐을 수 있어요. 같은 요청으로 결과를 확인하거나 최신 목록을 조회해 주세요.' : '입력값 또는 현재 상태 때문에 저장할 수 없어요. 날짜·대상·정책 범위를 확인해 주세요.' })
      if (!uncertain) this.pending = null
      if (conflict) this.update({ uncertain: true })
    }
  }
  recover() { if (this.pending && this.state.uncertain) void this.run(this.pending, true) }
}
