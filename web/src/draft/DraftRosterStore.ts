import { ApiError, asApiError } from '../api/http'
import type { NurseFlowApi } from '../api/nurseflowApi'
import type { WardMembership } from '../api/types'
import { moveMonth, validMonth } from '../roster/PublishedRosterStore'
import { DraftApiError, isTerminal, type Diagnostic, type DraftApi, type Eligibility, type GenerationJob, type Requirement, type RestDay, type Roster, type Slot, type Tagged } from './draftApi'

export interface Candidate { nurseId: string; displayName: string; allowed: boolean; hard: Diagnostic[]; soft: Diagnostic[] }
/** A generation start whose result is unknown: resent unchanged (same key, If-Match and body) to recover the job. */
export interface PendingStart { rosterId: string; etag: string; preserve: boolean; key: string }
export interface CandidateList { slotId: string; etag: string; items: Candidate[] }
export interface DraftState {
  month: string
  ward: WardMembership | null
  roster: Tagged<Roster> | null
  /** True when the month has only a published roster (or none) and no editable draft. */
  noDraft: boolean
  publishedExists: boolean
  /** The month's published roster in force, if any: what nurses see while a revision draft is edited. */
  publishedRosterId: string | null
  nurses: Eligibility['items']
  /** teamId → name, for telling apart same-time slots of different teams. */
  teams: Record<string, string>
  /** nurseId → the nurse's own team from the staff list (null: no team); empty when the list could not be read. */
  nurseTeams: Record<string, string | null>
  pendingStart: PendingStart | null
  job: GenerationJob | null
  selectedSlotId: string | null
  candidates: CandidateList | null
  candidatesLoading: boolean
  loading: boolean
  busy: boolean
  /** A write may have reached the server; editing stays locked until the admin checks the reloaded roster. */
  uncertain: boolean
  /** The roster changed under us (412/409). The latest roster is reloaded; nothing is resent automatically. */
  conflict: boolean
  notice: string | null
  error: boolean
  violations: Diagnostic[]
  /** Things to look over from the last finished generation (suggested SOF days, career mix…), kept until the next start or month. */
  review: Diagnostic[]
  /** Set while a confirm is in flight or its outcome is unknown: no edit may overtake it. */
  held: boolean
  /** The draft's explicit rest days (OF, SOF). A nurse-day with neither a shift nor one of these is unassigned. */
  restDays: RestDay[]
}

