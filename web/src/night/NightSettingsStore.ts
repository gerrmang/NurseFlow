import { ApiError, asApiError, ClientErrorCode } from '../api/http'
import { nightPolicyFields, policyInput, validNightPolicy, type NightNurse, type NightPolicy, type NightPolicyInput, type NightSettingsApi, type NightTerm } from '../api/nightSettingsApi'
import type { WardList } from '../api/types'
import { moveMonth, validMonth } from '../roster/PublishedRosterStore'

export type NightPolicyKey = keyof NightPolicyInput
export interface NightSettingsState {
  wardName: string
  policy: NightPolicy | null
  etag: string
  /** The admin's policy input. Numbers may be NaN while a field is empty. */
  form: NightPolicyInput | null
  dirty: boolean
  terms: NightTerm[]
  nurses: NightNurse[]
  includeCancelled: boolean
  loading: boolean
  busy: boolean
  forbidden: boolean
  /** A policy save may have reached the server; saving stays locked until the admin reloads. */
  uncertain: boolean
  /** Another admin saved the policy first. The latest values are shown next to the kept input. */
  conflict: boolean
  /** The saved policy the input started from; a 412 merge compares against it to tell whose change is whose. */
  base: NightPolicyInput | null
  /** Fields both this admin and another admin changed to different values; each needs a choice before saving. */
  conflicts: NightPolicyKey[]
  notice: string | null
  error: boolean
}

const denied = (e: ApiError) => [401, 403].includes(e.status) || ['WARD_NOT_FOUND', 'USER_NOT_FOUND', ClientErrorCode.SESSION_EXPIRED, ClientErrorCode.ABORTED].includes(e.code)
const uncertainError = (e: ApiError) => e.status === 0 || e.status >= 500 || e.code === ClientErrorCode.INVALID_RESPONSE
export const nightMessages: Record<string, string> = {
  INVALID_NIGHT_POLICY: '입력 범위를 확인해 주세요. 모든 값은 정수여야 해요.',
  NIGHT_DEDICATED_TERM_OVERLAP: '이 간호사의 다른 전담 기간과 겹쳐요. 기존 기간을 조기 종료하거나 겹치지 않는 월로 지정해 주세요.',
  INVALID_NIGHT_DEDICATED_TERM: '전담 기간을 확인해 주세요. 종료 월은 시작 월 이후여야 하고 최대 12개월이며, 편성 대상 간호사만 지정할 수 있어요. 조기 종료는 현재 종료 월보다 늦을 수 없어요.',
  INVALID_MONTH: '월 형식을 확인해 주세요.',
  NURSE_NOT_FOUND: '이 병동의 간호사가 아니에요. 목록을 새로 불러왔어요.',
  NIGHT_DEDICATED_TERM_NOT_FOUND: '전담 기록을 찾을 수 없어요. 목록을 새로 불러왔어요.',
}
const ACCESS = '관리 권한 또는 세션이 변경됐어요. 내 병동에서 다시 확인해 주세요.'
export const termStatusLabel: Record<NightTerm['status'], string> = { ACTIVE: '진행·예정', SHORTENED: '조기 종료', CANCELLED: '시작 전 취소' }

/**
 * Admin Night settings (B7c). The policy is replaced with If-Match on the ward policy revision; a 412 keeps the input,
 * shows the newer values and never resends. Dedicated terms are naturally idempotent on the server (same request returns the same record).
 */
export class NightSettingsStore {
  private state: NightSettingsState = {
    wardName: '', policy: null, etag: '', form: null, dirty: false, terms: [], nurses: [], includeCancelled: false,
    loading: true, busy: false, forbidden: false, uncertain: false, conflict: false, base: null, conflicts: [], notice: null, error: false,
  }
  private listeners = new Set<() => void>()
  private ticket = 0
  /** Separate from `ticket` so a filtered list read never cancels a full reload (and its loading state). */
  private termsTicket = 0
  private disposed = false

  constructor(readonly api: NightSettingsApi, private wards: () => Promise<WardList>, readonly wardId: string) {}

  getSnapshot = () => this.state
  subscribe = (f: () => void) => { this.listeners.add(f); return () => { this.listeners.delete(f) } }
  private patch(p: Partial<NightSettingsState>) { if (!this.disposed) { this.state = { ...this.state, ...p }; this.listeners.forEach(f => f()) } }
  activate() { this.disposed = false }
  dispose() { this.disposed = true; ++this.ticket; ++this.termsTicket }
  get locked() { const s = this.state; return s.loading || s.busy || s.forbidden || !s.policy }
  get canSavePolicy() { const s = this.state; return !this.locked && !s.uncertain && s.dirty && s.conflicts.length === 0 && validNightPolicy(s.form) }

  editPolicy(form: NightPolicyInput) { if (!this.locked && !this.state.uncertain) this.patch({ form, dirty: true }) }

