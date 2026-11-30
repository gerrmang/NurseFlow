/// <reference types="node" />
// @vitest-environment node
import process from 'node:process'
import { resolve } from 'node:path'
// @ts-expect-error Existing repository-owned Java/fictional OIDC lifecycle helper is JavaScript.
import { startRuntime } from '../../../scripts/demo/runtime.mjs'
import { createNurseFlowApi, type AuthorizedFetch } from '../api/nurseflowApi'
import { readJson } from '../api/http'
import type { components } from '../api/schema.gen'
import { createDraftApi } from './draftApi'
import { DraftRosterStore } from './DraftRosterStore'

type S = components['schemas']
type DemoApi = (method: string, path: string, body?: unknown, headers?: Record<string, string>) => Promise<{ data: unknown; etag: string | null }>
type Runtime = { baseUrl: string; login: (subject?: string) => Promise<DemoApi>; stop: () => Promise<void> }
const PORT = 18099

/**
 * Real responses (status, stable code, ETag) are needed for the 412 conflict path, so this bridge reuses the
 * fictional runtime's signed session header and calls Spring directly. The header stays in memory only.
 */
async function session(runtime: Runtime, subject: string): Promise<AuthorizedFetch> {
  const original = globalThis.fetch
  let authorization = ''
  globalThis.fetch = ((input: RequestInfo | URL, init?: RequestInit) => {
    const header = new Headers(init?.headers).get('authorization')
    if (header) authorization = header
    return original(input, init)
  }) as typeof fetch
  try {
    const api = await runtime.login(subject)
    await api('GET', '/api/v1/me')
  } finally { globalThis.fetch = original }
  return (path, init = {}) => original(`${runtime.baseUrl}/api/v1${path}`, { ...init, headers: { ...Object.fromEntries(new Headers(init.headers).entries()), authorization } })
}

