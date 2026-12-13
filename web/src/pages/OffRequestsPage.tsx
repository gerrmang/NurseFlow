import { useEffect, useRef, useState, useSyncExternalStore, type FormEvent } from 'react'
import { useSearchParams } from 'react-router'
import { ReturnToDraft, useDraftMonth } from '../ui/ReturnToDraft'
import { createOffRequestApi, validDate, type Decision, type OffRequest } from '../api/offRequestApi'
import { deadlinePassed, isAdmin, NOTE_MAX_LENGTH, noteValid, OffRequestStore, ownCount, type OffData } from '../offrequest/OffRequestStore'
import { moveMonth, validMonth } from '../roster/PublishedRosterStore'
import { deadlineText, koreanDay, koreanMonth, monthDates } from '../roster/calendar'
import { useSessionManager } from '../session/SessionContext'
import { OffCalendar, OffRequestGrid } from '../offrequest/OffRequestViews'
import '../offrequest/off-requests.css'

export const offStatus = { SUBMITTED: '검토 중', CONFIRMED: '확정됨', REJECTED: '반려됨', WITHDRAWN: '철회됨' }
const actionLabel = { confirm: '확정', reject: '반려', withdraw: '철회' }
// A12 returns instants but no ward zone. Explicit browser zone avoids guessing the ward's local date.
function timestamp(value: string) {
  const zone = Intl.DateTimeFormat().resolvedOptions().timeZone
  return `${new Intl.DateTimeFormat('ko-KR', { timeZone: zone, dateStyle: 'medium', timeStyle: 'short' }).format(new Date(value))} (${zone})`
}

export type OffTab = 'entry' | 'history'

export function OffRequestsPage({ wardId }: { wardId: string }) {
  const manager = useSessionManager()
  // Opened for a given month: the draft's month from the admin roster flow, or `?month=YYYY-MM` from a nurse's published roster.
  const draftMonth = useDraftMonth()
  const [params] = useSearchParams()
  const askedMonth = params.get('month')
  const [store] = useState(() => new OffRequestStore(wardId, createOffRequestApi((path, init) => manager.authorizedFetch(path, init), wardId), manager.api, new Date(), draftMonth ?? (askedMonth && validMonth(askedMonth) ? askedMonth : null)))
  const state = useSyncExternalStore(store.subscribe, store.getSnapshot)
  useEffect(() => { store.activate(); void store.reload(); return () => store.dispose() }, [store])
  // A nurse's screen has two tabs (Figma L2-1, L2-3); kept here so a reload or month change keeps the tab.
  const [tab, setTab] = useState<OffTab>(params.get('view') === 'history' ? 'history' : 'entry')
  const locked = state.loading || state.busy || state.stale || state.uncertain
  const admin = isAdmin(state.data)
  const monthLocked = state.busy || state.uncertain
  return <main className={`page off-page${admin ? ' off-page-admin' : ''}`}>
    <div className="off-main">
    <ReturnToDraft wardId={wardId} />
    <header className="off-header"><div><h1>{admin ? '희망 오프 취합' : '신청'}</h1>{admin && state.data && <p className="off-subtitle">마감 {deadlineText(state.data.list.deadline)} · 간호사 본인 신청 한도 월 {state.data.list.monthlyLimit}일</p>}</div>
      {admin && state.data && <a className="button secondary off-proxy-link" href="#off-entry">대리 입력</a>}</header>
    {state.data && !admin && <div className="segmented off-tabs" role="group" aria-label="신청 화면">
      <button type="button" aria-pressed={tab === 'entry'} onClick={() => setTab('entry')}>희망 오프</button>
      <button type="button" aria-pressed={tab === 'history'} onClick={() => setTab('history')}>내 신청 내역</button>
    </div>}
    <div className="roster-month off-month">
      <button type="button" className="month-arrow" disabled={monthLocked || !validMonth(moveMonth(state.month, -1))} onClick={() => store.selectMonth(moveMonth(state.month, -1))} aria-label="이전 달">‹</button>
      <label className="month-picker"><span className="month-title" aria-hidden="true">{koreanMonth(state.month)}</span><input aria-label="대상 월" type="month" min="0001-01" max="9999-12" value={state.month} disabled={monthLocked} onChange={e => store.selectMonth(e.target.value)} /></label>
      <button type="button" className="month-arrow" disabled={monthLocked || !validMonth(moveMonth(state.month, 1))} onClick={() => store.selectMonth(moveMonth(state.month, 1))} aria-label="다음 달">›</button>
      <span className="roster-month-tools"><button type="button" className="icon-button" aria-label="새로고침" title="새로고침" disabled={state.busy || state.loading} onClick={() => void store.reload()}>↻</button></span>
    </div>
    {state.loading && <p role="status">희망 오프를 불러오고 있어요…</p>}
    {state.busy && <p role="status">처리 중이에요. 잠시 기다려 주세요.</p>}
    {state.notice && <p role={state.error ? 'alert' : 'status'} className={state.error ? 'error' : 'notice'}>{state.notice}</p>}
    {state.uncertain && <section className="card" aria-label="처리 결과 확인">
      <p>요청이 처리됐을 수 있어요. 최신 목록과 이력에서 결과를 확인한 뒤 편집을 재개해 주세요.</p>
      <button type="button" disabled={state.loading || state.busy || state.stale} onClick={() => store.acknowledge()}>목록에서 결과를 확인했어요</button>
    </section>}
    {state.data && <OffContent key={`${state.month}:${state.version}`} data={state.data} month={state.month} locked={locked} store={store} tab={tab} />}
    </div>
  </main>
}