export const messages: Record<string, string> = {
  STALE_ROSTER_REVISION: '다른 관리자나 자동배치가 근무표를 먼저 바꿨어요. 최신 근무표를 불러왔으니 확인한 뒤 다시 시도해 주세요.',
  NOT_DRAFT: '이 근무표는 이미 확정돼 수정할 수 없어요. 최신 상태를 불러왔어요.',
  DRAFT_EXISTS: '이 달 초안이 이미 있어요. 기존 초안을 불러왔어요.',
  GENERATION_ALREADY_RUNNING: '이 초안의 자동배치가 이미 진행 중이에요. 다른 화면에서 시작했다면 끝난 뒤 새로고침해 주세요.',
  GENERATION_NOT_CANCELLABLE: '자동배치가 이미 끝나 취소할 수 없어요. 결과를 불러왔어요.',
  GENERATION_TOO_LARGE: '자동배치 한도(근무 칸 2000개, 활성 간호사 200명)를 넘었어요.',
  GENERATION_JOB_NOT_FOUND: '자동배치 작업을 찾을 수 없어요. 새로고침해 결과를 확인해 주세요.',
  SETUP_INCOMPLETE: '필수 설정이 빠져 자동배치를 시작할 수 없어요. 아래 항목을 먼저 설정해 주세요.',
  RULE_VIOLATION: '필수 근무 규칙 때문에 이 간호사를 배치할 수 없어요.',
  SLOT_NOT_FOUND: '근무 칸이 바뀌어 찾을 수 없어요. 최신 근무표를 확인해 주세요.',
  NURSE_NOT_FOUND: '선택한 간호사는 현재 편성 대상이 아니에요.',
  ROSTER_NOT_FOUND: '근무표를 찾을 수 없어요. 새로고침해 주세요.',
  ASSIGNMENTS_EXIST: '이미 배치된 칸이 있어 필요 인원을 한 번에 바꿀 수 없어요. 근무 설정에서 고쳐 주세요.',
  IDEMPOTENCY_KEY_REUSED: '같은 요청이 다른 내용으로 처리됐어요. 최신 근무표를 확인해 주세요.',
  TOO_MANY_SLOTS: '생성할 근무 칸이 너무 많아요.',
  NO_OPEN_SLOT: '그날 이 근무의 필요 인원이 이미 다 찼어요. 같은 근무의 다른 간호사를 먼저 빼거나 날짜별 인원을 늘려 주세요.',
}
const conflictCodes = ['STALE_ROSTER_REVISION', 'NOT_DRAFT', 'DRAFT_EXISTS']
const accessError = (e: ApiError) => e.status === 401 || e.status === 403 || ['WARD_NOT_FOUND', 'USER_NOT_FOUND', 'SESSION_EXPIRED', 'ABORTED'].includes(e.code)
const ACCESS = '접근 권한이나 로그인 상태가 변경됐어요. 내 병동 목록을 확인해 주세요.'
export const jobLabel: Record<GenerationJob['status'], string> = {
  QUEUED: '대기 중', RUNNING: '배치 중', COMPLETED: '완료', PARTIAL: '일부 미충원', TIMED_OUT: '제한 시간 도달', CANCELLED: '취소됨', FAILED: '실패',
}
function jobNotice(job: GenerationJob): string {
  const s = job.staffing, result = s ? ` 필요 ${s.required} · 배정 ${s.assigned} · 미충원 ${s.unfilled}${s.seniorUnfilled ? `(선임 ${s.seniorUnfilled})` : ''}.` : ''
  switch (job.status) {
    case 'COMPLETED': return `자동배치가 끝났어요.${result} 초안은 아직 공개되지 않았어요.`
    case 'PARTIAL': return `자동배치가 끝났지만 채우지 못한 칸이 있어요.${result} 달력에서 직접 배치하거나 검토해 주세요.`
    case 'TIMED_OUT': return job.resultRosterRevision == null
      // Stopped before it placed anyone: the server left the draft as it was.
      ? '제한 시간 안에 배치를 시작하지 못했어요. 기존 배정은 바뀌지 않았어요. 다시 시도해 주세요.'
      : `제한 시간에 도달해 배치를 멈췄어요.${result} 남은 칸을 검토해 주세요.`
    case 'CANCELLED': return '자동배치를 취소했어요. 기존 배정은 바뀌지 않았어요.'
    case 'FAILED': return '자동배치가 실패했어요. 기존 배정은 바뀌지 않았어요. 아래 사유를 확인해 주세요.'
    default: return ''
  }
}
const currentMonth = (now: Date) => `${now.getFullYear().toString().padStart(4, '0')}-${String(now.getMonth() + 1).padStart(2, '0')}`
export const slotOrder = (a: Slot, b: Slot) => a.date.localeCompare(b.date) || Date.parse(a.startAt) - Date.parse(b.startAt) || a.shiftCode.localeCompare(b.shiftCode) || a.slotId.localeCompare(b.slotId)

export interface DraftStoreOptions {
  now?: Date
  /** The month to open, e.g. when coming back from a settings page; otherwise next month. */
  month?: string
  pollMs?: number
  key?: () => string
  setTimer?: (fn: () => void, ms: number) => unknown
  clearTimer?: (handle: unknown) => void
}

/**
 * Admin draft generation and calendar editing (B10b-1). Session/ward scoped, no durable cache.
 * Every write carries the loaded If-Match revision; a 412/409 reloads the roster and never resends.
 * The client shows candidate reasons from the server's validate call; the server stays authoritative.
 */
export class DraftRosterStore {
  private state: DraftState
  private ticket = 0
  private pollTicket = 0
  private candidateTicket = 0
  /** Bumped when admin access is lost: any write or job answer started before it is dropped on arrival. */
  private access = 0
  private disposed = false
  private timer: unknown = null
  private listeners = new Set<() => void>()
  /** Keys survive an uncertain result so a manual retry of the same write is deduplicated by the server. */
  private pendingKeys = new Map<string, string>()
  private readonly pollMs: number
  private readonly key: () => string
  private readonly setTimer: (fn: () => void, ms: number) => unknown
  private readonly clearTimer: (handle: unknown) => void

  constructor(readonly wardId: string, private api: DraftApi, private memberships: Pick<NurseFlowApi, 'getWards'>, options: DraftStoreOptions = {}) {
    this.pollMs = options.pollMs ?? 1500
    this.key = options.key ?? (() => crypto.randomUUID())
    this.setTimer = options.setTimer ?? ((fn, ms) => setTimeout(fn, ms))
    this.clearTimer = options.clearTimer ?? (handle => clearTimeout(handle as ReturnType<typeof setTimeout>))
    this.state = {
      month: options.month && validMonth(options.month) ? options.month : moveMonth(currentMonth(options.now ?? new Date()), 1), ward: null, roster: null, noDraft: false, publishedExists: false, publishedRosterId: null,
      nurses: [], teams: {}, nurseTeams: {}, pendingStart: null, job: null, selectedSlotId: null, candidates: null, candidatesLoading: false,
      loading: true, busy: false, uncertain: false, conflict: false, notice: null, error: false, violations: [], review: [], held: false, restDays: [],
    }
  }

