import { ApiError, ClientErrorCode, readJson } from '../api/http'
import type { AuthorizedFetch } from '../api/nurseflowApi'
import type { components } from '../api/schema.gen'

type S = components['schemas']
export type Roster = S['Roster']
export type RosterSummary = S['RosterSummary']
export type Slot = S['StaffingSlot']
export type GenerationJob = S['GenerationJob']
export type Diagnostic = S['RuleDiagnostic']
export type Validation = S['AssignmentValidation']
export type Eligibility = S['RosterEligibility']
export type ReadinessItem = S['ReadinessItem']
export type WardSetupReadiness = S['WardSetupReadiness']
export type GenerationPrecheck = S['GenerationPrecheck']
export type SeniorCoverage = S['SeniorCoverage']
export type ConfirmationCheck = S['ConfirmationCheck']
export type ConfirmAcknowledgements = S['ConfirmAcknowledgements']
export type NightDiagnostics = S['RosterNightDiagnostics']
export type NurseNightDiagnosis = S['NurseNightDiagnosis']
export type Requirement = S['StaffingRequirement']
export type ShiftType = S['ShiftType']
export type HolidayDay = S['HolidayCalendarDay']
export type AffectedAssignment = S['AffectedAssignment']
export type RestDay = S['RosterRestDay']
export interface Tagged<T> { value: T; etag: string }

/** An API error that also keeps the server's safe rule diagnostics (422 RULE_VIOLATION, SETUP_INCOMPLETE). */
export class DraftApiError extends ApiError {
  readonly violations: Diagnostic[]
  readonly currentRevision: number | null
  constructor(status: number, code: string, violations: Diagnostic[] = [], currentRevision: number | null = null) {
    super(status, code)
    this.name = 'DraftApiError'
    this.violations = violations
    this.currentRevision = currentRevision
  }
}

export const TERMINAL_JOB = ['COMPLETED', 'PARTIAL', 'TIMED_OUT', 'CANCELLED', 'FAILED'] as const
export const isTerminal = (job: GenerationJob) => (TERMINAL_JOB as readonly string[]).includes(job.status)

