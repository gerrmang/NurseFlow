import { json } from '../test/fakeAuthServer'
import { WARD_1 } from '../test/fakeInvitationBackend'
import { FakeDraftServer } from '../test/draftFixtures'
import { ApiError } from '../api/http'
import { createDraftApi } from './draftApi'
import { DraftRosterStore } from './DraftRosterStore'

const MONTH = '2026-12'
function setup(options: { roles?: string[]; draft?: boolean; hold?: (path: string) => Promise<void> | undefined } = {}) {
  const server = new FakeDraftServer(MONTH)
  if (options.draft !== false) server.draft()
  const fetch = async (path: string, init?: RequestInit) => {
    const response = (await server.handle(path, init)) ?? json(404, { code: 'NOT_FOUND' })
    // The server has applied the request; only its answer is held back.
    await options.hold?.(path)
    return response
  }
  const wards = { getWards: vi.fn(async () => ({ items: [{ ...WARD_1, roles: options.roles ?? ['WARD_ADMIN'], canViewWardCalendar: true }] })) } as never
  const timers: (() => void)[] = []
  let n = 0
  const store = new DraftRosterStore(WARD_1.wardId, createDraftApi(fetch, WARD_1.wardId), wards, {
    now: new Date('2026-11-15T00:00:00Z'), key: () => `key-${++n}`, setTimer: fn => { timers.push(fn); return timers.length }, clearTimer: () => undefined,
  })
  return { server, store, timers, writes: () => server.requests.filter(r => r.method !== 'GET' && !r.path.endsWith('/validate')) }
}

it('creates a missing draft once with an idempotency key and loads it', async () => {
  const { server, store, writes } = setup({ draft: false })
  await store.reload()
  expect(store.getSnapshot()).toMatchObject({ month: MONTH, noDraft: true, roster: null })
  expect(await store.createDraft()).toBe(true)
  expect(writes()).toHaveLength(1)
  expect(writes()[0]!.headers['idempotency-key']).toBe('key-1')
  expect(store.getSnapshot().roster?.value.rosterId).toBe(server.roster!.rosterId)
  expect(store.getSnapshot().notice).toContain('초안을 만들었어요')
})

it('runs generation with If-Match, locks editing while polling and reloads the result', async () => {
  const { server, store, timers } = setup()
  await store.reload()
  expect(await store.startGeneration(true)).toBe(true)
  const start = server.requests.find(r => r.path.endsWith('/generation-jobs'))!
  expect(start.headers['if-match']).toBe('"roster-r-1-r1"')
  expect(start.body).toEqual({ preserveLockedAssignments: true })
  expect(store.running).toBe(true)
  expect(store.locked).toBe(true)
  expect(await store.assign('n-1')).toBe(false)
  server.job = { ...server.job!, status: 'RUNNING', progressPercent: 40 }
  await store.pollOnce()
  expect(store.getSnapshot().job?.progressPercent).toBe(40)
  server.completeJob()
  timers.length = 0
  await store.pollOnce()
  await vi.waitFor(() => expect(store.getSnapshot().roster?.value.revision).toBe(2))
  expect(store.running).toBe(false)
  expect(store.getSnapshot().notice).toContain('자동배치가 끝났어요. 필요 2 · 배정 2 · 미충원 0')
})

it('keeps the review items of a finished job, such as suggested SOF days, until the next start or month', async () => {
  const { server, store, timers } = setup()
  await store.reload()
  await store.startGeneration(true)
  server.completeJob([
    { code: 'SOF_SUGGESTED', severity: 'SOFT', message: 'Night가 많은 간호사 1명의 SOF를 제안 배치했습니다.', affectedDate: '2026-12-03' },
    { code: 'CAREER_MIX_UNMET', severity: 'SOFT', message: '팀 순서상 하위 절반 간호사로만 구성된 근무가 1개 있습니다.', affectedDate: '2026-12-05' },
  ])
  timers.length = 0
  await store.pollOnce()
  await vi.waitFor(() => expect(store.getSnapshot().review.map(d => d.code)).toEqual(['SOF_SUGGESTED', 'CAREER_MIX_UNMET']))
  expect(store.getSnapshot().violations).toEqual([])
  expect(store.getSnapshot().error).toBe(false)
  store.selectSlot(server.roster!.slots[0]!.slotId)
  expect(store.getSnapshot().review).toHaveLength(2)
  store.selectMonth('2027-01')
  expect(store.getSnapshot().review).toEqual([])
})

