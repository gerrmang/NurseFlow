import { useState } from 'react'
import { Link } from 'react-router'
import { ConfirmDialog } from '../ui/ConfirmDialog'
import type { ConfirmationCheck, NightDiagnostics, ReadinessItem, Roster, SeniorCoverage, Tagged } from '../draft/draftApi'
import { hourKey, type DraftReviewStore, type ReviewState } from '../draft/DraftReviewStore'

const statusLabel: Record<ReadinessItem['status'], string> = { COMPLETE: '설정됨', DEFAULT: '기본값 사용', WARNING: '주의', MISSING: '필수 설정 없음' }
const kindLabel = { DAY: 'Day', EVENING: 'Evening', NIGHT: 'Night' } as const
const reasonLabel: Record<SeniorCoverage['reasons'][number], string> = {
  NO_SENIOR: '가용 선임이 없어요',
  MONTHLY_CAPACITY: '이 달 선임 근무일이 모자라요',
  SAME_DAY: '같은 시간 선임 칸이 선임 수보다 많아요',
}
const issueLabel: Record<NightDiagnostics['items'][number]['issues'][number], string> = {
  WORK_PATTERN_NOT_NIGHT_ONLY: '전담 기간이 있지만 근무 형태가 Night 전담이 아니에요',
  NO_DEDICATED_TERM: '근무 형태는 Night 전담이지만 이 달 전담 기간이 없어요',
  NOT_ROSTERABLE: '편성 대상이 아니에요',
  ROTATION_EXCEEDED: '전담 기간이 순환 개월 수를 넘었어요',
}
const headcountLabel = { SHORTAGE: '부족', MET: '충족', EXCESS: '초과' } as const
export const hours = (minutes: number) => `${Math.floor(minutes / 60)}시간${minutes % 60 ? ` ${minutes % 60}분` : ''}`

/** Setup guidance shown before a draft exists. */
export function ReadinessCard({ state }: { state: ReviewState }) {
  if (state.failed.includes('readiness')) return <section className="card draft-review" aria-label="설정 준비 상태"><p role="alert" className="error">설정 준비 상태를 불러오지 못했어요. 새로고침해 주세요.</p></section>
  const readiness = state.readiness
  if (!readiness) return null
  return <section className="card draft-review" aria-label="설정 준비 상태">
    <h2>설정 준비 상태</h2>
    <p>{readiness.ready ? '자동배치에 필요한 필수 설정이 있어요.' : '필수 설정이 빠져 있어 자동배치를 시작할 수 없어요.'} ({readiness.completedCount}/{readiness.totalCount} 설정됨)</p>
    <ReadinessList items={readiness.items} />
  </section>
}

function ReadinessList({ items }: { items: ReadinessItem[] }) {
  const open = items.filter(i => i.status !== 'COMPLETE').sort((a, b) => Number(b.blocking) - Number(a.blocking))
  if (open.length === 0) return <p className="notice">모든 항목이 설정돼 있어요.</p>
  return <ul className="draft-readiness">{open.map(item => <li key={item.key} className={`draft-readiness-${item.status.toLowerCase()}`}>
    <span className="draft-badge">{statusLabel[item.status]}</span><span>{item.message}</span>
  </li>)}</ul>
}

export function DraftReviewPanel({ wardId, roster, review, state, teams, editLocked, onSelectSlot, onFocusNurse }: {
  wardId: string; roster: Tagged<Roster>; review: DraftReviewStore; state: ReviewState; teams: Record<string, string>; editLocked: boolean; onSelectSlot?: (id: string) => void; onFocusNurse?: (id: string) => void
}) {
  const fresh = state.loadedFor === `${roster.value.rosterId}:${roster.etag}`
  return <div className="draft-review-stack">
    {state.loading && <p role="status">확정 전 점검 항목을 불러오고 있어요…</p>}
    {fresh && <>
      <DiagnosticSummary state={state} teams={teams} onSelectSlot={onSelectSlot} onFocusNurse={onFocusNurse} />
      <details className="draft-confirm-review" open>
        <summary>확정 항목 확인</summary>
      <ConfirmCard roster={roster} review={review} state={state} teams={teams} editLocked={editLocked} onSelectSlot={onSelectSlot} onFocusNurse={onFocusNurse} />
      </details>
      <NightCard state={state} onFocusNurse={onFocusNurse} />
      <PrecheckCard state={state} wardId={wardId} />
    </>}
  </div>
}

