import { useShellWard } from '../ui/WardNav'
import { RosterSettingsPanel, SETTINGS_PANELS, type SettingsPanel } from './RosterSettingsPanel'
import { DemandEditor } from '../draft/DemandEditor'
import { useEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react'
import { Link, useSearchParams } from 'react-router'
import { createDraftApi, type Diagnostic, type Slot } from '../draft/draftApi'
import { DraftReviewStore, type ReviewState } from '../draft/DraftReviewStore'
import { DraftRosterStore, slotOrder, type DraftState } from '../draft/DraftRosterStore'
import { dayLabel, monthLabel, problemSlots, type Problem } from '../draft/flow'
import { shiftTime } from '../roster/calendar'
import { moveMonth, validMonth } from '../roster/PublishedRosterStore'
import { useSessionManager } from '../session/SessionContext'
import { ShiftChip } from '../ui/ShiftChip'
import { ConfirmDialog, DetailedChecks, PrepareCard, ProblemList, ReadinessList, blockingItems } from './DraftReviewPanel'
import { PendingOffRequestsCard, UnmetOffRequestsCard, useDraftOffRequests, type DraftOffRequests } from './DraftOffRequests'
import { createOffRequestApi } from '../api/offRequestApi'
import { RosterGrid, type Cell, type GridAbsence } from '../draft/RosterGrid'
import { createPublishedRosterApi, type WardCalendar } from '../api/publishedRosterApi'
import { createRevisionApi, type RevisionHistory } from '../api/revisionApi'
import { readJson } from '../api/http'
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
  // A publish closes the dialog for good: the next edit may open a revision draft under the same id (demo mode).
  const [seenPublished, setSeenPublished] = useState(reviewState.published)
  if (seenPublished !== reviewState.published) { setSeenPublished(reviewState.published); if (reviewState.published) setConfirmFor(null) }
  const confirming = !!rosterId && confirmFor === rosterId && !awaitingRecovery
  const running = store.running
  const locked = store.locked || offSettling
  const monthLocked = state.busy || state.uncertain || state.held || running || offSettling
  // The published banner belongs to the month it was published for; another month starts from its own state.
  const publishedHere = reviewState.published?.month === state.month ? reviewState.published : null
  const month = Number(state.month.slice(5, 7))

  const roster = state.roster?.value ?? null
  const confirmDisabled = !roster || roster.slots.length === 0 || running || (locked && !state.held) || state.conflict || reviewState.loading || !reviewState.check || reviewState.loadedFor !== `${roster.rosterId}:${state.roster!.etag}`
  // What nurses see now: the published roster of the month, read again with every draft change.
  const published = usePublishedRoster(manager, wardId, state.month, state.publishedExists, `${reloadTick}:${state.publishedRosterId ?? ''}:${state.roster ? 'draft' : 'none'}:${reviewState.published?.revision ?? ''}`)
  const absences = useAbsences(manager, roster?.rosterId ?? (state.noDraft ? state.publishedRosterId : null), state.roster?.etag ?? state.publishedRosterId ?? '')
  const [versionsOpen, setVersionsOpen] = useState(false)
  const [compare, setCompare] = useState(true)
  const [genOpen, setGenOpen] = useState(false)
  const publishedOnly = state.noDraft && state.publishedExists && !state.loading
  const startAuto = async () => {
    if (!state.roster && publishedOnly && !(await store.createDraft())) return
    setGenOpen(true)
  }
  const nurseCount = state.nurses.filter(n => n.eligible).length
  const setCell = (cell: Cell, code: string | null) => void store.setCell(cell.nurseId, cell.date, code)
  const setOff = (cell: Cell) => void store.setOff(cell.nurseId, cell.date)
  const fillOff = () => void store.fillOff()

  return <main className="page off-page off-page-admin draft-page" onClickCapture={event => { const link = (event.target as HTMLElement).closest('a'); if (!link) return; const url = new URL(link.href); const target = url.pathname.split('/').pop() ?? ''; if (url.origin === window.location.origin && SETTINGS_PANELS.some(p => p === target)) { event.preventDefault(); openPanel(target,url.searchParams.get('view')) } }}>
    {params.get('entry') === '1' && panel ? <>{shellWard?.roles.includes('WARD_ADMIN') ? <RosterSettingsPanel key={panel} panel={panel} wardId={wardId} month={state.month} onClose={()=>setParams({month:state.month},{replace:true})} /> : shellWard ? <p role="alert">관리 권한 또는 세션이 변경됐어요.</p> : <p role="status">설정 권한을 확인하고 있어요…</p>}</> : <div className="off-main draft-main grid-main">
      <header className="draft-header grid-header">
        <div className="draft-title">
          {state.ward && <p className="grid-eyebrow">{state.ward.wardName} · 간호사 {nurseCount}명</p>}
          <div className="grid-month-row">
            <button type="button" className="month-arrow" disabled={monthLocked || !validMonth(moveMonth(state.month, -1))} onClick={() => store.selectMonth(moveMonth(state.month, -1))} aria-label="이전 달">‹</button>
            <h1>{state.month.slice(0, 4)}년 {month}월 근무표</h1>
            <button type="button" className="month-arrow" disabled={monthLocked || !validMonth(moveMonth(state.month, 1))} onClick={() => store.selectMonth(moveMonth(state.month, 1))} aria-label="다음 달">›</button>
            <label className="month-picker grid-month-picker"><span className="sr-only">다른 달</span><input aria-label="대상 월" type="month" min="0001-01" max="9999-12" value={state.month} disabled={monthLocked} onChange={e => store.selectMonth(e.target.value)} /></label>
            <button type="button" className="icon-button" aria-label="새로고침" title="새로고침" disabled={state.busy || state.loading || running || offSettling} onClick={() => void refresh()}><span aria-hidden="true">↻</span></button>
          </div>
        </div>
        {state.ward && <div className="grid-actions">
          <button type="button" className="secondary" aria-expanded={versionsOpen} disabled={!state.roster && !state.publishedExists} onClick={() => setVersionsOpen(v => !v)}>버전 기록</button>
          <button type="button" className="secondary" disabled={locked || state.conflict || (!state.roster && !publishedOnly) || (!!roster && roster.slots.length === 0)} onClick={() => void startAuto()}>자동 배치</button>
          <button type="button" disabled={confirmDisabled} onClick={() => setConfirmFor(roster!.rosterId)}>{state.publishedExists ? '검토·재확정' : '검토·확정'}</button>
        </div>}
      </header>
      {state.ward && <StatusBanner state={state} published={published} />}
      {state.ward && <MonthAdjustments disabled={monthLocked} month={month} onOpen={openPanel} />}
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
      {publishedHere && !state.roster && <section className="card draft-published" aria-label="공개 완료">
        <h2>{monthLabel(publishedHere.month)} 근무표를 공개했어요</h2>
        <p>간호사 달력에 바로 보여요. 고칠 일이 생기면 아래 근무표에서 칸을 바로 고치고, 다시 확정하면 새 버전이 공개돼요.</p>
        <div className="actions"><button type="button" disabled={monthLocked || !validMonth(moveMonth(state.month, 1))} onClick={() => store.selectMonth(moveMonth(state.month, 1))}>{Number(moveMonth(state.month, 1).slice(5, 7))}월 근무표 만들기</button><Link className="button secondary" to={`/wards/${encodeURIComponent(wardId)}/published-roster?${new URLSearchParams({ month: publishedHere.month })}`}>공개 근무표 보기</Link><button type="button" className="link" onClick={() => review.clearPublished()}>닫기</button></div>
      </section>}
      {versionsOpen && (state.roster || state.publishedExists) && <VersionPanel wardId={wardId} month={state.month} manager={manager} reloadKey={`${reloadTick}:${state.publishedRosterId ?? ''}:${state.roster?.etag ?? ''}`}
        draftRevision={roster?.revision ?? null} revising={state.publishedExists} compare={compare} onCompare={setCompare} disabled={locked || state.conflict}
        onDiscard={() => void store.discardDraft()} onClose={() => setVersionsOpen(false)} />}

      {showPrepare && !publishedHere && !state.publishedExists && <PrepareCard state={reviewState} wardId={wardId} month={state.month} revising={false}
        disabled={locked || state.conflict || review.holding} onCreate={() => void store.createDraft()} />}
      {showPrepare && !publishedHere && !state.publishedExists && <PendingOffRequestsCard off={off} wardId={wardId} month={state.month} disabled={locked} />}
      {publishedOnly && published.value && <RosterGrid key={`published-${state.month}`} slots={published.value.slots} base={null} nurses={state.nurses} teams={state.teams} nurseTeams={state.nurseTeams} absences={absences} restDays={published.value.restDays}
        timeZone={published.value.timeZone} month={state.month} editable={!locked && !state.conflict} busy={locked}
        onSetCell={setCell} onSetOff={setOff} onFillOff={fillOff} onOpenSlot={() => undefined} editHint="칸을 고치면 수정 초안이 만들어지고, 다시 확정하기 전까지 간호사에게는 지금 공개본이 보여요" />}
      {publishedOnly && published.error && <p role="alert" className="error">공개 근무표를 불러오지 못했어요. 새로고침해 주세요.</p>}
      {state.roster && state.roster.value.slots.length === 0 && panel !== 'demand' && <DemandEditor key={state.roster.etag} wardId={wardId} month={state.month} roster={state.roster} teams={state.teams} disabled={locked || state.conflict} onSaved={refresh} />}
      {state.roster && state.roster.value.slots.length > 0 && <DraftContent key={`content-${state.roster.value.rosterId}`} wardId={wardId} state={state} store={store} review={reviewState} locked={locked || state.conflict} running={running}
        off={off} base={compare && state.publishedExists ? published.value?.slots ?? null : null} absences={absences} onSetCell={setCell} onSetOff={setOff} onFillOff={fillOff}
        genOpen={genOpen} onGenClose={() => setGenOpen(false)} />}
      {state.roster && state.roster.value.slots.length > 0 && !running && reviewState.loadedFor === `${state.roster.value.rosterId}:${state.roster.etag}` && <DetailedChecks key={`details-${state.roster.value.rosterId}`} state={reviewState} wardId={wardId} month={state.month} />}
      {confirming && state.roster && <ConfirmDialog roster={state.roster} review={review} state={reviewState} teams={state.teams} editLocked={(locked && !state.held) || state.conflict} onClose={() => setConfirmFor(null)}
        onGoToSlot={slotId => { setConfirmFor(null); store.selectSlot(slotId) }} />}
    </div>}
  </main>
}

