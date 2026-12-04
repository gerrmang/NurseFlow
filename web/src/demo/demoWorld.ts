import {
  currentViolations, generate, monthDates, validate, workMap,
  type Absence, type Allowance, type Carry, type DemoNurse, type DemoSlot, type Diagnostic, type Kind, type Pattern, type RestDay, type RuleContext,
} from './demoRoster'

/**
 * Demo mode only: a small in-memory ward on top of the recorded responses, so a demo can change things and see the
 * result (who: someone shown NurseFlow without a server; why: show 칸 직접 배치, 설정 변경 후 다시 자동배치, 희망 오프 신청).
 * It starts from the recording's next-month draft and keeps every change in memory: a reload starts over, and no
 * request leaves the browser. Paths it does not answer fall back to the recording.
 */
export interface Reply { status: number; body: unknown; etag?: string | null }
type Role = 'admin' | 'nurse'
type Json = Record<string, any> // eslint-disable-line @typescript-eslint/no-explicit-any
type Recorded = Record<string, { status: number; etag: string | null; body: unknown }>

interface OffRequest { requestId: string; nurseId: string; date: string; status: 'SUBMITTED' | 'CONFIRMED' | 'REJECTED' | 'WITHDRAWN'; source: 'NURSE' | 'ADMIN'; submittedAt: string; decidedAt: string | null; afterDeadline: boolean; note?: string | null }
interface Term { termId: string; nurseId: string; startMonth: string; plannedEndMonth: string; endMonth: string; status: 'ACTIVE' | 'SHORTENED' | 'CANCELLED'; createdAt: string; endedAt: string | null }
interface PlanRow { teamId: string | null; shiftTypeId: string; requiredCount: number; offdayCount: number | null }
interface Plan { rows: PlanRow[]; overrides: { date: string; teamId: string | null; shiftTypeId: string; requiredCount: number }[] }

const uuid = () => (globalThis.crypto?.randomUUID?.() ?? `demo-${Math.random().toString(16).slice(2)}-${Date.now().toString(16)}`)
const clone = <T>(v: T): T => JSON.parse(JSON.stringify(v)) as T
const nowIso = () => new Date().toISOString()
const monthAfter = (m: string, n: number) => { const d = new Date(Date.UTC(+m.slice(0, 4), +m.slice(5, 7) - 1 + n, 1)); return d.toISOString().slice(0, 7) }
const ok = (body: unknown, etag?: string | null): Reply => ({ status: 200, body, etag })
const fail = (status: number, code: string, extra: Json = {}): Reply => ({ status, body: { code, ...extra } })

export interface DemoWorld { handle(role: Role, method: string, path: string, body: unknown): Reply | null }