const invalid = () => new ApiError(0, ClientErrorCode.INVALID_RESPONSE)
const object = (v: unknown): v is Record<string, unknown> => v !== null && typeof v === 'object'
const count = (v: unknown) => Number.isSafeInteger(v) && Number(v) >= 0
const text = (v: unknown, max = 500) => typeof v === 'string' && v.length <= max
const instant = (v: unknown) => typeof v === 'string' && /T.*(?:Z|[+-]\d{2}:\d{2})$/.test(v) && Number.isFinite(Date.parse(v))
const date = (v: unknown) => typeof v === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(v)
const month = (v: unknown) => typeof v === 'string' && /^\d{4}-(0[1-9]|1[0-2])$/.test(v)
function zone(v: unknown): boolean {
  if (typeof v !== 'string') return false
  if (v === 'Z' || /^(?:UTC|GMT|UT)?[+-](?:0?\d|1[0-8])(?::?[0-5]\d)?(?::?[0-5]\d)?$/.test(v)) return true
  try { new Intl.DateTimeFormat('en', { timeZone: v }); return true } catch { return false }
}
const diagnostic = (v: unknown): v is Diagnostic => object(v) && text(v.code, 64) && ['HARD', 'SOFT'].includes(String(v.severity)) && text(v.message) && (v.affectedDate == null || date(v.affectedDate))
const staffing = (v: unknown) => object(v) && ['required', 'assigned', 'unfilled', 'hardRuleViolations'].every(k => count(v[k])) && (v.seniorUnfilled == null || count(v.seniorUnfilled))
const summary = (v: unknown) => object(v) && text(v.rosterId, 64) && text(v.wardId, 64) && month(v.month) && ['DRAFT', 'PUBLISHED'].includes(String(v.status)) && count(v.revision) && zone(v.timeZone) && staffing(v.staffing)
const assignment = (v: unknown) => v == null || (object(v) && text(v.nurseId, 64) && text(v.displayName, 100) && typeof v.locked === 'boolean')
const restList = (v: unknown) => object(v) && Array.isArray(v.items) && v.items.every(d => object(d) && text(d.nurseId, 64) && date(d.date) && (d.kind === 'OF' || d.kind === 'SOF'))
const slot = (v: unknown) => object(v) && text(v.slotId, 64) && date(v.date) && text(v.shiftTypeId, 64) && text(v.shiftCode, 64) && ['DAY', 'EVENING', 'NIGHT', 'OTHER'].includes(String(v.shiftKind)) && instant(v.startAt) && instant(v.endAt) && ['FILLED', 'UNFILLED'].includes(String(v.status)) && assignment(v.assignment) && (v.status === 'FILLED') === (v.assignment != null)
const roster = (v: unknown) => summary(v) && object(v) && Array.isArray(v.slots) && v.slots.every(slot) && (v.diagnostics == null || (Array.isArray(v.diagnostics) && v.diagnostics.every(diagnostic)))
const job = (v: unknown) => object(v) && text(v.jobId, 64) && text(v.rosterId, 64) && ['QUEUED', 'RUNNING', ...TERMINAL_JOB].includes(String(v.status)) && count(v.sourceRosterRevision) && instant(v.createdAt) && (v.progressPercent == null || (count(v.progressPercent) && Number(v.progressPercent) <= 100)) && (v.staffing == null || staffing(v.staffing)) && (v.diagnostics == null || (Array.isArray(v.diagnostics) && v.diagnostics.every(diagnostic)))
const validation = (v: unknown) => object(v) && typeof v.allowed === 'boolean' && Array.isArray(v.hardViolations) && v.hardViolations.every(diagnostic) && Array.isArray(v.softWarnings) && v.softWarnings.every(diagnostic) && count(v.rosterRevision)
const eligibility = (v: unknown) => object(v) && Array.isArray(v.items) && v.items.every(i => object(i) && text(i.nurseId, 64) && text(i.displayName, 100) && typeof i.eligible === 'boolean' && typeof i.reason === 'string')
const uuidList = (v: unknown) => Array.isArray(v) && v.every(i => text(i, 64))
const readinessItem = (v: unknown) => object(v) && text(v.key, 64) && ['COMPLETE', 'DEFAULT', 'WARNING', 'MISSING'].includes(String(v.status)) && typeof v.blocking === 'boolean' && text(v.message) && uuidList(v.missing)
const readiness = (v: unknown) => object(v) && typeof v.ready === 'boolean' && count(v.completedCount) && count(v.totalCount) && Array.isArray(v.items) && v.items.every(readinessItem)
const coverage = (v: unknown) => object(v) && text(v.teamId, 64) && text(v.teamName, 100) && (v.shiftKind == null || ['DAY', 'EVENING', 'NIGHT'].includes(String(v.shiftKind))) &&
  ['requiredSeniorSlots', 'availableSeniors', 'seniorShiftCapacity', 'requiredSeniorDays'].every(k => count(v[k])) && typeof v.shortage === 'boolean' &&
  Array.isArray(v.reasons) && v.reasons.every(r => ['NO_SENIOR', 'MONTHLY_CAPACITY', 'SAME_DAY'].includes(String(r))) && (v.firstShortDate == null || date(v.firstShortDate))
const precheck = (v: unknown) => object(v) && text(v.rosterId, 64) && month(v.month) && count(v.revision) && typeof v.ready === 'boolean' && Array.isArray(v.items) && v.items.every(readinessItem) && count(v.maxShiftsPerNurse) && Array.isArray(v.seniorCoverage) && v.seniorCoverage.every(coverage)
const unfilledGroup = (v: unknown) => object(v) && count(v.count) && Array.isArray(v.items) && v.items.length === v.count &&
  v.items.every(i => object(i) && text(i.slotId, 64) && date(i.date) && text(i.shiftCode, 64) && (i.teamId == null || text(i.teamId, 64)) && text(i.message))