it.skipIf(process.env.NURSEFLOW_B10B_E2E !== '1')('creates a draft, generates, edits with candidate reasons and handles a stale revision against isolated Spring', async () => {
  const runtime: Runtime = await startRuntime({ jar: resolve('../backend/build/libs/nurseflow-backend-0.1.0-SNAPSHOT.jar'), port: PORT })
  try {
    const admin = await session(runtime, 'b10b-admin'), nurseA = await session(runtime, 'b10b-nurse-a'), nurseB = await session(runtime, 'b10b-nurse-b')
    const account = createNurseFlowApi(admin)
    const write = (method: string, body: unknown, extra: Record<string, string> = {}) => ({ method, body: JSON.stringify(body), headers: { 'Content-Type': 'application/json', 'Idempotency-Key': crypto.randomUUID(), ...extra } })
    const hospital = (await readJson<S['HospitalSearchPage']>(await admin('/hospitals/search?query=가상'))).items[0]!
    const ward = await readJson<S['WardMembership']>(await admin('/wards', write('POST', { hospital: { source: hospital.source, externalId: hospital.externalId }, wardName: 'B10b 가상 검증 병동', timeZone: 'Asia/Seoul' })))
    const wardPath = `/wards/${ward.wardId}`
    for (const nurse of [nurseA, nurseB]) {
      const invite = await account.createInvitation(ward.wardId, { role: 'WARD_MEMBER' })
      await createNurseFlowApi(nurse).redeemInvitation({ token: invite.token, hospitalJoinedOn: '2024-01' })
    }
    const staff = await account.listActiveStaff(ward.wardId)
    expect(staff).toHaveLength(2)
    const team = await readJson<S['Team']>(await admin(`${wardPath}/teams`, write('POST', { name: '가상팀' })))
    for (const nurse of staff) {
      await readJson(await admin(`${wardPath}/staff/${nurse.nurseId}/team`, write('PUT', { teamId: team.teamId })))
      await readJson(await admin(`${wardPath}/staff/${nurse.nurseId}/roster-settings`, write('PUT', { seniorEligible: true, stageOverride: 4 })))
    }
    const shifts = await admin(`${wardPath}/shift-types`)
    const shift = await readJson<S['ShiftType']>(await admin(`${wardPath}/shift-types`, write('POST', { code: 'D', displayName: '가상 데이', kind: 'DAY', startTime: '07:00', endTime: '15:00', spansMidnight: false }, { 'If-Match': shifts.headers.get('etag')! })))

    const future = new Date(); future.setUTCMonth(future.getUTCMonth() + 1, 1)
    const store = new DraftRosterStore(ward.wardId, createDraftApi(admin, ward.wardId), account, { now: future, pollMs: 200 })
    const month = store.getSnapshot().month
    await store.reload()
    expect(store.getSnapshot().noDraft).toBe(true)
    expect(await store.createDraft()).toBe(true)
    const created = store.getSnapshot().roster!
    // Requirements are entered on the schedule settings page (B7b); here directly through the API.
    await readJson(await admin(`/rosters/${created.value.rosterId}/requirements`, write('PUT', { items: [1, 2, 3].map(day => ({ date: `${month}-0${day}`, teamId: team.teamId, shiftTypeId: shift.shiftTypeId, requiredCount: 1, requiredQualifications: [] })) }, { 'If-Match': created.etag })))
    await store.reload()
    expect(store.getSnapshot().roster!.value.slots).toHaveLength(3)

    expect(await store.startGeneration(true)).toBe(true)
    await vi.waitFor(() => expect(store.running).toBe(false), { timeout: 30_000, interval: 100 })
    expect(['COMPLETED', 'PARTIAL']).toContain(store.getSnapshot().job!.status)
    const generated = store.getSnapshot().roster!.value
    expect(generated.staffing.assigned).toBeGreaterThan(0)
    expect(store.getSnapshot().notice).toContain('자동배치')

    // Candidate reasons come from the server. The nurse already on a slot that day is not a candidate for another overlapping slot.
    const filled = generated.slots.find(s => s.assignment)!
    store.selectSlot(filled.slotId)
    await vi.waitFor(() => expect(store.getSnapshot().candidates?.slotId).toBe(filled.slotId), { timeout: 10_000 })
    expect(store.getSnapshot().candidates!.items).toHaveLength(2)

    expect(await store.toggleLock()).toBe(true)
    expect(store.selectedSlot()!.assignment!.locked).toBe(true)
    expect(await store.unassign()).toBe(true)
    expect(store.selectedSlot()!.assignment).toBeNull()

    // Another admin tab saves first: our write is refused with 412, the roster reloads and nothing is resent.
    const latest = await admin(`/rosters/${created.value.rosterId}`)
    const other = (await readJson<S['Roster']>(latest)).slots.find(s => s.slotId !== filled.slotId && s.assignment)
    expect(other).toBeTruthy()
    await readJson(await admin(`/rosters/${created.value.rosterId}/slots/${other!.slotId}/assignment`, write('PUT', { nurseId: other!.assignment!.nurseId, locked: true }, { 'If-Match': latest.headers.get('etag')! })))
    const before = store.getSnapshot().roster!.value.revision
    expect(await store.assign(staff[0]!.nurseId)).toBe(false)
    expect(store.getSnapshot().conflict).toBe(true)
    expect(store.getSnapshot().roster!.value.revision).toBe(before + 1)
    store.acknowledge()
    store.selectSlot(filled.slotId)
    expect(await store.assign(staff[0]!.nurseId)).toBe(true)

    // Cancelling a job that already finished is reported, not treated as a failure of the roster.
    expect(await store.startGeneration(true)).toBe(true)
    await store.cancelGeneration()
    await vi.waitFor(() => expect(store.running).toBe(false), { timeout: 30_000, interval: 100 })
    expect(['CANCELLED', 'COMPLETED', 'PARTIAL']).toContain(store.getSnapshot().job!.status)
    // Locked assignments survive regeneration with preserveLockedAssignments=true.
    const final = store.getSnapshot().roster!.value
    expect(final.slots.find(s => s.slotId === other!.slotId)!.assignment).toMatchObject({ nurseId: other!.assignment!.nurseId, locked: true })

    // Nurses cannot read or edit drafts.
    expect((await nurseA(`/rosters/${created.value.rosterId}`)).status).toBe(403)
    store.dispose()
  } finally { await runtime.stop() }
}, 180_000)
