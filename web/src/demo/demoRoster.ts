/**
 * Demo mode only (who: someone shown NurseFlow without a server; why: try 칸 직접 배치, settings changes and
 * 다시 자동배치 on fictional data). A light copy of the server's core hard rules and a small rotation-based
 * auto-assign. The real server stays the authority: this never runs for a signed-in ward, and nothing here is saved.
 *
 * Rules mirrored from backend RosterRuleValidator / ConsecutiveWorkRule / CrossTeamSupportRule / ConfirmedOffRequestRule:
 * one shift a day, no Day after a Night or an Evening, the consecutive-work limit between recorded OF/SOF days,
 * no shift on a recorded rest day or a confirmed preferred day off, the nurse's work pattern, senior-only slots and
 * cross-team support allowances.
 */
export type Kind = 'DAY' | 'EVENING' | 'NIGHT' | 'OTHER'
export type Pattern = 'GENERAL' | 'DAY_EVENING_ONLY' | 'NIGHT_ONLY'
export interface Diagnostic { code: string; severity: 'HARD' | 'SOFT'; message: string; affectedDate?: string | null }
export interface DemoNurse { nurseId: string; displayName: string; teamId: string | null; teamIndex: number; senior: boolean; pattern: Pattern }
export interface DemoSlot {
  slotId: string; date: string; shiftTypeId: string; shiftCode: string; shiftKind: Kind; startAt: string; endAt: string
  status: 'FILLED' | 'UNFILLED'; assignment: { nurseId: string; displayName: string; locked: boolean } | null
  teamId?: string | null; seniorRequired?: boolean
}
export interface Allowance { allowanceId: string; nurseId: string; teamId: string; startDate: string; endDate: string; shiftTypeIds: string[]; status: 'ACTIVE' | 'REVOKED' }
export interface RestDay { nurseId: string; date: string; kind: 'OF' | 'SOF'; suggested?: boolean }

/** Work recorded outside the draft month (the published month before it), as nurse → date → kind. */
export type Carry = Map<string, Map<string, Kind>>

export interface RuleContext {
  nurses: Map<string, DemoNurse>
  maxConsecutive: number
  /** Recorded OF/SOF days of the draft and the published month before it. */
  restDays: RestDay[]
  /** `${nurseId}|${date}` of confirmed preferred days off. */
  confirmedOff: Set<string>
  allowances: Allowance[]
  carry: Carry
  /** First and last date the consecutive-work rule looks at (the published month before through the draft month). */
  covered: [string, string]
  /**
   * Demo simplification: dates of the draft month where a day the nurse does not work ends a run, as in the server's
   * automatic placement. The demo uses it for manual placement too, so a cell can be moved without first editing OF days.
   */
  openDays?: Set<string>
  /** Approved leave and half-days entered by the admin. */
  absences?: Absence[]
}
export interface Absence { absenceId: string; nurseId: string; kind: 'APPROVED_LEAVE' | 'APPROVED_HALF_DAY'; startsAt: string; endsAt: string }

const DAY = 86_400_000
export const dayNumber = (date: string) => Math.round(Date.UTC(+date.slice(0, 4), +date.slice(5, 7) - 1, +date.slice(8, 10)) / DAY)
export const addDays = (date: string, n: number) => new Date((dayNumber(date) + n) * DAY).toISOString().slice(0, 10)
export function monthDates(month: string): string[] {
  const days = new Date(Date.UTC(+month.slice(0, 4), +month.slice(5, 7), 0)).getUTCDate()
  return Array.from({ length: days }, (_, i) => `${month}-${String(i + 1).padStart(2, '0')}`)
}

const hard = (code: string, message: string, date: string): Diagnostic => ({ code, severity: 'HARD', message, affectedDate: date })

/** nurse → date → kind for the draft's assignments, without [skipSlotId]. */
export function workMap(slots: DemoSlot[], skipSlotId?: string): Map<string, Map<string, Kind>> {
  const map = new Map<string, Map<string, Kind>>()
  for (const s of slots) {
    if (!s.assignment || s.slotId === skipSlotId) continue
    let days = map.get(s.assignment.nurseId)
    if (!days) map.set(s.assignment.nurseId, days = new Map())
    days.set(s.date, s.shiftKind)
  }
  return map
}

/**
 * The hard rules for placing [nurseId] on [slot]. [work] holds the draft's other assignments. With [openDays] the
 * consecutive-work count stops at any open day the nurse does not work (as the server's automatic placement does);
 * without it only recorded OF/SOF days end a block (as for a manual placement).
 */