type Manager = ReturnType<typeof useSessionManager>
interface Loaded<T> { value: T | null; error: boolean }

/** The month's published roster (what nurses see), or nothing when the month has none. */
function usePublishedRoster(manager: Manager, wardId: string, month: string, exists: boolean, reloadKey: string): Loaded<WardCalendar> {
  const [state, setState] = useState<Loaded<WardCalendar> & { key: string }>({ value: null, error: false, key: '' })
  const key = `${month}:${exists}:${reloadKey}`
  useEffect(() => {
    if (!exists) return
    let live = true
    createPublishedRosterApi((path, init) => manager.authorizedFetch(path, init)).ward(wardId, month)
      .then(value => { if (live) setState({ value, error: false, key }) }, () => { if (live) setState({ value: null, error: true, key }) })
    return () => { live = false }
  }, [manager, wardId, month, exists, key])
  if (!exists) return { value: null, error: false }
  // A previous month's answer is never shown for this one.
  return state.value && state.value.month === month ? state : { value: null, error: state.key === key && state.error }
}

/** Approved leave and half-days of the shown roster, to mark them in the grid. Display only: the server checks them. */
function useAbsences(manager: Manager, rosterId: string | null, reloadKey: string): GridAbsence[] {
  const [items, setItems] = useState<{ id: string; items: GridAbsence[] }>({ id: '', items: [] })
  useEffect(() => {
    if (!rosterId) return
    let live = true
    manager.authorizedFetch(`/rosters/${encodeURIComponent(rosterId)}/absences`)
      .then(r => readJson<{ items: GridAbsence[] }>(r))
      .then(body => { if (live && Array.isArray(body.items)) setItems({ id: rosterId, items: body.items }) }, () => undefined)
    return () => { live = false }
  }, [manager, rosterId, reloadKey])
  return rosterId && items.id === rosterId ? items.items : []
}