  /**
   * Loads role, policy, terms and nurse names. While a policy conflict is open, unsaved input is never discarded:
   * every reload (automatic after a 412 or the manual one) rebases this admin's own edits onto the latest policy.
   */
  async reload(options: { keepNotice?: boolean } = {}): Promise<boolean> {
    if (this.disposed) return false
    const mine = ++this.ticket
    // A full reload reads the list too, so an earlier filtered list read must not land on top of it.
    ++this.termsTicket
    const s0 = this.state
    const pending = s0.conflict && s0.dirty && s0.form && s0.base ? { form: s0.form, base: s0.base, open: s0.conflicts } : null
    this.patch({ loading: true, ...(options.keepNotice ? {} : { notice: null, error: false }) })
    try {
      const ward = (await this.wards()).items.find(w => w.wardId === this.wardId)
      if (!ward || !ward.roles.includes('WARD_ADMIN')) throw new ApiError(403, 'WARD_ADMIN_REQUIRED')
      const [policy, terms, nurses] = await Promise.all([this.api.policy(), this.api.terms(this.state.includeCancelled), this.api.nurses()])
      if (this.disposed || mine !== this.ticket) return false
      this.patch({
        wardName: ward.wardName, policy: policy.value, etag: policy.etag, terms, nurses, loading: false, forbidden: false, uncertain: false,
        ...(pending ? this.rebase(pending, policyInput(policy.value)) : { form: policyInput(policy.value), base: policyInput(policy.value), dirty: false, conflict: false, conflicts: [] }),
      })
      return true
    } catch (error) {
      if (this.disposed || mine !== this.ticket) return false
      const e = asApiError(error)
      if (denied(e)) this.patch({ loading: false, forbidden: true, policy: null, form: null, terms: [], nurses: [], error: true, notice: ACCESS })
      else this.patch({ loading: false, error: true, notice: pending
        ? '다른 관리자가 병동 정책을 먼저 바꿨어요. 저장하지 않았어요. 최신 값도 불러오지 못했어요. 입력은 그대로 두었으니 "최신 설정 조회"를 눌러 주세요.'
        : '최신 설정을 불러오지 못했어요. 다시 조회해 주세요.' })
      return false
    }
  }

  setIncludeCancelled(on: boolean) {
    // A full reload already reads the list; changing the filter waits for it to finish.
    if (this.state.busy || this.state.loading || on === this.state.includeCancelled) return
    this.patch({ includeCancelled: on })
    void this.refreshTerms()
  }
  private async refreshTerms(): Promise<boolean> {
    const mine = ++this.termsTicket
    try {
      const terms = await this.api.terms(this.state.includeCancelled)
      if (this.disposed || mine !== this.termsTicket) return false
      this.patch({ terms })
      return true
    } catch (error) {
      if (this.disposed || mine !== this.termsTicket) return false
      const e = asApiError(error)
      this.patch(denied(e) ? { forbidden: true, policy: null, form: null, terms: [], error: true, notice: ACCESS } : { error: true, notice: '전담 기록을 불러오지 못했어요. 최신 설정을 다시 조회해 주세요.' })
      return false
    }
  }

  async savePolicy(): Promise<boolean> {
    const s = this.state
    if (!this.canSavePolicy || !s.form) return false
    this.patch({ busy: true, notice: null, error: false })
    try {
      const saved = await this.api.savePolicy(s.form, s.etag)
      if (this.disposed) return false
      this.patch({ busy: false, policy: saved.value, etag: saved.etag, form: policyInput(saved.value), base: policyInput(saved.value), dirty: false, conflict: false, conflicts: [], notice: 'Night 정책을 저장했어요. 초안의 Night 진단은 다음 조회부터 새 값으로 계산돼요.' })
      return true
    } catch (error) {
      if (this.disposed) return false
      const e = asApiError(error)
      this.patch({ busy: false })
      if (denied(e)) { this.patch({ forbidden: true, policy: null, form: null, terms: [], error: true, notice: ACCESS }); return false }
      if (e.status === 412 || e.code === 'STALE_POLICY_REVISION') {
        // Nothing was saved. Rebase only this admin's own edits onto the latest policy so a resave cannot undo
        // another admin's change; a field both changed (to different values) waits for an explicit choice.
        // The conflict flag makes this reload (and any manual one after it fails) rebase the input instead of resetting it.
        this.patch({ conflict: true, base: s.base ?? policyInput(s.policy!) })
        await this.reload({ keepNotice: true })
        return false
      }
      if (uncertainError(e)) {
        this.patch({ uncertain: true, error: true, notice: '저장 결과가 불명확해요. 다시 보내지 말고 "최신 설정 조회"로 결과를 확인해 주세요.' })
        return false
      }
      this.patch({ error: true, notice: nightMessages[e.code] ?? '정책을 저장하지 못했어요. 입력을 유지했어요.' })
      return false
    }
  }