/** Builds the world from the admin's stage-0 recording, or returns null when the recording lacks the draft. */
export function createDemoWorld(admin: Recorded, nurse: Recorded, nextMonth: string, prevMonth: string): DemoWorld | null {
  const wardPath = Object.keys(admin).find(k => /^\/wards\/[^/]+\/rosters\?month=/.test(k) && k.endsWith(nextMonth))
  if (!wardPath) return null
  const W = wardPath.slice(0, wardPath.indexOf('/rosters?'))
  const summary = (admin[wardPath]?.body as Json | undefined)?.items?.find((i: Json) => i.status === 'DRAFT')
  if (!summary) return null
  const R = `/rosters/${summary.rosterId}`
  const draft = admin[R]?.body as Json | undefined
  const staffBody = admin[`${W}/staff`]?.body as Json | undefined
  const shiftBody = admin[`${W}/shift-types`]?.body as Json | undefined
  if (!draft || !staffBody || !shiftBody) return null

  const read = (path: string) => clone(admin[path]?.body as Json)
  const prevSummary = (admin[`${W}/rosters?month=${prevMonth}`]?.body as Json | undefined)?.items?.[0]
  const prevPublished = admin[`${W}/published-rosters?month=${prevMonth}`]?.body as Json | undefined
  const prevRests = (prevSummary ? (admin[`/rosters/${prevSummary.rosterId}/rest-days`]?.body as Json | undefined)?.items : null) ?? []
  const myNurseId: string | null = (nurse[`${W}/my-profile`]?.body as Json | undefined)?.nurseId ?? null
  const shiftTypes: Json[] = shiftBody.items.filter((s: Json) => s.active)

  // ---- state ----
  const policyRev = { value: Number((admin[`${W}/consecutive-work-policy`]?.body as Json | undefined)?.policyRevision ?? 1) }
  const policyTag = () => `"policy-${policyRev.value}"`
  let revision = Number(draft.revision)
  let slots: DemoSlot[] = clone(draft.slots)
  let restDays: RestDay[] = clone(((admin[`${R}/rest-days`]?.body as Json | undefined)?.items ?? []) as RestDay[])
  let published: { at: string; revision: number; slots: DemoSlot[]; restDays: RestDay[]; absences?: Absence[] } | null = null
  // Every publication of the month, oldest first; the last one is in force. An open draft is edited while the
  // published copy stays what nurses see (a revision draft after the first publication), like the server's A17.
  const versions: { at: string; revision: number; slots: DemoSlot[]; restDays: RestDay[]; absences?: Absence[] }[] = []
  let draftOpen = true
  let job: Json | null = null
  let jobPolls = 0
  let maxConsecutive = Number((admin[`${W}/consecutive-work-policy`]?.body as Json | undefined)?.maxConsecutiveWorkDays ?? 5)
  let nightPolicy: Json = read(`${W}/night-policy`) ?? { sofNightThreshold: 6, sofDays: 1, dedicatedHeadcount: 2, dedicatedRotationMonths: 3, dedicatedMinNights: 15, policyRevision: policyRev.value }
  const terms: Term[] = clone(((admin[`${W}/night-dedicated-terms?includeCancelled=false`]?.body as Json | undefined)?.items ?? []) as Term[])
  const allowances: Allowance[] = clone(((admin[`${W}/support-allowances`]?.body as Json | undefined)?.items ?? []) as Allowance[])
  let template: Json = read(`${W}/demand-template`) ?? { revision: 0, rows: [] }
  let plan: Plan = (read(`${R}/demand-plan`) as Plan | undefined) ?? { rows: [], overrides: [] }
  if (!plan.rows.length && slots.length) plan = planFromSlots(slots)
  let offPolicy: Json = read(`${W}/off-requests/policy`) ?? { monthlyLimit: 4, deadlineDay: 15, policyRevision: policyRev.value }
  const absences: Absence[] = clone(((admin[`${R}/absences`]?.body as Json | undefined)?.items ?? []) as Absence[])
  const offLists = new Map<string, Json>()
  for (const [path, entry] of Object.entries(admin)) {
    const m = path.match(/\/off-requests\?month=(\d{4}-\d{2})$/)
    if (m && path.startsWith(W) && entry.status === 200) offLists.set(m[1]!, clone(entry.body as Json))
  }
  const patterns = new Map<string, Pattern>()
  for (const [path, entry] of Object.entries(admin)) {
    const m = path.match(/\/staff\/([^/]+)\/work-pattern$/)
    if (m) patterns.set(m[1]!, (entry.body as Json).workPattern)
  }

  const staff: Json[] = staffBody.items
  const teamMembers = new Map<string | null, Json[]>()
  for (const n of staff) { const t = n.team?.teamId ?? null; teamMembers.set(t, [...(teamMembers.get(t) ?? []), n]) }
  for (const list of teamMembers.values()) list.sort((a, b) => (a.teamOrder ?? 0) - (b.teamOrder ?? 0))
  const nurses = () => new Map<string, DemoNurse>(staff.filter(n => n.active).map(n => [n.nurseId, {
    nurseId: n.nurseId, displayName: n.displayName, teamId: n.team?.teamId ?? null,
    teamIndex: (teamMembers.get(n.team?.teamId ?? null) ?? []).indexOf(n), senior: !!n.seniorEligible, pattern: patterns.get(n.nurseId) ?? 'GENERAL',
  }]))
  const nameOf = (id: string) => staff.find(n => n.nurseId === id)?.displayName ?? '간호사'

  const carry: Carry = new Map()
  for (const s of (prevPublished?.slots ?? []) as DemoSlot[]) {
    if (!s.assignment) continue
    let days = carry.get(s.assignment.nurseId)
    if (!days) carry.set(s.assignment.nurseId, days = new Map())
    days.set(s.date, s.shiftKind)
  }
  const dates = monthDates(nextMonth)
  const offs = () => (offLists.get(nextMonth)?.items ?? []) as OffRequest[]
  const coversMonth = (t: Term) => t.status !== 'CANCELLED' && t.startMonth <= nextMonth && nextMonth <= t.endMonth
  const dedicated = () => new Set(terms.filter(coversMonth).map(t => t.nurseId))
  // Rest days the demo's auto-assign recorded: they do not block a manual move (it clears them), see RuleContext.openDays.
  const restKey = (r: { nurseId: string; date: string }) => `${r.nurseId}|${r.date}`
  // The recording's OF days came from the demo seed's rotation, so they count as the demo's own too.
  let autoRests = new Set<string>(restDays.map(restKey))
  const ctx = (): RuleContext => ({
    nurses: nurses(), maxConsecutive, restDays: [...prevRests, ...restDays.filter(r => !autoRests.has(restKey(r)))], allowances, carry, openDays: new Set(dates), absences,
    confirmedOff: new Set(offs().filter(o => o.status === 'CONFIRMED').map(o => `${o.nurseId}|${o.date}`)),
    covered: [`${prevMonth}-01`, dates.at(-1)!],
  })
  const etag = () => `"roster-${summary.rosterId}-r${revision}"`
  const bump = () => { revision++ }

  // ---- derived views ----
  const staffingOf = (list: DemoSlot[]) => {
    const required = list.length, assigned = list.filter(s => s.assignment).length
    return { required, assigned, unfilled: required - assigned, hardRuleViolations: currentViolations(ctx(), list).length, seniorUnfilled: list.filter(s => s.seniorRequired && !s.assignment).length }
  }
  const staffing = () => staffingOf(slots)
  const rosterSummary = (): Json => ({
    rosterId: summary.rosterId, wardId: summary.wardId, month: nextMonth, status: draftOpen ? 'DRAFT' : 'PUBLISHED', revision, timeZone: summary.timeZone,
    staffing: staffing(), publishedAt: draftOpen ? null : published?.at ?? null, needsRevalidation: false,
  })
  const publishedSummary = (): Json | null => published && ({ ...rosterSummary(), status: 'PUBLISHED', revision: published.revision, publishedAt: published.at, staffing: staffingOf(published.slots) })
  const rosterBody = (): Json => ({ ...rosterSummary(), slots: clone(slots) })
  const unfilledItem = (s: DemoSlot, senior: boolean) => ({ slotId: s.slotId, date: s.date, shiftTypeId: s.shiftTypeId, shiftCode: s.shiftCode, teamId: s.teamId ?? null,
    reason: senior ? 'SENIOR_UNFILLED' : 'UNFILLED_SLOT', message: senior ? '선임 자격자가 배치되지 않은 선임 필수 칸입니다.' : '배치된 간호사가 없는 근무 칸입니다.' })
  const minutesOf = (code: string) => Number(shiftTypes.find(t => t.code === code)?.targetCreditMinutes ?? 480)
  const hourTarget = () => (admin[`${R}/hour-diagnostics`]?.body as Json | undefined)?.target ?? { generalTargetMinutes: 10080 }
  const hours = () => {
    const target = Number(hourTarget().generalTargetMinutes ?? 10080)
    const sofCredit = 480
    const ded = dedicated()
    return [...nurses().values()].map(n => {
      const mine = slots.filter(s => s.assignment?.nurseId === n.nurseId)
      const actual = mine.reduce((sum, s) => sum + minutesOf(s.shiftCode), 0)
      const sof = restDays.filter(r => r.nurseId === n.nurseId && r.kind === 'SOF').length
      const own = absences.filter(a => a.nurseId === n.nurseId)
      const leaveDays = own.filter(a => a.kind === 'APPROVED_LEAVE').reduce((sum, a) => sum + Math.max(1, Math.round((Date.parse(a.endsAt) - Date.parse(a.startsAt)) / 86_400_000)), 0)
      const halfDays = own.filter(a => a.kind === 'APPROVED_HALF_DAY').length
      const absenceCredit = sof * sofCredit + leaveDays * 480 + halfDays * 240
      const credit = actual + absenceCredit
      const t = ded.has(n.nurseId) ? Number(nightPolicyTarget() ?? target) : target
      const shortfall = Math.max(0, t - credit), overtime = Math.max(0, credit - t)
      return { nurseId: n.nurseId, displayName: n.displayName, workPattern: n.pattern, rosterable: true, shiftCount: mine.length, actualMinutes: actual, shiftCreditMinutes: actual,
        leaveDays, halfDays, sofDays: sof, absenceCreditMinutes: absenceCredit, creditMinutes: credit, targetMinutes: t, remainingMinutes: credit - t,
        shortfallMinutes: shortfall, overtimeMinutes: overtime, status: shortfall > 0 ? 'SHORTFALL' : overtime > 0 ? 'OVER' : 'MET', carriedInShifts: 0, carriedOutShifts: 0 }
    })
  }
  const nightPolicyTarget = () => (read(`${W}/target-hour-policy`) as Json | undefined)?.nightDedicatedTargetMinutes ?? null
  const confirmationCheck = () => {
    const blocking = currentViolations(ctx(), slots).flatMap(v => v.violations)
    const general = slots.filter(s => !s.assignment && !s.seniorRequired).map(s => unfilledItem(s, false))
    const senior = slots.filter(s => !s.assignment && s.seniorRequired).map(s => unfilledItem(s, true))
    const short = hours().filter(h => h.shortfallMinutes > 0).map(h => ({ nurseId: h.nurseId, displayName: h.displayName, targetMinutes: h.targetMinutes, creditMinutes: h.creditMinutes,
      shortfallMinutes: h.shortfallMinutes, message: `목표보다 ${Math.round(h.shortfallMinutes / 60)}시간 부족합니다.` }))
    return { rosterId: summary.rosterId, status: draftOpen ? 'DRAFT' : 'PUBLISHED', revision, confirmable: blocking.length === 0 && draftOpen, blockingViolations: blocking,
      generalUnfilled: { count: general.length, items: general }, seniorUnfilled: { count: senior.length, items: senior },
      hourShortfalls: { count: short.length, totalShortfallMinutes: short.reduce((n, h) => n + h.shortfallMinutes, 0), items: short } }
  }
  const changes = () => ({
    rosterId: summary.rosterId, revision, baseRevision: null, changedDates: [], affectedNurses: [], changes: [],
    affectedAssignments: currentViolations(ctx(), slots).map(({ slot, violations }) => ({ slotId: slot.slotId, date: slot.date, shiftCode: slot.shiftCode, nurseId: slot.assignment!.nurseId, displayName: slot.assignment!.displayName, violations })),
  })
  const nightDiagnostics = () => {
    const ded = dedicated()
    const items = [...nurses().values()].map(n => {
      const nightsCount = slots.filter(s => s.assignment?.nurseId === n.nurseId && s.shiftKind === 'NIGHT').length
      const sof = restDays.filter(r => r.nurseId === n.nurseId && r.kind === 'SOF').length
      const term = terms.find(t => t.nurseId === n.nurseId && coversMonth(t))
      const isDed = !!term || n.pattern === 'NIGHT_ONLY'
      const required = !isDed && nightPolicy.sofDays > 0 && nightsCount >= nightPolicy.sofNightThreshold ? nightPolicy.sofDays : 0
      const sofStatus = isDed ? 'DEDICATED_EXEMPT' : sof < required ? 'MISSING' : required === 0 && sof === 0 ? 'NOT_REQUIRED' : sof === required ? 'MET' : 'EXCESS'
      const issues = [...(term && n.pattern !== 'NIGHT_ONLY' ? ['WORK_PATTERN_NOT_NIGHT_ONLY'] : []), ...(!term && n.pattern === 'NIGHT_ONLY' ? ['NO_DEDICATED_TERM'] : [])]
      return { nurseId: n.nurseId, displayName: n.displayName, workPattern: n.pattern, rosterable: true, nightCount: nightsCount, sofDays: sof, dedicated: isDed, dedicatedTermId: term?.termId ?? null,
        dedicatedRunMonths: term ? 1 : 0, sofRequiredDays: required, sofStatus, dedicatedNightStatus: isDed ? (nightsCount >= nightPolicy.dedicatedMinNights ? 'MET' : 'BELOW_MINIMUM') : null,
        nightShortfall: isDed ? Math.max(0, nightPolicy.dedicatedMinNights - nightsCount) : 0, issues }
    })
    const serving = [...ded].filter(id => nurses().has(id))
    const required = Number(nightPolicy.dedicatedHeadcount)
    return { rosterId: summary.rosterId, month: nextMonth, status: draftOpen ? 'DRAFT' : 'PUBLISHED', revision, policyRevision: policyRev.value, policy: { ...nightPolicy, policyRevision: policyRev.value }, nightAttribution: 'SHIFT_DATE',
      dedicatedHeadcount: { required, assigned: serving.length, status: serving.length < required ? 'SHORTAGE' : serving.length > required ? 'EXCESS' : 'MET', nurseIds: serving }, items }
  }
  const precheck = () => {
    const body = read(`${R}/generation-precheck`) ?? { items: [], seniorCoverage: [], maxShiftsPerNurse: 26, ready: true }
    const pending = offs().filter(o => o.status === 'SUBMITTED').length
    const ded = dedicated().size
    body.revision = revision
    body.items = (body.items as Json[]).map(item => {
      if (item.key === 'WORK_RULES') return { ...item, status: 'COMPLETE', message: `최대 연속 근무 ${maxConsecutive}일` }
      if (item.key === 'PENDING_OFF_REQUESTS') return { ...item, status: pending ? 'WARNING' : 'COMPLETE', message: pending ? `확정하지 않은 희망 오프 ${pending}건은 선호로만 반영됩니다.` : '확정하지 않은 희망 오프가 없습니다.' }
      if (item.key === 'NIGHT_DEDICATED') return { ...item, status: ded >= nightPolicy.dedicatedHeadcount ? 'COMPLETE' : 'WARNING',
        message: ded >= nightPolicy.dedicatedHeadcount ? `${nextMonth} Night 전담 ${ded}명(정책 ${nightPolicy.dedicatedHeadcount}명)` : `${nextMonth} Night 전담 기간이 기록된 간호사가 ${ded}명입니다(정책 ${nightPolicy.dedicatedHeadcount}명).` }
      if (item.key === 'REQUIREMENTS') return { ...item, status: 'COMPLETE', message: `필요 인원 ${slots.length}칸` }
      return item
    })
    return body
  }
  const restDayBody = () => ({ items: clone(restDays).sort((a, b) => a.date.localeCompare(b.date)) })
  const hourBody = () => ({ ...(read(`${R}/hour-diagnostics`) ?? {}), rosterId: summary.rosterId, month: nextMonth, status: draftOpen ? 'DRAFT' : 'PUBLISHED', revision, policyRevision: policyRev.value, items: hours() })

  // ---- published views ----
  // Published views carry the stated rest days (OF, SOF); a nurse-day with neither a shift nor one of these is unassigned.
  // Ward table rows like the server: by team order (no team last), then the admin's order in the team, then name.
  const members = (shown: Set<string>) => staff.filter(n => n.active || shown.has(n.nurseId as string))
    .sort((a, b) => (a.team ? 0 : 1) - (b.team ? 0 : 1) || (a.team?.sortOrder ?? 0) - (b.team?.sortOrder ?? 0)
      || (a.teamOrder == null ? 1 : 0) - (b.teamOrder == null ? 1 : 0) || (a.teamOrder ?? 0) - (b.teamOrder ?? 0) || String(a.displayName).localeCompare(String(b.displayName), 'ko'))
    .map(n => ({ nurseId: n.nurseId, displayName: n.displayName, teamId: n.team?.teamId ?? null, teamName: n.team?.name ?? null }))
  // Approved leave as the published copy had it, by ward-local date; a VY wins over a half-day on the same date.
  const publishedLeave = (): { nurseId: string; date: string; kind: string }[] => {
    const days = new Map<string, { nurseId: string; date: string; kind: string }>()
    for (const a of published?.absences ?? []) for (const date of dates) {
      const start = Date.parse(`${date}T00:00:00+09:00`)
      if (Date.parse(a.startsAt) < start + 86_400_000 && Date.parse(a.endsAt) > start) {
        const key = `${a.nurseId}:${date}`
        if (days.get(key)?.kind !== 'APPROVED_LEAVE') days.set(key, { nurseId: a.nurseId, date, kind: a.kind })
      }
    }
    return [...days.values()].sort((a, b) => a.date.localeCompare(b.date))
  }
  // Other nurses' absences stay private: a nurse's ward view carries only their own leave.
  const publishedBody = (asAdmin: boolean) => published && ({ wardId: summary.wardId, month: nextMonth, revision: published.revision, timeZone: summary.timeZone, staffing: staffingOf(published.slots), slots: clone(published.slots),
    restDays: published.restDays.map(r => ({ nurseId: r.nurseId, displayName: nameOf(r.nurseId), date: r.date, kind: r.kind })).sort((a, b) => a.date.localeCompare(b.date)),
    leaveDays: publishedLeave().filter(l => asAdmin || l.nurseId === myNurseId).map(l => ({ ...l, displayName: nameOf(l.nurseId) })),
    members: members(new Set([...published.slots.flatMap(s => s.assignment ? [s.assignment.nurseId] : []), ...published.restDays.map(r => r.nurseId)])) })
  const mine = () => published && ({ wardId: summary.wardId, month: nextMonth, revision: published.revision, timeZone: summary.timeZone,
    assignments: published.slots.filter(s => s.assignment?.nurseId === myNurseId).map(s => ({ date: s.date, shiftType: s.shiftCode, startsAt: s.startAt, endsAt: s.endAt })),
    restDays: published.restDays.filter(r => r.nurseId === myNurseId).map(r => ({ date: r.date, kind: r.kind })).sort((a, b) => a.date.localeCompare(b.date)),
    leaveDays: publishedLeave().filter(l => l.nurseId === myNurseId).map(l => ({ date: l.date, kind: l.kind })) })
  /** Ward-local (Asia/Seoul) dates an approved leave touches; a half day still leaves room for a shift. */
  const leaveOn = (nurseId: string, date: string) => absences.some(a => a.nurseId === nurseId && a.kind === 'APPROVED_LEAVE' &&
    Date.parse(a.startsAt) < Date.parse(`${date}T00:00:00+09:00`) + 86_400_000 && Date.parse(a.endsAt) > Date.parse(`${date}T00:00:00+09:00`))
  /** Like the server, automatic placement states an OF on every day a nurse has no shift, rest day or approved leave. */
  const fillOff = (list: DemoSlot[], rests: RestDay[]): RestDay[] => [...nurses().keys()].flatMap(nurseId => dates
    .filter(date => !list.some(s => s.date === date && s.assignment?.nurseId === nurseId) && !rests.some(r => r.nurseId === nurseId && r.date === date) && !leaveOn(nurseId, date))
    .map(date => ({ nurseId, date, kind: 'OF' as const, suggested: true })))

  // ---- writes ----
  const assign = (slotId: string, input: Json): Reply => {
    if (!draftOpen) return fail(409, 'NOT_DRAFT')
    const slot = slots.find(s => s.slotId === slotId)
    if (!slot) return fail(404, 'SLOT_NOT_FOUND')
    const nurseId = String(input?.nurseId ?? '')
    if (!nurses().has(nurseId)) return fail(404, 'NURSE_NOT_FOUND')
    // A grid move releases the nurse's own slot that day only if the new placement is allowed (one transaction).
    const from = input?.moveFromSlotId ? slots.find(s => s.slotId === input.moveFromSlotId) : undefined
    if (input?.moveFromSlotId && (!from || from.assignment?.nurseId !== nurseId || from.date !== slot.date || from === slot)) return fail(404, 'SLOT_NOT_FOUND')
    const held = from?.assignment ?? null
    if (from) { from.assignment = null; from.status = 'UNFILLED' }
    const violations = validate(ctx(), slot, nurseId, workMap(slots, slot.slotId))
    if (violations.length) {
      if (from) { from.assignment = held; from.status = 'FILLED' }
      return fail(422, 'RULE_VIOLATION', { ruleViolations: violations })
    }
    restDays = restDays.filter(r => !(r.nurseId === nurseId && r.date === slot.date && autoRests.has(restKey(r))))
    slot.assignment = { nurseId, displayName: nameOf(nurseId), locked: !!input?.locked }
    slot.status = 'FILLED'
    bump()
    return ok(rosterBody(), etag())
  }
  const startJob = (input: Json): Reply => {
    if (!draftOpen) return fail(409, 'NOT_DRAFT')
    const source = revision
    const result = generate({
      month: nextMonth, slots, ctx: ctx(), preserveLocked: input?.preserveLockedAssignments !== false,
      submittedOff: new Set(offs().filter(o => o.status === 'SUBMITTED').map(o => `${o.nurseId}|${o.date}`)),
      dedicated: dedicated(), sof: { threshold: Number(nightPolicy.sofNightThreshold), days: Number(nightPolicy.sofDays) },
    })
    slots = result.slots
    const kept = restDays.filter(r => !autoRests.has(restKey(r)))
    const placed = [...kept, ...result.restDays.filter(r => !kept.some(k => restKey(k) === restKey(r)))]
    restDays = [...placed, ...fillOff(slots, placed)]
    autoRests = new Set(restDays.filter(r => !kept.includes(r)).map(restKey))
    bump()
    const s = staffing()
    const unfilled = slots.filter(x => !x.assignment)
    job = { jobId: uuid(), rosterId: summary.rosterId, status: unfilled.length ? 'PARTIAL' : 'COMPLETED', sourceRosterRevision: source, createdAt: nowIso(), progressPercent: 100,
      resultRosterRevision: revision, staffing: s, finishedAt: nowIso(), sourcePolicyRevision: policyRev.value, engine: 'HEURISTIC_V3',
      diagnostics: unfilled.slice(0, 20).map(x => ({ code: x.seniorRequired ? 'SENIOR_UNFILLED' : 'UNFILLED_SLOT', severity: 'SOFT',
        message: x.seniorRequired ? '선임 필수 칸이 비어 있습니다.' : '현재 배치 순서와 필수 규칙으로 채우지 못한 칸입니다.', affectedDate: x.date })) }
    jobPolls = 0
    return { status: 202, body: { ...job, status: 'RUNNING', progressPercent: 10, staffing: undefined, diagnostics: undefined, finishedAt: undefined, resultRosterRevision: undefined } }
  }
  const confirm = (): Reply => {
    if (!draftOpen) return fail(409, 'NOT_DRAFT')
    if (currentViolations(ctx(), slots).length) return fail(422, 'RULE_VIOLATION', { ruleViolations: confirmationCheck().blockingViolations })
    published = { at: nowIso(), revision, slots: clone(slots), restDays: clone(restDays), absences: clone(absences) }
    versions.push(published)
    draftOpen = false
    return ok(rosterSummary(), etag())
  }
  // A revision draft: a copy of the published roster above every revision so far; nurses keep the published one.
  const openRevision = (): Reply => {
    if (draftOpen) return fail(409, 'DRAFT_EXISTS')
    draftOpen = true
    revision = Math.max(...versions.map(v => v.revision)) + 1
    job = null
    return ok(rosterBody(), etag())
  }
  // Back to the published roster: the draft's edits are dropped and nothing nurses see changes.
  const discard = (): Reply => {
    if (!draftOpen || !published) return fail(409, 'NOT_DRAFT')
    draftOpen = false
    slots = clone(published.slots)
    restDays = clone(published.restDays); autoRests = new Set(restDays.filter(r => r.suggested).map(restKey))
    revision = published.revision
    job = null
    return { status: 204, body: null }
  }
  const savePlan = (input: Json): Reply => {
    if (!draftOpen) return fail(409, 'NOT_DRAFT')
    const next = input?.plan as Plan | undefined
    if (!next || !Array.isArray(next.rows)) return fail(400, 'INVALID_REQUEST')
    const release = new Set<string>(input?.releaseSlotIds ?? [])
    const holidays = new Set<string>(dates.filter(d => { const w = new Date(`${d}T00:00:00Z`).getUTCDay(); return w === 0 || w === 6 }))
    const built: DemoSlot[] = []
    for (const date of dates) for (const row of next.rows) {
      const override = next.overrides.find(o => o.date === date && o.teamId === row.teamId && o.shiftTypeId === row.shiftTypeId)
      const want = override?.requiredCount ?? (holidays.has(date) ? row.offdayCount ?? row.requiredCount : row.requiredCount)
      const existing = slots.filter(s => s.date === date && (s.teamId ?? null) === row.teamId && s.shiftTypeId === row.shiftTypeId)
        .sort((a, b) => Number(!!b.assignment) - Number(!!a.assignment) || Number(!!b.seniorRequired) - Number(!!a.seniorRequired))
      const kept = existing.slice(0, want)
      const dropped = existing.slice(want).filter(s => s.assignment)
      if (dropped.some(s => !release.has(s.slotId) || s.assignment?.locked)) return fail(409, 'ASSIGNMENTS_EXIST')
      const type = shiftTypes.find(t => t.shiftTypeId === row.shiftTypeId)
      if (!type) continue
      for (let i = kept.length; i < want; i++) kept.push(newSlot(date, type, row.teamId, kept.every(s => !s.seniorRequired) && i === 0))
      built.push(...kept)
    }
    slots = built
    plan = clone(next)
    bump()
    return ok(clone(plan))
  }
  const newSlot = (date: string, type: Json, teamId: string | null, senior: boolean): DemoSlot => {
    const [h, m] = String(type.startTime).split(':').map(Number)
    const start = Date.UTC(+date.slice(0, 4), +date.slice(5, 7) - 1, +date.slice(8, 10), h! - 9, m!)
    const end = start + Number(type.durationMinutes ?? 480) * 60_000
    return { slotId: uuid(), date, shiftTypeId: type.shiftTypeId, shiftCode: type.code, shiftKind: type.kind as Kind, startAt: new Date(start).toISOString().replace('.000', ''),
      endAt: new Date(end).toISOString().replace('.000', ''), status: 'UNFILLED', assignment: null, teamId, seniorRequired: senior }
  }

  // A month's deadline and limit always follow the current off-request policy, also after it is saved.
  const offMeta = (month: string) => ({ deadline: `${monthAfter(month, -1)}-${String(offPolicy.deadlineDay).padStart(2, '0')}T15:00:00Z`, monthlyLimit: Number(offPolicy.monthlyLimit) })
  const offList = (role: Role, month: string): Json | null => {
    const list = offLists.get(month)
    if (!list) return null
    Object.assign(list, offMeta(month))
    const items = role === 'nurse' ? (list.items as OffRequest[]).filter(o => o.nurseId === myNurseId) : list.items
    return { ...list, items: clone(items) }
  }
  const submitOff = (role: Role, input: Json): Reply => {
    const date = String(input?.date ?? '')
    const month = date.slice(0, 7)
    const nurseId = role === 'nurse' ? myNurseId : String(input?.nurseId ?? '')
    if (!nurseId || !/^\d{4}-\d{2}-\d{2}$/.test(date)) return fail(400, 'INVALID_REQUEST')
    const note = typeof input?.note === 'string' && input.note.trim() ? input.note.trim() : null
    if (note && ([...note].length > 100 || [...note].some(c => c.codePointAt(0)! < 0x20 || (c.codePointAt(0)! >= 0x7f && c.codePointAt(0)! <= 0x9f)))) return fail(400, 'INVALID_REQUEST')
    let list = offLists.get(month)
    if (!list) offLists.set(month, list = { items: [] })
    Object.assign(list, offMeta(month))
    const items = list.items as OffRequest[]
    if (items.some(o => o.nurseId === nurseId && o.date === date && (o.status === 'SUBMITTED' || o.status === 'CONFIRMED'))) return fail(409, 'OFF_REQUEST_DUPLICATE')
    if (role === 'nurse' && items.filter(o => o.nurseId === nurseId && (o.status === 'SUBMITTED' || o.status === 'CONFIRMED')).length >= Number(offPolicy.monthlyLimit)) return fail(409, 'OFF_REQUEST_LIMIT_REACHED')
    const request: OffRequest = { requestId: uuid(), nurseId, date, status: 'SUBMITTED', source: role === 'nurse' ? 'NURSE' : 'ADMIN', submittedAt: nowIso(), decidedAt: null,
      afterDeadline: Date.now() > Date.parse(String(list.deadline)), note }
    items.push(request)
    return ok(clone(request))
  }
  const decideOff = (role: Role, requestId: string, action: string): Reply => {
    for (const list of offLists.values()) {
      const request = (list.items as OffRequest[]).find(o => o.requestId === requestId)
      if (!request) continue
      if (role === 'nurse' && (request.nurseId !== myNurseId || action !== 'withdraw')) return fail(403, 'WARD_ADMIN_REQUIRED')
      if (action === 'withdraw' && !(request.status === 'SUBMITTED' || (role === 'admin' && request.status === 'CONFIRMED'))) return fail(409, 'OFF_REQUEST_STATE_CONFLICT')
      const status = ({ confirm: 'CONFIRMED', reject: 'REJECTED', withdraw: 'WITHDRAWN' } as const)[action as 'confirm']
      if (!status) return fail(404, 'NOT_FOUND')
      if (action !== 'withdraw' && request.status !== 'SUBMITTED') return fail(409, 'OFF_REQUEST_STATE_CONFLICT')
      request.status = status
      request.decidedAt = nowIso()
      return ok(clone(request))
    }
    return fail(404, 'OFF_REQUEST_NOT_FOUND')
  }
  const termBody = (t: Term) => clone(t)
  const statusOf = (t: Term): Term['status'] => t.endMonth < t.startMonth ? 'CANCELLED' : t.endMonth < t.plannedEndMonth ? 'SHORTENED' : 'ACTIVE'

  return {
    handle(role, method, rawPath, body) {
      const [path, query = ''] = rawPath.split('?') as [string, string?]
      const q = new URLSearchParams(query)
      const input = (body ?? {}) as Json
      const isAdmin = role === 'admin'
      if (method === 'GET') {
        if (path === `${W}/rosters` && q.get('month') === nextMonth && isAdmin) return ok({ items: draftOpen ? [rosterSummary(), ...(published ? [publishedSummary()] : [])] : [publishedSummary()] })
        if (path === R && isAdmin) return ok(rosterBody(), etag())
        if (path === `${R}/confirmation-check` && isAdmin) return ok(confirmationCheck())
        if (path === `${R}/changes` && isAdmin) return ok(changes())
        if (path === `${R}/rest-days` && isAdmin) return ok(restDayBody(), etag())
        if (path === `${R}/hour-diagnostics` && isAdmin) return ok(hourBody())
        if (path === `${R}/night-diagnostics` && isAdmin) return ok(nightDiagnostics())
        if (path === `${R}/generation-precheck` && isAdmin) return ok(precheck())
        if (path === `${R}/demand-plan` && isAdmin) return ok(clone(plan))
        if (path === `${R}/absences` && isAdmin) return ok({ items: clone(absences) }, etag())
        if (job && path === `/generation-jobs/${job.jobId}`) {
          jobPolls++
          return ok(jobPolls < 2 ? { ...job, status: 'RUNNING', progressPercent: 60, staffing: undefined, diagnostics: undefined, finishedAt: undefined, resultRosterRevision: undefined } : job)
        }
        if (path === `${W}/off-requests` && q.get('month')) { const list = offList(role, q.get('month')!); if (list) return ok(list) }
        if (path === `${W}/off-requests/policy`) return ok({ ...clone(offPolicy), policyRevision: policyRev.value }, policyTag())
        if (path === `${W}/night-policy`) return ok({ ...clone(nightPolicy), policyRevision: policyRev.value }, policyTag())
        if (path === `${W}/night-dedicated-terms`) return ok({ items: terms.filter(t => q.get('includeCancelled') === 'true' || t.status !== 'CANCELLED').map(termBody) })
        if (path === `${W}/support-allowances`) return ok({ items: clone(allowances.filter(a => a.status === 'ACTIVE')) })
        if (path === `${W}/consecutive-work-policy`) return ok({ maxConsecutiveWorkDays: maxConsecutive, policyRevision: policyRev.value }, policyTag())
        if (path === `${W}/demand-template`) return ok(clone(template))
        const patternOf = pattern(path)
        if (patternOf) return ok({ workPattern: patterns.get(patternOf) ?? 'GENERAL' })
        if (published && q.get('month') === nextMonth) {
          if (path === `${W}/published-rosters`) return ok(publishedBody(isAdmin))
          if (path === `${W}/published-rosters/history`) return ok({ wardId: summary.wardId, month: nextMonth, items: [...versions].reverse().map(v => ({ revision: v.revision, publishedAt: v.at, current: v === published })) })
          if (path === `${W}/published-rosters/changes`) return ok({ wardId: summary.wardId, month: nextMonth, timeZone: summary.timeZone, revision: published.revision, previousRevision: null, changedDates: [], changes: [] })
          if (path === `${W}/published-rosters/mine` && myNurseId && role === 'nurse') return ok(mine())
          if (path === `${W}/published-rosters/mine/changes` && role === 'nurse') return ok({ wardId: summary.wardId, month: nextMonth, timeZone: summary.timeZone, revision: published.revision, previousRevision: null, changes: [] })
        }
        return null
      }

      // Writes. Nurses may only file and withdraw their own preferred days off.
      if (path === `${W}/off-requests` && method === 'POST') return submitOff(role, input)
      const decision = path.match(/^(.*)\/off-requests\/([^/]+)\/(confirm|reject|withdraw)$/)
      if (decision && decision[1] === W && method === 'POST') return decideOff(role, decision[2]!, decision[3]!)
      if (!isAdmin) return null

      if (path === `${W}/rosters` && method === 'POST' && input.month === nextMonth) return openRevision()
      if (path === R && method === 'DELETE') return discard()
      if (path === `${R}/generation-jobs` && method === 'POST') return startJob(input)
      if (job && path === `/generation-jobs/${job.jobId}/cancel` && method === 'POST') return fail(409, 'GENERATION_NOT_CANCELLABLE')
      if (path === `${R}/assignments/validate` && method === 'POST') {
        const slot = slots.find(s => s.slotId === input.slotId)
        if (!slot) return fail(404, 'SLOT_NOT_FOUND')
        const hardViolations = validate(ctx(), slot, String(input.nurseId), workMap(slots, slot.slotId))
        const softWarnings: Diagnostic[] = offs().some(o => o.nurseId === input.nurseId && o.date === slot.date && o.status === 'SUBMITTED')
          ? [{ code: 'OFF_REQUEST_SUBMITTED', severity: 'SOFT', message: '이 날짜에 희망 오프를 신청했어요(아직 확정 전).', affectedDate: slot.date }] : []
        return ok({ allowed: hardViolations.length === 0, hardViolations, softWarnings, rosterRevision: revision })
      }
      const slotPath = path.match(/^\/rosters\/[^/]+\/slots\/([^/]+)\/assignment$/)
      if (slotPath && path.startsWith(R)) {
        if (method === 'PUT') return assign(slotPath[1]!, input)
        if (method === 'DELETE') {
          if (!draftOpen) return fail(409, 'NOT_DRAFT')
          const slot = slots.find(s => s.slotId === slotPath[1])
          if (!slot) return fail(404, 'SLOT_NOT_FOUND')
          slot.assignment = null; slot.status = 'UNFILLED'; bump()
          return { status: 204, body: null, etag: etag() }
        }
      }
      if (path === `${R}/confirm` && method === 'POST') return confirm()
      const absencePath = path.match(/^\/rosters\/[^/]+\/absences(?:\/([^/]+))?$/)
      if (absencePath && path.startsWith(R)) {
        if (!draftOpen) return fail(409, 'NOT_DRAFT')
        const id = absencePath[1]
        if (method === 'DELETE' && id) {
          const at = absences.findIndex(a => a.absenceId === id)
          if (at < 0) return fail(404, 'NOT_FOUND')
          absences.splice(at, 1); bump()
          return { status: 204, body: null, etag: etag() }
        }
        if ((method === 'POST' && !id) || (method === 'PUT' && id)) {
          const value: Absence = { absenceId: id ?? uuid(), nurseId: String(input.nurseId), kind: input.kind === 'APPROVED_HALF_DAY' ? 'APPROVED_HALF_DAY' : 'APPROVED_LEAVE', startsAt: String(input.startsAt), endsAt: String(input.endsAt) }
          if (!(Date.parse(value.startsAt) < Date.parse(value.endsAt))) return fail(400, 'INVALID_REQUEST')
          const at = absences.findIndex(a => a.absenceId === value.absenceId)
          if (at >= 0) absences[at] = value; else absences.push(value)
          bump()
          return ok(clone(value), etag())
        }
      }
      if (path === `${R}/demand-plan` && method === 'PUT') return savePlan(input)
      if (path === `${R}/rest-days/fill-off` && method === 'POST') {
        if (!draftOpen) return fail(409, 'NOT_DRAFT')
        const added = fillOff(slots, restDays)
        if (added.length) { restDays = [...restDays, ...added]; autoRests = new Set([...autoRests, ...added.map(restKey)]); bump() }
        return ok(restDayBody(), etag())
      }
      if (path === `${R}/rest-days` && method === 'PUT') {
        // Like the server, an item saved unchanged keeps its suggested mark; anything else is the admin's own.
        const next = ((input.items ?? []) as RestDay[]).filter(r => r.date.startsWith(nextMonth)).map(r => ({ nurseId: r.nurseId, date: r.date, kind: r.kind, suggested: autoRests.has(restKey(r)) }))
        if (next.some(r => slots.some(s => s.date === r.date && s.assignment?.nurseId === r.nurseId))) return fail(409, 'REST_DAY_CONFLICT')
        restDays = next
        autoRests = new Set(restDays.filter(r => r.suggested).map(restKey))
        bump()
        return ok(restDayBody(), etag())
      }
      if (path === `${W}/demand-template` && method === 'PUT') { template = { revision: Number(template.revision) + 1, rows: clone(input.rows ?? []) }; return ok(clone(template)) }
      if (path === `${W}/night-policy` && method === 'PUT') { policyRev.value++; nightPolicy = { ...nightPolicy, ...input }; return ok({ ...clone(nightPolicy), policyRevision: policyRev.value }, policyTag()) }
      if (path === `${W}/consecutive-work-policy` && method === 'PUT') {
        const value = Number(input.maxConsecutiveWorkDays)
        if (!Number.isInteger(value) || value < 1 || value > 31) return fail(400, 'INVALID_REQUEST')
        maxConsecutive = value; policyRev.value++
        return ok({ maxConsecutiveWorkDays: maxConsecutive, policyRevision: policyRev.value }, policyTag())
      }
      if (path === `${W}/off-requests/policy` && method === 'PUT') { policyRev.value++; offPolicy = { ...offPolicy, ...input }; return ok({ ...clone(offPolicy), policyRevision: policyRev.value }, policyTag()) }
      if (path === `${W}/night-dedicated-terms` && method === 'POST') {
        const startMonth = String(input.startMonth)
        const end = input.endMonth ? String(input.endMonth) : monthAfter(startMonth, Number(nightPolicy.dedicatedRotationMonths) - 1)
        const same = terms.find(t => t.nurseId === input.nurseId && t.startMonth === startMonth && t.plannedEndMonth === end && t.status !== 'CANCELLED')
        if (same) return ok(termBody(same))
        if (terms.some(t => t.nurseId === input.nurseId && t.status !== 'CANCELLED' && t.startMonth <= end && startMonth <= t.endMonth)) return fail(409, 'NIGHT_DEDICATED_TERM_OVERLAP')
        const term: Term = { termId: uuid(), nurseId: String(input.nurseId), startMonth, plannedEndMonth: end, endMonth: end, status: 'ACTIVE', createdAt: nowIso(), endedAt: null }
        terms.push(term)
        return ok(termBody(term))
      }
      const endTerm = path.match(/^(.*)\/night-dedicated-terms\/([^/]+)\/end$/)
      if (endTerm && endTerm[1] === W && method === 'POST') {
        const term = terms.find(t => t.termId === endTerm[2])
        if (!term) return fail(404, 'NOT_FOUND')
        term.endMonth = String(input.lastMonth); term.status = statusOf(term); term.endedAt = nowIso()
        return ok(termBody(term))
      }
      if (path === `${W}/support-allowances` && method === 'POST') {
        const allowance: Allowance & { createdAt: string; revokedAt: string | null } = { allowanceId: uuid(), nurseId: String(input.nurseId), teamId: String(input.teamId), startDate: String(input.startDate),
          endDate: String(input.endDate), shiftTypeIds: input.shiftTypeIds ?? [], status: 'ACTIVE', createdAt: nowIso(), revokedAt: null }
        allowances.push(allowance)
        return ok(clone(allowance))
      }
      const revoke = path.match(/^(.*)\/support-allowances\/([^/]+)\/revoke$/)
      if (revoke && revoke[1] === W && method === 'POST') {
        const allowance = allowances.find(a => a.allowanceId === revoke[2])
        if (!allowance) return fail(404, 'NOT_FOUND')
        allowance.status = 'REVOKED'; (allowance as Json).revokedAt = nowIso()
        return ok(clone(allowance))
      }
      if (pattern(path) && method === 'PUT') {
        const id = pattern(path)!
        const value = input.workPattern as Pattern
        if (!['GENERAL', 'DAY_EVENING_ONLY', 'NIGHT_ONLY'].includes(value)) return fail(400, 'INVALID_REQUEST')
        patterns.set(id, value)
        return ok({ workPattern: value })
      }
      return null
    },
  }

  function pattern(path: string): string | null {
    const m = path.match(/^(.*)\/staff\/([^/]+)\/work-pattern$/)
    return m && m[1] === W ? m[2]! : null
  }
}