/** One line on what nurses see now and what the admin is editing. */
function StatusBanner({ state, published }: { state: DraftState; published: Loaded<WardCalendar> }) {
  const roster = state.roster?.value
  // The time of the last save seen on this screen: the draft's revision tag changed after it was first shown.
  const etag = state.roster?.etag ?? null
  const [seen, setSeen] = useState<{ etag: string | null; at: string | null }>({ etag, at: null })
  if (seen.etag !== etag) setSeen({ etag, at: seen.etag && etag ? new Date().toLocaleTimeString('ko-KR', { hour: '2-digit', minute: '2-digit', hour12: false }) : null })
  const savedAt = seen.at
  if (state.loading && !roster) return null
  const pub = published.value?.revision
  if (roster) return <p className="grid-status grid-status-draft" role="status">
    <strong>v{roster.revision} {state.publishedExists ? '수정 초안' : '초안'}</strong>
    <span>{state.publishedExists ? `간호사에게는 공개본${pub ? `(v${pub})` : ''}이 그대로 보여요. 다시 확정하면 이 버전이 공개돼요.` : '간호사에게 아직 보이지 않아요. 확정하면 공개돼요.'}</span>
    {savedAt && <span className="grid-status-time">마지막 저장 {savedAt}</span>}
  </p>
  if (state.noDraft && state.publishedExists) return <p className="grid-status grid-status-published" role="status">
    <strong>{pub ? `v${pub} ` : ''}공개 중</strong><span>간호사에게 보이는 근무표예요. 칸을 고치면 수정 초안이 따로 만들어져요.</span>
  </p>
  if (state.noDraft) return <p className="grid-status" role="status"><strong>초안 없음</strong><span>간호사에게는 아직 아무것도 보이지 않아요.</span></p>
  return null
}