const hourGroup = (v: unknown) => object(v) && count(v.count) && count(v.totalShortfallMinutes) && Array.isArray(v.items) && v.items.length === v.count &&
  v.items.every(i => object(i) && text(i.nurseId, 64) && text(i.displayName, 100) && count(i.targetMinutes) && count(i.creditMinutes) && count(i.shortfallMinutes) && Number(i.shortfallMinutes) > 0 && text(i.message))
const affected = (v: unknown) => object(v) && text(v.slotId, 64) && date(v.date) && text(v.shiftCode, 64) && text(v.nurseId, 64) && Array.isArray(v.violations) && v.violations.every(diagnostic)
const changes = (v: unknown) => object(v) && text(v.rosterId, 64) && count(v.revision) && Array.isArray(v.affectedAssignments) && v.affectedAssignments.every(affected)
const confirmation = (v: unknown) => object(v) && text(v.rosterId, 64) && ['DRAFT', 'PUBLISHED'].includes(String(v.status)) && count(v.revision) && typeof v.confirmable === 'boolean' &&
  Array.isArray(v.blockingViolations) && v.blockingViolations.every(diagnostic) && unfilledGroup(v.generalUnfilled) && unfilledGroup(v.seniorUnfilled) && hourGroup(v.hourShortfalls)
const nightItem = (v: unknown) => object(v) && text(v.nurseId, 64) && text(v.displayName, 100) && typeof v.rosterable === 'boolean' && count(v.nightCount) && count(v.sofDays) && typeof v.dedicated === 'boolean' &&
  count(v.sofRequiredDays) && ['NOT_REQUIRED', 'MISSING', 'MET', 'EXCESS', 'DEDICATED_EXEMPT'].includes(String(v.sofStatus)) && (v.dedicatedNightStatus == null || ['BELOW_MINIMUM', 'MET'].includes(String(v.dedicatedNightStatus))) &&
  count(v.nightShortfall) && Array.isArray(v.issues) && v.issues.every(i => typeof i === 'string')
const night = (v: unknown) => object(v) && text(v.rosterId, 64) && count(v.revision) && object(v.policy) && object(v.dedicatedHeadcount) && count(v.dedicatedHeadcount.required) && count(v.dedicatedHeadcount.assigned) &&
  ['SHORTAGE', 'MET', 'EXCESS'].includes(String(v.dedicatedHeadcount.status)) && Array.isArray(v.items) && v.items.every(nightItem)

const shiftType = (v: unknown) => object(v) && text(v.shiftTypeId, 64) && text(v.code, 64) && ['DAY', 'EVENING', 'NIGHT', 'OTHER'].includes(String(v.kind)) && typeof v.active === 'boolean'
const holidayDay = (v: unknown) => object(v) && date(v.date) && ['PUBLIC_HOLIDAY', 'SUBSTITUTE_HOLIDAY', 'WARD_REST_DAY', 'WARD_WORKDAY'].includes(String(v.kind))
const holidays = (v: unknown, m: string) => object(v) && v.month === m && Array.isArray(v.days) && v.days.every(holidayDay) && Array.isArray(v.publicHolidays) && v.publicHolidays.every(holidayDay)