/** Days left until [deadline], counted on the device's calendar from the last minute before it. */
function daysLeft(deadline: string, now: number): number {
  const last = new Date(Date.parse(deadline) - 60_000)
  const day = (value: Date) => Date.UTC(value.getFullYear(), value.getMonth(), value.getDate())
  return Math.round((day(last) - day(new Date(now))) / 86_400_000)
}

function OffContent({ data, month, locked, store, tab }: { data: OffData; month: string; locked: boolean; store: OffRequestStore; tab: OffTab }) {
  const admin = isAdmin(data)
  const [now, setNow] = useState(Date.now)
  useEffect(() => { const timer = setInterval(() => setNow(Date.now()), 1000); return () => clearInterval(timer) }, [])
  const late = deadlinePassed(data.list, now)
  const { date, nurseId, note, filterNurse, filterStatus, exceptions } = store.getSnapshot().draft
  const [pending, setPending] = useState<{ item: OffRequest; action: Decision } | null>(null)
  const confirmation = useRef<HTMLElement>(null)
  useEffect(() => { if (pending) confirmation.current?.focus() }, [pending])
  const [limit, setLimit] = useState(String(data.policy?.value.monthlyLimit ?? ''))
  const [day, setDay] = useState(String(data.policy?.value.deadlineDay ?? ''))
  const nurses = data.eligibility?.items ?? []
  const name = (id: string) => nurses.find(item => item.nurseId === id)?.displayName ?? '현재 목록에 없는 간호사'
  const count = ownCount(data.list.items)
  const list = [...data.list.items].filter(item => (!filterNurse || item.nurseId === filterNurse) && (!filterStatus || item.status === filterStatus) && (!exceptions || item.afterDeadline))
    .sort((a, b) => a.date.localeCompare(b.date) || b.submittedAt.localeCompare(a.submittedAt) || a.requestId.localeCompare(b.requestId))
  const submit = (event: FormEvent) => { event.preventDefault(); void store.submit(date, admin ? nurseId : undefined, note) }
  const noteOk = noteValid(note)
  const noteField = <NoteField note={note} disabled={locked} onChange={value => store.updateDraft({ note: value })} />
  const limitValid = /^\d+$/.test(limit) && Number(limit) <= 31
  const dayValid = /^\d+$/.test(day) && Number(day) >= 1 && Number(day) <= 28
  const dateReady = validDate(date) && date.startsWith(`${month}-`)
  const confirmationCard = pending && <section ref={confirmation} tabIndex={-1} className="card off-confirmation" aria-label="요청 처리 확인">
    <h2>{koreanDay(pending.item.date)} {actionLabel[pending.action]} 확인</h2>
    {admin && <p>{name(pending.item.nurseId)}</p>}
    {pending.item.note && <p className="off-note">사유: {pending.item.note}</p>}
    {admin && (pending.action === 'confirm' || pending.item.status === 'CONFIRMED') && <p>해당 월 초안은 재검증 대상이 됩니다. 공개 근무표는 재확정 전까지 유지돼요. 확정 희망 오프는 연속근무를 초기화하는 OF·SOF와 별도예요.</p>}
    {!admin && <p>철회하면 이 날은 다시 근무가 배치될 수 있어요.</p>}
    <p className="notice">최신 상태에 따라 서버가 처리를 거부할 수 있어요.</p>
    <div className="actions"><button type="button" disabled={locked || (!admin && late)} onClick={() => { setPending(null); void store.decide(pending.item.requestId, pending.action) }}>{actionLabel[pending.action]} 실행</button><button type="button" className="secondary" disabled={locked} onClick={() => setPending(null)}>취소</button></div>
  </section>
  if (!admin) {
    const mine = list
    return <>
      {tab === 'entry' && <>
        <section className={`card off-deadline${late ? ' off-deadline-late' : ''}`} aria-label="마감과 한도">
          <div className="off-section-heading"><h2>희망 오프 마감·한도</h2><span className={`badge${late ? ' badge-warning' : ''}`}>{late ? '마감' : `D-${Math.max(0, daysLeft(data.list.deadline, now))}`}</span></div>
          <dl className="off-facts">
            <div><dt>마감</dt><dd><time dateTime={data.list.deadline}>{deadlineText(data.list.deadline)}</time></dd></div>
            <div><dt>한도</dt><dd><span className="off-limit-dots" aria-hidden="true">{Array.from({ length: Math.min(data.list.monthlyLimit, 10) }, (_, i) => <span key={i} className={i < count ? 'used' : ''} />)}</span><strong>{count}/{data.list.monthlyLimit}일</strong></dd></div>
          </dl>
          {late
            ? <p role="status">마감됐어요. 지금 내는 희망 오프는 마감 후 신청으로 접수되고, 관리자가 확정하기 전에는 근무 편성에 반영되지 않아요. 마감 후에는 직접 철회할 수 없어요.</p>
            : <p className="notice">확정 전에는 근무가 배치될 수 있어요. 관리자가 확정한 날만 꼭 쉬어요.</p>}
        </section>
        <form className="off-entry off-entry-nurse" id="off-entry" aria-label="본인 신청" onSubmit={submit}>
          <h2 className="sr-only">희망 오프 제출</h2>
          <fieldset className="admin-fields" disabled={locked}>
            <OffCalendar month={month} items={data.list.items} selected={date} disabled={locked} onSelect={date => store.updateDraft({ date })} />
            <label className="sr-only">희망 날짜<input type="date" required min={`${month}-01`} max={monthDates(month).at(-1)!} value={date} onChange={e => store.updateDraft({ date: e.target.value })} /></label>
            {noteField}
            {count >= data.list.monthlyLimit && <p className="notice">이번 달 신청 한도를 모두 썼어요. 다른 날로 바꾸려면 내 신청 내역에서 철회해 주세요.</p>}
            <div className="off-submit-bar">
              <button disabled={locked || !dateReady || !noteOk || count >= data.list.monthlyLimit}>{dateReady ? `${koreanDay(date)} 희망 오프 제출` : '날짜를 골라 주세요'}</button>
            </div>
          </fieldset>
        </form>
      </>}
      {tab === 'history' && <section className="off-history" id="off-history" aria-label="희망 오프 목록">
        {confirmationCard}
        <h2 className="sr-only">{koreanMonth(month)} 신청 내역</h2>
        {mine.length === 0 ? <p role="status" className="card">{Number(month.slice(5))}월에 낸 희망 오프가 없어요.</p>
          : <ul className="card off-history-list">{mine.map(item => <li id={`off-request-${item.requestId}`} key={item.requestId}>
            <span className="off-history-copy"><strong>{koreanDay(item.date)}</strong><span className="notice">{historyLine(item)}</span>{item.note && <span className="off-note">사유: {item.note}</span>}</span>
            <span className={`badge off-status-${item.status.toLowerCase()}${item.afterDeadline && item.status === 'SUBMITTED' ? ' off-exception' : ''}`}>{item.afterDeadline && item.status === 'SUBMITTED' ? '마감 후 신청' : nurseStatus[item.status]}</span>
            {item.status === 'SUBMITTED' && !late && <button type="button" className="secondary compact-button" disabled={locked} onClick={() => setPending({ item, action: 'withdraw' })}>철회</button>}
          </li>)}</ul>}
        <p className="notice">반려 이유는 저장하지 않아요. 궁금하면 관리자에게 물어봐 주세요. 날짜를 바꾸려면 철회하고 다시 신청해 주세요. 확정됐거나 마감 후 낸 신청은 관리자에게 문의해 주세요.</p>
      </section>}
    </>
  }
  const requestsPanel = <section className="card off-requests" id="off-history" aria-label="희망 오프 목록">
      <h2 className="sr-only">병동 요청 취합</h2>
      {/* Figma L4W-1: status chips filter the grid and the list; pressing the pressed one shows all again. */}
      <div className="off-filter-row">
        <div className="off-chips" role="group" aria-label="상태 필터">{(['SUBMITTED', 'CONFIRMED', 'REJECTED', 'WITHDRAWN'] as const).map(status => <button type="button" key={status} className={`off-chip off-status-${status.toLowerCase()}`} aria-pressed={filterStatus === status} onClick={() => store.updateDraft({ filterStatus: filterStatus === status ? '' : status })}>{offStatus[status]} {data.list.items.filter(item => item.status === status).length}</button>)}
          <button type="button" className="off-chip off-exception" aria-pressed={exceptions} onClick={() => store.updateDraft({ exceptions: !exceptions })}>마감 후 신청 {data.list.items.filter(item => item.afterDeadline).length}</button>
        </div>
        <label className="off-nurse-filter"><span className="sr-only">간호사 필터</span><select aria-label="간호사 필터" value={filterNurse} onChange={e => store.updateDraft({ filterNurse: e.target.value })}><option value="">간호사 전체</option>{[...new Set(data.list.items.map(item => item.nurseId))].map(id => <option key={id} value={id}>{name(id)}</option>)}</select></label>
      </div>
      {list.length === 0 ? <div role="status" className="empty-state empty-state-large">
        <strong>표시할 요청이 없어요.</strong>
        <span>{data.list.items.length === 0 ? '간호사가 희망 오프를 신청하면 여기에 날짜별로 모여요. 간호사 대신 받은 요청은 오른쪽 대리 입력으로 넣을 수 있어요.' : '다른 상태나 간호사를 고르면 요청이 보여요.'}</span>
      </div> : <OffRequestGrid month={month} items={list} name={name} />}
      <ul className="history-list off-request-list">{list.map(item => <li id={`off-request-${item.requestId}`} key={item.requestId}>
        <strong>{item.date} · {name(item.nurseId)}</strong>
        <span className={`off-request-state off-status-${item.status.toLowerCase()}`}>{offStatus[item.status]} · {item.source === 'ADMIN' ? '관리자 대리 입력' : '간호사 본인 입력'}{item.afterDeadline && ' · 마감 후 신청'}</span>
        {item.note && <span className="off-note">사유: {item.note}</span>}
        <span className="notice">신청 {timestamp(item.submittedAt)}{item.decidedAt && ` · 판단 ${timestamp(item.decidedAt)}`}</span>
        <div className="actions">
          {item.status === 'SUBMITTED' && <><button type="button" disabled={locked} onClick={() => setPending({ item, action: 'confirm' })}>확정</button><button type="button" className="secondary" disabled={locked} onClick={() => setPending({ item, action: 'reject' })}>반려</button></>}
          {['SUBMITTED', 'CONFIRMED'].includes(item.status) && <button type="button" className="secondary" disabled={locked} onClick={() => setPending({ item, action: 'withdraw' })}>철회</button>}
        </div>
      </li>)}</ul>
    </section>
  const entryPanel = <aside className="off-rail" aria-label="대리 입력과 정책">
    {confirmationCard}
    <form className="card off-entry" id="off-entry" aria-label="대리 입력" onSubmit={submit}>
      <h2>간호사 대리 입력</h2>
      <fieldset className="admin-fields" disabled={locked}>
        <label className="field">대상 간호사<select required value={nurseId} onChange={e => store.updateDraft({ nurseId: e.target.value })}><option value="">선택해 주세요</option>{nurses.filter(item => item.eligible).map(item => <option key={item.nurseId} value={item.nurseId}>{item.displayName}</option>)}</select></label>
        {!nurses.some(item => item.eligible) && <p>대리 입력 가능한 간호사가 없어요. 팀·구성원 관리에서 확인해 주세요.</p>}
        <OffCalendar month={month} items={data.list.items.filter(item => item.nurseId === nurseId)} selected={date} disabled={locked} onSelect={date => store.updateDraft({ date })} />
        <label className="field off-date-field">희망 날짜<input type="date" required min={`${month}-01`} max={monthDates(month).at(-1)!} value={date} onChange={e => store.updateDraft({ date: e.target.value })} /></label>
        {noteField}
        <button disabled={locked || !dateReady || !noteOk || !nurses.some(item => item.nurseId === nurseId && item.eligible)}>{late ? '예외 대리 접수' : '대리 입력'}</button>
      </fieldset>
    </form>
    <details className="card off-policy-wrap"><summary>신청 한도·마감일 설정</summary>
    <form className="off-policy" aria-label="희망 오프 정책" onSubmit={event => { event.preventDefault(); if (limitValid && dayValid) void store.savePolicy({ monthlyLimit: Number(limit), deadlineDay: Number(day) }) }}>
      <fieldset className="admin-fields" disabled={locked}>
        <label className="field">월 한도 (0~31일)<input type="number" required min="0" max="31" step="1" value={limit} onChange={e => setLimit(e.target.value)} /></label>
        <label className="field">전달 마감일 (1~28일)<input type="number" required min="1" max="28" step="1" value={day} onChange={e => setDay(e.target.value)} /></label>
        <p className="notice">마감일이 끝나는 병동 현지 자정부터는 마감 후 신청으로 받아요. 간호사가 직접 낸 신청·확정만 한도에 들어가고 대리 입력은 빠져요. 변경은 이후 신청·철회에 적용되며 기존 요청과 초안은 바꾸지 않아요.</p>
        <button disabled={locked || !limitValid || !dayValid}>정책 저장</button>
      </fieldset>
    </form>
    </details>
    </aside>
  return <>
    {late && <p role="status" className="draft-banner off-late-banner">마감이 지나 마감 후 신청을 받는 중이에요. 마감 후 신청은 확정하기 전에는 편성 선호에도 반영되지 않고, 간호사는 직접 철회할 수 없어요.</p>}
    <div className="off-workspace">{requestsPanel}{entryPanel}</div>
  </>
}

