import type { OffRequest } from '../api/offRequestApi'
import type { Slot } from './draftApi'

/** A preferred day off the draft does not keep: the nurse is placed on that date. */
export interface UnmetOffRequest { request: OffRequest; slot: Slot }

/** Submitted (not yet decided) requests, by date then nurse, for the readiness step. */
export function pendingOffRequests(requests: readonly OffRequest[]): OffRequest[] {
  return requests.filter(r => r.status === 'SUBMITTED').sort((a, b) => a.date.localeCompare(b.date) || a.nurseId.localeCompare(b.nurseId))
}

/** A nurse's request filed after the deadline: it has no effect until an admin confirms it. */
export function awaitingException(request: OffRequest): boolean {
  return request.status === 'SUBMITTED' && request.afterDeadline && request.source === 'NURSE'
}

/**
 * Requests the draft places a nurse against, computed from the draft as it is: the placement engine is not asked.
 * Submitted ones are preferences the auto placement could not keep; a confirmed one should never appear because the
 * server refuses it, so it is listed first if it does.
 */
export function unmetOffRequests(requests: readonly OffRequest[], slots: readonly Slot[]): UnmetOffRequest[] {
  const out: UnmetOffRequest[] = []
  for (const request of requests) {
    if (request.status !== 'SUBMITTED' && request.status !== 'CONFIRMED') continue
    // Like the server, a nurse's late (after-deadline) request waits for the admin and is not a preference placing honors.
    if (awaitingException(request)) continue
    const slot = slots.find(s => s.date === request.date && s.assignment?.nurseId === request.nurseId)
    if (slot) out.push({ request, slot })
  }
  const rank = (u: UnmetOffRequest) => (u.request.status === 'CONFIRMED' ? 0 : 1)
  return out.sort((a, b) => rank(a) - rank(b) || a.request.date.localeCompare(b.request.date) || a.slot.slotId.localeCompare(b.slot.slotId))
}

const kindOrder: Record<string, number> = { DAY: 0, EVENING: 1, NIGHT: 2 }

/** One date's placed and required counts per shift code, in day → evening → night order. */
export interface DayTotal { code: string; assigned: number; required: number }
export function dayTotals(slots: readonly Slot[], date: string): DayTotal[] {
  const byCode = new Map<string, DayTotal & { kind: number }>()
  for (const s of slots) {
    if (s.date !== date) continue
    const total = byCode.get(s.shiftCode) ?? { code: s.shiftCode, assigned: 0, required: 0, kind: kindOrder[s.shiftKind] ?? 3 }
    total.required += 1
    if (s.assignment) total.assigned += 1
    byCode.set(s.shiftCode, total)
  }
  return [...byCode.values()].sort((a, b) => a.kind - b.kind || a.code.localeCompare(b.code)).map(({ code, assigned, required }) => ({ code, assigned, required }))
}
