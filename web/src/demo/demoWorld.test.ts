import { describe, expect, it } from 'vitest'
import data from './demo-data.json'
import { createDemoWorld, type Reply } from './demoWorld'
import type { DemoRecording } from './demoMode'

const recording = data as unknown as DemoRecording
type Json = Record<string, any> // eslint-disable-line @typescript-eslint/no-explicit-any

function world() {
  const admin = recording.roles.admin.stages[0]!, nurse = recording.roles.nurse.stages[0]!
  const w = createDemoWorld(admin, nurse, recording.months.nextMonth, recording.months.thisMonth)
  if (!w) throw new Error('world not built')
  const ward = Object.keys(admin).find(k => k.startsWith('/wards/') && k.includes('/rosters?month='))!.split('/rosters?')[0]!
  const rosterId = ((admin[`${ward}/rosters?month=${recording.months.nextMonth}`]!.body as Json).items[0] as Json).rosterId as string
  const call = (method: string, path: string, body?: unknown, role: 'admin' | 'nurse' = 'admin'): Reply => {
    const reply = w.handle(role, method, path, body)
    if (!reply) throw new Error(`not handled: ${method} ${path}`)
    return reply
  }
  const roster = () => call('GET', `/rosters/${rosterId}`).body as Json
  const staff = (admin[`${ward}/staff`]!.body as Json).items as Json[]
  const generateNow = () => { call('POST', `/rosters/${rosterId}/generation-jobs`, { preserveLockedAssignments: true }); return roster() }
  return { w, ward, rosterId, call, roster, staff, generateNow }
}

function shape(roster: Json) {
  const byNurse = new Map<string, string[]>()
  for (const s of roster.slots as Json[]) if (s.assignment) byNurse.set(s.assignment.nurseId, [...(byNurse.get(s.assignment.nurseId) ?? []), s.shiftCode])
  return byNurse
}