export function validate(ctx: RuleContext, slot: DemoSlot, nurseId: string, work: Map<string, Map<string, Kind>>, open?: Set<string>): Diagnostic[] {
  const openDays = open ?? ctx.openDays
  const nurse = ctx.nurses.get(nurseId)
  const date = slot.date
  const out: Diagnostic[] = []
  if (!nurse) return [hard('NURSE_NOT_FOUND', '편성 대상 간호사가 아닙니다.', date)]
  if (slot.teamId && slot.teamId !== nurse.teamId) {
    const allowed = ctx.allowances.some(a => a.status === 'ACTIVE' && a.nurseId === nurseId && a.teamId === slot.teamId && a.startDate <= date && date <= a.endDate &&
      (a.shiftTypeIds.length === 0 || a.shiftTypeIds.includes(slot.shiftTypeId)))
    if (!allowed) out.push(hard('CROSS_TEAM_NOT_ALLOWED', '관리자가 허용한 팀 간 지원 범위 밖의 배치입니다.', date))
  }
  if (slot.seniorRequired && !nurse.senior) out.push(hard('SENIOR_REQUIRED', '선임 자격이 필요한 근무 칸입니다.', date))

  const own = work.get(nurseId) ?? new Map<string, Kind>()
  const carried = ctx.carry.get(nurseId)
  const kindOn = (d: string) => own.get(d) ?? carried?.get(d)
  const rests = new Set(ctx.restDays.filter(r => r.nurseId === nurseId).map(r => r.date))
  if (rests.has(date)) out.push(hard('REST_DAY_ASSIGNMENT_CONFLICT', '휴식일에는 근무를 배정할 수 없습니다.', date))
  else {
    let count = 1
    for (const step of [-1, 1]) {
      for (let d = addDays(date, step); d >= ctx.covered[0] && d <= ctx.covered[1] && !rests.has(d); d = addDays(d, step)) {
        const worked = kindOn(d) !== undefined
        if (openDays && openDays.has(d) && !worked) break
        if (worked) count++
      }
    }
    if (count > ctx.maxConsecutive) out.push(hard('CONSECUTIVE_WORK_LIMIT', `휴식일 사이에 근무할 수 있는 최대 일수는 ${ctx.maxConsecutive}일입니다.`, date))
  }
  for (const a of ctx.absences ?? []) {
    if (a.nurseId !== nurseId || !(Date.parse(slot.startAt) < Date.parse(a.endsAt) && Date.parse(a.startsAt) < Date.parse(slot.endAt))) continue
    out.push(a.kind === 'APPROVED_LEAVE'
      ? hard('APPROVED_LEAVE_OVERLAP', '이미 등록된 승인 휴가 시간과 겹칩니다.', date)
      : hard('APPROVED_HALF_DAY_OVERLAP', '이미 등록된 반차 시간과 겹칩니다.', date))
  }
  if (ctx.confirmedOff.has(`${nurseId}|${date}`)) out.push(hard('CONFIRMED_OFF_REQUEST', '관리자가 확정한 희망 오프 날짜에는 근무를 배정할 수 없습니다.', date))
  if ((nurse.pattern === 'NIGHT_ONLY' && slot.shiftKind !== 'NIGHT') || (nurse.pattern === 'DAY_EVENING_ONLY' && slot.shiftKind !== 'DAY' && slot.shiftKind !== 'EVENING')) {
    out.push(hard('SHIFT_KIND_NOT_ALLOWED', '간호사의 근무 형태에서 허용하지 않는 근무입니다.', date))
  }
  if (kindOn(date) !== undefined) out.push(hard('SAME_DAY_SHIFT', '같은 날짜에 이미 다른 근무가 배정되어 있습니다. 하루에 한 근무만 배치할 수 있습니다.', date))
  const before = kindOn(addDays(date, -1)), after = kindOn(addDays(date, 1))
  if ((slot.shiftKind === 'DAY' && before === 'NIGHT') || (slot.shiftKind === 'NIGHT' && after === 'DAY')) {
    out.push(hard('REST_AFTER_NIGHT', '나이트 근무 다음 날에는 데이 근무를 배치할 수 없습니다.', date))
  }
  if ((slot.shiftKind === 'DAY' && before === 'EVENING') || (slot.shiftKind === 'EVENING' && after === 'DAY')) {
    out.push(hard('REST_AFTER_EVENING', '이브닝 근무 다음 날에는 데이 근무를 배치할 수 없습니다.', date))
  }
  return out
}

/** Every assignment of the draft that breaks a hard rule now (e.g. after a settings change), with its violations. */
export function currentViolations(ctx: RuleContext, slots: DemoSlot[]) {
  const all = workMap(slots)
  const found: { slot: DemoSlot; violations: Diagnostic[] }[] = []
  for (const slot of slots) {
    if (!slot.assignment) continue
    const own = all.get(slot.assignment.nurseId)
    // Validate against everything else the nurse works (the slot's own date is left out, as on the server).
    const others = new Map(all)
    if (own) { const copy = new Map(own); copy.delete(slot.date); others.set(slot.assignment.nurseId, copy) }
    const violations = validate(ctx, slot, slot.assignment.nurseId, others)
    if (violations.length) found.push({ slot, violations })
  }
  return found
}