  getSnapshot = () => this.state
  subscribe = (fn: () => void) => { this.listeners.add(fn); return () => { this.listeners.delete(fn) } }
  private patch(patch: Partial<DraftState>) {
    if (this.disposed) return
    this.state = { ...this.state, ...patch }
    this.listeners.forEach(fn => fn())
  }
  activate() { this.disposed = false }
  dispose() {
    this.disposed = true
    ++this.ticket; ++this.candidateTicket
    this.stopPolling()
    this.state = { ...this.state, roster: null, candidates: null, selectedSlotId: null, busy: false, loading: true }
  }
  private current(ticket: number) { return !this.disposed && ticket === this.ticket }
  private alive(access: number) { return !this.disposed && access === this.access }
  get running() { const job = this.state.job; return job !== null && !isTerminal(job) }
  get locked() { return this.state.held || this.state.loading || this.state.busy || this.state.uncertain || this.state.pendingStart !== null || this.running }

  /** Locks or unlocks editing for a confirm owned by the review store. */
  hold(held: boolean) { if (held !== this.state.held) this.patch({ held }) }
  /** The server refused admin access while reading review data: the admin-only draft leaves the screen. */
  accessLost(e: ApiError) {
    // Reads already on the way (draft reload, candidates, job progress) belong to the revoked access: their late answers are dropped.
    ++this.ticket; ++this.candidateTicket; ++this.pollTicket; ++this.access
    this.stopPolling()
    this.patch({ roster: null, job: null, pendingStart: null, ward: null, nurses: [], noDraft: false, selectedSlotId: null, candidates: null, candidatesLoading: false, loading: false, busy: false, held: false,
      error: true, notice: e.code === 'WARD_ADMIN_REQUIRED' ? '초안 편집은 병동 관리자만 할 수 있어요.' : ACCESS })
  }
  /** A confirm was refused because the roster changed (412) or is no longer a draft: reload and wait for acknowledgement, as for edits. */
  conflictFrom(error: ApiError) { return conflictCodes.includes(error.code) ? this.onConflict(error) : this.reload(true).then(() => undefined) }
  /** After a confirm, the month has no draft any more; reload and keep the published message. */
  async published(notice: string) {
    this.pendingKeys.clear()
    const loaded = await this.reload(true)
    if (this.disposed) return
    this.patch({ notice: loaded ? notice : `${notice} 최신 상태는 불러오지 못했어요. 새로고침해 주세요.`, error: !loaded, conflict: false, uncertain: false, review: [] })
  }

  selectMonth(month: string) {
    if (!validMonth(month) || this.locked) return
    this.pendingKeys.clear()
    this.patch({ month, job: null, selectedSlotId: null, candidates: null, conflict: false, violations: [], review: [] })
    void this.reload()
  }
  acknowledge() {
    if (this.state.loading || this.state.busy) return
    this.pendingKeys.clear()
    this.patch({ uncertain: false, conflict: false, notice: '최신 근무표를 확인했어요. 필요한 작업을 계속해 주세요.', error: false })
  }