function DiagnosticSummary({ state, teams, onSelectSlot, onFocusNurse }: { state: ReviewState; teams: Record<string, string>; onSelectSlot?: (id: string) => void; onFocusNurse?: (id: string) => void }) {
  const check = state.check
  if (!check || state.failed.includes('check')) return null
  return <section className="card draft-review draft-diagnostic-card" aria-label="초안 진단">
    <h2>진단</h2>
    <div className="draft-diagnostic-heading"><h3>필수 규칙 위반</h3><span className={`badge ${check.blockingViolations.length ? 'badge-warning' : 'badge-complete'}`}>{check.blockingViolations.length}</span></div>
    {check.blockingViolations.length === 0 ? <p className="notice">필수 규칙 위반이 없어요.</p> : <ul>{check.blockingViolations.map((d, i) => <li key={i} className="draft-reason">{d.affectedDate} {d.message}</li>)}</ul>}
    {([['일반 미충원', check.generalUnfilled], ['선임 미충원', check.seniorUnfilled]] as const).map(([title, group]) => <div key={title}>
      <h3>{title} {group.count}</h3>
      {group.items.map(item => <button type="button" className="draft-diagnostic-item" key={item.slotId} disabled={!onSelectSlot} onClick={() => onSelectSlot?.(item.slotId)}>
        <span>{item.date} · {item.shiftCode}{item.teamId ? ` · ${teams[item.teamId] ?? '삭제된 팀'}` : ''}<small>{item.message}</small></span>
      </button>)}
    </div>)}
    <h3>목표 미달 {check.hourShortfalls.count}명</h3>
    {check.hourShortfalls.items.map(item => <button type="button" className="draft-diagnostic-item" key={item.nurseId} disabled={!onFocusNurse} onClick={() => onFocusNurse?.(item.nurseId)}>
      <span>{item.displayName}<small>{hours(item.creditMinutes)} / {hours(item.targetMinutes)} · {hours(item.shortfallMinutes)} 부족</small></span>
    </button>)}
    {state.night && !state.failed.includes('night') && <><h3>SOF 미배치 {state.night.items.filter(n => n.sofStatus === 'MISSING').length}</h3>{state.night.items.filter(n => n.sofStatus === 'MISSING').map(item => <button type="button" className="draft-diagnostic-item" key={item.nurseId} disabled={!onFocusNurse} onClick={() => onFocusNurse?.(item.nurseId)}><span>{item.displayName} · Night {item.nightCount}회<small>SOF {item.sofDays}/{item.sofRequiredDays}일</small></span></button>)}</>}
  </section>
}

function PrecheckCard({ state, wardId }: { state: ReviewState; wardId: string }) {
  const precheck = state.precheck
  if (state.failed.includes('precheck')) return <section className="card draft-review" aria-label="자동배치 전 점검"><p role="alert" className="error">자동배치 전 점검을 불러오지 못했어요. 새로고침해 주세요.</p></section>
  if (!precheck) return null
  const shortages = precheck.seniorCoverage.filter(c => c.shortage)
  return <section className="card draft-review" aria-label="자동배치 전 점검">
    <h2>자동배치 전 점검</h2>
    <p>{precheck.ready ? '필수 설정이 있어 자동배치를 시작할 수 있어요.' : '필수 설정이 빠져 자동배치가 거부돼요.'} <Link to={`/wards/${encodeURIComponent(wardId)}/schedule-settings`}>근무 설정</Link></p>
    <ReadinessList items={precheck.items} />
    {shortages.length > 0 && <>
      <h3>선임 부족 예상</h3>
      <ul className="draft-readiness" aria-label="선임 부족 예상">{shortages.map(c => <li key={`${c.teamId}-${c.shiftKind ?? 'ALL'}`} className="draft-readiness-warning">
        <span className="draft-badge">{c.teamName} {c.shiftKind ? kindLabel[c.shiftKind] : '전체'}</span>
        <span>{c.reasons.map(r => reasonLabel[r]).join(' · ')}. 필요 {c.requiredSeniorDays}일 · 가능 {c.seniorShiftCapacity}일 (선임 {c.availableSeniors}명){c.firstShortDate ? ` · 처음 부족한 날 ${c.firstShortDate}` : ''}</span>
      </li>)}</ul>
      <p className="notice">상한 계산이라 부족이 없어도 휴식·연차 규칙 때문에 선임 칸이 빌 수 있어요. 알림일 뿐 생성을 막지 않아요.</p>
    </>}
  </section>
}