it('says the draft is unchanged when the time limit ran out before placement started', async () => {
  const { server, store, timers } = setup()
  await store.reload()
  await store.startGeneration(false)
  server.job = {
    ...server.job!, status: 'TIMED_OUT', progressPercent: 100, resultRosterRevision: undefined, staffing: undefined,
    diagnostics: [{ code: 'TIME_LIMIT_REACHED', severity: 'SOFT', message: '제한 시간 안에 배치를 시작하지 못해 근무표를 바꾸지 않았습니다.' }],
  }
  timers.length = 0
  await store.pollOnce()
  await vi.waitFor(() => expect(store.getSnapshot().notice).toContain('기존 배정은 바뀌지 않았어요'))
  expect(store.getSnapshot().review).toEqual([])
  expect(store.getSnapshot().roster?.value.revision).toBe(1)
})

it('cancels a running job and keeps existing assignments', async () => {
  const { server, store } = setup()
  await store.reload()
  await store.startGeneration(false)
  expect(await store.cancelGeneration()).toBe(true)
  expect(server.requests.find(r => r.path.endsWith('/cancel'))!.headers['idempotency-key']).toBeTruthy()
  await vi.waitFor(() => expect(store.getSnapshot().notice).toContain('자동배치를 취소했어요'))
  expect(store.running).toBe(false)
})

it('reads the result when the job already finished before cancel', async () => {
  const { server, store } = setup()
  await store.reload()
  await store.startGeneration(true)
  server.completeJob()
  expect(await store.cancelGeneration()).toBe(false)
  await vi.waitFor(() => expect(store.getSnapshot().notice).toContain('자동배치가 끝났어요'))
})

it('shows setup diagnostics when generation is refused as SETUP_INCOMPLETE', async () => {
  const { server, store } = setup()
  await store.reload()
  server.failures.push({ match: '/generation-jobs', status: 422, body: { code: 'SETUP_INCOMPLETE', ruleViolations: [{ code: 'SETUP_STAFF', severity: 'HARD', message: '편성 가능한 간호사가 없습니다.' }] } })
  expect(await store.startGeneration(true)).toBe(false)
  expect(store.getSnapshot().notice).toContain('필수 설정이 빠져')
  expect(store.getSnapshot().violations.map(v => v.code)).toEqual(['SETUP_STAFF'])
  expect(store.getSnapshot().uncertain).toBe(false)
})

it('lists candidates from server validation with blocked reasons, allowed first', async () => {
  const { server, store } = setup()
  await store.reload()
  store.selectSlot('s-1')
  await vi.waitFor(() => expect(store.getSnapshot().candidates).not.toBeNull())
  const items = store.getSnapshot().candidates!.items
  expect(items.map(c => [c.nurseId, c.allowed])).toEqual([['n-1', true], ['n-2', false]])
  expect(items[1]!.hard[0]!.message).toContain('Night 다음 날')
  // Ineligible nurses are not asked about.
  expect(server.requests.filter(r => r.path.endsWith('/validate')).map(r => (r.body as { nurseId: string }).nurseId).sort()).toEqual(['n-1', 'n-2'])
})