  /** Loads ward role, the month's draft and roster eligibility. `keep` preserves the notice of the write that triggered it. */
  async reload(keep = false): Promise<boolean> {
    if (this.disposed) return false
    const ticket = ++this.ticket
    const month = this.state.month
    this.patch({ loading: true, ...(keep ? {} : { notice: null, error: false, violations: [], conflict: false }) })
    try {
      const { items } = await this.memberships.getWards()
      if (!this.current(ticket)) return false
      const ward = items.find(item => item.wardId === this.wardId)
      if (!ward) throw new ApiError(404, 'WARD_NOT_FOUND')
      if (!ward.roles.includes('WARD_ADMIN')) throw new ApiError(403, 'WARD_ADMIN_REQUIRED')
      const [summaries, eligibility, teams, nurseTeams] = await Promise.all([this.api.rosters(month), this.api.eligibility(), this.api.teams(), this.api.staffTeams().catch(() => ({}))])
      if (!this.current(ticket)) return false
      const draft = summaries.find(item => item.status === 'DRAFT' && item.month === month)
      const roster = draft ? await this.api.roster(draft.rosterId) : null
      if (!this.current(ticket)) return false
      if (roster && roster.value.status !== 'DRAFT') throw new ApiError(409, 'NOT_DRAFT')
      // Rest days only add OF marks to the grid: an unreadable list shows those days as unassigned, it never blocks editing.
      const rests = roster ? await Promise.resolve().then(() => this.api.restDays(roster.value.rosterId)).catch(() => null) : null
      if (!this.current(ticket)) return false
      const selected = roster?.value.slots.some(s => s.slotId === this.state.selectedSlotId) ? this.state.selectedSlotId : null
      this.patch({
        ward, roster, noDraft: !roster, publishedExists: summaries.some(item => item.status === 'PUBLISHED'), publishedRosterId: summaries.find(item => item.status === 'PUBLISHED')?.rosterId ?? null,
        nurses: eligibility.items, teams: Object.fromEntries(teams.map(t => [t.teamId, t.name])), nurseTeams, loading: false, selectedSlotId: selected, candidates: null,
        restDays: rests?.value.items ?? [],
      })
      if (selected) void this.loadCandidates(selected)
      return true
    } catch (error) {
      if (!this.current(ticket)) return false
      const e = asApiError(error)
      this.patch({
        loading: false, roster: null, candidates: null, selectedSlotId: null, error: true,
        ...(accessError(e) ? { ward: null, nurses: [] } : {}),
        notice: accessError(e) ? (e.code === 'WARD_ADMIN_REQUIRED' ? '초안 편집은 병동 관리자만 할 수 있어요.' : ACCESS) : messages[e.code] ?? '초안을 불러오지 못했어요. 다시 불러와 주세요.',
      })
      return false
    }
  }

  createDraft() {
    const month = this.state.month
    if (!this.state.noDraft) return Promise.resolve(false)
    return this.write(`create:${month}`, '초안 만들기', async key => {
      await this.api.createRoster(month, key)
      return '초안을 만들었어요. 이제 필요 인원을 채워 주세요.'
    })
  }

  /** Replaces the month's demand with the expanded template. Only possible while nobody is placed (the server refuses otherwise). */
  saveRequirements(items: Requirement[]) {
    const roster = this.state.roster
    if (!roster || items.length === 0) return Promise.resolve(false)
    const total = items.reduce((sum, i) => sum + i.requiredCount, 0)
    return this.write(`requirements:${roster.etag}`, '필요 인원 저장', async () => {
      await this.api.requirements(roster.value.rosterId, items, roster.etag)
      return `필요 인원 ${total}칸을 저장했어요. 이제 자동배치를 시작할 수 있어요.`
    })
  }

  startGeneration(preserveLockedAssignments: boolean) {
    const roster = this.state.roster
    if (!roster || this.locked || this.state.conflict) return Promise.resolve(false)
    return this.sendStart({ rosterId: roster.value.rosterId, etag: roster.etag, preserve: preserveLockedAssignments, key: this.key() })
  }

  /** Resends the unknown-result start exactly as before so the server replays the job it may have registered. */
  recoverGeneration() {
    const pending = this.state.pendingStart
    if (!pending || this.state.busy || this.state.loading) return Promise.resolve(false)
    return this.sendStart(pending)
  }

  private async sendStart(start: PendingStart): Promise<boolean> {
    if (this.disposed || this.state.busy || this.running) return false
    ++this.candidateTicket
    const access = this.access
    // Recorded before sending: until a definite answer, editing stays locked so a manual save cannot overtake the job.
    this.patch({ busy: true, pendingStart: start, notice: null, error: false, violations: [], review: [], candidates: null, candidatesLoading: false })
    try {
      const job = await this.api.startGeneration(start.rosterId, start.preserve, start.etag, start.key)
      if (!this.alive(access)) return false
      this.patch({ busy: false, pendingStart: null, uncertain: false, job, notice: '자동배치를 시작했어요. 진행 중에는 초안을 편집할 수 없어요.' })
      if (isTerminal(job)) await this.finishJob(job)
      else this.schedulePoll()
      return true
    } catch (error) {
      if (!this.alive(access)) return false
      const e = asApiError(error)
      this.patch({ busy: false })
      if (accessError(e)) { this.stopPolling(); this.patch({ pendingStart: null, roster: null, job: null, error: true, notice: e.code === 'WARD_ADMIN_REQUIRED' ? '초안 편집은 병동 관리자만 할 수 있어요.' : ACCESS }); return false }
      if (e.status === 0 || e.status >= 500 || e.code === 'INVALID_RESPONSE') {
        const loaded = await this.reload(true)
        if (this.disposed) return false
        this.patch({ error: true, notice: '자동배치를 시작했는지 확인하지 못했어요. 이미 시작됐을 수 있어 편집을 잠가 두었어요. "자동배치 결과 다시 확인"을 눌러 주세요.' + (loaded ? '' : ' 최신 근무표도 불러오지 못했어요.') })
        return false
      }
      // A definite refusal: the server did not keep this start, so the request is dropped.
      this.patch({ pendingStart: null })
      if (conflictCodes.includes(e.code)) { await this.onConflict(e); return false }
      const violations = e instanceof DraftApiError ? e.violations : []
      const loaded = await this.reload(true)
      if (this.disposed) return false
      this.patch({ error: true, violations, notice: (messages[e.code] ?? '자동배치를 시작하지 못했어요. 최신 상태를 확인해 주세요.') + (loaded ? '' : ' 최신 근무표도 불러오지 못했어요. 새로고침해 주세요.') })
      return false
    }
  }