/** The recorded draft has no saved demand plan: describe its slots as one usual count per team and shift, with date exceptions. */
function planFromSlots(slots: DemoSlot[]): Plan {
  const groups = new Map<string, { teamId: string | null; shiftTypeId: string; byDate: Map<string, number> }>()
  for (const s of slots) {
    const key = `${s.teamId ?? ''}|${s.shiftTypeId}`
    let g = groups.get(key)
    if (!g) groups.set(key, g = { teamId: s.teamId ?? null, shiftTypeId: s.shiftTypeId, byDate: new Map() })
    g.byDate.set(s.date, (g.byDate.get(s.date) ?? 0) + 1)
  }
  const plan: Plan = { rows: [], overrides: [] }
  for (const g of groups.values()) {
    const counts = new Map<number, number>()
    for (const n of g.byDate.values()) counts.set(n, (counts.get(n) ?? 0) + 1)
    const usual = [...counts.entries()].sort((a, b) => b[1] - a[1])[0]![0]
    plan.rows.push({ teamId: g.teamId, shiftTypeId: g.shiftTypeId, requiredCount: usual, offdayCount: null })
    for (const [date, n] of g.byDate) if (n !== usual) plan.overrides.push({ date, teamId: g.teamId, shiftTypeId: g.shiftTypeId, requiredCount: n })
  }
  return plan
}