/** The month's own settings (the ward-wide ones live in 설정 and 구성원). Changes apply at the next automatic placement. */
function MonthAdjustments({ disabled, month, onOpen }: { disabled: boolean; month: number; onOpen: (panel: SettingsPanel | string) => void }) {
  return <details className="grid-adjust">
    <summary>{month}월 조정 · 날짜별 인원, 승인 휴가, 휴일·목표시간, 희망 오프, Night 전담</summary>
    <fieldset className="admin-fields" disabled={disabled}><legend className="sr-only">이번 달 조정</legend>
      <div className="setup-buttons">
        <button type="button" className="secondary" onClick={() => onOpen('demand')}>날짜별 인원</button>
        <button type="button" className="secondary" onClick={() => onOpen('absences')}>승인 휴가</button>
        <button type="button" className="secondary" onClick={() => onOpen('holiday-settings')}>휴일·목표시간</button>
        <button type="button" className="secondary" onClick={() => onOpen('off-requests')}>희망 오프</button>
        <button type="button" className="secondary" onClick={() => onOpen('night-settings')}>Night 전담</button>
        <button type="button" className="secondary" onClick={() => onOpen('team-demand')}>팀별 필요 인원</button>
      </div>
      <p className="setup-hint">바꾼 설정은 다음 자동 배치에 반영돼요. 구성원·근무 유형·근무 규칙은 왼쪽 메뉴의 구성원과 설정에서 관리해요.</p>
    </fieldset>
  </details>
}