  async cancelGeneration(): Promise<boolean> {
    const job = this.state.job
    if (!job || isTerminal(job) || this.state.busy || this.disposed) return false
    const keyName = `cancel:${job.jobId}`
    const key = this.pendingKeys.get(keyName) ?? this.key()
    this.pendingKeys.set(keyName, key)
    const access = this.access
    this.patch({ busy: true, notice: null, error: false })
    try {
      const next = await this.api.cancel(job.jobId, key)
      if (!this.alive(access)) return false
      this.pendingKeys.delete(keyName)
      ++this.pollTicket
      if (this.settled(job.jobId)) { this.patch({ busy: false }); return true }
      this.patch({ busy: false, job: next, notice: isTerminal(next) ? null : '취소를 요청했어요. 진행 중인 배치가 멈추면 결과를 알려 드릴게요.' })
      if (isTerminal(next)) await this.finishJob(next)
      // The cancel answer superseded any in-flight poll, so a still-running job needs a fresh poll to see it stop.
      else this.schedulePoll()
      return true
    } catch (error) {
      if (!this.alive(access)) return false
      const e = asApiError(error)
      if (accessError(e)) { this.stopPolling(); this.patch({ busy: false, job: null, roster: null, error: true, notice: ACCESS }); return false }
      // A finished job cannot be cancelled: read its result instead. Otherwise polling continues and shows the outcome.
      this.patch({ busy: false, error: true, notice: messages[e.code] ?? '취소 요청 결과가 불명확해요. 진행 상태를 계속 확인할게요.' })
      if (e.code === 'GENERATION_NOT_CANCELLABLE') await this.pollOnce()
      return false
    }
  }

  private schedulePoll() {
    this.stopPolling()
    if (this.disposed) return
    this.timer = this.setTimer(() => { this.timer = null; void this.pollOnce() }, this.pollMs)
  }
  private stopPolling() { if (this.timer !== null) { this.clearTimer(this.timer); this.timer = null } }
  /** Reads job progress. Transport errors keep polling (reads are safe to repeat); access errors stop it. */
  async pollOnce(): Promise<void> {
    const job = this.state.job
    if (!job || isTerminal(job) || this.disposed) return
    const ticket = ++this.pollTicket
    // A later poll, a cancel answer or a finished state supersedes this response; a finished job never reopens.
    const stale = () => this.disposed || ticket !== this.pollTicket || this.state.job?.jobId !== job.jobId || this.settled(job.jobId)
    try {
      const next = await this.api.job(job.jobId)
      if (stale()) return
      this.patch({ job: next })
      if (isTerminal(next)) await this.finishJob(next)
      else this.schedulePoll()
    } catch (error) {
      if (stale()) return
      const e = asApiError(error)
      if (accessError(e)) { this.patch({ job: null, roster: null, error: true, notice: ACCESS }); return }
      if (e.code === 'GENERATION_JOB_NOT_FOUND') { this.patch({ job: null, error: true, notice: messages[e.code]! }); return }
      this.patch({ notice: '진행 상태를 확인하지 못했어요. 잠시 후 다시 확인할게요.', error: true })
      this.schedulePoll()
    }
  }
  private settled(jobId: string) { const current = this.state.job; return current !== null && current.jobId === jobId && isTerminal(current) }
  private async finishJob(job: GenerationJob) {
    this.stopPolling()
    const notice = jobNotice(job)
    const access = this.access
    const loaded = await this.reload(true)
    if (!this.alive(access)) return
    this.patch({
      notice: loaded ? notice : `${notice} 최신 근무표는 불러오지 못했어요. 새로고침해 주세요.`,
      error: job.status === 'FAILED' || !loaded,
      violations: job.status === 'FAILED' ? job.diagnostics ?? [] : [],
      // A finished run can still leave things to check before confirming, e.g. the SOF days it suggested.
      review: job.status === 'FAILED' || job.status === 'CANCELLED' || job.resultRosterRevision == null ? [] : (job.diagnostics ?? []).filter(d => d.severity === 'SOFT'),
    })
  }

