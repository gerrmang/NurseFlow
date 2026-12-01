import { useEffect, useRef, useState, useSyncExternalStore, type ReactNode } from 'react'
import { Link, useSearchParams } from 'react-router'
import { createDraftApi, type Diagnostic, type Slot } from '../draft/draftApi'
import { DraftReviewStore } from '../draft/DraftReviewStore'
import { DraftRosterStore, jobLabel, slotOrder, type DraftState } from '../draft/DraftRosterStore'
import { monthDates, shiftTime } from '../roster/calendar'
import { moveMonth, validMonth } from '../roster/PublishedRosterStore'
import { useSessionManager } from '../session/SessionContext'
import { Brand } from '../ui/Brand'
import { ShiftChip } from '../ui/ShiftChip'
import { DraftReviewPanel, ReadinessCard } from './DraftReviewPanel'
import { DraftRosterGrid } from '../draft/DraftRosterGrid'
import '../offrequest/off-requests.css'
import '../draft/draft-roster.css'

export function DraftRosterPage({ wardId }: { wardId: string }) {
  const manager = useSessionManager()
  const [params] = useSearchParams()
  const [store] = useState(() => new DraftRosterStore(wardId, createDraftApi((path, init) => manager.authorizedFetch(path, init), wardId), manager.api, { month: params.get('month') ?? undefined }))
  const state = useSyncExternalStore(store.subscribe, store.getSnapshot)
  const [review] = useState(() => new DraftReviewStore(createDraftApi((path, init) => manager.authorizedFetch(path, init), wardId), store))
  const reviewState = useSyncExternalStore(review.subscribe, review.getSnapshot)
  useEffect(() => { store.activate(); void store.reload(); return () => store.dispose() }, [store])
  useEffect(() => { review.activate(); return () => review.dispose() }, [review])
  // Review sections follow the loaded revision: any edit, generation result or conflict reload re-reads them.
  const rosterId = state.roster?.value.rosterId, etag = state.roster?.etag, revision = state.roster?.value.revision
  const showReadiness = !!state.ward && !state.loading && state.noDraft
  // Refresh re-reads the review sections too, even for an unchanged revision (e.g. after a failed check).
  const refresh = async () => {
    await store.reload()
    const s = store.getSnapshot(), r = s.roster
    if (r) void review.load(r.value.rosterId, r.etag, r.value.revision, true)
    else if (s.ward && s.noDraft) void review.loadWard()
  }
  useEffect(() => {
    if (rosterId && etag && revision !== undefined) void review.load(rosterId, etag, revision)
    else if (showReadiness) void review.loadWard()
  }, [review, rosterId, etag, revision, showReadiness, state.month])
  const running = store.running
  const locked = store.locked
  const monthLocked = state.busy || state.uncertain || state.held || running
  return <main className={`page off-page off-page-admin draft-page${state.roster ? ' draft-page-loaded' : ''}`}>
    <aside className="off-sidebar" aria-label="병동 메뉴"><Brand /><Link className="off-ward-switch" to="/wards">{state.ward?.hospitalName}<strong>{state.ward?.wardName ?? '내 병동'}</strong><span>병동 선택 ▾</span></Link><span className="off-sidebar-current">초안</span></aside>
    <div className="off-main draft-main">
      <Link className="off-back" to="/wards">‹ 내 병동으로</Link>
      <header className="toolbar"><div><h1>근무표 초안</h1>{state.ward && <p className="off-subtitle">{state.ward.hospitalName && `${state.ward.hospitalName} · `}{state.ward.wardName}</p>}</div><button type="button" className="link" onClick={() => void manager.logout()}>로그아웃</button></header>
      <p className="notice">초안은 관리자에게만 보이며 확정 전까지 간호사에게 공개되지 않아요. 배치 가능 여부는 서버가 최종 판단해요.</p>
      <div className="actions off-month">
        <button type="button" className="secondary" disabled={monthLocked || !validMonth(moveMonth(state.month, -1))} onClick={() => store.selectMonth(moveMonth(state.month, -1))} aria-label="이전 달">‹</button>
        <label className="off-month-picker"><span className="sr-only">대상 월</span><input aria-label="대상 월" type="month" min="0001-01" max="9999-12" value={state.month} disabled={monthLocked} onChange={e => store.selectMonth(e.target.value)} /></label>
        <button type="button" className="secondary" disabled={monthLocked || !validMonth(moveMonth(state.month, 1))} onClick={() => store.selectMonth(moveMonth(state.month, 1))} aria-label="다음 달">›</button>
        {state.roster && <nav className="draft-version-switch segmented" aria-label="근무표 버전"><Link className="button secondary" to={`/wards/${encodeURIComponent(wardId)}/published-roster?month=${state.month}`}>공개본</Link><span aria-current="page">초안 r{state.roster.value.revision}</span></nav>}
        <button type="button" disabled={state.busy || state.loading || running} onClick={() => void refresh()}>새로고침</button>
      </div>
      {state.loading && <p role="status">초안을 불러오고 있어요…</p>}
      {state.busy && <p role="status">처리 중이에요. 잠시 기다려 주세요.</p>}
      {state.notice && <p role={state.error ? 'alert' : 'status'} className={state.error ? 'error' : 'notice'}>{state.notice}</p>}
      {state.violations.length > 0 && <Diagnostics title="서버가 알려 준 사유" items={state.violations} />}
      {state.pendingStart && <section className="card draft-conflict" aria-label="자동배치 시작 확인 필요">
        <p>자동배치 시작 요청의 결과를 받지 못했어요. 서버에 작업이 이미 등록됐을 수 있어 편집을 잠가 두었어요. 같은 요청을 다시 보내면 등록된 작업을 찾아 이어서 보여 줘요(중복으로 시작되지 않아요).</p>
        <button type="button" disabled={state.loading || state.busy} onClick={() => void store.recoverGeneration()}>같은 시작 요청으로 확인</button>
      </section>}
      {!state.pendingStart && (state.uncertain || state.conflict) && <section className="card draft-conflict" aria-label="최신 근무표 확인">
        <p>{state.conflict ? '다른 변경이 먼저 저장돼 요청을 보내지 않았어요. 최신 근무표에서 내용을 확인한 뒤 다시 편집해 주세요.' : '요청이 처리됐을 수 있어요. 최신 근무표에서 결과를 확인한 뒤 편집을 재개해 주세요.'}</p>
        <button type="button" disabled={state.loading || state.busy} onClick={() => store.acknowledge()}>최신 근무표를 확인했어요</button>
      </section>}
      {state.ward && !state.loading && state.noDraft && <section className="card" aria-label="초안 만들기">
        <h2>{state.month} 초안이 없어요</h2>
        <p>{state.publishedExists ? '이 달은 공개된 근무표가 있어요. 새 수정 초안을 만들면 공개본은 재확정 전까지 그대로 유지돼요.' : '초안을 만든 뒤 근무 설정에서 필요 인원을 정하면 자동배치를 시작할 수 있어요.'}</p>
        <button type="button" disabled={locked || state.conflict} onClick={() => void store.createDraft()}>초안 만들기</button>
      </section>}
      {/* Shown whatever the draft reload returns: after an unanswered confirm the draft may already be gone (published). */}
      {reviewState.pendingConfirm && <section className="card draft-conflict" aria-label="확정 결과 확인 필요">
        {reviewState.notice && <p role="alert">{reviewState.notice}</p>}
        <p>{reviewState.pendingConfirm.month} 확정 요청의 결과를 받지 못했어요. 이미 공개됐을 수 있어 편집과 월 이동을 잠가 두었어요. 같은 요청을 다시 보내면 처음 결과를 돌려받아요(두 번 공개되지 않아요).</p>
        <button type="button" disabled={reviewState.confirming} onClick={() => void review.recoverConfirm()}>같은 확정 요청으로 확인</button>
      </section>}
      {reviewState.published && <section className="card draft-published" aria-label="확정 결과">
        <h2>{reviewState.published.month} 근무표를 공개했어요</h2>
        <p>공개 revision {reviewState.published.revision}. 간호사 달력에서 공개된 내용을 확인해 주세요. 이후 수정은 새 초안을 만들어 다시 확정해요.</p>
        <div className="actions"><Link className="button" to={`/wards/${encodeURIComponent(wardId)}/published-roster?${new URLSearchParams({ month: reviewState.published.month })}`}>공개 근무표 보기</Link><button type="button" className="secondary" onClick={() => review.clearPublished()}>닫기</button></div>
      </section>}
      {showReadiness && <ReadinessCard state={reviewState} />}
      {state.roster && <DraftContent state={state} store={store} locked={locked || state.conflict} running={running} reviewPanel={!running && <DraftReviewPanel wardId={wardId} roster={state.roster} review={review} state={reviewState} teams={state.teams} editLocked={(locked && !state.held) || state.conflict} onSelectSlot={id => { store.focusNurse(null); store.selectSlot(id) }} onFocusNurse={id => { store.selectSlot(null); store.focusNurse(id) }} />} />}
    </div>
  </main>
}