/** Optional short reason sent with the request; the server keeps it for the nurse and ward admins only. */
function NoteField({ note, disabled, onChange }: { note: string; disabled: boolean; onChange: (value: string) => void }) {
  const length = [...note.trim()].length
  return <label className="field off-note-field">사유 (선택)
    <input type="text" value={note} maxLength={NOTE_MAX_LENGTH + 20} disabled={disabled} placeholder="예: 가족 행사, 교육 참석" onChange={e => onChange(e.target.value)} aria-describedby="off-note-help" />
    <span id="off-note-help" className={`notice${noteValid(note) ? '' : ' field-error'}`}>{noteValid(note) ? `건강·진단 같은 민감한 내용은 적지 마세요. 본인과 관리자만 봐요. ${length}/${NOTE_MAX_LENGTH}` : `사유는 한 줄, ${NOTE_MAX_LENGTH}자 이내로 적어 주세요.`}</span>
  </label>
}

const nurseStatus = { SUBMITTED: '검토 중', CONFIRMED: '확정', REJECTED: '반려', WITHDRAWN: '철회' }
const shortDay = (value: string) => new Intl.DateTimeFormat('ko-KR', { month: 'long', day: 'numeric' }).format(new Date(value))
/** "12월 10일 제출", "관리자가 대신 입력 · 12월 16일 확정": who entered it and when it was last decided. */
function historyLine(item: OffRequest): string {
  const parts = [item.source === 'ADMIN' ? '관리자가 대신 입력' : null, item.afterDeadline ? '마감 후 신청' : null,
    item.decidedAt && item.status !== 'SUBMITTED' ? `${shortDay(item.decidedAt)} ${nurseStatus[item.status]}` : `${shortDay(item.submittedAt)} 제출`]
  return parts.filter(Boolean).join(' · ')
}
