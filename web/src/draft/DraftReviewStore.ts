import { ApiError, asApiError } from '../api/http'
import { DraftApiError, type AffectedAssignment, type ConfirmAcknowledgements, type ConfirmationCheck, type Diagnostic, type DraftApi, type GenerationPrecheck, type NightDiagnostics, type WardSetupReadiness } from './draftApi'

/** A confirm whose result is unknown: resent unchanged (same key, If-Match and body) so the server replays the first result. */
export interface PendingConfirm { rosterId: string; month: string; etag: string; key: string; acknowledgements: ConfirmAcknowledgements }
export interface ReviewState {
  /** `${rosterId}:${etag}` the sections below were read for. */
  loadedFor: string | null
  /** Roster revision the check must match before confirming. */
  loadedRevision: number | null
  loading: boolean
  readiness: WardSetupReadiness | null
  precheck: GenerationPrecheck | null
  check: ConfirmationCheck | null
  /** Placed slots that break a hard rule, by slot. Null when not loaded or computed for another revision. */
  affected: AffectedAssignment[] | null
  night: NightDiagnostics | null
  /** Sections that failed to load. The check is required before confirming; the others are guidance. */
  failed: ('readiness' | 'precheck' | 'check' | 'night' | 'affected')[]
  /** Acknowledged slot ids (general and senior unfilled) and `nurseId:shortfallMinutes` for target-hour shortfalls. */
  ackedSlots: string[]
  ackedHours: string[]
  confirming: boolean
  pendingConfirm: PendingConfirm | null
  published: { month: string; revision: number } | null
  notice: string | null
  error: boolean
  violations: Diagnostic[]
}

/** The roster editing side the review store needs: a lock while confirming and the shared conflict/publish handling. */
export interface ReviewHost {
  hold(held: boolean): void
  /** Called when a review read is refused for access: the host drops the draft it shows. */
  accessLost(error: ApiError): void
  conflictFrom(error: ApiError): Promise<void>
  published(notice: string): Promise<void>
}

const confirmMessages: Record<string, string> = {
  CONFIRM_ACK_MISMATCH: '확인한 뒤 근무표나 설정이 바뀌어 확인 항목이 달라졌어요. 최신 확인 항목을 다시 불러왔으니 바뀐 항목을 확인해 주세요.',
  UNFILLED_ACK_REQUIRED: '미충원 칸을 모두 확인해야 확정할 수 있어요. 최신 확인 항목을 다시 불러왔어요.',
  HOUR_SHORTFALL_ACK_REQUIRED: '목표시간이 부족한 간호사를 모두 확인해야 확정할 수 있어요. 최신 확인 항목을 다시 불러왔어요.',
  RULE_VIOLATION: '필수 근무 규칙 위반이 있어 확정할 수 없어요. 아래 사유를 고친 뒤 다시 확인해 주세요.',
  ROSTER_REQUIREMENTS_REQUIRED: '근무 칸이 없어 확정할 수 없어요. 필요 인원을 먼저 채워 주세요.',
  IDEMPOTENCY_KEY_REUSED: '확정 요청이 겹쳤어요. 최신 상태를 확인해 주세요.',
}
const recheckCodes = ['CONFIRM_ACK_MISMATCH', 'UNFILLED_ACK_REQUIRED', 'HOUR_SHORTFALL_ACK_REQUIRED', 'RULE_VIOLATION']
const hostCodes = ['STALE_ROSTER_REVISION', 'NOT_DRAFT', 'ROSTER_NOT_FOUND']
const uncertainError = (e: ApiError) => e.status === 0 || e.status >= 500 || e.code === 'INVALID_RESPONSE'
const access = (e: ApiError) => e.status === 401 || e.status === 403 || ['WARD_NOT_FOUND', 'USER_NOT_FOUND', 'SESSION_EXPIRED', 'ABORTED'].includes(e.code)
export const hourKey = (nurseId: string, shortfallMinutes: number) => `${nurseId}:${shortfallMinutes}`
const ackSlots = (check: ConfirmationCheck) => [...check.generalUnfilled.items, ...check.seniorUnfilled.items].map(i => i.slotId)
const ackHours = (check: ConfirmationCheck) => check.hourShortfalls.items.map(i => hourKey(i.nurseId, i.shortfallMinutes))

/**
 * Pre-confirm review and publication (B10b-2). Reads A18 precheck, A16 confirmation-check and A15 Night diagnostics
 * for the loaded roster revision. The client only gathers per-item acknowledgements; the server recomputes and decides.
 */