function Diagnostics({ title, items }: { title: string; items: Diagnostic[] }) {
  return <section className="card draft-diagnostics" aria-label={title}><h2>{title}</h2><ul>{items.map((d, i) => <li key={`${d.code}-${d.affectedDate ?? ''}-${i}`} className={d.severity === 'HARD' ? 'draft-hard' : 'draft-soft'}>
    <span className="draft-badge">{d.severity === 'HARD' ? '필수 규칙' : '참고'}</span>{d.affectedDate && <time dateTime={d.affectedDate}>{d.affectedDate}</time>}<span>{d.message}</span>
  </li>)}</ul></section>
}

function DraftContent({ state, store, locked, running, reviewPanel }: { state: DraftState; store: DraftRosterStore; locked: boolean; running: boolean; reviewPanel: ReactNode }) {
  const roster = state.roster!.value
  const [preserve, setPreserve] = useState(true)
  const [confirmStart, setConfirmStart] = useState(false)
  const [layout, setLayout] = useState<'grid' | 'dates'>('grid')
  const slots = [...roster.slots].sort(slotOrder)
  const byDate = new Map<string, Slot[]>()
  for (const slot of slots) byDate.set(slot.date, [...(byDate.get(slot.date) ?? []), slot])
  const selected = slots.find(s => s.slotId === state.selectedSlotId) ?? null
  const job = state.job
  const lockedCount = slots.filter(s => s.assignment?.locked).length
  const teamName = (slot: Slot) => slot.teamId ? state.teams[slot.teamId] ?? '삭제된 팀' : null
  return <>
    <section className="card draft-summary" aria-label="초안 요약">
      <div className="off-section-heading"><h2>{roster.month} 초안</h2><span className="off-badge">revision {roster.revision}</span></div>
      <p>필요 {roster.staffing.required} · 배정 {roster.staffing.assigned} · 미충원 {roster.staffing.unfilled}{roster.staffing.seniorUnfilled ? ` (선임 ${roster.staffing.seniorUnfilled})` : ''} · 고정 {lockedCount}</p>
      <p className="notice">병동 시간대 {roster.timeZone}</p>
      {roster.needsRevalidation && <p role="status">근무 유형이 바뀌어 이 초안은 다시 검증이 필요해요. 배치를 확인한 뒤 진행해 주세요.</p>}
      {slots.length === 0 && <p>근무 칸이 없어요. <Link to={`/wards/${encodeURIComponent(roster.wardId)}/schedule-settings`}>근무 설정</Link>에서 필요 인원을 먼저 정해 주세요.</p>}
    </section>
    <section className="card draft-generation" aria-label="자동배치">
      <h2>자동배치</h2>
      {job && <div className="draft-job" role="status" aria-live="polite">
        <p>상태: <strong>{jobLabel[job.status]}</strong>{job.progressPercent != null && !['CANCELLED', 'FAILED'].includes(job.status) && ` · ${job.progressPercent}%`}</p>
        {running && <progress max={100} value={job.progressPercent ?? 0} aria-label="자동배치 진행률" />}
      </div>}
      {running ? <>
        <p className="notice">진행 중에는 초안을 편집할 수 없어요. 취소하면 기존 배정은 바뀌지 않아요.</p>
        <button type="button" className="secondary" disabled={state.busy} onClick={() => void store.cancelGeneration()}>자동배치 취소</button>
      </> : <>
        <label className="check"><input type="checkbox" checked={preserve} disabled={locked} onChange={e => setPreserve(e.target.checked)} />고정한 배치 유지</label>
        {!confirmStart ? <button type="button" disabled={locked || slots.length === 0} onClick={() => setConfirmStart(true)}>자동배치 시작</button> : <div className="draft-confirm" role="group" aria-label="자동배치 시작 확인">
          <p>{preserve ? `고정한 ${lockedCount}칸을 제외한 기존 배정을 지우고 다시 배치해요.` : '고정 여부와 관계없이 기존 배정을 모두 지우고 다시 배치해요.'} 결과는 비공개 초안으로만 저장돼요.</p>
          <div className="actions"><button type="button" disabled={locked} onClick={() => { setConfirmStart(false); void store.startGeneration(preserve) }}>시작</button><button type="button" className="secondary" onClick={() => setConfirmStart(false)}>취소</button></div>
        </div>}
      </>}
    </section>
    {!!job?.unfilledSlots?.length && <section className="card" aria-label="자동배치 미충원 원인"><h2>자동배치 미충원 원인</h2><p className="notice">자동배치 결과{job.resultRosterRevision != null ? ` revision ${job.resultRosterRevision}` : ''} 시점의 진단이에요. 이후 수동 수정은 현재 칸에서 확인해 주세요.</p><ul className="draft-readiness">{job.unfilledSlots.map(item => <li key={item.slotId}><div><strong>{item.date} {item.teamId ? state.teams[item.teamId] ?? '삭제된 팀' : ''} {item.shiftCode}{item.seniorRequired && ' · 선임 필수'}</strong><p>{item.message}</p><small>검토 후보 {item.candidateCount}명{item.blockers.map(b => ` · ${b.code} ${b.nurseCount}명`).join('')}</small></div><button className="secondary compact-button" disabled={running || !slots.some(s => s.slotId === item.slotId)} onClick={() => store.selectSlot(item.slotId)}>현재 칸 보기</button></li>)}</ul></section>}
    <div className="actions draft-layout-toggle"><button className="secondary compact-button" aria-pressed={layout === 'grid'} onClick={() => setLayout('grid')}>간호사별</button><button className="secondary compact-button" aria-pressed={layout === 'dates'} onClick={() => setLayout('dates')}>날짜별</button></div>
    <div className="draft-workspace">
      {layout === 'grid' ? <DraftRosterGrid state={state} store={store} running={running} /> :
      <div className="draft-calendar" aria-label={`${roster.month} 초안 달력`}>
        {['일', '월', '화', '수', '목', '금', '토'].map(day => <span className="roster-weekday" key={day}>{day}</span>)}
        {monthDates(roster.month).map((date, i) => date === null ? <span key={`blank-${i}`} /> : <div className="draft-day" key={date}>
          <span className="draft-day-number">{Number(date.slice(-2))}</span>
          {(byDate.get(date) ?? []).map(slot => <button type="button" key={slot.slotId} className={`draft-slot${slot.assignment ? '' : ' draft-slot-empty'}`} aria-pressed={slot.slotId === state.selectedSlotId}
            aria-label={`${date} ${teamName(slot) ? `${teamName(slot)} ` : ''}${slot.shiftCode} ${slot.assignment ? slot.assignment.displayName : '미충원'}${slot.seniorRequired ? ' 선임 필수' : ''}${slot.assignment?.locked ? ' 고정' : ''}`}
            disabled={running} onClick={() => store.selectSlot(slot.slotId === state.selectedSlotId ? null : slot.slotId)}>
            <ShiftChip code={slot.shiftCode} />{teamName(slot) && <span className="draft-team">{teamName(slot)}</span>}<span>{slot.assignment ? slot.assignment.displayName : '미충원'}</span>{slot.assignment?.locked && <span aria-hidden="true">🔒</span>}{slot.seniorRequired && <span className="draft-senior" aria-hidden="true">선임</span>}
          </button>)}
        </div>)}
      </div>}
      <aside className="draft-panel">
        {selected && <><button className="link" onClick={() => store.selectSlot(null)}>‹ 진단 목록으로</button><SlotPanel key={selected.slotId} slot={selected} team={teamName(selected)} state={state} store={store} locked={locked} timeZone={roster.timeZone} /></>}
        {reviewPanel}
      </aside>
    </div>
  </>
}

