import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router'
import type { ConfirmationCheck, Diagnostic, NightDiagnostics, ReadinessItem, Roster, SeniorCoverage, Tagged } from '../draft/draftApi'
import { hourKey, type DraftReviewStore, type ReviewState } from '../draft/DraftReviewStore'
import { dayLabel, monthLabel, readinessLinks, readinessTitle, slotForViolation, type Problem } from '../draft/flow'
import { fromDraft } from '../ui/ReturnToDraft'

const statusLabel: Record<ReadinessItem['status'], string> = { COMPLETE: '설정됨', DEFAULT: '기본값 사용', WARNING: '확인 필요', MISSING: '설정 필요' }
const kindLabel = { DAY: 'Day', EVENING: 'Evening', NIGHT: 'Night' } as const
const reasonLabel: Record<SeniorCoverage['reasons'][number], string> = {
  NO_SENIOR: '근무할 수 있는 선임이 없어요',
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

/** Items that stop the month from being prepared: blocking and missing, apart from the demand the next step fills in. */
export const blockingItems = (items: readonly ReadinessItem[], ignore: readonly string[] = []) => items.filter(i => i.blocking && i.status === 'MISSING' && !ignore.includes(i.key))

function ReadinessRow({ item, wardId, month }: { item: ReadinessItem; wardId: string; month: string }) {
  const link = readinessLinks[item.key]
  return <li className={`draft-readiness-${item.status.toLowerCase()}`}>
    <span className="draft-badge">{statusLabel[item.status]}</span>
    <span className="draft-readiness-text"><strong>{readinessTitle[item.key] ?? item.key}</strong> {item.message}</span>
    {link && item.status !== 'COMPLETE' && <Link className="draft-fix-link" to={`/wards/${encodeURIComponent(wardId)}/${link.path}`} state={fromDraft(month)}>{link.label}</Link>}
  </li>
}

/**
 * Readiness as a short list: what must be fixed first, with a link to where it is fixed,
 * and the rest folded away until asked for.
 */
export function ReadinessList({ items, wardId, month, ignore = [] }: { items: readonly ReadinessItem[]; wardId: string; month: string; ignore?: readonly string[] }) {
  const [open, setOpen] = useState(false)
  const must = blockingItems(items, ignore)
  const rest = items.filter(i => !must.includes(i) && i.status !== 'COMPLETE' && !ignore.includes(i.key))
    .sort((a, b) => Number(b.status === 'WARNING') - Number(a.status === 'WARNING'))
  return <>
    {must.length > 0 && <ul className="draft-readiness" aria-label="먼저 설정할 항목">{must.map(item => <ReadinessRow key={item.key} item={item} wardId={wardId} month={month} />)}</ul>}
    {must.length === 0 && rest.length === 0 && <p className="notice">모든 항목이 설정돼 있어요.</p>}
    {rest.length > 0 && <>
      <button type="button" className="link" aria-expanded={open} onClick={() => setOpen(v => !v)}>참고할 항목 {rest.length}개 {open ? '접기' : '보기'}</button>
      {open && <ul className="draft-readiness" aria-label="참고할 항목">{rest.map(item => <ReadinessRow key={item.key} item={item} wardId={wardId} month={month} />)}</ul>}
    </>}
  </>
}

/** Step 1 without a draft: the ward's setup, then the one button that starts the month. */
export function PrepareCard({ state, wardId, month, revising, disabled, onCreate }: {
  state: ReviewState; wardId: string; month: string; revising: boolean; disabled: boolean; onCreate: () => void
}) {
  const readiness = state.readiness
  const must = readiness ? blockingItems(readiness.items, ['REQUIREMENTS']) : []
  const label = `${Number(month.slice(5, 7))}월 ${revising ? '수정 초안' : '초안'} 만들기`
  return <section className="card draft-step-card draft-prepare" aria-label="준비 확인">
    <div className="draft-prepare-main">
      <h2>{revising ? '공개된 근무표를 고치려면 수정 초안을 만들어요' : '준비 확인'}</h2>
      <p className="draft-lead">{revising
        ? `${monthLabel(month)} 공개본은 수정 초안을 다시 공개할 때까지 간호사에게 그대로 보여요.`
        : '필수 설정이 모두 있어야 초안을 만들 수 있어요. 참고 항목은 초안을 만든 뒤에도 고칠 수 있어요.'}</p>
      {state.failed.includes('readiness') && <p role="alert" className="error">설정 상태를 불러오지 못했어요. 새로고침해 주세요.</p>}
      {state.loading && !readiness && <p role="status">설정 상태를 확인하고 있어요…</p>}
      {readiness && <div aria-label="설정 준비 상태" role="region">
        <p>{must.length > 0 ? `설정 ${must.length}개를 마치면 초안을 만들 수 있어요.` : '초안을 만들 준비가 됐어요.'}</p>
        <ReadinessList items={readiness.items} wardId={wardId} month={month} ignore={['REQUIREMENTS']} />
      </div>}
    </div>
    <aside className="draft-next" aria-label="다음 할 일">
      <h3>다음 할 일</h3>
      <p className="notice">초안을 만들면 필요 인원 채우기, 자동배치로 이어져요. 초안은 공개 전까지 관리자에게만 보여요.</p>
      <button type="button" disabled={disabled || must.length > 0} onClick={onCreate}>{label}</button>
    </aside>
  </section>
}

/** The checks behind the summary, opened only when the admin wants the detail. */
export function DetailedChecks({ state, wardId, month }: { state: ReviewState; wardId: string; month: string }) {
  const [open, setOpen] = useState(false)
  const failed = state.failed.filter(f => f === 'precheck' || f === 'night')
  return <section className="card draft-details" aria-label="자세한 점검">
    <button type="button" className="link draft-details-toggle" aria-expanded={open} onClick={() => setOpen(v => !v)}>
      {open ? '자세한 점검 접기' : '자세한 점검 보기'}{failed.length > 0 && ' · 일부를 불러오지 못했어요'}
    </button>
    <p className="notice">선임 부족 예상과 Night 진단이에요. 참고용이라 공개를 막지 않아요.</p>
    {open && <>
      <PrecheckCard state={state} wardId={wardId} month={month} />
      <NightCard state={state} />
    </>}
  </section>
}

function PrecheckCard({ state, wardId, month }: { state: ReviewState; wardId: string; month: string }) {
  const precheck = state.precheck
  if (state.failed.includes('precheck')) return <div className="draft-review" role="region" aria-label="자동배치 전 점검"><p role="alert" className="error">자동배치 전 점검을 불러오지 못했어요. 새로고침해 주세요.</p></div>
  if (!precheck) return null
  const shortages = precheck.seniorCoverage.filter(c => c.shortage)
  return <div className="draft-review" role="region" aria-label="자동배치 전 점검">
    <h3>설정 점검</h3>
    <ReadinessList items={precheck.items} wardId={wardId} month={month} />
    {shortages.length > 0 && <>
      <h3>선임 부족 예상</h3>
      <ul className="draft-readiness" aria-label="선임 부족 예상">{shortages.map(c => <li key={`${c.teamId}-${c.shiftKind ?? 'ALL'}`} className="draft-readiness-warning">
        <span className="draft-badge">{c.teamName} {c.shiftKind ? kindLabel[c.shiftKind] : '전체'}</span>
        <span>{c.reasons.map(r => reasonLabel[r]).join(' · ')}. 필요 {c.requiredSeniorDays}일 · 가능 {c.seniorShiftCapacity}일 (선임 {c.availableSeniors}명){c.firstShortDate ? ` · 처음 부족한 날 ${dayLabel(c.firstShortDate)}` : ''}</span>
      </li>)}</ul>
      <p className="notice">부족이 없어도 휴식·연차 때문에 선임 칸이 빌 수 있어요.</p>
    </>}
  </div>
}

function NightCard({ state }: { state: ReviewState }) {
  if (state.failed.includes('night')) return <div className="draft-review" role="region" aria-label="Night 진단"><p role="alert" className="error">Night 진단을 불러오지 못했어요. 공개는 막지 않아요.</p></div>
  const night = state.night
  if (!night) return null
  const head = night.dedicatedHeadcount
  const flagged = night.items.filter(n => n.sofStatus === 'MISSING' || n.sofStatus === 'EXCESS' || n.dedicatedNightStatus === 'BELOW_MINIMUM' || n.issues.length > 0)
  return <div className="draft-review" role="region" aria-label="Night 진단">
    <h3>Night 진단</h3>
    <p>Night 전담 인원 {head.assigned}/{head.required}명 · <strong>{headcountLabel[head.status]}</strong></p>
    {flagged.length === 0 ? <p className="notice">SOF와 전담 Night 최소 횟수에 확인할 간호사가 없어요.</p> : <ul className="draft-readiness" aria-label="Night 확인 필요 간호사">{flagged.map(n => <li key={n.nurseId} className="draft-readiness-warning">
      <span className="draft-badge">{n.displayName}</span>
      <span>Night {n.nightCount}회
        {n.sofStatus === 'MISSING' && ` · SOF ${n.sofDays}/${n.sofRequiredDays}일, 휴식일에 SOF를 넣어 주세요`}
        {n.sofStatus === 'EXCESS' && ` · SOF ${n.sofDays}일로 필요(${n.sofRequiredDays}일)보다 많아요`}
        {n.dedicatedNightStatus === 'BELOW_MINIMUM' && ` · 전담 최소 Night까지 ${n.nightShortfall}회 부족`}
        {n.issues.map(i => ` · ${issueLabel[i] ?? i}`).join('')}
      </span>
    </li>)}</ul>}
  </div>
}

const problemKind = { rule: '규칙 위반', senior: '선임 필요', general: '빈 칸' } as const

/**
 * Problems in working order: placed slots on a date with a hard rule violation first (they block publishing),
 * then empty slots by date. Each one opens its slot.
 */
export function ProblemList({ problems, violations, teams, selectedSlotId, disabled, onSelect }: {
  problems: Problem[]; violations: Diagnostic[]; teams: Record<string, string>; selectedSlotId: string | null; disabled: boolean; onSelect: (slotId: string) => void
}) {
  const rules = problems.filter(p => p.kind === 'rule'), empty = problems.filter(p => p.kind !== 'rule')
  const senior = empty.filter(p => p.kind === 'senior').length
  const row = (p: Problem) => <li key={`${p.kind}-${p.slotId}`}>
    <button type="button" className={`draft-problem draft-problem-${p.kind}`} aria-pressed={p.slotId === selectedSlotId} disabled={disabled} onClick={() => onSelect(p.slotId)}>
      <span>{dayLabel(p.date)}{p.teamId ? ` · ${teams[p.teamId] ?? '삭제된 팀'}` : ''} · {p.shiftCode}{p.nurse ? ` · ${p.nurse}` : ''}</span>
      <span className="draft-problem-kind">{problemKind[p.kind]}</span>
    </button>
  </li>
  // A violation without a date cannot point at a slot; it is still shown so nothing blocking goes unseen.
  const undated = violations.filter(v => !v.affectedDate)
  return <section className="card draft-problems" aria-label="문제 칸">
    {(rules.length > 0 || violations.length > 0) && <div role="alert" className="draft-problem-rules">
      <h3>꼭 고쳐야 할 규칙 위반 {violations.length}건</h3>
      <ul className="draft-rule-reasons">{violations.map((v, i) => <li key={`${v.code}-${i}`}>{v.affectedDate ? `${dayLabel(v.affectedDate)} · ` : ''}{v.message}</li>)}</ul>
      <p className="notice">{rules.length > 0 ? '아래 칸의 배치를 바꾸거나 해제해야 공개할 수 있어요.' : '고치기 전에는 공개할 수 없어요.'}</p>
      {rules.length > 0 && <ol className="draft-problem-list" aria-label="규칙 위반 칸">{rules.map(row)}</ol>}
      {rules.length === 0 && violations.length > undated.length && <p className="notice">어느 칸이 어긋났는지 불러오지 못했어요. 새로고침해 주세요.</p>}
      {undated.length > 0 && rules.length === 0 && <p className="notice">날짜가 없는 위반이에요. 새로고침한 뒤에도 남으면 근무 설정을 확인해 주세요.</p>}
    </div>}
    {empty.length === 0 && violations.length === 0 && <><h2>문제 칸</h2><p>비어 있는 칸이 없어요. 공개 전 확인으로 넘어가면 돼요.</p></>}
    {empty.length > 0 && <>
      <h2>문제 칸 {empty.length}개</h2>
      <p className="notice">{senior > 0 ? `선임이 필요한 빈 칸 ${senior}개를 먼저 채워 주세요.` : '빈 칸을 채우거나, 비워 둔 채 공개할 수도 있어요.'}</p>
      <details open={empty.length <= 5}><summary>미충원 목록 {empty.length}개</summary><ol className="draft-problem-list" aria-label="빈 칸">{empty.map(row)}</ol></details>
    </>}
  </section>
}

/**
 * Step 4: what the admin is agreeing to leave as it is, then publishing. Refusals stay inside the
 * dialog with a way back to the problem slots.
 */
export function ConfirmDialog({ roster, review, state, teams, editLocked, onClose, onGoToSlot }: {
  roster: Tagged<Roster>; review: DraftReviewStore; state: ReviewState; teams: Record<string, string>; editLocked: boolean; onClose: () => void; onGoToSlot: (slotId: string) => void
}) {
  // Only a slot the server names for this rule on this date is offered; a date alone never picks a slot.
  const reason = (d: Diagnostic, i: number) => {
    const slotId = slotForViolation(state.affected, d)
    return <li key={`${d.code}-${d.affectedDate ?? ''}-${i}`}>
      {d.affectedDate && <time dateTime={d.affectedDate}>{dayLabel(d.affectedDate)} </time>}{d.message}
      {slotId && <button type="button" className="link" onClick={() => onGoToSlot(slotId)}>{dayLabel(d.affectedDate!)} 칸 고치러 가기</button>}
    </li>
  }
  const heading = useRef<HTMLHeadingElement>(null)
  useEffect(() => { heading.current?.focus() }, [])
  const check = state.check
  // A refusal that repeats a violation already listed above is not shown twice.
  const same = (a: Diagnostic, b: Diagnostic) => a.code === b.code && a.affectedDate === b.affectedDate && a.message === b.message
  const refusals = state.violations.filter(v => !check?.blockingViolations.some(b => same(b, v)))
  const disabled = editLocked || review.holding
  const month = Number(roster.value.month.slice(5, 7))
  const fresh = check && check.revision === roster.value.revision
  const nothingToAck = check && check.generalUnfilled.count + check.seniorUnfilled.count + check.hourShortfalls.count === 0
  return <div className="draft-dialog-backdrop" onKeyDown={e => { if (e.key === 'Escape' && !state.confirming) onClose() }} onClick={e => { if (e.target === e.currentTarget && !state.confirming) onClose() }}>
    <section className="card draft-dialog" role="dialog" aria-modal="true" aria-label="확정 전 확인">
      <h2 ref={heading} tabIndex={-1}>{monthLabel(roster.value.month)} 근무표를 공개할까요?</h2>
      <p className="draft-lead">공개하면 간호사 달력에 바로 보여요. 남은 항목을 확인했다고 체크해 주세요.</p>
      {state.loading && <p role="status">확인 항목을 불러오고 있어요…</p>}
      {state.failed.includes('check') && <p role="alert" className="error">확인 항목을 불러오지 못해 공개할 수 없어요. 새로고침해 주세요.</p>}
      {check && <>
        {check.blockingViolations.length > 0 && <div role="alert" className="error"><p>지켜야 하는 근무 규칙을 어긴 곳이 {check.blockingViolations.length}곳 있어 공개할 수 없어요.</p>
          <ul>{check.blockingViolations.map(reason)}</ul></div>}
        {!check.confirmable && check.blockingViolations.length === 0 && <p className="error">지금은 공개할 수 없어요. 근무 칸이 있는 초안인지 확인해 주세요.</p>}
        <SlotGroup title="선임 빈 칸" group="senior" items={check.seniorUnfilled.items} review={review} state={state} teams={teams} disabled={disabled} />
        <SlotGroup title="빈 칸" group="general" items={check.generalUnfilled.items} review={review} state={state} teams={teams} disabled={disabled} />
        {check.hourShortfalls.count > 0 && <fieldset className="draft-ack-group">
          <legend>목표 시간보다 적은 간호사 {check.hourShortfalls.count}명 · 합계 {hours(check.hourShortfalls.totalShortfallMinutes)}</legend>
          <GroupToggle checked={check.hourShortfalls.items.every(i => state.ackedHours.includes(hourKey(i.nurseId, i.shortfallMinutes)))} disabled={disabled} onChange={on => review.setGroup('hours', on)} label="목표 시간 부족 모두 확인" />
          <details open={check.hourShortfalls.count <= 5}><summary>간호사별 부족 시간 {check.hourShortfalls.count}명</summary><ul>{check.hourShortfalls.items.map(i => <li key={i.nurseId}><label className="check">
            <input type="checkbox" disabled={disabled} checked={state.ackedHours.includes(hourKey(i.nurseId, i.shortfallMinutes))} onChange={() => review.toggleHour(i.nurseId, i.shortfallMinutes)} />
            <span><strong>{i.displayName}</strong> 목표 {hours(i.targetMinutes)} · 환산 {hours(i.creditMinutes)} · {hours(i.shortfallMinutes)} 부족</span>
          </label></li>)}</ul></details>
        </fieldset>}
        {nothingToAck && check.blockingViolations.length === 0 && <p>확인할 빈 칸이나 목표 시간 부족이 없어요.</p>}
        {!fresh && <p role="alert" className="error">확인 항목이 최신 근무표와 달라요. 새로고침해 주세요.</p>}
      </>}
      {state.notice && !state.pendingConfirm && <div role={state.error ? 'alert' : 'status'} className={state.error ? 'error draft-dialog-failure' : 'notice'}>
        <p>{state.error ? `공개하지 못했어요. ${state.notice}` : state.notice}</p>
        {refusals.length > 0 && <ul aria-label="공개하지 못한 이유">{refusals.map(reason)}</ul>}
      </div>}
      {!review.ready && !state.pendingConfirm && check?.confirmable && fresh && <p className="notice">모든 항목을 확인하면 공개할 수 있어요.</p>}
      <div className="actions draft-dialog-actions">
        <button type="button" className="secondary" disabled={state.confirming} onClick={onClose}>{state.error ? '문제 칸으로 돌아가기' : '취소'}</button>
        <button type="button" disabled={disabled || !review.ready} onClick={() => void review.confirm(roster.value.rosterId, roster.value.month, roster.etag, roster.value.revision)}>
          {state.confirming ? '공개하는 중…' : `${month}월 근무표 공개하기`}
        </button>
      </div>
    </section>
  </div>
}

function GroupToggle({ checked, disabled, onChange, label }: { checked: boolean; disabled: boolean; onChange: (on: boolean) => void; label: string }) {
  return <label className="check draft-ack-all"><input type="checkbox" checked={checked} disabled={disabled} onChange={e => onChange(e.target.checked)} />{label}</label>
}

function SlotGroup({ title, group, items, review, state, teams, disabled }: {
  title: string; group: 'general' | 'senior'; items: ConfirmationCheck['generalUnfilled']['items']; review: DraftReviewStore; state: ReviewState; teams: Record<string, string>; disabled: boolean
}) {
  if (items.length === 0) return null
  return <fieldset className="draft-ack-group">
    <legend>{title} {items.length}개</legend>
    <GroupToggle checked={items.every(i => state.ackedSlots.includes(i.slotId))} disabled={disabled} onChange={on => review.setGroup(group, on)} label={`${title} 모두 확인`} />
    <details open={items.length <= 5}><summary>확인 대상 {items.length}개</summary><ul>{items.map(i => <li key={i.slotId}><label className="check">
      <input type="checkbox" disabled={disabled} checked={state.ackedSlots.includes(i.slotId)} onChange={() => review.toggleSlot(i.slotId)} />
      <span><time dateTime={i.date}>{dayLabel(i.date)}</time> {i.teamId ? `${teams[i.teamId] ?? '삭제된 팀'} ` : ''}{i.shiftCode} · {i.message}</span>
    </label></li>)}</ul></details>
  </fieldset>
}