// ---- automatic placement -------------------------------------------------------------------------------------

/** The demo ward's forward rotation (see scripts/demo/rotation.mjs), continued from the published month. */
const ROTATION = ['D', 'D', 'E', 'E', 'OF', 'N', 'N', 'OF'] as const
const OFFSET_ORDER = [0, 4, 1, 5, 2, 6, 3, 7]
/** Night-dedicated nurses: three Nights, two days off. */
const NIGHT_BLOCK = ['N', 'N', 'N', 'OF', 'OF'] as const
const codeOf: Record<Kind, string> = { DAY: 'D', EVENING: 'E', NIGHT: 'N', OTHER: 'O' }
const mod = (a: number, n: number) => ((a % n) + n) % n
export function rotationCode(teamIndex: number, date: string) {
  return ROTATION[mod(dayNumber(date) + OFFSET_ORDER.indexOf(teamIndex % 8), 8)]!
}

export interface GenerateInput {
  month: string
  slots: DemoSlot[]
  ctx: RuleContext
  preserveLocked: boolean
  /** `${nurseId}|${date}` of submitted (unconfirmed) preferred days off: kept free where possible. */
  submittedOff: Set<string>
  dedicated: Set<string>
  /** Monthly Night count that needs an SOF day, and how many. */
  sof: { threshold: number; days: number }
}

/** [restDays] are the new OF/SOF days of the draft month only. */
export interface GenerateResult { slots: DemoSlot[]; restDays: RestDay[] }

/**
 * Fills the draft day by day. Each slot goes to the valid nurse who scores best: the nurse's rotation shift for the
 * day, own team, fair share of shifts so far, no submitted day off, senior nurses kept for senior slots, and
 * Night-dedicated nurses on Nights. Every placement is checked with [validate] first, so the result has no hard
 * violation; a slot no valid nurse can take stays empty.
 */
export function generate(input: GenerateInput): GenerateResult {
  const { ctx, month } = input
  const dates = monthDates(month)
  const open = new Set(dates)
  // Rest days in [ctx] are kept and respected; the run's own OF/SOF days are added from the result.
  const baseCtx: RuleContext = ctx
  const slots = input.slots.map(s => (input.preserveLocked && s.assignment?.locked) ? { ...s } : { ...s, status: 'UNFILLED' as const, assignment: null })
  const nurses = [...ctx.nurses.values()]
  const dedicated = nurses.filter(n => input.dedicated.has(n.nurseId) || n.pattern === 'NIGHT_ONLY')
  const nightOnly = new Set(dedicated.map(n => n.nurseId))
  const share = slots.length / Math.max(1, nurses.length)
  const count = new Map<string, number>(), nights = new Map<string, number>()
  for (const s of slots) if (s.assignment) {
    count.set(s.assignment.nurseId, (count.get(s.assignment.nurseId) ?? 0) + 1)
    if (s.shiftKind === 'NIGHT') nights.set(s.assignment.nurseId, (nights.get(s.assignment.nurseId) ?? 0) + 1)
  }
  const work = workMap(slots)
  const kindOn = (id: string, d: string) => work.get(id)?.get(d) ?? ctx.carry.get(id)?.get(d)
  const runLength = (id: string, d: string) => { let n = 0; for (let x = addDays(d, -1); kindOn(id, x) !== undefined; x = addDays(x, -1)) n++; return n }
  const plan = (nurse: DemoNurse, date: string) => nightOnly.has(nurse.nurseId)
    ? NIGHT_BLOCK[mod(dayNumber(date) + dedicated.findIndex(n => n.nurseId === nurse.nurseId) * 2, NIGHT_BLOCK.length)]!
    : rotationCode(nurse.teamIndex, date)

  dates.forEach((date, index) => {
    const expected = share * (index + 1) / dates.length
    const open$ = slots.filter(s => s.date === date && !s.assignment)
    const score = (nurse: DemoNurse, slot: DemoSlot) => {
      const id = nurse.nurseId
      const wanted = plan(nurse, date)
      let s = wanted === codeOf[slot.shiftKind] ? 100 : wanted === 'OF' ? -45 : -10
      if (nightOnly.has(id)) s += wanted === 'OF' ? 30 : 60
      else if (slot.shiftKind === 'NIGHT' && dedicated.length) s -= 15
      if (slot.teamId && slot.teamId !== nurse.teamId) s -= 60
      if (input.submittedOff.has(`${id}|${date}`)) s -= 130
      if (!slot.seniorRequired && nurse.senior) s -= 12
      s -= 18 * ((count.get(id) ?? 0) - expected)
      if (slot.shiftKind === 'NIGHT' && !nightOnly.has(id)) s -= 6 * Math.max(0, (nights.get(id) ?? 0) - 8)
      const run = runLength(id, date)
      if (run >= ctx.maxConsecutive - 1) s -= 25
      if (run > 0 && kindOn(id, addDays(date, -1)) === slot.shiftKind) s += 10
      return s
    }
    // The slot with the fewest valid nurses first, so a scarce senior or Night nurse is not used up elsewhere.
    while (open$.length) {
      let best: { slot: DemoSlot; nurse: DemoNurse; score: number; options: number } | null = null
      for (const slot of open$) {
        // Night-dedicated nurses stay on Nights in the demo (the server only prefers it).
        const valid = nurses.filter(n => !(nightOnly.has(n.nurseId) && slot.shiftKind !== 'NIGHT') && validate(baseCtx, slot, n.nurseId, work, open).length === 0)
        if (!valid.length) continue
        const top = valid.map(n => ({ n, s: score(n, slot) })).sort((a, b) => b.s - a.s || a.n.teamIndex - b.n.teamIndex)[0]!
        const options = valid.filter(n => score(n, slot) > 0).length
        if (!best || options < best.options || (options === best.options && top.s > best.score)) best = { slot, nurse: top.n, score: top.s, options }
      }
      if (!best) break
      open$.splice(open$.indexOf(best.slot), 1)
      best.slot.assignment = { nurseId: best.nurse.nurseId, displayName: best.nurse.displayName, locked: false }
      best.slot.status = 'FILLED'
      let days = work.get(best.nurse.nurseId)
      if (!days) work.set(best.nurse.nurseId, days = new Map())
      days.set(date, best.slot.shiftKind)
      count.set(best.nurse.nurseId, (count.get(best.nurse.nurseId) ?? 0) + 1)
      if (best.slot.shiftKind === 'NIGHT') nights.set(best.nurse.nurseId, (nights.get(best.nurse.nurseId) ?? 0) + 1)
    }
  })

  return { slots, restDays: offDaysNeeded(baseCtx, work, dates, input) }
}