async function problem(response: Response): Promise<never> {
  let code = `HTTP_${response.status}`, violations: Diagnostic[] = [], current: number | null = null
  try {
    const body: unknown = await response.json()
    if (object(body)) {
      if (typeof body.code === 'string') code = body.code
      if (Array.isArray(body.ruleViolations)) violations = body.ruleViolations.filter(diagnostic)
      if (count(body.currentRevision)) current = Number(body.currentRevision)
    }
  } catch {
    // Non-JSON error body: keep the status-based code. The body itself is never surfaced.
  }
  throw new DraftApiError(response.status, code, violations, current)
}
async function checked<T>(response: Response, valid: (v: unknown) => boolean): Promise<T> {
  if (!response.ok) return problem(response)
  const value = await readJson<unknown>(response)
  if (!valid(value)) throw invalid()
  return value as T
}
function etagOf(response: Response): string {
  const etag = response.headers.get('ETag')
  if (!etag || !/^"[^"\r\n]+"$/.test(etag)) throw invalid()
  return etag
}
async function tagged<T>(response: Response, valid: (v: unknown) => boolean): Promise<Tagged<T>> {
  const value = await checked<T>(response, valid)
  return { value, etag: etagOf(response) }
}
const init = (method: string, body?: unknown, etag?: string, key?: string): RequestInit => ({
  method,
  headers: { ...(body === undefined ? {} : { 'Content-Type': 'application/json' }), ...(etag ? { 'If-Match': etag } : {}), ...(key ? { 'Idempotency-Key': key } : {}) },
  ...(body === undefined ? {} : { body: JSON.stringify(body) }),
})