it('assigns, locks and unassigns with the latest ETag each time', async () => {
  const { server, store } = setup()
  await store.reload()
  store.selectSlot('s-1')
  expect(await store.assign('n-1')).toBe(true)
  expect(server.roster!.slots[0]!.assignment).toMatchObject({ nurseId: 'n-1', locked: false })
  expect(await store.toggleLock()).toBe(true)
  expect(server.roster!.slots[0]!.assignment?.locked).toBe(true)
  expect(await store.unassign()).toBe(true)
  expect(server.roster!.slots[0]!.assignment).toBeNull()
  const ifMatch = server.requests.filter(r => r.path.includes('/slots/')).map(r => r.headers['if-match'])
  expect(ifMatch).toEqual(['"roster-r-1-r1"', '"roster-r-1-r2"', '"roster-r-1-r3"'])
})

it('on a revision conflict reloads the roster, sends nothing again and waits for acknowledgement', async () => {
  const { server, store, writes } = setup()
  await store.reload()
  store.selectSlot('s-2')
  server.bump() // another admin saved first
  expect(await store.assign('n-1')).toBe(false)
  expect(writes()).toHaveLength(1)
  const state = store.getSnapshot()
  expect(state.conflict).toBe(true)
  expect(state.notice).toContain('다른 관리자나 자동배치가 근무표를 먼저 바꿨어요')
  expect(state.roster?.value.revision).toBe(2)
  expect(await store.assign('n-1')).toBe(false)
  expect(writes()).toHaveLength(1)
  store.acknowledge()
  expect(await store.assign('n-1')).toBe(true)
  expect(writes().at(-1)!.headers['if-match']).toBe('"roster-r-1-r2"')
})

it('reports rule violations from the server on assign', async () => {
  const { server, store } = setup()
  await store.reload()
  store.selectSlot('s-1')
  expect(await store.assign('n-2')).toBe(false)
  expect(store.getSnapshot().violations[0]!.message).toContain('Night 다음 날')
  expect(server.roster!.slots[0]!.assignment).toBeNull()
})

it('marks an unknown outcome as uncertain and blocks edits until checked', async () => {
  const { server, store } = setup()
  await store.reload()
  store.selectSlot('s-1')
  server.failures.push({ match: '/slots/', status: 503, body: { code: 'INTERNAL_ERROR' } })
  expect(await store.assign('n-1')).toBe(false)
  expect(store.getSnapshot().uncertain).toBe(true)
  expect(store.locked).toBe(true)
  store.acknowledge()
  expect(store.locked).toBe(false)
})

it('refuses non-admins without loading drafts', async () => {
  const { server, store } = setup({ roles: ['WARD_MEMBER'] })
  await store.reload()
  expect(store.getSnapshot().notice).toBe('초안 편집은 병동 관리자만 할 수 있어요.')
  expect(server.requests).toHaveLength(0)
})

it('keeps a lost generation start locked and recovers the job by resending the same request', async () => {
  const { server, store, writes } = setup()
  await store.reload()
  // The server registers the job, then the response is lost.
  const handle = server.handle
  server.handle = async (input, init) => {
    const res = await handle(input, init)
    if (input.endsWith('/generation-jobs') && init?.method === 'POST') { server.handle = handle; throw new TypeError('network') }
    return res
  }
  expect(await store.startGeneration(true)).toBe(false)
  expect(store.getSnapshot().pendingStart).not.toBeNull()
  store.acknowledge()
  expect(store.locked).toBe(true)
  expect(await store.assign('n-1')).toBe(false)
  expect(await store.recoverGeneration()).toBe(true)
  const starts = writes().filter(r => r.path.endsWith('/generation-jobs'))
  expect(starts).toHaveLength(2)
  expect(starts[1]!.headers['idempotency-key']).toBe(starts[0]!.headers['idempotency-key'])
  expect(starts[1]!.headers['if-match']).toBe(starts[0]!.headers['if-match'])
  expect(starts[1]!.body).toEqual(starts[0]!.body)
  expect(store.getSnapshot().job?.jobId).toBe('j-1')
  expect(store.getSnapshot().pendingStart).toBeNull()
  expect(store.running).toBe(true)
})