function NightCard({ state, onFocusNurse }: { state: ReviewState; onFocusNurse?: (id: string) => void }) {
  if (state.failed.includes('night')) return <section className="card draft-review" aria-label="Night 진단"><p role="alert" className="error">Night 진단을 불러오지 못했어요. 확정은 막지 않아요.</p></section>
  const night = state.night
  if (!night) return null
  const head = night.dedicatedHeadcount
  const flagged = night.items.filter(n => n.sofStatus === 'MISSING' || n.sofStatus === 'EXCESS' || n.dedicatedNightStatus === 'BELOW_MINIMUM' || n.issues.length > 0)
  return <section className="card draft-review" aria-label="Night 진단">
    <h2>Night 진단</h2>
    <p>Night 전담 인원 {head.assigned}/{head.required}명 · <strong>{headcountLabel[head.status]}</strong></p>
    {flagged.length === 0 ? <p className="notice">SOF와 전담 Night 최소 횟수에 확인할 간호사가 없어요.</p> : <ul className="draft-readiness" aria-label="Night 확인 필요 간호사">{flagged.map(n => <li key={n.nurseId} className="draft-readiness-warning">
      <span className="draft-badge">{n.displayName}</span>
      <span>Night {n.nightCount}회
        {n.sofStatus === 'MISSING' && ` · SOF ${n.sofDays}/${n.sofRequiredDays}일, 휴식일에 SOF를 넣어 주세요`}
        {n.sofStatus === 'EXCESS' && ` · SOF ${n.sofDays}일로 필요(${n.sofRequiredDays}일)보다 많아요`}
        {n.dedicatedNightStatus === 'BELOW_MINIMUM' && ` · 전담 최소 Night까지 ${n.nightShortfall}회 부족`}
        {n.issues.map(i => ` · ${issueLabel[i] ?? i}`).join('')}
      </span>
      {onFocusNurse && <button className="link" type="button" onClick={() => onFocusNurse(n.nurseId)}>{n.displayName} 시간 진단 보기</button>}
    </li>)}</ul>}
    <p className="notice">Night 진단은 참고용이며 확정을 막지 않아요.</p>
  </section>
}

