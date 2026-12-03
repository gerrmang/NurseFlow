import { SettingsNav } from '../ui/SettingsNav'
import { useEffect, useMemo, useState, useSyncExternalStore } from 'react'
import { AppliedSummary } from '../ui/AppliedSummary'
import { Link } from 'react-router'
import { ReturnToDraft, useDraftMonth } from '../ui/ReturnToDraft'
import { createNightSettingsApi, nightPolicyFields, type NightTerm } from '../api/nightSettingsApi'
import { NightSettingsStore, termStatusLabel, type NightSettingsState } from '../night/NightSettingsStore'
import { moveMonth } from '../roster/PublishedRosterStore'
import { useSessionManager } from '../session/SessionContext'
import '../schedule/schedule-settings.css'
import '../night/night-settings.css'

const thisMonth = () => { const d = new Date(); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}` }

export function NightSettingsPage({ wardId }: { wardId: string }) {
  const manager = useSessionManager()
  const store = useMemo(() => new NightSettingsStore(createNightSettingsApi((p, i) => manager.authorizedFetch(p, i), wardId), () => manager.api.getWards(), wardId), [manager, wardId])
  const s = useSyncExternalStore(store.subscribe, store.getSnapshot)
  const draftMonth = useDraftMonth()
  const summaryMonth = draftMonth ?? thisMonth()
  const dedicatedCount = new Set(s.terms.filter(t => t.status !== 'CANCELLED' && t.startMonth <= summaryMonth && summaryMonth <= t.endMonth).map(t => t.nurseId)).size
  useEffect(() => { store.activate(); void store.reload(); return () => store.dispose() }, [store])
  return <main className="page settings-page night-page">
    <div className="settings-main">
      <SettingsNav wardId={wardId} />
      <ReturnToDraft wardId={wardId} />
      <header className="toolbar"><div><h1>Night 정책·전담 설정</h1><p>{s.wardName || '병동'} · 관리자 설정</p></div><button type="button" className="secondary" disabled={s.loading || s.busy} onClick={() => void store.reload()}>최신 설정 조회</button></header>
      {s.policy && !s.forbidden && <AppliedSummary items={[
        `Night 전담 ${summaryMonth} · ${dedicatedCount}명 적용 중`,
        `월 Night ${s.policy.sofNightThreshold}회 이상이면 SOF ${s.policy.sofDays}일 제안`,
      ]} note="저장하면 다음 자동배치부터 반영돼요. Night 전담 간호사에게 Night를 먼저 배치하고, 기준 이상 Night를 한 간호사에게는 SOF를 제안해요. 이미 배치한 초안은 다시 자동배치해야 바뀌어요. 값은 병원·병동이 정하는 기준이에요(법정 기준 아님)." />}
      {s.loading && <p role="status">최신 설정 조회 중…</p>}
      {s.busy && <p role="status">처리 중이에요.</p>}
      {s.notice && <p role={s.error ? 'alert' : 'status'} className={s.error ? 'error' : 'notice'}>{s.notice}</p>}
      {s.forbidden && <p><Link to="/wards">내 병동으로</Link></p>}
      {s.policy && s.form && !s.forbidden && <PolicyCard s={s} store={store} />}
      {s.policy && !s.forbidden && <TermsCard s={s} store={store} />}
    </div>
  </main>
}

function PolicyCard({ s, store }: { s: NightSettingsState; store: NightSettingsStore }) {
  const disabled = store.locked || s.uncertain
  return <section className="card" aria-label="Night 정책">
    <h2>Night 정책</h2>
    <p>일반 간호사가 한 달에 Night를 기준 횟수 이상 하면 같은 달에 SOF가 필요해요. 전담자는 SOF 일반 규칙에서 빠지고 월 최소 Night 횟수를 확인해요. SOF 일수를 0으로 두면 SOF 진단을 꺼요.</p>
    <form onSubmit={e => { e.preventDefault(); void store.savePolicy() }}>
      <fieldset className="admin-fields staff-grid" disabled={disabled}>
        {nightPolicyFields.map(([key, label, unit, min, max]) => {
          const value = s.form![key]
          return <label className="field" key={key}>{label} ({unit})
            <input aria-label={`${label} (${unit})`} type="number" required min={min} max={max} step={1} value={Number.isFinite(value) ? value : ''} onChange={e => store.editPolicy({ ...s.form!, [key]: e.target.value === '' ? NaN : Number(e.target.value) })} />
            <span>{min}~{max}{unit}{s.conflict && s.policy![key] !== value ? ` · 최신 저장값 ${s.policy![key]}${unit}` : ''}</span>
            {s.conflicts.includes(key) && <span className="actions" role="group" aria-label={`${label} 값 선택`}>
              <span className="error">다른 관리자도 이 값을 바꿨어요.</span>
              <button type="button" className="secondary" onClick={() => store.resolveConflict(key, 'mine')}>내 값 {Number.isFinite(value) ? value : ''}{unit} 쓰기</button>
              <button type="button" className="secondary" onClick={() => store.resolveConflict(key, 'theirs')}>최신 값 {s.policy![key]}{unit} 쓰기</button>
            </span>}
          </label>
        })}
      </fieldset>
      <button disabled={!store.canSavePolicy}>Night 정책 저장</button>
    </form>
    <p className="notice">정책 revision {s.policy!.policyRevision} 기준으로 저장해요. 다른 관리자가 먼저 바꿨다면 저장하지 않고 최신 값을 보여 드려요.</p>
  </section>
}

function TermsCard({ s, store }: { s: NightSettingsState; store: NightSettingsStore }) {
  const current = thisMonth()
  const eligible = s.nurses.filter(n => n.eligible)
  const [nurseId, setNurseId] = useState('')
  const draftMonth = useDraftMonth()
  const [start, setStart] = useState(draftMonth ?? moveMonth(current, 1))
  const [end, setEnd] = useState('')
  const locked = store.locked
  const byNurse = new Map<string, NightTerm[]>()
  for (const t of [...s.terms].sort((a, b) => a.startMonth.localeCompare(b.startMonth))) byNurse.set(t.nurseId, [...(byNurse.get(t.nurseId) ?? []), t])
  const rows = [...byNurse.entries()].sort(([a], [b]) => store.nurseName(a).localeCompare(store.nurseName(b), 'ko'))
  return <section className="card" aria-label="Night 전담 기간">
    <h2>Night 전담 기간</h2>
    <p>간호사를 월 단위(1~12개월)로 Night 전담에 지정해요. 종료 월을 비우면 순환 개월 수({s.policy!.dedicatedRotationMonths}개월)만큼 지정돼요. 같은 간호사의 기간은 겹칠 수 없어요. 연장은 새 기간으로 지정해요.</p>
    <form className="night-term-form" onSubmit={e => { e.preventDefault(); if (nurseId) void store.createTerm(nurseId, start, end || null).then(ok => { if (ok) { setNurseId(''); setEnd('') } }) }}>
      <fieldset className="admin-fields staff-grid" disabled={locked}>
        <legend>전담 지정</legend>
        <label className="field">간호사<select aria-label="간호사" required value={nurseId} onChange={e => setNurseId(e.target.value)}>
          <option value="">선택</option>{eligible.map(n => <option key={n.nurseId} value={n.nurseId}>{n.displayName}</option>)}
        </select></label>
        <label className="field">시작 월<input aria-label="시작 월" type="month" required min="0001-01" max="9999-12" value={start} onChange={e => setStart(e.target.value)} /></label>
        <label className="field">종료 월 (선택)<input aria-label="종료 월" type="month" min={start} max="9999-12" value={end} onChange={e => setEnd(e.target.value)} /><span>{end ? '' : `비우면 ${store.defaultEnd(start)}까지(이 기간으로 저장해요)`}</span></label>
      </fieldset>
      <button disabled={locked || !nurseId || !start}>전담 지정</button>
    </form>
    <label className="check night-cancelled"><input type="checkbox" checked={s.includeCancelled} disabled={s.busy || s.loading} onChange={e => store.setIncludeCancelled(e.target.checked)} />시작 전 취소한 기록도 보기</label>
    {rows.length === 0 ? <p>지정된 전담 기간이 없어요.</p> : <ul className="night-terms" aria-label="전담 기록">{rows.map(([id, terms]) => <li key={id}>
      <strong>{store.nurseName(id)}</strong>
      <ul>{terms.map(t => <TermRow key={t.termId} term={t} current={current} store={store} locked={locked} />)}</ul>
    </li>)}</ul>}
  </section>
}

function TermRow({ term, current, store, locked }: { term: NightTerm; current: string; store: NightSettingsStore; locked: boolean }) {
  const [editing, setEditing] = useState(false)
  const cancelMonth = moveMonth(term.startMonth, -1)
  const [last, setLast] = useState(term.endMonth)
  const open = term.status !== 'CANCELLED' && term.endMonth >= current
  const notStarted = term.startMonth > current
  const label = `${term.startMonth}~${term.endMonth}`
  return <li className={`night-term night-term-${term.status.toLowerCase()}`}>
    <span>{term.status === 'CANCELLED' ? `${term.startMonth} 시작 예정이었음` : label}</span>
    <span className="draft-badge">{termStatusLabel[term.status]}</span>
    {term.plannedEndMonth !== term.endMonth && term.status !== 'CANCELLED' && <span className="notice">처음 계획 {term.plannedEndMonth}까지</span>}
    {open && !editing && <span className="actions">
      <button type="button" className="secondary" disabled={locked} aria-label={`${label} 조기 종료`} onClick={() => { setLast(term.endMonth); setEditing(true) }}>조기 종료</button>
      {notStarted && <button type="button" className="secondary" disabled={locked} aria-label={`${label} 시작 전 취소`} onClick={() => void store.endTerm(term, cancelMonth)}>시작 전 취소</button>}
    </span>}
    {editing && <form className="night-end" aria-label={`${label} 마지막 전담 월 변경`} onSubmit={e => { e.preventDefault(); void store.endTerm(term, last).then(ok => { if (ok) setEditing(false) }) }}>
      <label className="field">마지막 전담 월<input aria-label="마지막 전담 월" type="month" required min={term.startMonth} max={term.endMonth} value={last} onChange={e => setLast(e.target.value)} /></label>
      <div className="actions"><button disabled={locked || !last || last === term.endMonth}>종료 월 저장</button><button type="button" className="secondary" onClick={() => setEditing(false)}>닫기</button></div>
    </form>}
  </li>
}