/**
 * The OF days that keep every run within the limit once only recorded rests count (as the server's offDaysNeeded:
 * the latest free day before the block gets too long), plus the SOF days a Night count calls for.
 */
function offDaysNeeded(ctx: RuleContext, work: Map<string, Map<string, Kind>>, dates: string[], input: GenerateInput): RestDay[] {
  const out: RestDay[] = []
  for (const nurse of ctx.nurses.values()) {
    const id = nurse.nurseId
    const own = work.get(id) ?? new Map<string, Kind>()
    const carried = ctx.carry.get(id)
    const prior = new Set(ctx.restDays.filter(r => r.nurseId === id).map(r => r.date))
    // Count the published month's tail that is still in the same block.
    let block = 0
    for (let d = addDays(dates[0]!, -1); d >= ctx.covered[0] && !prior.has(d); d = addDays(d, -1)) if (carried?.get(d) !== undefined) block++
    let lastGap: string | null = null
    const offs: string[] = []
    const gaps: string[] = []
    for (const date of dates) {
      if (prior.has(date)) { block = 0; lastGap = null; continue }
      if (own.has(date)) {
        block++
        if (block > ctx.maxConsecutive && lastGap) {
          offs.push(lastGap)
          block = dates.filter(d => d > lastGap! && d <= date && own.has(d)).length
          lastGap = null
        }
      } else { lastGap = date; gaps.push(date) }
    }
    const nights = [...own.values()].filter(k => k === 'NIGHT').length
    const sofNeeded = !input.dedicated.has(id) && nurse.pattern !== 'NIGHT_ONLY' && input.sof.days > 0 && nights >= input.sof.threshold ? input.sof.days : 0
    // SOF goes on the first free day after a Night, else any free day that is not already an OF.
    const sof: string[] = []
    for (const d of gaps) {
      if (sof.length >= sofNeeded) break
      if (own.get(addDays(d, -1)) === 'NIGHT' && !offs.includes(d)) sof.push(d)
    }
    for (const d of gaps) { if (sof.length >= sofNeeded) break; if (!offs.includes(d) && !sof.includes(d)) sof.push(d) }
    for (const d of offs) out.push({ nurseId: id, date: d, kind: 'OF', suggested: false })
    for (const d of sof) out.push({ nurseId: id, date: d, kind: 'SOF', suggested: false })
  }
  return out.sort((a, b) => a.date.localeCompare(b.date) || a.nurseId.localeCompare(b.nurseId))
}