export class DraftReviewStore {
  private state: ReviewState = {
    loadedFor: null, loadedRevision: null, loading: false, readiness: null, precheck: null, check: null, affected: null, night: null, failed: [],
    ackedSlots: [], ackedHours: [], confirming: false, pendingConfirm: null, published: null, notice: null, error: false, violations: [],
  }
  private ticket = 0
  private disposed = false
  private listeners = new Set<() => void>()

  constructor(private api: DraftApi, private host: ReviewHost, private key: () => string = () => crypto.randomUUID()) {}

  getSnapshot = () => this.state
  subscribe = (fn: () => void) => { this.listeners.add(fn); return () => { this.listeners.delete(fn) } }
  private patch(patch: Partial<ReviewState>) {
    if (this.disposed) return
    this.state = { ...this.state, ...patch }
    this.listeners.forEach(fn => fn())
  }
  activate() { this.disposed = false }
  dispose() { this.disposed = true; ++this.ticket }

  /** True while a confirm is sent or its outcome is unknown. */
  get holding() { return this.state.confirming || this.state.pendingConfirm !== null }

  /** Every listed item is acknowledged and the server reported no blocking rule violation. */
  get ready() {
    const check = this.state.check
    // A check still loading, or one computed for another revision, never authorizes a confirm.
    if (this.state.loading || !check || check.revision !== this.state.loadedRevision || !check.confirmable || check.blockingViolations.length > 0 || check.status !== 'DRAFT') return false
    return ackSlots(check).every(id => this.state.ackedSlots.includes(id)) && ackHours(check).every(id => this.state.ackedHours.includes(id))
  }

  /** Without a draft only the ward readiness is shown. */
  async loadWard(): Promise<void> {
    if (this.disposed) return
    const ticket = ++this.ticket
    this.patch({ loading: true, loadedFor: null, precheck: null, check: null, affected: null, night: null, failed: [] })
    try {
      const readiness = await this.api.readiness()
      if (ticket === this.ticket) this.patch({ readiness, loading: false })
    } catch {
      if (ticket === this.ticket) this.patch({ readiness: null, loading: false, failed: ['readiness'] })
    }
  }

  /** Reads the three review sections for this revision. Acknowledgements survive only for items that are still listed unchanged. */
  async load(rosterId: string, etag: string, revision: number, force = false): Promise<void> {
    const loadedFor = `${rosterId}:${etag}`
    if (this.disposed || (!force && loadedFor === this.state.loadedFor)) return
    const ticket = ++this.ticket
    // The previous check is dropped at once so its acknowledgements cannot confirm the new revision while it loads.
    this.patch({ loading: true, loadedFor, loadedRevision: revision, readiness: null, check: null, affected: null })
    const [precheck, check, night, changes] = await Promise.allSettled([this.api.precheck(rosterId), this.api.confirmationCheck(rosterId), this.api.nightDiagnostics(rosterId), this.api.changes(rosterId)])
    if (this.disposed || ticket !== this.ticket) return
    // A refused read means admin access was revoked: drop every review section and the draft, not just this section.
    const denied = [precheck, check, night, changes].map(r => r.status === 'rejected' ? r.reason : null).find(e => e instanceof ApiError && access(e)) as ApiError | undefined
    if (denied) {
      ++this.ticket
      this.patch({ loading: false, loadedFor: null, loadedRevision: null, precheck: null, check: null, affected: null, night: null, failed: [], ackedSlots: [], ackedHours: [] })
      this.host.accessLost(denied)
      return
    }
    const value = <T,>(r: PromiseSettledResult<T>) => r.status === 'fulfilled' ? r.value : null
    const failed = ([['precheck', precheck], ['check', check], ['night', night], ['affected', changes]] as const).filter(([, r]) => r.status === 'rejected').map(([name]) => name)
    const nextCheck = value(check)
    this.patch({
      loading: false, precheck: value(precheck), check: nextCheck, night: value(night), failed,
      // Rule violations are linked to slots only from the server's per-slot answer for this same revision.
      affected: value(changes)?.revision === revision ? value(changes)!.affectedAssignments : null,
      ackedSlots: nextCheck ? this.state.ackedSlots.filter(id => ackSlots(nextCheck).includes(id)) : [],
      ackedHours: nextCheck ? this.state.ackedHours.filter(id => ackHours(nextCheck).includes(id)) : [],
    })
  }