  selectSlot(slotId: string | null) {
    if (slotId === this.state.selectedSlotId) return
    ++this.candidateTicket
    this.patch({ selectedSlotId: slotId, candidates: null, candidatesLoading: false, violations: [] })
    if (slotId && this.state.roster && !this.running) void this.loadCandidates(slotId)
  }

  /** Asks the server, per eligible nurse, whether the slot can take them and why not. Read only. */
  async loadCandidates(slotId: string): Promise<void> {
    const roster = this.state.roster
    if (!roster || this.disposed) return
    const ticket = ++this.candidateTicket
    const nurses = this.state.nurses.filter(n => n.eligible)
    this.patch({ candidatesLoading: true })
    try {
      const results: Candidate[] = []
      // Small batches keep the server load bounded for wards with many nurses.
      for (let i = 0; i < nurses.length; i += 6) {
        const batch = await Promise.all(nurses.slice(i, i + 6).map(async n => {
          const v = await this.api.validate(roster.value.rosterId, slotId, n.nurseId, roster.etag)
          return { nurseId: n.nurseId, displayName: n.displayName, allowed: v.allowed, hard: v.hardViolations, soft: v.softWarnings }
        }))
        if (ticket !== this.candidateTicket || this.disposed) return
        results.push(...batch)
      }
      results.sort((a, b) => Number(b.allowed) - Number(a.allowed) || a.soft.length - b.soft.length || a.displayName.localeCompare(b.displayName, 'ko'))
      this.patch({ candidates: { slotId, etag: roster.etag, items: results }, candidatesLoading: false })
    } catch (error) {
      if (ticket !== this.candidateTicket || this.disposed) return
      const e = asApiError(error)
      this.patch({ candidatesLoading: false })
      if (conflictCodes.includes(e.code)) { await this.onConflict(e); return }
      this.patch({ error: true, notice: accessError(e) ? ACCESS : '후보 사유를 불러오지 못했어요. 칸을 다시 선택해 주세요.' })
    }
  }

  assign(nurseId: string, locked = false) {
    const roster = this.state.roster, slotId = this.state.selectedSlotId
    if (!roster || !slotId) return Promise.resolve(false)
    const name = this.state.nurses.find(n => n.nurseId === nurseId)?.displayName ?? '간호사'
    return this.write(`assign:${slotId}:${nurseId}:${locked}:${roster.etag}`, '배치', async key => {
      const access = this.access
      const next = await this.api.assign(roster.value.rosterId, slotId, nurseId, locked, roster.etag, key)
      // A placement answered after access was lost must not bring the removed draft back.
      if (this.alive(access)) this.patch({ roster: next })
      return `${name}을(를) 배치했어요.`
    })
  }

  toggleLock() {
    const slot = this.selectedSlot()
    if (!slot?.assignment) return Promise.resolve(false)
    return this.assign(slot.assignment.nurseId, !slot.assignment.locked)
  }

  unassign() {
    const roster = this.state.roster, slotId = this.state.selectedSlotId
    if (!roster || !slotId || !this.selectedSlot()?.assignment) return Promise.resolve(false)
    return this.write(`unassign:${slotId}:${roster.etag}`, '배정 해제', async () => {
      await this.api.unassign(roster.value.rosterId, slotId, roster.etag)
      return '배정을 해제했어요.'
    })
  }