/** Published versions of the month and the draft being edited; the draft can be dropped to go back to the published one. */
function VersionPanel({ wardId, month, manager, reloadKey, draftRevision, revising, compare, onCompare, disabled, onDiscard, onClose }: {
  wardId: string; month: string; manager: Manager; reloadKey: string; draftRevision: number | null; revising: boolean
  compare: boolean; onCompare: (on: boolean) => void; disabled: boolean; onDiscard: () => void; onClose: () => void
}) {
  const [history, setHistory] = useState<Loaded<RevisionHistory>>({ value: null, error: false })
  const [asking, setAsking] = useState(false)
  useEffect(() => {
    let live = true
    createRevisionApi((path, init) => manager.authorizedFetch(path, init)).history(wardId, month)
      .then(value => { if (live) setHistory({ value, error: false }) }, () => { if (live) setHistory({ value: null, error: true }) })
    return () => { live = false }
  }, [manager, wardId, month, reloadKey])
  const current = history.value?.items.find(i => i.current)
  return <section className="card version-panel" aria-label="버전 기록">
    <div className="version-head"><h2>버전 기록</h2><button type="button" className="link" onClick={onClose}>닫기</button></div>
    <ol className="version-list">
      {draftRevision !== null && <li className="version-draft"><strong>v{draftRevision} {revising ? '수정 초안' : '초안'}</strong><span>편집 중 · 간호사에게 보이지 않아요</span></li>}
      {history.value?.items.map(item => <li key={item.revision} className={item.current ? 'version-current' : ''}>
        <strong>v{item.revision} 공개</strong><span>{new Date(item.publishedAt).toLocaleString('ko-KR', { month: 'long', day: 'numeric', hour: '2-digit', minute: '2-digit', hour12: false })}{item.current ? ' · 지금 간호사에게 보이는 버전' : ''}</span>
      </li>)}
      {history.error && <li role="alert" className="error">공개 기록을 불러오지 못했어요.</li>}
      {history.value && history.value.items.length === 0 && draftRevision === null && <li>아직 공개한 버전이 없어요.</li>}
    </ol>
    {revising && draftRevision !== null && <label className="check"><input type="checkbox" checked={compare} onChange={e => onCompare(e.target.checked)} />지금 공개본과 다른 칸 표시</label>}
    <div className="actions">
      {revising && draftRevision !== null && (!asking
        ? <button type="button" className="secondary" disabled={disabled} onClick={() => setAsking(true)}>수정 취소하고 공개본{current ? `(v${current.revision})` : ''}으로 되돌리기</button>
        : <div className="draft-confirm" role="group" aria-label="수정 취소 확인">
          <p>v{draftRevision} 수정 초안에서 바꾼 칸을 모두 버려요. 간호사에게 보이는 공개본은 그대로예요.</p>
          <div className="actions"><button type="button" disabled={disabled} onClick={() => { setAsking(false); onDiscard() }}>수정 취소</button><button type="button" className="secondary" onClick={() => setAsking(false)}>계속 편집</button></div>
        </div>)}
      {history.value && history.value.items.length > 0 && <Link className="button secondary" to={`/wards/${encodeURIComponent(wardId)}/published-roster?${new URLSearchParams({ month })}`}>공개 근무표·변경 내역 보기</Link>}
    </div>
  </section>
}

function Diagnostics({ title, intro, items }: { title: string; intro?: string; items: Diagnostic[] }) {
  return <section className="card draft-diagnostics" aria-label={title}><h2>{title}</h2>{intro && <p>{intro}</p>}<details open={items.length <= 5}><summary>진단 {items.length}건 보기</summary><ul>{items.map((d, i) => <li key={`${d.code}-${d.affectedDate ?? ''}-${i}`} className={d.severity === 'HARD' ? 'draft-hard' : 'draft-soft'}>
    <span className="draft-badge">{d.severity === 'HARD' ? '꼭 지킬 규칙' : '참고'}</span>{d.affectedDate && <time dateTime={d.affectedDate}>{dayLabel(d.affectedDate)}</time>}<span>{d.message}</span>
  </li>)}</ul></details></section>
}

