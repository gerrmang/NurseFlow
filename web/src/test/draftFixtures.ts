import { datesOf, offDays } from '../draft/requirementTemplate'
import { json } from './fakeAuthServer'
import { WARD_1 } from './fakeInvitationBackend'
import type { OffRequest } from '../api/offRequestApi'
import type { ConfirmAcknowledgements, Diagnostic, GenerationJob, HolidayDay, ReadinessItem, Requirement, Roster, ShiftType, Slot } from '../draft/draftApi'

/** Fictional nurses and an in-memory draft backend for B10b-1 tests. No real staff or leave data. */
export const NURSES = [
  { nurseId: 'n-1', displayName: '가상 간호사 하나', eligible: true, reason: 'ELIGIBLE' },
  { nurseId: 'n-2', displayName: '가상 간호사 둘', eligible: true, reason: 'ELIGIBLE' },
  { nurseId: 'n-3', displayName: '가상 비활성', eligible: false, reason: 'STAFF_INACTIVE' },
]

interface DemandRow {teamId:string|null;shiftTypeId:string;requiredCount:number;offdayCount:number|null}
interface DemandPlan {rows:DemandRow[];overrides:{date:string;teamId:string|null;shiftTypeId:string;requiredCount:number}[]}
export class FakeDraftServer {
  month: string
  roster: Roster | null = null
  published = false
  /** nurseId → teamId served on GET /staff; null serves no staff list (the store then falls back). */
  staffTeams: Record<string, string | null> | null = null
  job: GenerationJob | null = null
  requests: { method: string; path: string; headers: Record<string, string>; body?: unknown; month?: string | null }[] = []
  /** Next response override for a path fragment, used once. */
  failures: { match: string; status: number; body: unknown }[] = []
  blocked: Record<string, Diagnostic[]> = { 'n-2': [{ code: 'REST_AFTER_NIGHT', severity: 'HARD', message: 'Night 다음 날에는 휴식이 필요합니다.' }] }
  admin = true
  replays = new Map<string, GenerationJob>()
  /** B10b-2: hard violations that block confirming, fictional target-hour shortfalls and replayed confirm results. */
  blocking: Diagnostic[] = []
  /** Fictional preferred days off for the month (B10 off-request cards). */
  offRequests: OffRequest[] = []
  restDays: { nurseId: string; date: string; kind: 'OF' | 'SOF'; suggested?: boolean }[] = []
  /** When set, an off-request decision answers only after this resolves. */
  decisionGate: Promise<void> | null = null
  /** Placed slots the server names as breaking a hard rule, as GET /rosters/{id}/changes reports them. */
  ruleSlots: Record<string, Diagnostic[]> = {}
  hourShortfalls = [{ nurseId: 'n-2', displayName: '가상 간호사 둘', targetMinutes: 9600, creditMinutes: 9120, shortfallMinutes: 480, reason: 'BELOW_MONTHLY_TARGET' as const, message: '이 달 목표시간보다 8시간 적어요.' }]
  readinessItems: ReadinessItem[] = [
    { key: 'SHIFT_TYPES', status: 'COMPLETE', blocking: false, message: 'D/E/N 근무 유형이 있어요.', missing: [] },
    { key: 'NIGHT_POLICY', status: 'DEFAULT', blocking: false, message: 'Night 정책을 저장하지 않아 기본값을 써요.', missing: [] },
    { key: 'PENDING_OFF_REQUESTS', status: 'WARNING', blocking: false, message: '확정하지 않은 희망 오프가 1건 있어요.', missing: [] },
  ]
  confirmReplays = new Map<string, { status: number; body: unknown; etag: string }>()
  /** Fictional D/E/N shift types and ward holidays for the requirement template. */
  shiftTypes: ShiftType[] = [
    { shiftTypeId: 't-d', code: 'D', displayName: '데이', kind: 'DAY', startTime: '07:00', endTime: '15:00', spansMidnight: false, breakMinutes: 0, recognizedMinutes: 480, targetCreditMinutes: 480, durationMinutes: 480, active: true },
    { shiftTypeId: 't-e', code: 'E', displayName: '이브닝', kind: 'EVENING', startTime: '15:00', endTime: '23:00', spansMidnight: false, breakMinutes: 0, recognizedMinutes: 480, targetCreditMinutes: 480, durationMinutes: 480, active: true },
    { shiftTypeId: 't-n', code: 'N', displayName: '나이트', kind: 'NIGHT', startTime: '23:00', endTime: '07:00', spansMidnight: true, breakMinutes: 0, recognizedMinutes: 480, targetCreditMinutes: 480, durationMinutes: 480, active: true },
  ]
  wardHolidays: HolidayDay[] = []
  publicHolidays: HolidayDay[] = []
  teams = [{ teamId: 't-a', name: '가상 A팀', sortOrder: 0 }, { teamId: 't-b', name: '가상 B팀', sortOrder: 1 }]
  demandTemplate = { revision: 0, rows: [] as {teamId:string|null;shiftTypeId:string;requiredCount:number;offdayCount:number|null}[] }
  demandPlan: {rows: DemandRow[];overrides:{date:string;teamId:string|null;shiftTypeId:string;requiredCount:number}[]} = {rows:[],overrides:[]}
  savedRequirements: Requirement[] | null = null
  /** While true, the shift-type list fails, to exercise retries. */
  shiftTypesDown = false
  /** The month the last confirm published. */
  publishedMonth: string | null = null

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
    if (path.endsWith('/staff') && method === 'GET' && this.staffTeams) return json(200, { items: Object.entries(this.staffTeams).map(([nurseId, teamId]) => ({ nurseId, team: teamId ? { teamId, name: teamId } : null })) })
    if (!/\/demand-template|\/rosters|\/generation-jobs|\/roster-eligibility|\/off-requests|\/teams$|\/setup-readiness$|\/shift-types$|\/holiday-calendar$/.test(path)) return null
    const headers = Object.fromEntries(new Headers(init.headers).entries())
    const body = init.body ? JSON.parse(String(init.body)) as unknown : undefined
    this.requests.push({ method, path, headers, body, month: url.searchParams.get('month') })
    const failure = this.failures.findIndex(f => path.includes(f.match))
    if (failure >= 0) { const [f] = this.failures.splice(failure, 1); return json(f!.status, f!.body) }
    if (!this.admin) return json(403, { code: 'WARD_ADMIN_REQUIRED' })
    const stale = () => headers['if-match'] !== this.etag() ? json(412, { code: 'STALE_ROSTER_REVISION', currentRevision: this.roster!.revision }) : null
    if(path.endsWith('/demand-template')) { if(method==='PUT') this.demandTemplate={...(body as {revision:number;rows:DemandRow[]}),revision:this.demandTemplate.revision+1}; return json(200,this.demandTemplate) }
    if(path.endsWith('/demand-plan')) {
      if(method==='GET')return json(200,this.demandPlan)
      const conflict=stale();if(conflict)return conflict
      this.demandPlan=(body as {plan:DemandPlan}).plan
      const off=offDays(this.month,this.wardHolidays,this.publicHolidays)
      const items=datesOf(this.month).flatMap(date=>this.demandPlan.rows.map(r=>({date,teamId:r.teamId,shiftTypeId:r.shiftTypeId,requiredQualifications:[],requiredCount:this.demandPlan.overrides.find(o=>o.date===date&&o.teamId===r.teamId&&o.shiftTypeId===r.shiftTypeId)?.requiredCount??(off.has(date)?r.offdayCount??r.requiredCount:r.requiredCount)}))).filter(r=>r.requiredCount>0)
      return this.handle('/api/v1/rosters/'+this.roster!.rosterId+'/requirements',{method:'PUT',headers:init.headers,body:JSON.stringify({items})})
    }
    if (path.endsWith('/teams')) return json(200, { items: this.teams })
    if (path.endsWith('/shift-types')) return this.shiftTypesDown ? json(500, { code: 'INTERNAL_ERROR' }) : json(200, { items: this.shiftTypes })
    if (path.endsWith('/holiday-calendar')) return json(200, { wardId: WARD_1.wardId, month: url.searchParams.get('month'), days: this.wardHolidays, publicHolidays: this.publicHolidays })
    if (path.endsWith('/setup-readiness')) return json(200, { wardId: WARD_1.wardId, ready: true, completedCount: 1, totalCount: this.readinessItems.length, items: this.readinessItems })
    if (path.endsWith('/off-requests') && method === 'GET') return json(200, { items: this.offRequests.filter(o => o.date.startsWith(`${url.searchParams.get('month')}-`)), deadline: '2026-11-15T15:00:00Z', monthlyLimit: 4 })
    const decision = /\/off-requests\/([^/]+)\/(confirm|reject)$/.exec(path)
    if (decision && method === 'POST') {
      if (this.decisionGate) await this.decisionGate
      const item = this.offRequests.find(o => o.requestId === decision[1])
      if (!item || item.status !== 'SUBMITTED') return json(409, { code: 'OFF_REQUEST_NOT_PENDING' })
      item.status = decision[2] === 'confirm' ? 'CONFIRMED' : 'REJECTED'; item.decidedAt = '2026-11-20T00:00:00Z'
      return json(200, item)
    }
    if (path.endsWith('/roster-eligibility')) return json(200, { demoMode: false, policyRevision: 1, items: NURSES })
    if (path.endsWith('/rosters') && method === 'GET') {
      const summaries: unknown[] = []
      if (this.roster) { const { slots: _slots, ...summary } = this.roster; void _slots; summaries.push(summary) }
      if (this.published && (this.publishedMonth ?? this.month) === (url.searchParams.get('month') ?? this.month)) summaries.push({ rosterId: 'p-1', wardId: WARD_1.wardId, month: this.publishedMonth ?? this.month, status: 'PUBLISHED', revision: 3, timeZone: 'Asia/Seoul', staffing: { required: 0, assigned: 0, unfilled: 0, hardRuleViolations: 0 } })
      return json(200, { items: summaries })
    }
    if (path.endsWith('/rosters') && method === 'POST') {
      if (this.roster) return json(409, { code: 'DRAFT_EXISTS' })
      return this.tagged(201, this.draft(0))
    }
    // Like the server, a repeated confirm Idempotency-Key replays the first result before any other check.
    const replay = path.endsWith('/confirm') && method === 'POST' ? this.confirmReplays.get(headers['idempotency-key'] ?? '') : undefined
    if (replay) { const res = json(replay.status, replay.body); res.headers.set('ETag', replay.etag); return res }
    const r = this.roster
    if (!r) return json(404, { code: 'ROSTER_NOT_FOUND' })
    if (path === `/rosters/${r.rosterId}` && method === 'GET') return this.tagged(200, r)
    if (path === `/rosters/${r.rosterId}` && method === 'DELETE') {
      const s = stale(); if (s) return s
      this.roster = null; return new Response(null, { status: 204 })
    }
    if (path.endsWith('/requirements') && method === 'PUT') {
      const s = stale(); if (s) return s
      if (r.slots.some(x => x.assignment)) return json(409, { code: 'ASSIGNMENTS_EXIST' })
      const items = (body as { items: Requirement[] }).items
      // Like the server: at most 1,000 entries per save.
      if (items.length > 1000) return json(400, { code: 'INVALID_REQUIREMENTS' })
      this.savedRequirements = items
      const shift = (id: string) => this.shiftTypes.find(t => t.shiftTypeId === id)!
      r.slots = items.flatMap(item => Array.from({ length: item.requiredCount }, (_, i): Slot => ({
        slotId: `s-${item.date}-${item.shiftTypeId}-${item.teamId ?? 'all'}-${i}`, date: item.date, shiftTypeId: item.shiftTypeId, shiftCode: shift(item.shiftTypeId).code, shiftKind: shift(item.shiftTypeId).kind,
        startAt: `${item.date}T00:00:00Z`, endAt: `${item.date}T08:00:00Z`, teamId: item.teamId ?? null,
        // Like the server: the first slot of each team demand needs a senior nurse.
        seniorRequired: item.teamId != null && i === 0, status: 'UNFILLED', assignment: null,
      })))
      this.bump()
      const { slots: _slots, ...summary } = r; void _slots
      return this.tagged(200, summary)
    }
    if (path.endsWith('/generation-precheck')) return json(200, {
      rosterId: r.rosterId, wardId: r.wardId, month: r.month, revision: r.revision, ready: true, items: this.readinessItems, maxShiftsPerNurse: 22,
      seniorCoverage: [{ teamId: 't-a', teamName: '가상 A팀', shiftKind: 'NIGHT', requiredSeniorSlots: 31, availableSeniors: 1, seniorShiftCapacity: 22, requiredSeniorDays: 31, shortage: true, reasons: ['MONTHLY_CAPACITY'], firstShortDate: null }],
    })
    if (path.endsWith('/night-diagnostics')) return json(200, {
      rosterId: r.rosterId, month: r.month, status: r.status, revision: r.revision, policyRevision: 1, nightAttribution: 'SHIFT_DATE',
      policy: { sofNightThreshold: 6, sofDays: 1, dedicatedHeadcount: 2, dedicatedRotationMonths: 3, dedicatedMinNights: 15, policyRevision: 1 },
      dedicatedHeadcount: { required: 2, assigned: 1, status: 'SHORTAGE', nurseIds: ['n-1'] },
      items: [
        { nurseId: 'n-1', displayName: NURSES[0]!.displayName, workPattern: 'NIGHT_ONLY', rosterable: true, nightCount: 12, sofDays: 0, dedicated: true, dedicatedTermId: 'd-1', dedicatedRunMonths: 1, sofRequiredDays: 0, sofStatus: 'DEDICATED_EXEMPT', dedicatedNightStatus: 'BELOW_MINIMUM', nightShortfall: 3, issues: [] },
        { nurseId: 'n-2', displayName: NURSES[1]!.displayName, workPattern: 'GENERAL', rosterable: true, nightCount: 6, sofDays: 0, dedicated: false, dedicatedTermId: null, dedicatedRunMonths: 0, sofRequiredDays: 1, sofStatus: 'MISSING', dedicatedNightStatus: null, nightShortfall: 0, issues: [] },
      ],
    })
    if (path.endsWith('/confirmation-check')) return json(200, this.confirmationCheck())
    if (path.endsWith(`/rosters/${r.rosterId}/changes`)) return json(200, {
      rosterId: r.rosterId, revision: r.revision, baseRevision: null, changedDates: [], affectedNurses: [], changes: [],
      affectedAssignments: r.slots.filter(x => x.assignment && this.ruleSlots[x.slotId]).map(x => ({
        slotId: x.slotId, date: x.date, shiftTypeId: x.shiftTypeId, shiftCode: x.shiftCode, nurseId: x.assignment!.nurseId, displayName: x.assignment!.displayName, violations: this.ruleSlots[x.slotId]!,
      })),
    })
    if (path.endsWith('/confirm') && method === 'POST') {
      const s = stale(); if (s) return s
      if (r.status !== 'DRAFT') return json(409, { code: 'NOT_DRAFT' })
      if (this.blocking.length) return json(422, { code: 'RULE_VIOLATION', ruleViolations: this.blocking })
      const ack = ((body as { acknowledgements?: ConfirmAcknowledgements }).acknowledgements) ?? {}
      const check = this.confirmationCheck()
      const same = (a: string[] | undefined, b: string[]) => [...(a ?? [])].sort().join() === [...b].sort().join()
      const general = check.generalUnfilled.items.map(i => i.slotId), senior = check.seniorUnfilled.items.map(i => i.slotId)
      const hourIds = check.hourShortfalls.items.map(i => `${i.nurseId}:${i.shortfallMinutes}`)
      if ((general.length && !ack.generalUnfilledSlotIds?.length) || (senior.length && !ack.seniorUnfilledSlotIds?.length)) return json(422, { code: 'UNFILLED_ACK_REQUIRED' })
      if (hourIds.length && !ack.hourShortfalls?.length) return json(422, { code: 'HOUR_SHORTFALL_ACK_REQUIRED' })
      if (!same(ack.generalUnfilledSlotIds, general) || !same(ack.seniorUnfilledSlotIds, senior) || !same(ack.hourShortfalls?.map(h => `${h.nurseId}:${h.shortfallMinutes}`), hourIds)) return json(409, { code: 'CONFIRM_ACK_MISMATCH' })
      r.status = 'PUBLISHED'; r.revision += 1
      const { slots: _slots, ...summary } = r; void _slots
      const etag = this.etag()
      this.confirmReplays.set(headers['idempotency-key'] ?? '', { status: 200, body: summary, etag })
      this.published = true; this.publishedMonth = r.month; this.roster = null
      const res = json(200, summary); res.headers.set('ETag', etag); return res
    }
    if (path.endsWith('/assignments/validate')) {
      const s = stale(); if (s) return s
      const { nurseId } = body as { nurseId: string }
      const hard = this.blocked[nurseId] ?? []
      return json(200, { allowed: hard.length === 0, hardViolations: hard, softWarnings: [], rosterRevision: r.revision })
    }
    if (path.endsWith('/rest-days/fill-off')) {
      const s = stale(); if (s) return s
      const [y, m] = r.month.split('-').map(Number)
      const days = Array.from({ length: new Date(Date.UTC(y!, m!, 0)).getUTCDate() }, (_, i) => `${r.month}-${String(i + 1).padStart(2, '0')}`)
      const added = NURSES.filter(n => n.eligible).flatMap(n => days.filter(d => !r.slots.some(x => x.date === d && x.assignment?.nurseId === n.nurseId) && !this.restDays.some(o => o.nurseId === n.nurseId && o.date === d))
        .map(d => ({ nurseId: n.nurseId, date: d, kind: 'OF' as const, suggested: true })))
      if (added.length) { this.restDays = [...this.restDays, ...added]; this.bump() }
      return this.tagged(200, { items: this.restDays })
    }
    if (path.endsWith('/rest-days')) {
      if (method === 'GET') return this.tagged(200, { items: this.restDays })
      const s = stale(); if (s) return s
      const items = (body as { items: { nurseId: string; date: string; kind: 'OF' | 'SOF' }[] }).items
      if (items.some(d => r.slots.some(x => x.date === d.date && x.assignment?.nurseId === d.nurseId))) return json(409, { code: 'REST_DAY_CONFLICT' })
      // Like the server, an item saved unchanged keeps its suggested mark.
      this.restDays = items.map(d => ({ ...d, suggested: this.restDays.find(o => o.nurseId === d.nurseId && o.date === d.date && o.kind === d.kind)?.suggested ?? false }))
      this.bump(); return this.tagged(200, { items: this.restDays })
    }
    const slotMatch = /\/slots\/([^/]+)\/assignment$/.exec(path)
    if (slotMatch) {
      const s = stale(); if (s) return s
      const slot = r.slots.find(x => x.slotId === slotMatch[1])!
      if (method === 'PUT') {
        const { nurseId, locked, moveFromSlotId } = body as { nurseId: string; locked: boolean; moveFromSlotId?: string }
        if (this.blocked[nurseId]) return json(422, { code: 'RULE_VIOLATION', ruleViolations: this.blocked[nurseId] })
        // An OF the admin entered blocks the day; one automatic placement put in gives way to the shift.
        if (this.restDays.some(d => d.nurseId === nurseId && d.date === slot.date && !d.suggested)) return json(422, { code: 'RULE_VIOLATION', ruleViolations: [{ code: 'REST_DAY_ASSIGNMENT_CONFLICT', severity: 'HARD', message: '휴식일로 지정된 날짜입니다.' }] })
        this.restDays = this.restDays.filter(d => !(d.nurseId === nurseId && d.date === slot.date))
        if (moveFromSlotId) {
          const from = r.slots.find(x => x.slotId === moveFromSlotId)
          if (!from || from.assignment?.nurseId !== nurseId || from.date !== slot.date) return json(404, { code: 'SLOT_NOT_FOUND' })
          from.assignment = null; from.status = 'UNFILLED'
        }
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

  confirmationCheck() {
    const r = this.roster!
    const group = (senior: boolean) => {
      const items = r.slots.filter(s => !s.assignment && s.seniorRequired === senior).map(s => ({
        slotId: s.slotId, date: s.date, shiftTypeId: s.shiftTypeId, shiftCode: s.shiftCode, teamId: s.teamId, reason: senior ? 'SENIOR_UNFILLED' as const : 'UNFILLED_SLOT' as const,
        message: senior ? '선임 필수 칸이 비어 있어요.' : '배정되지 않은 칸이에요.',
      }))
      return { count: items.length, items }
    }
    return {
      rosterId: r.rosterId, status: r.status, revision: r.revision, confirmable: r.status === 'DRAFT' && r.slots.length > 0 && this.blocking.length === 0,
      blockingViolations: this.blocking, generalUnfilled: group(false), seniorUnfilled: group(true),
      hourShortfalls: { count: this.hourShortfalls.length, totalShortfallMinutes: this.hourShortfalls.reduce((n, h) => n + h.shortfallMinutes, 0), items: this.hourShortfalls },
    }
  }

  /** Simulates the server finishing the queued job by filling every slot it can. */
  completeJob(diagnostics: GenerationJob['diagnostics'] = []) {
    const r = this.roster!
    r.slots.forEach(s => { if (!s.assignment) { s.assignment = { nurseId: 'n-1', displayName: NURSES[0]!.displayName, locked: false }; s.status = 'FILLED' } })
    this.bump()
    this.job = { ...this.job!, status: 'COMPLETED', progressPercent: 100, resultRosterRevision: r.revision, staffing: r.staffing, finishedAt: '2026-11-30T00:00:10Z', diagnostics }
  }
}