  /**
   * Grid editing: sets one nurse's shift on one date (code null = off). The server stays the authority: the nurse is
   * moved out of their slot that day and into an empty slot of the chosen shift, preferring their own team; a refused
   * move puts the earlier assignment back. With only a published roster, the first edit opens a revision draft (a copy
   * of it), so nurses keep seeing the published roster until the draft is confirmed again. Edited cells are locked so
   * a later automatic placement that keeps locks leaves them as they are.
   */
  setCell(nurseId: string, date: string, code: string | null) {
    const roster = this.state.roster
    const nurseSlot = (r: Roster) => r.slots.find(s => s.date === date && s.assignment?.nurseId === nurseId) ?? null
    const restOf = (items: readonly RestDay[]) => items.find(d => d.nurseId === nurseId && d.date === date) ?? null
    if (roster) {
      const current = nurseSlot(roster.value)
      if ((current?.shiftCode ?? null) === code && (code !== null || !restOf(this.state.restDays))) return Promise.resolve(true)
    } else if (!(this.state.noDraft && this.state.publishedExists)) return Promise.resolve(false)
    const name = this.state.nurses.find(n => n.nurseId === nurseId)?.displayName ?? '간호사'
    return this.write(`cell:${nurseId}:${date}:${code ?? 'UNASSIGNED'}:${roster?.etag ?? 'new'}`, '근무 변경', async key => {
      const working = roster ?? await this.api.createRoster(this.state.month, key)
      const current = nurseSlot(working.value)
      let etag = working.etag
      // A stated OFF on the day is lifted first: a shift replaces it, and clearing the cell leaves it unassigned.
      const rests = (await this.api.restDays(working.value.rosterId)).value.items
      const rest = restOf(rests)
      if (rest) etag = (await this.api.saveRestDays(working.value.rosterId, rests.filter(d => d !== rest), etag)).etag
      if ((current?.shiftCode ?? null) === code) return code === null ? `${name} ${Number(date.slice(8, 10))}일을 미배정으로 바꿨어요.` : `${name}의 근무는 이미 ${code}예요.`
      // The nurse's own team from the staff list; only without one, the team they work for this month.
      const team = nurseId in this.state.nurseTeams ? this.state.nurseTeams[nurseId]! : current?.teamId ?? homeTeam(working.value.slots, nurseId)
      const target = code === null ? null : pickOpenSlot(working.value.slots, date, code, team)
      if (code !== null && !target) throw new ApiError(409, 'NO_OPEN_SLOT')
      // A move releases the old slot and places in one server transaction: a refused move keeps the old shift.
      if (target) await this.api.assign(working.value.rosterId, target.slotId, nurseId, true, etag, roster ? key : this.key(), current?.slotId)
      else if (current) await this.api.unassign(working.value.rosterId, current.slotId, etag)
      return `${name} ${Number(date.slice(8, 10))}일을 ${code ?? '미배정'}(으)로 바꿨어요. 다시 확정하기 전까지 간호사에게는 공개본이 보여요.`
    })
  }

  /**
   * States OFF for the nurse's day, like any other shift type: the day's shift is released and an explicit OF saved.
   * OFF is not a slot, so it never counts toward required staffing; the released slot shows as unfilled.
   */
  setOff(nurseId: string, date: string) {
    const roster = this.state.roster
    if (roster) {
      const rest = this.state.restDays.find(d => d.nurseId === nurseId && d.date === date)
      if (rest?.kind === 'OF' && !roster.value.slots.some(s => s.date === date && s.assignment?.nurseId === nurseId)) return Promise.resolve(true)
    } else if (!(this.state.noDraft && this.state.publishedExists)) return Promise.resolve(false)
    const name = this.state.nurses.find(n => n.nurseId === nurseId)?.displayName ?? '간호사'
    return this.write(`off:${nurseId}:${date}:${roster?.etag ?? 'new'}`, 'OFF 지정', async key => {
      const working = roster ?? await this.api.createRoster(this.state.month, key)
      const current = working.value.slots.find(s => s.date === date && s.assignment?.nurseId === nurseId) ?? null
      let etag = working.etag
      if (current) etag = await this.api.unassign(working.value.rosterId, current.slotId, etag)
      const rests = (await this.api.restDays(working.value.rosterId)).value.items.filter(d => !(d.nurseId === nurseId && d.date === date))
      await this.api.saveRestDays(working.value.rosterId, [...rests, { nurseId, date, kind: 'OF' }], etag)
      return `${name} ${Number(date.slice(8, 10))}일을 OFF로 지정했어요.${current ? ' 빠진 근무 칸은 미충원으로 남아요.' : ''}`
    })
  }

  /**
   * Fills every undecided nurse-day with OF on the server, as automatic placement does; shifts and rest days stay.
   * On a published month without a draft it opens the revision draft first, like any edit there.
   */
  fillOff() {
    const roster = this.state.roster
    if (!roster && !(this.state.noDraft && this.state.publishedExists)) return Promise.resolve(false)
    return this.write(`fill-off:${roster?.etag ?? 'new'}`, '빈 칸 OF 채우기', async key => {
      const working = roster ?? await this.api.createRoster(this.state.month, key)
      const before = (await this.api.restDays(working.value.rosterId)).value.items.length
      const after = (await this.api.fillOff(working.value.rosterId, working.etag)).value.items.length
      return after > before ? `빈 칸 ${after - before}개를 OF로 채웠어요.${roster ? '' : ' 다시 확정하면 간호사에게 보여요.'}` : '채울 빈 칸이 없어요.'
    })
  }