function DraftContent({ wardId, state, store, review, locked, running, off, base, absences, onSetCell, onSetOff, onFillOff, genOpen, onGenClose }: {
  wardId: string; state: DraftState; store: DraftRosterStore; review: ReviewState; locked: boolean; running: boolean
  off: DraftOffRequests; base: readonly Slot[] | null; absences: readonly GridAbsence[]; onSetCell: (cell: Cell, code: string | null) => void; onSetOff: (cell: Cell) => void; onFillOff: () => void
  genOpen: boolean; onGenClose: () => void
}) {
  const roster = state.roster!.value
  const slots = useMemo(() => [...roster.slots].sort(slotOrder), [roster.slots])
  const placed = slots.some(s => s.assignment)
  const fresh = review.loadedFor === `${roster.rosterId}:${state.roster!.etag}`
  const problems = useMemo(() => fresh ? problemSlots(review.check, review.affected, slots) : [], [fresh, review.check, review.affected, slots])
  const selected = slots.find(s => s.slotId === state.selectedSlotId) ?? null
  const teamName = (slot: Slot) => slot.teamId ? state.teams[slot.teamId] ?? '삭제된 팀' : null
  return <>
    {/* Readiness for placing: undecided preferred days off are settled before the first auto placement. */}
    {!placed && !running && <PendingOffRequestsCard off={off} wardId={wardId} month={roster.month} disabled={locked} />}
    {(!placed || running || genOpen) && <GenerationCard key={genOpen ? 'open' : 'closed'} wardId={wardId} state={state} store={store} review={review} locked={locked} running={running} placed={placed} open={genOpen} onClose={onGenClose} />}
    {state.review.length > 0 && <Diagnostics title="자동배치 결과에서 확인할 내용" intro="배치는 끝났어요. 공개하기 전에 아래 날짜를 한 번 살펴봐 주세요." items={state.review} />}
    {review.failed.includes('check') && <p role="alert" className="error draft-banner">공개 전 확인 항목을 불러오지 못했어요. 새로고침해 주세요.</p>}
    {roster.needsRevalidation && <p role="status" className="notice draft-banner">근무 설정·구성원·희망 오프가 바뀌어 배치를 다시 확인해야 해요.</p>}
    <RosterGrid slots={slots} base={base} nurses={state.nurses} teams={state.teams} nurseTeams={state.nurseTeams} absences={absences} restDays={state.restDays} timeZone={roster.timeZone} month={roster.month}
      editable={!locked} busy={locked || running} onSetCell={onSetCell} onSetOff={onSetOff} onFillOff={placed ? onFillOff : undefined} onOpenSlot={id => store.selectSlot(id)} />
    {(selected || placed || problems.length > 0) && <div className="draft-workspace grid-below" id="roster-placement">
      <div className="draft-panel">
        {selected && <SlotPanel key={selected.slotId} slot={selected} team={teamName(selected)} state={state} store={store} locked={locked} timeZone={roster.timeZone} problems={problems} />}
        <ProblemList problems={problems} violations={fresh ? review.check?.blockingViolations ?? [] : []} teams={state.teams} selectedSlotId={state.selectedSlotId} disabled={running} onSelect={id => store.selectSlot(id)} />
      </div>
      <div className="draft-panel">{placed && <UnmetOffRequestsCard off={off} slots={slots} disabled={running} onSelect={id => store.selectSlot(id)} />}</div>
    </div>}
  </>
}

/** Step 2, and a secondary "run again" once people are placed. */
function GenerationCard({ wardId, state, store, review, locked, running, placed, open = false, onClose }: {
  wardId: string; state: DraftState; store: DraftRosterStore; review: ReviewState; locked: boolean; running: boolean; placed: boolean; open?: boolean; onClose?: () => void
}) {
  const [preserve, setPreserve] = useState(true)
  const [asking, setAsking] = useState(open)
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
      {placed && <p>배치를 처음부터 다시 하고 싶다면 (직접 고친 칸은 고정돼 그대로 남길 수 있어요)</p>}
      <button type="button" className={placed ? 'secondary' : ''} disabled={locked || must.length > 0} onClick={() => setAsking(true)}>{startLabel}</button>
    </div> : <div className="draft-confirm" role="group" aria-label="자동배치 시작 확인">
      {placed && <label className="check"><input type="checkbox" checked={preserve} disabled={locked} onChange={e => setPreserve(e.target.checked)} />고정한 배치는 그대로 두기</label>}
      <p>{!placed ? '빈 칸을 모두 자동으로 채워요.' : preserve ? `고정한 ${lockedCount}칸을 빼고 지금 배치를 지운 뒤 다시 채워요.` : '고정 여부와 관계없이 지금 배치를 모두 지우고 다시 채워요.'}</p>
      <div className="actions"><button type="button" disabled={locked} onClick={() => { setAsking(false); onClose?.(); void store.startGeneration(preserve) }}>시작</button><button type="button" className="secondary" onClick={() => { setAsking(false); onClose?.() }}>취소</button></div>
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
    <div className="actions">
      {next && next.slotId !== slot.slotId && <button type="button" disabled={locked} onClick={() => store.selectSlot(next.slotId)}>다음 문제 칸</button>}
      <button type="button" className="secondary" onClick={() => store.selectSlot(null)}>닫기</button>
    </div>
  </section>
}