  toggleSlot(slotId: string) {
    if (this.holding) return
    const acked = this.state.ackedSlots
    this.patch({ ackedSlots: acked.includes(slotId) ? acked.filter(id => id !== slotId) : [...acked, slotId] })
  }
  toggleHour(nurseId: string, shortfallMinutes: number) {
    if (this.holding) return
    const id = hourKey(nurseId, shortfallMinutes), acked = this.state.ackedHours
    this.patch({ ackedHours: acked.includes(id) ? acked.filter(x => x !== id) : [...acked, id] })
  }
  /** Checks or clears one whole group at once. */
  setGroup(group: 'general' | 'senior' | 'hours', on: boolean) {
    const check = this.state.check
    if (!check || this.holding) return
    if (group === 'hours') {
      const ids = ackHours(check)
      this.patch({ ackedHours: on ? [...new Set([...this.state.ackedHours, ...ids])] : this.state.ackedHours.filter(id => !ids.includes(id)) })
      return
    }
    const ids = (group === 'general' ? check.generalUnfilled : check.seniorUnfilled).items.map(i => i.slotId)
    this.patch({ ackedSlots: on ? [...new Set([...this.state.ackedSlots, ...ids])] : this.state.ackedSlots.filter(id => !ids.includes(id)) })
  }

  /** Sends exactly the items the server listed, each acknowledged by the admin, with the loaded If-Match revision. */
  confirm(rosterId: string, month: string, etag: string, revision: number): Promise<boolean> {
    const check = this.state.check
    if (this.holding || !this.ready || !check || check.rosterId !== rosterId || this.state.loadedFor !== `${rosterId}:${etag}` || this.state.loadedRevision !== revision) return Promise.resolve(false)
    return this.send({
      rosterId, month, etag, key: this.key(),
      acknowledgements: {
        generalUnfilledSlotIds: check.generalUnfilled.items.map(i => i.slotId),
        seniorUnfilledSlotIds: check.seniorUnfilled.items.map(i => i.slotId),
        hourShortfalls: check.hourShortfalls.items.map(i => ({ nurseId: i.nurseId, shortfallMinutes: i.shortfallMinutes })),
      },
    })
  }

  /** Resends the unknown-result confirm unchanged; a confirm that already happened is replayed, never repeated. */
  recoverConfirm(): Promise<boolean> {
    const pending = this.state.pendingConfirm
    if (!pending || this.state.confirming) return Promise.resolve(false)
    return this.send(pending)
  }

  private async send(request: PendingConfirm): Promise<boolean> {
    if (this.disposed) return false
    // Recorded before sending: until a definite answer, editing stays locked so nothing overtakes the confirm.
    this.host.hold(true)
    this.patch({ confirming: true, pendingConfirm: request, notice: null, error: false, violations: [] })
    try {
      const { value } = await this.api.confirm(request.rosterId, request.acknowledgements, request.etag, request.key)
      if (this.disposed) return false
      const notice = `${Number(value.month.slice(5, 7))}월 근무표를 공개했어요. 간호사 달력에 바로 보여요.`
      this.patch({ confirming: false, pendingConfirm: null, published: { month: value.month, revision: value.revision }, check: null, affected: null, precheck: null, night: null, loadedFor: null, loadedRevision: null, ackedSlots: [], ackedHours: [] })
      this.host.hold(false)
      await this.host.published(notice)
      return true
    } catch (error) {
      if (this.disposed) return false
      const e = asApiError(error)
      if (uncertainError(e)) {
        this.patch({ confirming: false, error: true, notice: '확정 결과가 불명확해요. 이미 공개됐을 수 있어 편집을 잠가 두었어요. "확정 결과 다시 확인"을 눌러 주세요.' })
        return false
      }
      // A definite answer: the server did not publish with this request.
      this.patch({ confirming: false, pendingConfirm: null })
      this.host.hold(false)
      if (access(e)) { ++this.ticket; this.patch({ check: null, affected: null, precheck: null, night: null, error: true, notice: '접근 권한이나 로그인 상태가 변경됐어요. 내 병동 목록을 확인해 주세요.' }); this.host.accessLost(e); return false }
      if (hostCodes.includes(e.code)) {
        this.patch({ loadedFor: null, notice: null })
        await this.host.conflictFrom(e)
        return false
      }
      const violations = e instanceof DraftApiError ? e.violations : []
      if (recheckCodes.includes(e.code)) await this.load(request.rosterId, request.etag, this.state.loadedRevision ?? -1, true)
      if (e.code === 'CONFIRM_ACK_MISMATCH') this.patch({ ackedSlots: [], ackedHours: [] })
      this.patch({ error: true, violations, notice: confirmMessages[e.code] ?? '확정하지 못했어요. 최신 상태를 확인해 주세요.' })
      return false
    }
  }

  /** Hides the published result message once the admin has seen it. */
  clearPublished() { this.patch({ published: null }) }
}