function SlotPanel({ slot, team, state, store, locked, timeZone }: { slot: Slot; team: string | null; state: DraftState; store: DraftRosterStore; locked: boolean; timeZone: string }) {
  const panel = useRef<HTMLElement>(null)
  useEffect(() => { panel.current?.focus() }, [])
  const [showBlocked, setShowBlocked] = useState(false)
  const [query, setQuery] = useState('')
  const candidates = state.candidates?.slotId === slot.slotId ? state.candidates.items : null
  const matches = (name: string) => name.includes(query.trim())
  const allowed = candidates?.filter(c => c.allowed && c.nurseId !== slot.assignment?.nurseId && matches(c.displayName)) ?? []
  const blocked = candidates?.filter(c => !c.allowed && c.nurseId !== slot.assignment?.nurseId && matches(c.displayName)) ?? []
  return <section ref={panel} tabIndex={-1} className="card draft-slot-panel" aria-label="선택한 근무 칸">
    <h2>{slot.date} <ShiftChip code={slot.shiftCode} />{team && <span className="draft-team">{team}</span>}</h2>
    <p>{shiftTime(slot.startAt, slot.endAt, timeZone)}{slot.seniorRequired && ' · 선임 필수'}</p>
    {slot.assignment ? <div className="draft-current">
      <p>현재 배치: <strong>{slot.assignment.displayName}</strong>{slot.assignment.locked && ' · 고정'}</p>
      <div className="actions">
        <button type="button" className="secondary" disabled={locked} onClick={() => void store.toggleLock()}>{slot.assignment.locked ? '고정 해제' : '고정'}</button>
        <button type="button" className="secondary" disabled={locked} onClick={() => void store.unassign()}>배정 해제</button>
      </div>
      <p className="notice">고정한 배치는 "고정한 배치 유지"로 자동배치할 때 바뀌지 않아요.</p>
    </div> : <p>미충원 칸이에요.</p>}
    <h3>{slot.assignment ? '다른 간호사로 바꾸기' : '배치할 간호사'}</h3>
    <label>간호사 검색<input type="search" value={query} onChange={e => setQuery(e.target.value)} placeholder="이름 검색" /></label>
    {state.candidatesLoading && <p role="status">후보 사유를 확인하고 있어요…</p>}
    {candidates && allowed.length === 0 && <p>지금 배치 가능한 간호사가 없어요. 아래 불가 사유를 확인해 주세요.</p>}
    <ul className="draft-candidates" aria-label="배치 가능한 간호사">{allowed.map(c => <li key={c.nurseId}>
      <div><strong>{c.displayName}</strong>{c.soft.map((d, i) => <span key={i} className="notice draft-warning">참고: {d.message}</span>)}</div>
      <button type="button" disabled={locked} onClick={() => void store.assign(c.nurseId)}>배치</button>
    </li>)}</ul>
    {blocked.length > 0 && <>
      <button type="button" className="link" aria-expanded={showBlocked} onClick={() => setShowBlocked(v => !v)}>배치 불가 {blocked.length}명 {showBlocked ? '숨기기' : '사유 보기'}</button>
      {showBlocked && <ul className="draft-candidates draft-blocked" aria-label="배치 불가 간호사">{blocked.map(c => <li key={c.nurseId}>
        <div><strong>{c.displayName}</strong>{c.hard.map((d, i) => <span key={i} className="draft-reason">{d.message}</span>)}</div>
      </li>)}</ul>}
    </>}
    {state.demoMode && <p className="notice">시연 모드 · 가상 간호사가 후보에 포함돼요.</p>}
  </section>
}