describe('demo world', () => {
  it('auto-assigns a realistic month with no hard-rule violation', () => {
    const { generateNow, call, rosterId } = world()
    const roster = generateNow()
    expect(roster.staffing.hardRuleViolations).toBe(0)
    expect(roster.staffing.unfilled).toBeLessThanOrEqual(12)
    const byNurse = shape(roster)
    expect(byNurse.size).toBe(24)
    for (const codes of byNurse.values()) {
      expect(new Set(codes).size).toBeGreaterThanOrEqual(2) // nobody works a single shift kind all month
      expect(codes.length).toBeGreaterThanOrEqual(18)
    }
    const check = call('GET', `/rosters/${rosterId}/confirmation-check`).body as Json
    expect(check.blockingViolations).toEqual([])
    expect(check.confirmable).toBe(true)
  })

  it('shows rule reasons for a manual placement and refuses a hard violation', () => {
    const { generateNow, call, rosterId } = world()
    const roster = generateNow()
    const slot = (roster.slots as Json[]).find(s => s.assignment && s.shiftKind === 'DAY')!
    const other = (roster.slots as Json[]).find(s => s.date === slot.date && s.assignment && s.assignment.nurseId !== slot.assignment.nurseId)!
    const check = call('POST', `/rosters/${rosterId}/assignments/validate`, { slotId: slot.slotId, nurseId: other.assignment.nurseId }).body as Json
    expect(check.allowed).toBe(false)
    expect(check.hardViolations.map((v: Json) => v.code)).toContain('SAME_DAY_SHIFT')
    const refused = call('PUT', `/rosters/${rosterId}/slots/${slot.slotId}/assignment`, { nurseId: other.assignment.nurseId, locked: false })
    expect(refused.status).toBe(422)
    expect(call('DELETE', `/rosters/${rosterId}/slots/${slot.slotId}/assignment`).status).toBe(204)
    expect((call('GET', `/rosters/${rosterId}`).body as Json).staffing.unfilled).toBe(roster.staffing.unfilled + 1)
  })

  it('reflects Night-dedicated terms, a higher demand and support in the next auto-assign', () => {
    const { generateNow, call, ward, rosterId, staff } = world()
    const a5 = staff.find(n => n.displayName === '정하은')!, b6 = staff.find(n => n.displayName === '신예은')!
    for (const n of [a5, b6]) call('POST', `${ward}/night-dedicated-terms`, { nurseId: n.nurseId, startMonth: '2027-01', endMonth: null })
    let roster = generateNow()
    expect(roster.staffing.hardRuleViolations).toBe(0)
    const byNurse = shape(roster)
    expect(byNurse.get(a5.nurseId)!.every(c => c === 'N')).toBe(true)
    expect(byNurse.get(a5.nurseId)!.length).toBeGreaterThanOrEqual(15)
    const night = call('GET', `/rosters/${rosterId}/night-diagnostics`).body as Json
    expect(night.dedicatedHeadcount.status).toBe('MET')

    // B team needs 3 on Day: more slots, still no violation.
    const plan = { rows: [] as Json[], overrides: [] as Json[] }
    const teams = new Set((roster.slots as Json[]).map(s => s.teamId))
    const types = new Map((roster.slots as Json[]).map(s => [s.shiftTypeId, s.shiftCode]))
    for (const t of teams) for (const [id, code] of types) plan.rows.push({ teamId: t, shiftTypeId: id, requiredCount: code === 'D' && t === b6.team.teamId ? 3 : 2, offdayCount: null })
    const saved = call('PUT', `/rosters/${rosterId}/demand-plan`, { plan, releaseSlotIds: [] })
    expect(saved.status).toBe(200)
    expect((call('GET', `/rosters/${rosterId}`).body as Json).staffing.required).toBe(558 + 31)
    call('POST', `${ward}/support-allowances`, { nurseId: staff.find(n => n.displayName === '양시은')!.nurseId, teamId: b6.team.teamId, startDate: '2027-01-01', endDate: '2027-01-31', shiftTypeIds: [] })
    roster = generateNow()
    expect(roster.staffing.hardRuleViolations).toBe(0)
  })

  it('turns a confirmed day off into a visible violation until the next auto-assign', () => {
    const { generateNow, call, ward, rosterId } = world()
    const roster = generateNow()
    const me = (recording.roles.nurse.stages[0]![`${ward}/my-profile`]!.body as Json).nurseId as string
    const working = (roster.slots as Json[]).find(s => s.assignment?.nurseId === me)!
    const filed = call('POST', `${ward}/off-requests`, { date: working.date }, 'nurse')
    expect(filed.status).toBe(200)
    const request = filed.body as Json
    expect((call('GET', `${ward}/off-requests?month=2027-01`, undefined, 'nurse').body as Json).items.some((i: Json) => i.requestId === request.requestId)).toBe(true)
    expect(call('POST', `${ward}/off-requests/${request.requestId}/confirm`).status).toBe(200)
    const changes = call('GET', `/rosters/${rosterId}/changes`).body as Json
    expect(changes.affectedAssignments.some((a: Json) => a.nurseId === me && a.date === working.date)).toBe(true)
    expect((call('GET', `/rosters/${rosterId}/confirmation-check`).body as Json).confirmable).toBe(false)
    const again = generateNow()
    expect(again.staffing.hardRuleViolations).toBe(0)
    expect((again.slots as Json[]).some(s => s.assignment?.nurseId === me && s.date === working.date)).toBe(false)
    // The confirmed preferred day off ends up as a stated rest day (OF, or SOF where Night compensation falls).
    const rests = (call('GET', `/rosters/${rosterId}/rest-days`).body as Json).items as Json[]
    expect(rests.some(r => r.nurseId === me && r.date === working.date)).toBe(true)
  })

  it('publishes the draft so the nurse sees the new month', () => {
    const { generateNow, call, ward, rosterId } = world()
    generateNow()
    expect(call('POST', `/rosters/${rosterId}/confirm`, { acknowledgements: {} }).status).toBe(200)
    const mine = call('GET', `${ward}/published-rosters/mine?month=2027-01`, undefined, 'nurse').body as Json
    expect(mine.assignments.length).toBeGreaterThanOrEqual(18)
    // Every day without a shift is a stated OF (or SOF); OFF is never a slot, so it never counts toward staffing.
    const days = new Set([...(mine.assignments as Json[]).map(a => a.date), ...(mine.restDays as Json[]).map(r => r.date)])
    expect((mine.restDays as Json[]).every(r => !(mine.assignments as Json[]).some(a => a.date === r.date))).toBe(true)
    expect(days.size).toBe(31)
    const whole = call('GET', `${ward}/published-rosters?month=2027-01`).body as Json
    expect((whole.restDays as Json[]).length).toBeGreaterThan(0)
    expect(whole.staffing.required).toBe((whole.slots as Json[]).length)
    // Rows come grouped by team in team order, each team's nurses together.
    const teams = (whole.members as Json[]).map(m => m.teamName as string | null)
    expect(teams.filter((t, i) => i === 0 || t !== teams[i - 1])).toEqual([...new Set(teams)])
    expect(teams[0]).toBe('가상 A팀')
    expect(call('POST', `/rosters/${rosterId}/generation-jobs`, {}).status).toBe(409)
  })

  it('fills the undecided days of a placed draft with OF and leaves the rest alone', () => {
    const { generateNow, call, rosterId } = world()
    generateNow()
    const rests = () => (call('GET', `/rosters/${rosterId}/rest-days`).body as Json).items as Json[]
    const before = rests()
    // Take one OF away, as if the roster was made before OFF was stated; filling puts exactly that one back.
    const dropped = before.find(r => r.kind === 'OF')!
    call('PUT', `/rosters/${rosterId}/rest-days`, { items: before.filter(r => r !== dropped) })
    expect(call('POST', `/rosters/${rosterId}/rest-days/fill-off`, {}).status).toBe(200)
    const after = rests()
    expect(after).toHaveLength(before.length)
    expect(after.some(r => r.nurseId === dropped.nurseId && r.date === dropped.date && r.kind === 'OF')).toBe(true)
  })

  it('publishes approved leave as VY to the nurse and the admin but not to colleagues', () => {
    const { generateNow, call, ward, rosterId, staff } = world()
    const myId = (recording.roles.nurse.stages[0]![`${ward}/my-profile`]!.body as Json).nurseId as string
    const other = staff.find(s => s.nurseId !== myId)!.nurseId as string
    call('POST', `/rosters/${rosterId}/absences`, { nurseId: myId, kind: 'APPROVED_LEAVE', startsAt: '2027-01-11T15:00:00Z', endsAt: '2027-01-12T15:00:00Z' })
    call('POST', `/rosters/${rosterId}/absences`, { nurseId: other, kind: 'APPROVED_LEAVE', startsAt: '2027-01-13T15:00:00Z', endsAt: '2027-01-14T15:00:00Z' })
    generateNow()
    expect(call('POST', `/rosters/${rosterId}/confirm`, { acknowledgements: {} }).status).toBe(200)
    const mine = call('GET', `${ward}/published-rosters/mine?month=2027-01`, undefined, 'nurse').body as Json
    expect(mine.leaveDays).toEqual([{ date: '2027-01-12', kind: 'APPROVED_LEAVE' }])
    const asAdmin = (call('GET', `${ward}/published-rosters?month=2027-01`).body as Json).leaveDays as Json[]
    expect(asAdmin.map(l => [l.nurseId, l.date])).toEqual([[myId, '2027-01-12'], [other, '2027-01-14']])
    const asNurse = (call('GET', `${ward}/published-rosters?month=2027-01`, undefined, 'nurse').body as Json).leaveDays as Json[]
    expect(asNurse.map(l => l.nurseId)).toEqual([myId])
  })

  it('edits a published month in a revision draft that nurses do not see until it is confirmed again', () => {
    const { generateNow, call, ward, rosterId, roster } = world()
    generateNow()
    call('POST', `/rosters/${rosterId}/confirm`, { acknowledgements: {} })
    const month = '2027-01'
    const nurseShifts = () => (call('GET', `${ward}/published-rosters/mine?month=${month}`, undefined, 'nurse').body as Json).assignments.length as number
    const before = nurseShifts()
    const first = (call('GET', `${ward}/published-rosters/history?month=${month}`).body as Json).items as Json[]
    expect(first).toHaveLength(1)
    // Open a revision draft (a copy of the published roster) and take one of the nurse's shifts away.
    expect(call('POST', `${ward}/rosters`, { month }).status).toBe(200)
    const statuses = ((call('GET', `${ward}/rosters?month=${month}`).body as Json).items as Json[]).map(i => i.status)
    expect(statuses).toEqual(['DRAFT', 'PUBLISHED'])
    const me = (call('GET', `${ward}/published-rosters/mine?month=${month}`, undefined, 'nurse').body as Json).assignments[0] as Json
    const myId = (recording.roles.nurse.stages[0]![`${ward}/my-profile`]!.body as Json).nurseId as string
    const mySlot = (roster().slots as Json[]).find(s => s.date === me.date && s.assignment?.nurseId === myId)!
    expect(call('DELETE', `/rosters/${rosterId}/slots/${mySlot.slotId}/assignment`).status).toBe(204)
    expect(nurseShifts()).toBe(before)
    // Discarding goes back to the published roster; editing again and confirming publishes a new version.
    expect(call('DELETE', `/rosters/${rosterId}`).status).toBe(204)
    expect(((call('GET', `${ward}/rosters?month=${month}`).body as Json).items as Json[]).map(i => i.status)).toEqual(['PUBLISHED'])
    call('POST', `${ward}/rosters`, { month })
    const again = (roster().slots as Json[]).find(s => s.slotId === mySlot.slotId)!
    expect(again.assignment).not.toBeNull()
    expect(call('DELETE', `/rosters/${rosterId}/slots/${mySlot.slotId}/assignment`).status).toBe(204)
    expect(call('POST', `/rosters/${rosterId}/confirm`, { acknowledgements: {} }).status).toBe(200)
    expect(nurseShifts()).toBe(before - 1)
    const history = (call('GET', `${ward}/published-rosters/history?month=${month}`).body as Json).items as Json[]
    expect(history).toHaveLength(2)
    expect(history[0]!.current).toBe(true)
    expect(history[0]!.revision).toBeGreaterThan(history[1]!.revision)
  })
})

describe('demo world policies', () => {
  it('keeps every policy body revision equal to its ETag after another policy is saved', () => {
    const { call, ward } = world()
    call('PUT', `${ward}/consecutive-work-policy`, { maxConsecutiveWorkDays: 4 })
    for (const path of ['/off-requests/policy', '/night-policy', '/consecutive-work-policy']) {
      const reply = call('GET', ward + path)
      expect(reply.etag).toBe(`"policy-${(reply.body as Json).policyRevision}"`)
    }
  })

  it('applies a saved off-request limit and deadline to the month lists', () => {
    const { call, ward } = world()
    call('PUT', `${ward}/off-requests/policy`, { monthlyLimit: 5, deadlineDay: 20 })
    for (const role of ['admin', 'nurse'] as const) {
      const list = call('GET', `${ward}/off-requests?month=2027-01`, undefined, role).body as Json
      expect(list.monthlyLimit).toBe(5)
      expect(list.deadline).toBe('2026-12-20T15:00:00Z')
    }
  })
})
