import { useShellWard } from '../ui/WardNav'
import { RosterSettingsPanel, SETTINGS_PANELS, type SettingsPanel } from './RosterSettingsPanel'
import { DemandEditor } from '../draft/DemandEditor'
import { useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react'
import { Link, useSearchParams } from 'react-router'
import { createDraftApi, type Diagnostic, type Slot } from '../draft/draftApi'
import { DraftReviewStore, type ReviewState } from '../draft/DraftReviewStore'
import { DraftRosterStore, slotOrder, type DraftState } from '../draft/DraftRosterStore'
import { STEPS, currentStep, dayLabel, monthLabel, problemSlots, type Problem } from '../draft/flow'
import { monthDates, shiftTime } from '../roster/calendar'
import { moveMonth, validMonth } from '../roster/PublishedRosterStore'
import { useSessionManager } from '../session/SessionContext'
import { ShiftChip } from '../ui/ShiftChip'
import { ConfirmDialog, DetailedChecks, PrepareCard, ProblemList, ReadinessList, blockingItems } from './DraftReviewPanel'
import { PendingOffRequestsCard, UnmetOffRequestsCard, useDraftOffRequests, type DraftOffRequests } from './DraftOffRequests'
import { createOffRequestApi } from '../api/offRequestApi'
import { dayTotals } from '../draft/offRequests'
import { datesOf } from '../draft/requirementTemplate'
import '../offrequest/off-requests.css'
import '../draft/draft-roster.css'

export function DraftRosterPage({ wardId }: { wardId: string }) {
  const manager = useSessionManager()
  const shellWard = useShellWard()
  const [api] = useState(() => createDraftApi((path, init) => manager.authorizedFetch(path, init), wardId))
  const [params, setParams] = useSearchParams()
  const panel = params.get('panel') ?? ''
  const openPanel = (name: SettingsPanel | string, view?: string | null) => setParams({ month: state.month, panel: name, ...(view ? {view} : {}) }, { replace: true })
  const [store] = useState(() => new DraftRosterStore(wardId, api, manager.api, { month: params.get('month') ?? undefined }))
  const state = useSyncExternalStore(store.subscribe, store.getSnapshot)
  const [review] = useState(() => new DraftReviewStore(api, store))
  const reviewState = useSyncExternalStore(review.subscribe, review.getSnapshot)
  // The roster the confirm dialog was opened for: a published or replaced draft closes it by itself.
  const [confirmFor, setConfirmFor] = useState<string | null>(null)
  // Bumped by the page's refresh so cards that load their own data (the requirement template) load again.
  const [reloadTick, setReloadTick] = useState(0)
  const [offApi] = useState(() => createOffRequestApi((path, init) => manager.authorizedFetch(path, init), wardId))
  const offRequests = useDraftOffRequests(offApi, state.month, reloadTick)
  // A decision changes what placing honors, so placing, editing, publishing and the month wait until it is saved
  // and the draft has been read again.
  const [offSettling, setOffSettling] = useState(false)
  const off = { ...offRequests, decide: async (requestId: string, action: 'confirm' | 'reject') => {
    setOffSettling(true)
    try {
      const ok = await offRequests.decide(requestId, action)
      if (ok) await refresh()
      return ok
    } finally { setOffSettling(false) }
  } }
  useEffect(() => { store.activate(); void store.reload(); return () => store.dispose() }, [store])
  useEffect(() => { review.activate(); return () => review.dispose() }, [review])
  // Review sections follow the loaded revision: any edit, generation result or conflict reload re-reads them.
  const rosterId = state.roster?.value.rosterId, etag = state.roster?.etag, revision = state.roster?.value.revision
  const showPrepare = !!state.ward && !state.loading && state.noDraft
  // Refresh re-reads the review sections too, even for an unchanged revision (e.g. after a failed check).
  const refresh = async () => {
    setReloadTick(t => t + 1)
    await store.reload()
    const s = store.getSnapshot(), r = s.roster
    if (r) void review.load(r.value.rosterId, r.etag, r.value.revision, true)
    else if (s.ward && s.noDraft) void review.loadWard()
  }
  useEffect(() => {
    if (rosterId && etag && revision !== undefined) void review.load(rosterId, etag, revision)
    else if (showPrepare) void review.loadWard()
  }, [review, rosterId, etag, revision, showPrepare, state.month])
  // A confirm waiting to be recovered is handled on the page, not in the dialog.
  const awaitingRecovery = !!reviewState.pendingConfirm && !reviewState.confirming
  const confirming = !!rosterId && confirmFor === rosterId && !awaitingRecovery
  const running = store.running
  const locked = store.locked || offSettling
  const monthLocked = state.busy || state.uncertain || state.held || running || offSettling
  // The published banner belongs to the month it was published for; another month starts from its own state.
  const publishedHere = reviewState.published?.month === state.month ? reviewState.published : null
  const step = currentStep({ roster: state.roster?.value ?? null, running, confirming, published: !!publishedHere && !state.roster })
  const badge = publishedHere && !state.roster ? '공개됨' : state.roster ? (state.publishedExists ? '수정 초안 작성 중' : '작성 중') : state.noDraft ? (state.publishedExists ? '공개됨' : '초안 없음') : null
  const month = Number(state.month.slice(5, 7))

  return <main className="page off-page off-page-admin draft-page" onClickCapture={event => { const link = (event.target as HTMLElement).closest('a'); if (!link) return; const url = new URL(link.href); const target = url.pathname.split('/').pop() ?? ''; if (url.origin === window.location.origin && SETTINGS_PANELS.some(p => p === target)) { event.preventDefault(); openPanel(target,url.searchParams.get('view')) } }}>
    {params.get('entry') === '1' && panel ? <>{shellWard?.roles.includes('WARD_ADMIN') ? <RosterSettingsPanel key={panel} panel={panel} wardId={wardId} month={state.month} onClose={()=>setParams({month:state.month},{replace:true})} /> : shellWard ? <p role="alert">관리 권한 또는 세션이 변경됐어요.</p> : <p role="status">설정 권한을 확인하고 있어요…</p>}</> : <div className="off-main draft-main">
      <header className="draft-header">
        <div className="draft-title">
          <h1>{monthLabel(state.month)} 월간 근무표 관리</h1>
          {badge && <span className={`draft-status draft-status-${badge === '공개됨' ? 'published' : badge === '초안 없음' ? 'none' : 'draft'}`}>{badge}</span>}
          {state.ward && <p className="off-subtitle">{publishedHere || state.publishedExists ? '공개본은 간호사에게 그대로 보여요. 수정 초안은 다시 공개할 때까지 관리자에게만 보여요.' : '간호사에게는 공개하기 전까지 아무것도 보이지 않아요.'}</p>}
        </div>
        <div className="roster-month draft-month">
          <button type="button" className="month-arrow" disabled={monthLocked || !validMonth(moveMonth(state.month, -1))} onClick={() => store.selectMonth(moveMonth(state.month, -1))} aria-label="이전 달">‹</button>
          <label className="month-picker"><span className="month-title month-title-small" aria-hidden="true">다른 달</span><input aria-label="대상 월" type="month" min="0001-01" max="9999-12" value={state.month} disabled={monthLocked} onChange={e => store.selectMonth(e.target.value)} /></label>
          <button type="button" className="month-arrow" disabled={monthLocked || !validMonth(moveMonth(state.month, 1))} onClick={() => store.selectMonth(moveMonth(state.month, 1))} aria-label="다음 달">›</button>
          <button type="button" className="icon-button" aria-label="새로고침" title="새로고침" disabled={state.busy || state.loading || running || offSettling} onClick={() => void refresh()}><span aria-hidden="true">↻</span></button>
        </div>
      </header>
      {state.ward && <><fieldset className="admin-fields" disabled={monthLocked}><legend className="sr-only">월간 근무표 설정 작업</legend><nav className="roster-setup-groups" aria-label="근무표 설정">
        <section><h2>1 기본 설정</h2><p className="setup-hint">병동에 한 번 정해 두면 매달 그대로 써요.</p><div className="setup-buttons"><button className="secondary" onClick={()=>openPanel('staff')}>구성원·팀</button><button className="secondary" onClick={()=>openPanel('schedule-settings')}>근무 유형</button><button className="secondary" onClick={()=>openPanel('rules')}>근무 규칙</button><button className="secondary" onClick={()=>openPanel('team-demand')}>팀별 필요 인원</button></div></section>
        <section><h2>2 이번 달 조정</h2><p className="setup-hint">{month}월에만 적용돼요. 바꾸면 다음 자동배치에 반영돼요.</p><div className="setup-buttons"><button className="secondary" onClick={()=>openPanel('demand')}>날짜별 인원</button><button className="secondary" onClick={()=>openPanel('absences')}>승인 휴가</button><button className="secondary" onClick={()=>openPanel('holiday-settings')}>휴일·목표시간</button><button className="secondary" onClick={()=>openPanel('off-requests')}>희망 오프</button><button className="secondary" onClick={()=>openPanel('night-settings')}>Night 전담</button><button className="secondary" onClick={()=>openPanel('rules')}>지원근무</button></div></section>
        <section><h2>3 자동배치·검토</h2><p className="setup-hint">설정을 마치면 아래에서 자동배치하고, 문제 칸을 고친 뒤 공개해요.</p><a className="button" href="#roster-placement">편성·공개로 이동</a></section>
      </nav></fieldset><Stepper step={step} /></>}
      {state.ward && SETTINGS_PANELS.some(p=>p===panel) && <RosterSettingsPanel key={`${panel}:${params.get('view') ?? ''}`} panel={panel} wardId={wardId} month={state.month} onNavigate={openPanel}
        onClose={()=>{ setParams({month:state.month},{replace:true});void refresh() }}>
        {panel === 'demand' ? (state.roster
          ? <DemandEditor key={state.roster.etag} wardId={wardId} month={state.month} roster={state.roster} teams={state.teams} disabled={locked || state.conflict} onSaved={refresh} />
          : <p className="empty-state">{month}월 초안을 먼저 만들면 날짜별 필요 인원을 정할 수 있어요.</p>) : undefined}
      </RosterSettingsPanel>}

      {state.loading && <p role="status">근무표를 불러오고 있어요…</p>}
      {state.busy && <p role="status">처리하고 있어요. 잠시 기다려 주세요.</p>}
      {state.notice && <p role={state.error ? 'alert' : 'status'} className={state.error ? 'error draft-banner' : 'notice draft-banner'}>{state.notice}</p>}
      {state.violations.length > 0 && <Diagnostics title="처리하지 못한 이유" items={state.violations} />}

      {state.pendingStart && <section className="card draft-conflict" aria-label="자동배치 확인 필요">
        <h2>자동배치가 시작됐는지 확인이 필요해요</h2>
        <p>응답을 받지 못해 편집을 잠시 막아 두었어요. 아래 버튼을 누르면 이미 시작된 배치를 찾아 이어서 보여 줘요. 두 번 시작되지 않아요.</p>
        <button type="button" disabled={state.loading || state.busy} onClick={() => void store.recoverGeneration()}>자동배치 결과 다시 확인</button>
      </section>}
      {!state.pendingStart && (state.uncertain || state.conflict) && <section className="card draft-conflict" aria-label="최신 근무표 확인">
        <h2>{state.conflict ? '다른 곳에서 근무표가 먼저 바뀌었어요' : '방금 한 작업이 저장됐는지 확인이 필요해요'}</h2>
        <p>{state.conflict ? '최신 근무표를 불러왔어요. 바뀐 내용을 확인한 뒤 다시 해 주세요.' : '이미 저장됐을 수 있어요. 최신 근무표에서 결과를 확인한 뒤 이어서 해 주세요.'}</p>
        <button type="button" disabled={state.loading || state.busy} onClick={() => store.acknowledge()}>최신 근무표를 확인했어요</button>
      </section>}
      {/* Shown whatever the draft reload returns: after an unanswered confirm the draft may already be gone (published). */}
      {reviewState.pendingConfirm && <section className="card draft-conflict" aria-label="공개 결과 확인 필요">
        <h2>{monthLabel(reviewState.pendingConfirm.month)} 근무표가 공개됐는지 확인이 필요해요</h2>
        {reviewState.notice && <p role="alert">{reviewState.notice}</p>}
        <p>응답을 받지 못해 편집과 월 이동을 잠시 막아 두었어요. 아래 버튼을 누르면 처음 요청의 결과를 다시 받아요. 두 번 공개되지 않아요.</p>
        <button type="button" disabled={reviewState.confirming} onClick={() => void review.recoverConfirm()}>확정 결과 다시 확인</button>
      </section>}
      {publishedHere && <section className="card draft-published" aria-label="공개 완료">
        <h2>{monthLabel(publishedHere.month)} 근무표를 공개했어요</h2>
        <p>간호사 달력에 바로 보여요. 고칠 일이 생기면 수정 초안을 만들어 다시 공개하면 돼요.</p>
        <div className="actions"><button type="button" disabled={monthLocked || !validMonth(moveMonth(state.month, 1))} onClick={() => store.selectMonth(moveMonth(state.month, 1))}>{Number(moveMonth(state.month, 1).slice(5, 7))}월 근무표 만들기</button><Link className="button secondary" to={`/wards/${encodeURIComponent(wardId)}/published-roster?${new URLSearchParams({ month: publishedHere.month })}`}>공개 근무표 보기</Link><button type="button" className="link" onClick={() => review.clearPublished()}>닫기</button></div>
      </section>}

      {showPrepare && !publishedHere && <PrepareCard state={reviewState} wardId={wardId} month={state.month} revising={state.publishedExists}
        disabled={locked || state.conflict || review.holding} onCreate={() => void store.createDraft()} />}
      {showPrepare && !publishedHere && <PendingOffRequestsCard off={off} wardId={wardId} month={state.month} disabled={locked} />}
      {state.roster && state.roster.value.slots.length === 0 && panel !== 'demand' && <DemandEditor key={state.roster.etag} wardId={wardId} month={state.month} roster={state.roster} teams={state.teams} disabled={locked || state.conflict} onSaved={refresh} />}
      {state.roster && state.roster.value.slots.length > 0 && <DraftContent key={`content-${state.roster.value.rosterId}`} wardId={wardId} state={state} store={store} review={reviewState} locked={locked || state.conflict} running={running}
        off={off}
        onConfirm={() => setConfirmFor(state.roster!.value.rosterId)} confirmDisabled={(locked && !state.held) || state.conflict || reviewState.loading || !reviewState.check || reviewState.loadedFor !== `${state.roster.value.rosterId}:${state.roster.etag}`} month={month} />}
      {state.roster && state.roster.value.slots.length > 0 && !running && reviewState.loadedFor === `${state.roster.value.rosterId}:${state.roster.etag}` && <DetailedChecks key={`details-${state.roster.value.rosterId}`} state={reviewState} wardId={wardId} month={state.month} />}
      {confirming && state.roster && <ConfirmDialog roster={state.roster} review={review} state={reviewState} teams={state.teams} editLocked={(locked && !state.held) || state.conflict} onClose={() => setConfirmFor(null)}
        onGoToSlot={slotId => { setConfirmFor(null); store.selectSlot(slotId) }} />}
    </div>}
  </main>
}

function Stepper({ step }: { step: number }) {
  return <ol className="draft-stepper" aria-label="근무표 만들기 단계">{STEPS.map((label, i) => {
    const status = i < step ? 'done' : i === step ? 'current' : 'todo'
    return <li key={label} className={`draft-step draft-step-${status}`} aria-current={status === 'current' ? 'step' : undefined}>
      <span className="draft-step-num" aria-hidden="true">{status === 'done' ? '✓' : i + 1}</span><span>{label}</span>{status === 'done' && <span className="sr-only"> (완료)</span>}
    </li>
  })}</ol>
}

function Diagnostics({ title, intro, items }: { title: string; intro?: string; items: Diagnostic[] }) {
  return <section className="card draft-diagnostics" aria-label={title}><h2>{title}</h2>{intro && <p>{intro}</p>}<details open={items.length <= 5}><summary>진단 {items.length}건 보기</summary><ul>{items.map((d, i) => <li key={`${d.code}-${d.affectedDate ?? ''}-${i}`} className={d.severity === 'HARD' ? 'draft-hard' : 'draft-soft'}>
    <span className="draft-badge">{d.severity === 'HARD' ? '꼭 지킬 규칙' : '참고'}</span>{d.affectedDate && <time dateTime={d.affectedDate}>{dayLabel(d.affectedDate)}</time>}<span>{d.message}</span>
  </li>)}</ul></details></section>
}

const slotLabel = (slot: Slot, team: string | null) =>
  `${dayLabel(slot.date)} ${team ? `${team} ` : ''}${slot.shiftCode} ${slot.assignment ? slot.assignment.displayName : '빈 칸'}${slot.seniorRequired ? ' 선임 필요' : ''}${slot.assignment?.locked ? ' 고정' : ''}`

function DraftContent({ wardId, state, store, review, locked, running, onConfirm, confirmDisabled, month, off }: {
  wardId: string; state: DraftState; store: DraftRosterStore; review: ReviewState; locked: boolean; running: boolean; onConfirm: () => void; confirmDisabled: boolean; month: number
  off: DraftOffRequests
}) {
  const roster = state.roster!.value
  const [onlyProblems, setOnlyProblems] = useState(false)
  const [filter, setFilter] = useState('all')
  const slots = useMemo(() => [...roster.slots].sort(slotOrder), [roster.slots])
  const placed = slots.some(s => s.assignment)
  const fresh = review.loadedFor === `${roster.rosterId}:${state.roster!.etag}`
  const problems = useMemo(() => fresh ? problemSlots(review.check, review.affected, slots) : [], [fresh, review.check, review.affected, slots])
  const problemIds = new Set(problems.map(p => p.slotId))
  const shortNurses = new Set(review.check?.hourShortfalls.items.map(n => n.nurseId))
  const visible = slots.filter(s => filter === 'general' ? !s.assignment && !s.seniorRequired
    : filter === 'senior' ? !s.assignment && s.seniorRequired
    : filter === 'hours' ? !!s.assignment && shortNurses.has(s.assignment.nurseId)
    : !onlyProblems || problemIds.has(s.slotId) || !s.assignment)
  const byDate = new Map<string, Slot[]>()
  for (const slot of visible) byDate.set(slot.date, [...(byDate.get(slot.date) ?? []), slot])
  const selected = slots.find(s => s.slotId === state.selectedSlotId) ?? null
  const teamName = (slot: Slot) => slot.teamId ? state.teams[slot.teamId] ?? '삭제된 팀' : null
  const unfilled = roster.staffing.unfilled
  return <>
    {/* Readiness for placing: undecided preferred days off are settled before the first auto placement. */}
    {!placed && !running && <PendingOffRequestsCard off={off} wardId={wardId} month={roster.month} disabled={locked} />}
    <GenerationCard wardId={wardId} state={state} store={store} review={review} locked={locked} running={running} placed={placed} />
    {state.review.length > 0 && <Diagnostics title="자동배치 결과에서 확인할 내용" intro="배치는 끝났어요. 공개하기 전에 아래 날짜를 한 번 살펴봐 주세요." items={state.review} />}
    <>
      <section className="card draft-summary" aria-label="초안 요약">
        <ul className="draft-chips">
          <li>필요 <strong>{roster.staffing.required}</strong></li>
          <li>배치 <strong>{roster.staffing.assigned}</strong></li>
          <li className={unfilled ? 'draft-chip-warn' : ''}>빈 칸 <strong>{unfilled}</strong>{roster.staffing.seniorUnfilled ? ` (선임 ${roster.staffing.seniorUnfilled})` : ''}</li>
          <li>고정 <strong>{slots.filter(s => s.assignment?.locked).length}</strong></li>
        </ul>
        {roster.needsRevalidation && <p role="status">근무 설정·구성원·희망 오프가 바뀌어 배치를 다시 확인해야 해요.</p>}
        <div className="draft-primary-row">
          <label className="check"><input type="checkbox" checked={onlyProblems} onChange={e => setOnlyProblems(e.target.checked)} />문제 칸만 보기</label>
          <button type="button" disabled={confirmDisabled || running} onClick={onConfirm}>공개 전 확인</button>
        </div>
        {review.failed.includes('check') ? <p role="alert" className="error">공개 전 확인 항목을 불러오지 못했어요. 새로고침해 주세요.</p>
          : <p className="notice">공개 전 확인에서 남은 빈 칸을 확인하고 {month}월 근무표를 공개해요.</p>}
      </section>
      <div className="draft-filter-bar" aria-label="진단별 보기">
        <button className="secondary" aria-pressed={filter === 'all'} onClick={() => setFilter('all')}>전체 보기</button>
        <button className="secondary" aria-pressed={filter === 'general'} onClick={() => setFilter('general')}>일반 미충원 {review.check?.generalUnfilled.count ?? 0}</button>
        <button className="secondary" aria-pressed={filter === 'senior'} onClick={() => setFilter('senior')}>선임 부족 {review.check?.seniorUnfilled.count ?? 0}</button>
        <button className="secondary" aria-pressed={filter === 'hours'} onClick={() => setFilter('hours')}>목표시간 미달 {review.check?.hourShortfalls.count ?? 0}</button>
      </div>
      <div className="draft-workspace" id="roster-placement">
        <div className="draft-month-table" tabIndex={0} aria-label="월간 편성표 가로 스크롤"><table>
          <caption className="sr-only">간호사별 월간 편성표</caption>
          <thead><tr><th>간호사</th>{datesOf(roster.month).map(d => <th key={d}>{Number(d.slice(-2))}</th>)}</tr></thead>
          <tbody>{state.nurses.filter(n => n.eligible || slots.some(s => s.assignment?.nurseId === n.nurseId)).map(n => <tr key={n.nurseId}>
            <th scope="row">{n.displayName}</th>{datesOf(roster.month).map(d => <td key={d}>{visible.filter(s => s.date === d && s.assignment?.nurseId === n.nurseId).map(s => <button className="link" key={s.slotId} disabled={running} aria-label={`${n.displayName} ${d} ${s.shiftCode} 수정`} onClick={() => store.selectSlot(s.slotId)}><ShiftChip code={s.shiftCode} /></button>)}</td>)}
          </tr>)}<tr><th scope="row">미충원</th>{datesOf(roster.month).map(d => <td key={d}>{visible.some(s => s.date === d && !s.assignment) && <button className="link" disabled={running} aria-label={`${d} 미충원 수정`} onClick={() => store.selectSlot(visible.find(s => s.date === d && !s.assignment)!.slotId)}>{visible.filter(s => s.date === d && !s.assignment).length}</button>}</td>)}</tr></tbody>
        </table></div>
        <div className="draft-calendar" aria-label={`${monthLabel(roster.month)} 초안 달력`}>
          {['일', '월', '화', '수', '목', '금', '토'].map(day => <span className="roster-weekday" key={day}>{day}</span>)}
          {monthDates(roster.month).map((date, i) => date === null ? <span key={`blank-${i}`} /> : <div className="draft-day" key={date}>
            <span className="draft-day-number">{Number(date.slice(-2))}</span><DayTotals slots={slots} date={date} /><details open={(byDate.get(date) ?? []).some(s => s.slotId === state.selectedSlotId)}><summary>배치 {byDate.get(date)?.length ?? 0}칸</summary>
            {(byDate.get(date) ?? []).map(slot => <button type="button" key={slot.slotId} className={`draft-slot${slot.assignment ? '' : ' draft-slot-empty'}`} aria-pressed={slot.slotId === state.selectedSlotId}
              aria-label={slotLabel(slot, teamName(slot))} disabled={running} onClick={() => store.selectSlot(slot.slotId === state.selectedSlotId ? null : slot.slotId)}>
              <ShiftChip code={slot.shiftCode} />{teamName(slot) && <span className="draft-team">{teamName(slot)}</span>}<span>{slot.assignment ? slot.assignment.displayName : '빈 칸'}</span>{slot.assignment?.locked && <span aria-hidden="true">🔒</span>}{slot.seniorRequired && <span className="draft-senior" aria-hidden="true">선임</span>}
            </button>)}
            </details>
          </div>)}
        </div>
        <aside className="draft-panel">
          {placed && <UnmetOffRequestsCard off={off} slots={slots} disabled={running} onSelect={id => store.selectSlot(id)} />}
          {selected && <SlotPanel key={selected.slotId} slot={selected} team={teamName(selected)} state={state} store={store} locked={locked} timeZone={roster.timeZone} problems={problems} />}
          <ProblemList problems={problems} violations={fresh ? review.check?.blockingViolations ?? [] : []} teams={state.teams} selectedSlotId={state.selectedSlotId} disabled={running} onSelect={id => store.selectSlot(id)} />
        </aside>
      </div>
    </>
  </>
}

/** The day's placed / required count per shift code, under the day's slots (all slots, whatever the filter shows). */
function DayTotals({ slots, date }: { slots: readonly Slot[]; date: string }) {
  const totals = dayTotals(slots, date)
  if (totals.length === 0) return null
  const text = totals.map(t => `${t.code} ${t.assigned}/${t.required}`).join(' · ')
  return <p className="draft-day-totals" aria-label={`${dayLabel(date)} 인원 ${text}`}>{totals.map(t => <span key={t.code} className={t.assigned < t.required ? 'draft-day-short' : ''}>{t.code} {t.assigned}/{t.required}</span>)}</p>
}

/** Step 2, and a secondary "run again" once people are placed. */
function GenerationCard({ wardId, state, store, review, locked, running, placed }: {
  wardId: string; state: DraftState; store: DraftRosterStore; review: ReviewState; locked: boolean; running: boolean; placed: boolean
}) {
  const [preserve, setPreserve] = useState(true)
  const [asking, setAsking] = useState(false)
  const job = state.job
  const lockedCount = state.roster!.value.slots.filter(s => s.assignment?.locked).length
  const precheck = review.precheck
  const must = precheck ? blockingItems(precheck.items) : []
  if (running) return <section className="card draft-step-card draft-generation" aria-label="자동배치">
    <h2>자동배치하고 있어요</h2>
    <div className="draft-job" role="status" aria-live="polite">
      <progress max={100} value={job?.progressPercent ?? 0} aria-label="자동배치 진행률" />
      <p>{job?.status === 'QUEUED' ? '곧 시작해요.' : `${job?.progressPercent ?? 0}% 진행됐어요.`} 진행 중에는 초안을 고칠 수 없어요.</p>
    </div>
    <button type="button" className="secondary" disabled={state.busy} onClick={() => void store.cancelGeneration()}>자동배치 취소</button>
    <p className="notice">취소하면 기존 배치는 그대로 남아요.</p>
  </section>
  const startLabel = placed ? '다시 자동배치' : '자동배치 시작'
  return <section className={`card draft-generation${placed ? ' draft-generation-compact' : ' draft-step-card'}`} aria-label="자동배치">
    {!placed && <>
      <h2>필요 인원 {state.roster!.value.staffing.required}칸을 자동으로 채워요</h2>
      <p className="draft-lead">근무 규칙, 승인된 휴가와 희망 오프를 지키며 배치해요. 결과는 공개 전까지 관리자에게만 보여요.</p>
      <p className="notice">자동배치 대신 아래 달력에서 칸을 골라 직접 배치할 수도 있어요.</p>
    </>}
    {must.length > 0 && <div role="alert" className="error"><p>자동배치 전에 설정할 항목이 있어요.</p><ReadinessList items={precheck!.items} wardId={wardId} month={state.roster!.value.month} /></div>}
    {!asking ? <div className="draft-primary-row">
      {placed && <p>배치를 처음부터 다시 하고 싶다면</p>}
      <button type="button" className={placed ? 'secondary' : ''} disabled={locked || must.length > 0} onClick={() => setAsking(true)}>{startLabel}</button>
    </div> : <div className="draft-confirm" role="group" aria-label="자동배치 시작 확인">
      {placed && <label className="check"><input type="checkbox" checked={preserve} disabled={locked} onChange={e => setPreserve(e.target.checked)} />고정한 배치는 그대로 두기</label>}
      <p>{!placed ? '빈 칸을 모두 자동으로 채워요.' : preserve ? `고정한 ${lockedCount}칸을 빼고 지금 배치를 지운 뒤 다시 채워요.` : '고정 여부와 관계없이 지금 배치를 모두 지우고 다시 채워요.'}</p>
      <div className="actions"><button type="button" disabled={locked} onClick={() => { setAsking(false); void store.startGeneration(preserve) }}>시작</button><button type="button" className="secondary" onClick={() => setAsking(false)}>취소</button></div>
    </div>}
  </section>
}

function SlotPanel({ slot, team, state, store, locked, timeZone, problems }: { slot: Slot; team: string | null; state: DraftState; store: DraftRosterStore; locked: boolean; timeZone: string; problems: Problem[] }) {
  const panel = useRef<HTMLElement>(null)
  useEffect(() => { panel.current?.focus() }, [])
  const [showBlocked, setShowBlocked] = useState(false)
  const candidates = state.candidates?.slotId === slot.slotId ? state.candidates.items : null
  const allowed = candidates?.filter(c => c.allowed && c.nurseId !== slot.assignment?.nurseId) ?? []
  const blocked = candidates?.filter(c => !c.allowed && c.nurseId !== slot.assignment?.nurseId) ?? []
  const index = problems.findIndex(p => p.slotId === slot.slotId)
  const next = problems.length === 0 ? null : problems[(index + 1) % problems.length]!
  return <section ref={panel} tabIndex={-1} className="card draft-slot-panel" aria-label="선택한 근무 칸">
    <h2>{dayLabel(slot.date)} <ShiftChip code={slot.shiftCode} />{team && <span className="draft-team">{team}</span>}</h2>
    <p>{shiftTime(slot.startAt, slot.endAt, timeZone)}{slot.seniorRequired && ' · 선임 필요'}</p>
    {problems.filter(p => p.kind === 'rule' && p.slotId === slot.slotId).map((p, i) => <p key={i} role="alert" className="error">이 칸의 배치가 공개를 막는 규칙에 어긋나요: {p.message} 배치를 바꾸거나 해제해 주세요.</p>)}
    {slot.assignment ? <div className="draft-current">
      <p>지금 배치: <strong>{slot.assignment.displayName}</strong>{slot.assignment.locked && ' · 고정'}</p>
      <div className="actions">
        <button type="button" className="secondary" disabled={locked} onClick={() => void store.toggleLock()}>{slot.assignment.locked ? '고정 해제' : '고정'}</button>
        <button type="button" className="secondary" disabled={locked} onClick={() => void store.unassign()}>배치 해제</button>
      </div>
      <p className="notice">고정한 배치는 다시 자동배치해도 바뀌지 않아요.</p>
    </div> : <p>아직 아무도 배치되지 않은 칸이에요.</p>}
    <h3>{slot.assignment ? '다른 간호사로 바꾸기' : '배치할 간호사'}</h3>
    {state.candidatesLoading && <p role="status">배치할 수 있는 간호사를 확인하고 있어요…</p>}
    {candidates && allowed.length === 0 && <p>지금 배치할 수 있는 간호사가 없어요. 아래 이유를 확인해 주세요.</p>}
    <ul className="draft-candidates" aria-label="배치 가능한 간호사">{allowed.map(c => <li key={c.nurseId}>
      <div><strong>{c.displayName}</strong>{c.soft.map((d, i) => <span key={i} className="notice draft-warning">참고: {d.message}</span>)}</div>
      <button type="button" disabled={locked} onClick={() => void store.assign(c.nurseId)}>배치</button>
    </li>)}</ul>
    {blocked.length > 0 && <>
      <button type="button" className="link" aria-expanded={showBlocked} onClick={() => setShowBlocked(v => !v)}>배치할 수 없는 {blocked.length}명 {showBlocked ? '숨기기' : '이유 보기'}</button>
      {showBlocked && <ul className="draft-candidates draft-blocked" aria-label="배치할 수 없는 간호사">{blocked.map(c => <li key={c.nurseId}>
        <div><strong>{c.displayName}</strong>{c.hard.map((d, i) => <span key={i} className="draft-reason">{d.message}</span>)}</div>
      </li>)}</ul>}
    </>}
    {state.demoMode && <p className="notice">시연 모드예요. 가상 간호사가 후보에 들어 있어요.</p>}
    <div className="actions">
      {next && next.slotId !== slot.slotId && <button type="button" disabled={locked} onClick={() => store.selectSlot(next.slotId)}>다음 문제 칸</button>}
      <button type="button" className="secondary" onClick={() => store.selectSlot(null)}>닫기</button>
    </div>
  </section>
}