function ConfirmCard({ roster, review, state, teams, editLocked, onSelectSlot, onFocusNurse }: { roster: Tagged<Roster>; review: DraftReviewStore; state: ReviewState; teams: Record<string, string>; editLocked: boolean; onSelectSlot?: (id: string) => void; onFocusNurse?: (id: string) => void }) {
  const [asking, setAsking] = useState(false)
  const check = state.check
  if (state.failed.includes('check')) return <section className="card draft-review" aria-label="확정 전 확인"><p role="alert" className="error">확정 전 확인 항목을 불러오지 못해 확정할 수 없어요. 새로고침해 주세요.</p></section>
  if (!check) return null
  const disabled = editLocked || review.holding || check.blockingViolations.length > 0
  return <section className="card draft-review draft-confirm-card" aria-label="확정 전 확인">
    <h2>확정 전 확인</h2>
    {check.blockingViolations.length > 0 && <div role="alert" className="error"><p>필수 근무 규칙 위반 {check.blockingViolations.length}건이 있어 확인해도 확정할 수 없어요.</p>
      <ul>{check.blockingViolations.map((d, i) => <li key={`${d.code}-${i}`}>{d.affectedDate && <time dateTime={d.affectedDate}>{d.affectedDate} </time>}{d.message}</li>)}</ul></div>}
    {!check.confirmable && check.blockingViolations.length === 0 && <p className="error">지금은 확정할 수 없어요. 근무 칸이 있는 초안인지 확인해 주세요.</p>}
    {check.blockingViolations.length === 0 && <>
    <SlotGroup title="일반 미충원" group="general" items={check.generalUnfilled.items} review={review} state={state} teams={teams} disabled={disabled} onSelectSlot={onSelectSlot} />
    <SlotGroup title="선임 미충원" group="senior" items={check.seniorUnfilled.items} review={review} state={state} teams={teams} disabled={disabled} onSelectSlot={onSelectSlot} />
    {check.hourShortfalls.count > 0 && <fieldset className="draft-ack-group">
      <legend>목표시간 미달 {check.hourShortfalls.count}명 · 합계 {hours(check.hourShortfalls.totalShortfallMinutes)}</legend>
      <GroupToggle checked={check.hourShortfalls.items.every(i => state.ackedHours.includes(hourKey(i.nurseId, i.shortfallMinutes)))} disabled={disabled} onChange={on => review.setGroup('hours', on)} label="목표시간 미달 모두 확인" />
      <ul>{check.hourShortfalls.items.map(i => <li key={i.nurseId}><label className="check">
        <input type="checkbox" disabled={disabled} checked={state.ackedHours.includes(hourKey(i.nurseId, i.shortfallMinutes))} onChange={() => review.toggleHour(i.nurseId, i.shortfallMinutes)} />
        <span><strong>{i.displayName}</strong> 목표 {hours(i.targetMinutes)} · 환산 {hours(i.creditMinutes)} · {hours(i.shortfallMinutes)} 부족</span>
      </label>{onFocusNurse && <button type="button" className="link" onClick={() => onFocusNurse(i.nurseId)}>{i.displayName} 시간 진단 보기</button>}</li>)}</ul>
    </fieldset>}</>}
    {check.generalUnfilled.count + check.seniorUnfilled.count + check.hourShortfalls.count === 0 && check.blockingViolations.length === 0 && <p>확인할 미충원이나 목표시간 미달이 없어요.</p>}
    {state.notice && !state.pendingConfirm && <p role={state.error ? 'alert' : 'status'} className={state.error ? 'error' : 'notice'}>{state.notice}</p>}
    {state.violations.length > 0 && <ul aria-label="확정 거부 사유">{state.violations.map((d, i) => <li key={`${d.code}-${i}`} className="draft-reason">{d.affectedDate && `${d.affectedDate} `}{d.message}</li>)}</ul>}
    {!state.pendingConfirm && <button type="button" disabled={disabled || !review.ready} onClick={() => setAsking(true)}>확정하고 공개</button>}
    {asking && !state.pendingConfirm && <ConfirmDialog title="확정 확인" confirmLabel="확정" confirmDisabled={disabled || !review.ready} onClose={() => setAsking(false)} onConfirm={() => { setAsking(false); void review.confirm(roster.value.rosterId, roster.value.month, roster.etag, roster.value.revision) }}>
      <p>{roster.value.month} 근무표를 확정하면 간호사 달력에 바로 공개돼요. 서버가 필수 규칙과 확인 항목을 다시 계산해 다르면 거부해요.</p>
      <p>일반 미충원 {check.generalUnfilled.count}칸 · 선임 미충원 {check.seniorUnfilled.count}칸 · 목표시간 미달 {check.hourShortfalls.count}명</p>
    </ConfirmDialog>}
    {check.revision !== roster.value.revision && <p role="alert" className="error">확인 항목이 지금 근무표(revision {roster.value.revision})와 다른 revision {check.revision} 기준이라 확정할 수 없어요. 새로고침해 주세요.</p>}
    {!review.ready && !state.pendingConfirm && check.confirmable && check.revision === roster.value.revision && <p className="notice">모든 항목을 확인하면 확정할 수 있어요.</p>}
  </section>
}

function GroupToggle({ checked, disabled, onChange, label }: { checked: boolean; disabled: boolean; onChange: (on: boolean) => void; label: string }) {
  return <label className="check draft-ack-all"><input type="checkbox" checked={checked} disabled={disabled} onChange={e => onChange(e.target.checked)} />{label}</label>
}

function SlotGroup({ title, group, items, review, state, teams, disabled, onSelectSlot }: {
  title: string; group: 'general' | 'senior'; items: ConfirmationCheck['generalUnfilled']['items']; review: DraftReviewStore; state: ReviewState; teams: Record<string, string>; disabled: boolean; onSelectSlot?: (id: string) => void
}) {
  if (items.length === 0) return null
  return <fieldset className="draft-ack-group">
    <legend>{title} {items.length}칸</legend>
    <GroupToggle checked={items.every(i => state.ackedSlots.includes(i.slotId))} disabled={disabled} onChange={on => review.setGroup(group, on)} label={`${title} 모두 확인`} />
    <ul>{items.map(i => <li key={i.slotId}><label className="check">
      <input type="checkbox" disabled={disabled} checked={state.ackedSlots.includes(i.slotId)} onChange={() => review.toggleSlot(i.slotId)} />
      <span><time dateTime={i.date}>{i.date}</time> {i.teamId ? `${teams[i.teamId] ?? '삭제된 팀'} ` : ''}{i.shiftCode} · {i.message}</span>
    </label>{onSelectSlot && <button type="button" className="link" onClick={() => onSelectSlot(i.slotId)}>{i.date} {i.shiftCode} 현재 칸 보기</button>}</li>)}</ul>
  </fieldset>
}