it('ignores a late RUNNING poll after the job is known to have finished', async () => {
  const { server, store } = setup()
  await store.reload()
  await store.startGeneration(true)
  server.job = { ...server.job!, status: 'RUNNING', progressPercent: 50 }
  let release!: () => void
  const handle = server.handle
  server.handle = async (input, init) => {
    if (input.includes('/generation-jobs/j-1') && !input.endsWith('/cancel')) {
      const snapshot = json(200, { ...server.job! })
      await new Promise<void>(r => { release = r })
      return snapshot
    }
    return handle(input, init)
  }
  const poll = store.pollOnce()
  server.handle = handle
  server.completeJob()
  expect(await store.cancelGeneration()).toBe(false)
  await vi.waitFor(() => expect(store.getSnapshot().job?.status).toBe('COMPLETED'))
  release()
  await poll
  expect(store.getSnapshot().job?.status).toBe('COMPLETED')
  expect(store.running).toBe(false)
})

it('keeps polling after a non-terminal cancel answer supersedes an in-flight poll', async () => {
  const { server, store, timers } = setup()
  await store.reload()
  await store.startGeneration(true)
  timers.length = 0
  server.job = { ...server.job!, status: 'RUNNING', progressPercent: 30 }
  let release!: () => void
  const handle = server.handle
  server.handle = async (input, init) => {
    if (input.includes('/generation-jobs/j-1') && !input.endsWith('/cancel')) {
      const snapshot = json(200, { ...server.job! })
      await new Promise<void>(r => { release = r })
      return snapshot
    }
    if (input.endsWith('/cancel')) return json(202, { ...server.job!, status: 'RUNNING' }) // cancel signal stored only
    return handle(input, init)
  }
  const poll = store.pollOnce()
  expect(await store.cancelGeneration()).toBe(true)
  release(); await poll
  server.handle = handle
  server.job = { ...server.job!, status: 'CANCELLED', finishedAt: '2026-11-30T00:00:05Z' }
  expect(timers.length).toBeGreaterThan(0)
  timers.shift()!()
  await vi.waitFor(() => expect(store.getSnapshot().job?.status).toBe('CANCELLED'))
  expect(store.running).toBe(false)
})

it('drops a draft reload and candidate read that were already on the way when access was lost', async () => {
  const { store } = setup()
  await store.reload()
  // Candidates for a slot and a fresh reload are both in flight when the server refuses access elsewhere.
  store.selectSlot('s-1')
  const pending = store.reload()
  store.accessLost(new ApiError(403, 'WARD_ADMIN_REQUIRED'))
  expect(await pending).toBe(false)
  await vi.waitFor(() => expect(store.getSnapshot().candidatesLoading).toBe(false))
  expect(store.getSnapshot()).toMatchObject({ roster: null, ward: null, candidates: null, loading: false, notice: '초안 편집은 병동 관리자만 할 수 있어요.' })
})

it('drops a placement answer that arrives after access was lost', async () => {
  let release = () => {}
  let holding = false
  const { server, store } = setup({ hold: path => holding && path.includes('/slots/') && !path.endsWith('/validate') ? new Promise<void>(r => { release = r }) : undefined })
  await store.reload()
  store.selectSlot('s-1')
  await vi.waitFor(() => expect(store.getSnapshot().candidatesLoading).toBe(false))
  holding = true
  const placing = store.assign('n-1')
  await vi.waitFor(() => expect(server.requests.some(r => r.method !== 'GET' && r.path.includes('/slots/'))).toBe(true))
  store.accessLost(new ApiError(403, 'WARD_ADMIN_REQUIRED'))
  release()
  expect(await placing).toBe(false)
  expect(store.getSnapshot()).toMatchObject({ roster: null, ward: null, busy: false, notice: '초안 편집은 병동 관리자만 할 수 있어요.' })
})