/** Admin draft roster API (B10b-1). The server re-validates every hard rule; these checks only guard the response shape. */
export function createDraftApi(fetch: AuthorizedFetch, wardId: string) {
  const ward = `/wards/${encodeURIComponent(wardId)}`
  const roster$ = (id: string) => `/rosters/${encodeURIComponent(id)}`
  const job$ = (id: string) => `/generation-jobs/${encodeURIComponent(id)}`
  return {
    rosters: async (m: string) => (await checked<{ items: RosterSummary[] }>(await fetch(`${ward}/rosters?${new URLSearchParams({ month: m })}`), v => object(v) && Array.isArray(v.items) && v.items.every(summary))).items,
    roster: async (id: string) => tagged<Roster>(await fetch(roster$(id)), roster),
    createRoster: async (m: string, key: string) => tagged<Roster>(await fetch(`${ward}/rosters`, init('POST', { month: m }, undefined, key)), roster),
    teams: async () => (await checked<{ items: S['Team'][] }>(await fetch(`${ward}/teams`), v => object(v) && Array.isArray(v.items) && v.items.every(t => object(t) && text(t.teamId, 64) && text(t.name, 50)))).items,
    eligibility: async () => checked<Eligibility>(await fetch(`${ward}/roster-eligibility`), eligibility),
    startGeneration: async (id: string, preserveLockedAssignments: boolean, etag: string, key: string) =>
      checked<GenerationJob>(await fetch(`${roster$(id)}/generation-jobs`, init('POST', { preserveLockedAssignments }, etag, key)), job),
    job: async (jobId: string) => checked<GenerationJob>(await fetch(job$(jobId)), job),
    cancel: async (jobId: string, key: string) => checked<GenerationJob>(await fetch(`${job$(jobId)}/cancel`, init('POST', undefined, undefined, key)), job),
    validate: async (id: string, slotId: string, nurseId: string, etag: string) =>
      checked<Validation>(await fetch(`${roster$(id)}/assignments/validate`, init('POST', { slotId, nurseId }, etag)), validation),
    /** With moveFromSlotId (the same nurse's slot that day), the server releases it and places in one transaction. */
    assign: async (id: string, slotId: string, nurseId: string, locked: boolean, etag: string, key: string, moveFromSlotId?: string) =>
      tagged<Roster>(await fetch(`${roster$(id)}/slots/${encodeURIComponent(slotId)}/assignment`, init('PUT', { nurseId, locked, ...(moveFromSlotId ? { moveFromSlotId } : {}) }, etag, key)), roster),
    /** Each nurse's team from the ward's staff list, to pick an empty slot of the nurse's own team first. */
    staffTeams: async () => Object.fromEntries((await checked<{ items: S['StaffMember'][] }>(await fetch(`${ward}/staff?includeInactive=true`), v => object(v) && Array.isArray(v.items) && v.items.every(i => object(i) && text(i.nurseId, 64))))
      .items.map(i => [i.nurseId, i.team?.teamId ?? null])) as Record<string, string | null>,
    /** Active and inactive shift types; the requirement template uses the active D/E/N ones. */
    shiftTypes: async () => (await checked<{ items: ShiftType[] }>(await fetch(`${ward}/shift-types`), v => object(v) && Array.isArray(v.items) && v.items.every(shiftType))).items,
    /** The month's ward and public holidays, to tell weekday from weekend/holiday demand. */
    holidays: async (m: string) => checked<{ month: string; days: HolidayDay[]; publicHolidays: HolidayDay[] }>(await fetch(`${ward}/holiday-calendar?${new URLSearchParams({ month: m })}`), v => holidays(v, m)),
    /** Replaces the whole month's demand. The server refuses it once any slot is assigned. */
    requirements: async (id: string, items: Requirement[], etag: string) => checked<RosterSummary>(await fetch(`${roster$(id)}/requirements`, init('PUT', { items }, etag)), summary),
    /** A18 ward readiness, used before a draft exists. */
    readiness: async () => checked<WardSetupReadiness>(await fetch(`${ward}/setup-readiness`), readiness),
    precheck: async (id: string) => checked<GenerationPrecheck>(await fetch(`${roster$(id)}/generation-precheck`), precheck),
    confirmationCheck: async (id: string) => checked<ConfirmationCheck>(await fetch(`${roster$(id)}/confirmation-check`), confirmation),
    /** The draft's assignments that break a hard rule now, each with its own slot (A17). */
    changes: async (id: string) => checked<{ rosterId: string; revision: number; affectedAssignments: AffectedAssignment[] }>(await fetch(`${roster$(id)}/changes`), changes),
    nightDiagnostics: async (id: string) => checked<NightDiagnostics>(await fetch(`${roster$(id)}/night-diagnostics`), night),
    /** A16. Publishes atomically; the server re-validates hard rules and compares every acknowledgement with its own recount. */
    confirm: async (id: string, acknowledgements: ConfirmAcknowledgements, etag: string, key: string) =>
      tagged<RosterSummary>(await fetch(`${roster$(id)}/confirm`, init('POST', { acknowledgements }, etag, key)), summary),
    /** Discards a draft. For a revision draft the published roster stays in force, untouched. */
    discard: async (id: string, etag: string) => {
      const response = await fetch(roster$(id), init('DELETE', undefined, etag))
      if (!response.ok) return problem(response)
    },
    /** The draft's explicit rest days (OF, SOF): OFF is stated like a shift, a cell with neither is unassigned. */
    restDays: async (id: string) => tagged<{ items: RestDay[] }>(await fetch(`${roster$(id)}/rest-days`), restList),
    /** Replaces every rest day of the draft; the server refuses one on a day the nurse works. */
    fillOff: async (id: string, etag: string) =>
      tagged<{ items: RestDay[] }>(await fetch(`${roster$(id)}/rest-days/fill-off`, init('POST', {}, etag)), restList),
    saveRestDays: async (id: string, items: RestDay[], etag: string) =>
      tagged<{ items: RestDay[] }>(await fetch(`${roster$(id)}/rest-days`, init('PUT', { items: items.map(({ nurseId, date, kind }) => ({ nurseId, date, kind })) }, etag)), restList),
    unassign: async (id: string, slotId: string, etag: string) => {
      const response = await fetch(`${roster$(id)}/slots/${encodeURIComponent(slotId)}/assignment`, init('DELETE', undefined, etag))
      if (!response.ok) return problem(response)
      return etagOf(response)
    },
  }
}
export type DraftApi = ReturnType<typeof createDraftApi>