  /** Drops the revision draft: the published roster is what nurses saw all along and stays in force. */
  discardDraft() {
    const roster = this.state.roster
    if (!roster) return Promise.resolve(false)
    return this.write(`discard:${roster.etag}`, '수정 취소', async () => {
      await this.api.discard(roster.value.rosterId, roster.etag)
      return '수정한 내용을 버렸어요. 공개본이 그대로 유지돼요.'
    })
  }

  selectedSlot(): Slot | null {
    return this.state.roster?.value.slots.find(s => s.slotId === this.state.selectedSlotId) ?? null
  }

  private async onConflict(e: ApiError) {
    this.pendingKeys.clear()
    const loaded = await this.reload(true)
    if (this.disposed) return
    this.patch({ conflict: true, error: true, notice: loaded ? messages[e.code]! : `${messages[e.code]} 최신 근무표도 불러오지 못했어요. 새로고침해 주세요.` })
  }

  private async write(keyName: string, label: string, operation: (key: string) => Promise<string>, options: { reloadAfter?: boolean } = {}): Promise<boolean> {
    if (this.disposed || this.locked || this.state.conflict) return false
    const ticket = ++this.ticket
    const access = this.access
    const key = this.pendingKeys.get(keyName) ?? this.key()
    this.pendingKeys.set(keyName, key)
    ++this.candidateTicket
    this.patch({ busy: true, notice: null, error: false, violations: [], candidates: null, candidatesLoading: false })
    let notice: string
    try {
      notice = await operation(key)
      if (!this.alive(access)) return false
      this.pendingKeys.delete(keyName)
    } catch (error) {
      if (!this.alive(access)) return false
      const e = asApiError(error)
      this.patch({ busy: false })
      if (accessError(e)) { this.stopPolling(); this.patch({ roster: null, job: null, error: true, notice: e.code === 'WARD_ADMIN_REQUIRED' ? '초안 편집은 병동 관리자만 할 수 있어요.' : ACCESS }); return false }
      if (conflictCodes.includes(e.code)) { await this.onConflict(e); return false }
      const uncertain = e.status === 0 || e.status >= 500 || e.code === 'INVALID_RESPONSE'
      if (!uncertain) this.pendingKeys.delete(keyName)
      const violations = e instanceof DraftApiError ? e.violations : []
      const loaded = await this.reload(true)
      if (!this.alive(access)) return false
      this.patch({
        uncertain, error: true, violations,
        notice: (uncertain ? `${label} 결과가 불명확해요. 이미 처리됐을 수 있으니 최신 근무표에서 결과를 확인해 주세요.` : messages[e.code] ?? `${label}을(를) 처리하지 못했어요. 최신 상태를 확인해 주세요.`) +
          (loaded ? '' : ' 최신 근무표도 불러오지 못했어요. 새로고침해 주세요.'),
      })
      return false
    }
    void ticket
    this.patch({ busy: false })
    if (options.reloadAfter === false) { this.patch({ notice }); return true }
    const loaded = await this.reload(true)
    if (!this.alive(access)) return false
    this.patch({ notice: loaded ? notice : `${notice} 최신 근무표는 불러오지 못했어요. 새로고침해 주세요.`, error: !loaded })
    return true
  }
}

/** The team a nurse usually works for this month, from their assignments; null when they have none. */
export function homeTeam(slots: readonly Slot[], nurseId: string): string | null {
  const counts = new Map<string, number>()
  for (const s of slots) if (s.assignment?.nurseId === nurseId && s.teamId) counts.set(s.teamId, (counts.get(s.teamId) ?? 0) + 1)
  return [...counts.entries()].sort((a, b) => b[1] - a[1])[0]?.[0] ?? null
}

/** An empty slot of that shift on that date: the nurse's team first, then a slot with no team, then any team. */
export function pickOpenSlot(slots: readonly Slot[], date: string, code: string, teamId: string | null): Slot | null {
  const open = slots.filter(s => s.date === date && s.shiftCode === code && !s.assignment)
  const rank = (s: Slot) => (teamId && s.teamId === teamId ? 0 : !s.teamId ? 1 : 2) + (s.seniorRequired ? 0.5 : 0)
  return [...open].sort((a, b) => rank(a) - rank(b) || slotOrder(a, b))[0] ?? null
}