describe('grid editing', () => {
  const eSlot = (server: FakeDraftServer, date: string, id: string) => server.roster!.slots.push({ ...server.roster!.slots[0]!, slotId: id, date, shiftTypeId: 't-e', shiftCode: 'E', shiftKind: 'EVENING', seniorRequired: false, status: 'UNFILLED', assignment: null })
  const place = (server: FakeDraftServer, slot: number, nurseId: string) => { const s = server.roster!.slots[slot]!; s.assignment = { nurseId, displayName: nurseId, locked: false }; s.status = 'FILLED'; server.bump() }

  it('moves a nurse from D to E on that date and locks the edited cell', async () => {
    const { server, store, writes } = setup()
    eSlot(server, `${MONTH}-01`, 's-e1'); place(server, 0, 'n-1')
    await store.reload()
    expect(await store.setCell('n-1', `${MONTH}-01`, 'E')).toBe(true)
    // One request: the server releases s-1 and places on s-e1 together.
    expect(writes().map(w => `${w.method} ${w.path.replace(/^.*\/slots\//, '')}`)).toEqual(['PUT s-e1/assignment'])
    expect(writes()[0]!.body).toEqual({ nurseId: 'n-1', locked: true, moveFromSlotId: 's-1' })
    const slots = store.getSnapshot().roster!.value.slots
    expect(slots.find(s => s.slotId === 's-e1')!.assignment?.nurseId).toBe('n-1')
    expect(slots.find(s => s.slotId === 's-1')!.assignment).toBeNull()
    expect(store.getSnapshot().notice).toContain('간호사에게는 공개본이 보여요')
  })

  it('states OFF like a shift type, apart from an unassigned cell, and lets a shift replace it', async () => {
    const { server, store, writes } = setup()
    place(server, 0, 'n-1')
    await store.reload()
    expect(store.getSnapshot().restDays).toEqual([])
    expect(await store.setOff('n-1', `${MONTH}-01`)).toBe(true)
    // The shift is released (its slot stays unfilled) and an explicit OF is saved.
    expect(writes().map(w => `${w.method} ${w.path.replace(/^.*\//, '')}`)).toEqual(['DELETE assignment', 'PUT rest-days'])
    expect(store.getSnapshot().restDays).toMatchObject([{ nurseId: 'n-1', date: `${MONTH}-01`, kind: 'OF' }])
    expect(store.getSnapshot().roster!.value.staffing.unfilled).toBeGreaterThan(0)
    expect(store.getSnapshot().notice).toContain('미충원')
    // Clearing the cell removes the OF and leaves it unassigned.
    expect(await store.setCell('n-1', `${MONTH}-01`, null)).toBe(true)
    expect(store.getSnapshot().restDays).toEqual([])
    expect(await store.setOff('n-1', `${MONTH}-01`)).toBe(true)
    // A shift on a stated OFF lifts the OF first, then places.
    expect(await store.setCell('n-1', `${MONTH}-01`, 'D')).toBe(true)
    expect(writes().slice(-2).map(w => `${w.method} ${w.path.replace(/^.*\//, '')}`)).toEqual(['PUT rest-days', 'PUT assignment'])
    expect(store.getSnapshot().restDays).toEqual([])
    expect(store.getSnapshot().roster!.value.slots[0]!.assignment?.nurseId).toBe('n-1')
  })

  it('fills every undecided day with OF in one request and keeps shifts and rest days', async () => {
    const { server, store, writes } = setup()
    place(server, 0, 'n-1')
    await store.reload()
    expect(await store.setOff('n-2', `${MONTH}-02`)).toBe(true)
    expect(await store.fillOff()).toBe(true)
    expect(writes().at(-1)!.path).toMatch(/\/rest-days\/fill-off$/)
    const rests = store.getSnapshot().restDays
    expect(rests.some(d => d.nurseId === 'n-1' && d.date === server.roster!.slots[0]!.date)).toBe(false)
    expect(rests.filter(d => d.nurseId === 'n-2' && d.date === `${MONTH}-02`)).toHaveLength(1)
    expect(store.getSnapshot().notice).toMatch(/^빈 칸 \d+개를 OF로 채웠어요\.$/)
    expect(await store.fillOff()).toBe(true)
    expect(store.getSnapshot().notice).toBe('채울 빈 칸이 없어요.')
  })

  it('turns a cell off, refuses a shift with no empty slot, and does nothing for the same code', async () => {
    const { server, store, writes } = setup()
    place(server, 0, 'n-1')
    await store.reload()
    expect(await store.setCell('n-1', `${MONTH}-01`, 'D')).toBe(true)
    expect(writes()).toHaveLength(0)
    expect(await store.setCell('n-1', `${MONTH}-01`, 'E')).toBe(false)
    expect(store.getSnapshot().notice).toContain('필요 인원이 이미 다 찼어요')
    expect(writes()).toHaveLength(0)
    expect(await store.setCell('n-1', `${MONTH}-01`, null)).toBe(true)
    expect(writes().map(w => w.method)).toEqual(['DELETE'])
  })

  it('keeps the old shift when the server refuses the new one', async () => {
    const { server, store, writes } = setup()
    eSlot(server, `${MONTH}-01`, 's-e1'); place(server, 0, 'n-1')
    await store.reload()
    server.blocked['n-1'] = [{ code: 'NIGHT_REST', severity: 'HARD', message: 'Night 다음 날에는 휴식이 필요합니다.' }]
    expect(await store.setCell('n-1', `${MONTH}-01`, 'E')).toBe(false)
    expect(store.getSnapshot().violations[0]?.message).toContain('휴식')
    // Nothing was released: no DELETE, and the reloaded draft still has the nurse on D.
    expect(writes().map(w => w.method)).toEqual(['PUT'])
    expect(store.getSnapshot().roster!.value.slots.find(s => s.slotId === 's-1')!.assignment?.nurseId).toBe('n-1')
  })

  it('picks an empty slot of the nurse\'s own team from the staff list, even with no shift yet this month', async () => {
    const { server, store, writes } = setup()
    eSlot(server, `${MONTH}-01`, 's-eb'); eSlot(server, `${MONTH}-01`, 's-ea')
    server.roster!.slots.find(s => s.slotId === 's-eb')!.teamId = 't-b'
    server.roster!.slots.find(s => s.slotId === 's-ea')!.teamId = 't-a'
    server.bump()
    server.staffTeams = { 'n-1': 't-a' }
    await store.reload()
    expect(store.getSnapshot().nurseTeams).toEqual({ 'n-1': 't-a' })
    expect(await store.setCell('n-1', `${MONTH}-01`, 'E')).toBe(true)
    expect(writes()[0]!.path).toMatch(/\/slots\/s-ea\/assignment$/)
  })

  it('opens a revision draft on the first edit of a published month, and drops it on discard', async () => {
    const { server, store, writes } = setup({ draft: false })
    server.published = true
    await store.reload()
    expect(store.getSnapshot()).toMatchObject({ noDraft: true, publishedExists: true, publishedRosterId: 'p-1' })
    await store.setCell('n-1', `${MONTH}-01`, null)
    expect(writes()[0]).toMatchObject({ method: 'POST' })
    expect(store.getSnapshot().roster?.value.rosterId).toBe('r-1')
    expect(await store.discardDraft()).toBe(true)
    expect(writes().at(-1)).toMatchObject({ method: 'DELETE', path: expect.stringMatching(/\/rosters\/r-1$/) })
    expect(store.getSnapshot()).toMatchObject({ roster: null, noDraft: true, publishedExists: true })
    expect(store.getSnapshot().notice).toContain('공개본이 그대로 유지돼요')
  })
})