  /**
   * Three-way merge against the policy the input started from: only this admin's own edits move onto the latest
   * policy, and a field both admins changed to different values waits for a choice. A choice still open stays open.
   */
  private rebase(p: { form: NightPolicyInput; base: NightPolicyInput; open: NightPolicyKey[] }, latest: NightPolicyInput): Partial<NightSettingsState> {
    const form = { ...latest }
    const conflicts: NightPolicyKey[] = []
    for (const [key] of nightPolicyFields) {
      const mineChanged = p.form[key] !== p.base[key], theirsChanged = latest[key] !== p.base[key]
      if (mineChanged) form[key] = p.form[key]
      if ((mineChanged && theirsChanged || p.open.includes(key)) && p.form[key] !== latest[key]) conflicts.push(key)
    }
    const dirty = nightPolicyFields.some(([key]) => form[key] !== latest[key])
    return {
      form, base: latest, dirty, conflicts, conflict: true, error: true,
      notice: '다른 관리자가 병동 정책을 먼저 바꿨어요. 저장하지 않았어요. 내가 바꾼 항목만 최신 정책에 옮겼어요.' +
        (conflicts.length ? ' 같은 항목을 둘 다 바꿔 표시한 항목은 어느 값을 쓸지 골라 주세요.' : dirty ? ' 확인한 뒤 다시 저장해 주세요.' : ' 바꿀 내용이 남지 않았어요.'),
    }
  }

  /** Resolves one field both admins changed: keep this admin's value or take the latest saved one. */
  resolveConflict(key: NightPolicyKey, choice: 'mine' | 'theirs') {
    const s = this.state
    if (!s.form || !s.policy || !s.conflicts.includes(key)) return
    const form = choice === 'theirs' ? { ...s.form, [key]: s.policy[key] } : s.form
    this.patch({ form, conflicts: s.conflicts.filter(k => k !== key), dirty: nightPolicyFields.some(([k]) => form[k] !== s.policy![k]) })
  }

  /** The end month the screen shows for an empty end: start + the loaded rotation length - 1. */
  defaultEnd(startMonth: string) { return moveMonth(startMonth, (this.state.policy?.dedicatedRotationMonths ?? 1) - 1) }

  createTerm(nurseId: string, startMonth: string, endMonth: string | null) {
    // Always send the end month the admin saw, so a rotation change by another admin cannot lengthen the term.
    if (validMonth(startMonth) && endMonth === null && this.state.policy) endMonth = this.defaultEnd(startMonth)
    if (!validMonth(startMonth) || (endMonth !== null && !validMonth(endMonth))) { this.patch({ error: true, notice: nightMessages.INVALID_MONTH! }); return Promise.resolve(false) }
    const name = this.nurseName(nurseId)
    return this.termWrite(async () => {
      const t = await this.api.createTerm(nurseId, startMonth, endMonth)
      return `${name}을(를) ${t.startMonth}~${t.endMonth} Night 전담으로 지정했어요.`
    })
  }

  /** Ends a term early at `lastMonth`; the month before its start cancels it before it begins. */
  endTerm(term: NightTerm, lastMonth: string) {
    if (!validMonth(lastMonth) && lastMonth !== moveMonth(term.startMonth, -1)) { this.patch({ error: true, notice: nightMessages.INVALID_MONTH! }); return Promise.resolve(false) }
    const name = this.nurseName(term.nurseId)
    return this.termWrite(async () => {
      const t = await this.api.endTerm(term.termId, lastMonth)
      return t.status === 'CANCELLED' ? `${name}의 ${term.startMonth} 시작 전담을 취소했어요.` : `${name}의 전담을 ${t.endMonth}까지로 줄였어요.`
    })
  }

  nurseName(nurseId: string) { return this.state.nurses.find(n => n.nurseId === nurseId)?.displayName ?? '목록에 없는 간호사' }

  private async termWrite(operation: () => Promise<string>): Promise<boolean> {
    if (this.locked) return false
    this.patch({ busy: true, notice: null, error: false })
    try {
      const notice = await operation()
      if (this.disposed) return false
      // Stays busy until the list is re-read, so a manual reload cannot cut in and turn this into a false failure.
      const loaded = await this.refreshTerms()
      this.patch({ busy: false, notice: loaded ? notice : `${notice} 목록은 불러오지 못했어요. 다시 조회해 주세요.`, error: !loaded })
      return true
    } catch (error) {
      if (this.disposed) return false
      const e = asApiError(error)
      if (denied(e)) { this.patch({ busy: false, forbidden: true, policy: null, form: null, terms: [], error: true, notice: ACCESS }); return false }
      // The server returns the existing record for a repeated request, so after an unknown result the list is simply re-read.
      const loaded = await this.refreshTerms()
      const message = uncertainError(e) ? '처리 결과가 불명확해요. 목록을 다시 불러왔으니 반영됐는지 확인해 주세요. 같은 요청을 다시 보내도 중복으로 만들어지지 않아요.' : nightMessages[e.code] ?? '전담 기록을 처리하지 못했어요.'
      this.patch({ busy: false, error: true, notice: message + (loaded ? '' : ' 목록도 불러오지 못했어요.') })
      return false
    }
  }
}
