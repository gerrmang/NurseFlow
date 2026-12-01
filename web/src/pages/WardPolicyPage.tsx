import { useEffect, useMemo, useState, useSyncExternalStore } from 'react'
import { Link } from 'react-router'
import type { components } from '../api/schema.gen'
import { WardPolicyStore, type PolicyData } from '../policy/WardPolicyStore'
import { useSessionManager } from '../session/SessionContext'
import { ConfirmDialog } from '../ui/ConfirmDialog'
import lockIcon from '../assets/navigation/lock.svg'
import { NightTimeline } from '../policy/NightTimeline'
import '../policy/ward-policy.css'

type S = components['schemas']
export type PolicyKind = 'rules' | 'night' | 'career' | 'support' | 'eligibility'
export const policyTitles: Record<PolicyKind, string> = { rules: '근무 규칙', night: 'Night 전담 · SOF', career: '경력 기준 · 직급', support: '팀 간 지원 허용', eligibility: '편성 대상' }
type Ask = (title: string, explanation: string, operation: () => Promise<string | void>) => void

export function WardPolicyPage({ wardId, kind }: { wardId: string; kind: PolicyKind }) {
  const manager = useSessionManager()
  const store = useMemo(() => new WardPolicyStore(kind, manager.authorizedFetch.bind(manager), () => manager.api.getWards(), wardId), [manager, kind, wardId])
  const state = useSyncExternalStore(store.subscribe, store.getSnapshot)
  const [confirmation, setConfirmation] = useState<{ title: string; explanation: string; operation: () => Promise<string | void> }>()
  useEffect(() => { store.activate(); return () => store.dispose() }, [store])
  const ask: Ask = (title, explanation, operation) => setConfirmation({ title, explanation, operation })
  return <main className="page policy-page"><header className="toolbar"><div><Link to={`/wards/${encodeURIComponent(wardId)}/setup`}>‹ 병동 설정</Link><h1>{policyTitles[kind]}</h1></div><button className="secondary compact-button" disabled={state.busy || state.loading || !!confirmation} onClick={() => void store.reload()}>최신 설정 조회</button></header>
    {state.loading && <p role="status">최신 설정을 불러오고 있어요…</p>}
    {state.notice && <p className={state.error ? 'error' : 'notice'} role={state.error ? 'alert' : 'status'}>{state.notice}</p>}
    {state.denied && <Link to="/wards">병동과 역할 다시 확인</Link>}
    {state.uncertain && <section className="card"><p>최신 결과를 확인할 때까지 편집을 멈춰 두었어요.</p>{store.canRecover && <button disabled={state.busy} onClick={() => store.recover()}>같은 요청으로 결과 확인</button>}</section>}
    {state.data && !state.denied && <fieldset className="admin-fields" disabled={!store.editable || !!confirmation}><legend className="sr-only">{policyTitles[kind]} 입력</legend>
      <PolicyForm key={`${kind}:${state.version}`} kind={kind} data={state.data} store={store} ask={ask} />
    </fieldset>}
    {confirmation && <ConfirmDialog title={confirmation.title} onClose={() => setConfirmation(undefined)} onConfirm={() => { const action = confirmation; setConfirmation(undefined); void store.run(action.operation) }}><p>{confirmation.explanation}</p></ConfirmDialog>}
  </main>
}

function PolicyForm({ kind, data, store, ask }: { kind: PolicyKind; data: PolicyData; store: WardPolicyStore; ask: Ask }) {
  switch (kind) {
    case 'rules': return <Rules data={data} store={store} ask={ask} />
    case 'night': return <Night data={data} store={store} ask={ask} />
    case 'career': return <Career data={data} store={store} ask={ask} />
    case 'support': return <Support data={data} store={store} ask={ask} />
    case 'eligibility': return <Eligibility data={data} store={store} ask={ask} />
  }
}

function Stepper({ label, value, min, max, unit, onChange }: { label: string; value: number; min: number; max: number; unit: string; onChange: (n: number) => void }) {
  return <div className="policy-stepper"><span>{label}</span><span className="policy-stepper-input"><button type="button" className="secondary" aria-label={`${label} 줄이기`} disabled={value <= min} onClick={() => onChange(value - 1)}>−</button><input aria-label={label} type="number" min={min} max={max} required value={Number.isNaN(value) ? '' : value} onChange={e => onChange(e.target.value === '' ? NaN : Number(e.target.value))} /><span>{unit}</span><button type="button" className="secondary" aria-label={`${label} 늘리기`} disabled={value >= max} onClick={() => onChange(value + 1)}>+</button></span></div>
}

function Rules({ data, store, ask }: { data: PolicyData; store: WardPolicyStore; ask: Ask }) {
  const current = data.value as S['ConsecutiveWorkPolicy']
  const [days, setDays] = useState(current.maxConsecutiveWorkDays)
  return <><form onSubmit={e => { e.preventDefault(); ask('근무 규칙 변경', '변경하면 비공개 초안은 재검증 대상이 돼요. 공개본은 재확정 전까지 유지돼요.', async () => { await store.request('consecutive-work-policy', 'PUT', { maxConsecutiveWorkDays: days }, data.etag) }) }}>
    <section className="card"><h2>바꿀 수 있는 규칙</h2><Stepper label="최대 연속 근무일" value={days} min={1} max={31} unit="일" onChange={setDays} /><p className="notice">OF·SOF만 연속근무를 끊어요. VY·반차는 연속근무를 끊지 않아요.</p></section>
    <section className="card"><h2>항상 적용 · 서버가 모든 배치에 검사</h2>{['같은 시간 중복 배치 금지', 'N · E 다음 날 D 금지', '승인 부재와 겹침 금지', '근무 형태 제한 (D/E 전담 · N 전담)', '팀 지정 D/E/N 양수 수요에 선임 1명'].map(text => <p className="policy-rule-row" key={text}><img src={lockIcon} alt="" width={20} height={20} />{text}</p>)}</section>
    <section className="card policy-muted"><h2>준비 중</h2><p>연속 Night 상한 · N → E 최소 휴식 · 주간 근무시간 상한</p><p className="notice">병원에서 정책을 확정하면 적용해요.</p></section><button disabled={!Number.isInteger(days) || days < 1 || days > 31 || days === current.maxConsecutiveWorkDays}>저장</button>
  </form></>
}

const nightFields = [
  ['dedicatedHeadcount', '전담 인원', 0, 50, '명'], ['dedicatedRotationMonths', '순환 주기', 1, 12, '개월'], ['dedicatedMinNights', '전담 월 최소 Night', 0, 31, '회'],
  ['sofNightThreshold', 'SOF 기준 · 일반 간호사 월 Night', 1, 31, '회 이상'], ['sofDays', 'SOF 부여 일수', 0, 31, '일'],
] as const
function Night({ data, store, ask }: { data: PolicyData; store: WardPolicyStore; ask: Ask }) {
  const original = data.value as S['NightPolicy']
  const [value, setValue] = useState<S['NightPolicyInput']>(() => Object.fromEntries(nightFields.map(([key]) => [key, original[key]])) as S['NightPolicyInput'])
  const [nurse, setNurse] = useState(''), [start, setStart] = useState(''), [end, setEnd] = useState('')
  const [selected, setSelected] = useState<S['NightDedicatedTerm']>()
  const [last, setLast] = useState('')
  return <><form onSubmit={e => { e.preventDefault(); ask('Night 정책 변경', 'SOF 필요와 전담 최소 횟수 진단에 적용해요. 실제 배치와 공개본은 바뀌지 않아요.', async () => { await store.request('night-policy', 'PUT', value, data.etag) }) }}>
    <section className="card"><h2>Night 전담</h2>{nightFields.slice(0, 3).map(([key, label, min, max, unit]) => <Stepper key={key} label={label} value={value[key]} min={min} max={max} unit={unit} onChange={n => setValue(v => ({ ...v, [key]: n }))} />)}</section>
    <section className="card"><h2>SOF (Night 후 오프)</h2>{nightFields.slice(3).map(([key, label, min, max, unit]) => <Stepper key={key} label={label} value={value[key]} min={min} max={max} unit={unit} onChange={n => setValue(v => ({ ...v, [key]: n }))} />)}<p className="notice">같은 달 안에 지정하며 이월하지 않아요. 부여 0일이면 SOF 필요 진단을 끕니다. SOF 환산시간은 <Link to={`/wards/${encodeURIComponent(store.wardId)}/holiday-settings`}>기준 시간과 월 목표</Link>에서 정해요.</p></section>
    <button disabled={!nightFields.every(([k, , min, max]) => Number.isInteger(value[k]) && value[k] >= min && value[k] <= max)}>정책 저장</button>
  </form><section className="card" id="rotation"><h2>전담 순환표</h2><p className="notice">기간 기록은 근무 형태를 자동으로 바꾸지 않아요. 실제 허용 근무는 간호사 상세에서 N 전담으로 정해 주세요.</p>
    <NightTimeline terms={data.terms} staff={data.staff} headcount={original.dedicatedHeadcount} onSelect={term => { setSelected(term); setLast(term.endMonth) }} onVacancy={month => { setStart(month); setEnd(''); setSelected(undefined) }} />
    <div className="night-terms">{data.terms.map(term => <button className="secondary night-term" type="button" key={term.termId} onClick={() => { setSelected(term); setLast(term.endMonth) }}><strong>{data.staff.find(n => n.nurseId === term.nurseId)?.displayName ?? '현재 명단에 없는 간호사'}</strong><span>{term.startMonth} ~ {term.endMonth}</span><span>{term.status === 'CANCELLED' ? '취소됨' : term.status === 'SHORTENED' ? '조기 종료' : '전담 기간'}</span></button>)}</div>
    {data.terms.length === 0 && <p>아직 전담 기간이 없어요.</p>}
    {selected && selected.status !== 'CANCELLED' && <form onSubmit={e => { e.preventDefault(); ask('전담 기간 종료', '처음 정한 기간은 이력으로 남아요. 남은 기간의 담당자를 새로 지정해 주세요.', async () => { await store.request(`night-dedicated-terms/${encodeURIComponent(selected.termId)}/end`, 'POST', { lastMonth: last }) }) }}><label className="field">{data.staff.find(n => n.nurseId === selected.nurseId)?.displayName} 마지막 전담 월<input required type="month" value={last} onChange={e => setLast(e.target.value)} /></label><p className="notice">시작 월의 전월을 선택하면 취소해요. 기간을 늘리려면 새 기록을 만드세요.</p><button>기간 종료 · 취소</button></form>}
    <h3>전담 기간 추가</h3><form onSubmit={e => { e.preventDefault(); const input = { nurseId: nurse, startMonth: start, ...(end ? { endMonth: end } : {}) }; ask('전담 기간 지정', '전담 기간을 기록해요. 다른 기간과 겹치거나 대상이 아니면 서버가 거부해요.', async () => { await store.request('night-dedicated-terms', 'POST', input) }) }}>
      <label className="field">간호사<select required value={nurse} onChange={e => setNurse(e.target.value)}><option value="">선택해 주세요</option>{data.staff.filter(n => n.active).map(n => <option key={n.nurseId} value={n.nurseId}>{n.displayName}</option>)}</select></label><div className="staff-grid"><label className="field">시작 월<input required type="month" value={start} onChange={e => setStart(e.target.value)} /></label><label className="field">종료 월 · 선택<input type="month" min={start} value={end} onChange={e => setEnd(e.target.value)} /></label></div><button disabled={!nurse || !start}>전담 기간 추가</button>
    </form>
  </section></>
}

function Career({ data, store, ask }: { data: PolicyData; store: WardPolicyStore; ask: Ask }) {
  const current = data.value as S['CareerPolicy']
  const [thresholds, setThresholds] = useState([...current.stageThresholdMonths])
  const [ranks, setRanks] = useState([...current.ranks])
  const used = new Set(data.staff.flatMap(n => [n.profile.rank, n.profile.confirmedRank]).filter(Boolean))
  const valid = thresholds.length === 4 && thresholds.every((n, i) => Number.isInteger(n) && n >= 1 && n <= 600 && (i === 0 || n > thresholds[i - 1]!)) && ranks.length > 0 && ranks.length <= 20 && ranks.every(r => r.trim().length > 0 && r.trim().length <= 30) && new Set(ranks.map(r => r.trim())).size === ranks.length && [...used].every(r => ranks.includes(r!))
  return <form onSubmit={e => { e.preventDefault(); const body = { stageThresholdMonths: [...thresholds], ranks: ranks.map(r => r.trim()) }; ask('경력 기준 변경', '편성 단계 계산에 바로 적용돼요. 선임 자격과 팀 안 수동 순서는 별도로 유지돼요.', async () => { await store.request('career-policy', 'PUT', body) }) }}>
    <section className="card"><h2>편성 단계 기준</h2><p className="notice">실제 경력 개월을 5단계로 나누는 기준이에요. 선임 자격을 자동으로 결정하지 않아요.</p>{thresholds.map((n, i) => <Stepper key={i} label={`${i + 1} → ${i + 2}단계 경계`} value={n} min={1} max={600} unit="개월" onChange={v => setThresholds(items => items.map((old, index) => index === i ? v : old))} />)}</section>
    <section className="card"><h2>직급</h2><p className="notice">사용 중인 직급은 유지해요. 기존 기록의 이름 변경은 간호사별 경력 정보와 함께 조정해 주세요.</p>{ranks.map((rank, i) => <div className="policy-rank" key={i}><label className="field">직급 {i + 1}<input maxLength={30} value={rank} readOnly={used.has(rank)} onChange={e => setRanks(old => old.map((r, index) => index === i ? e.target.value : r))} /></label><button className="secondary" type="button" disabled={ranks.length === 1 || used.has(rank)} onClick={() => setRanks(old => old.filter((_, index) => index !== i))}>삭제</button></div>)}<button className="secondary" type="button" disabled={ranks.length >= 20} onClick={() => setRanks(old => [...old, ''])}>직급 추가</button></section><button disabled={!valid}>저장</button>
  </form>
}

const eligibilityReason = { ELIGIBLE: '편성 대상', STAFF_INACTIVE: '간호사 기록 비활성', DEMO_MODE_DISABLED: '계정 미연결 · 시연 모드 꺼짐', MEMBERSHIP_INACTIVE_OR_MISSING: '소속 비활성 또는 없음', ADMIN_EXCLUDED: '관리자 제외' } as const
function Eligibility({ data, store, ask }: { data: PolicyData; store: WardPolicyStore; ask: Ask }) {
  const current = data.value as S['RosterEligibility']
  const [demo, setDemo] = useState(current.demoMode)
  return <><section className="card"><h2>시연 모드</h2><label className="check"><input type="checkbox" checked={demo} onChange={e => setDemo(e.target.checked)} />계정이 없는 가상 간호사 기록도 편성에 포함</label><p className="notice">시연 모드가 켜진 근무표는 가상 데이터 시연용이에요.</p><button disabled={demo === current.demoMode} onClick={() => ask('시연 모드 변경', '모든 비공개 초안을 다시 검증해야 해요. 현재 공개본은 그대로 유지돼요.', async () => { await store.request('roster-eligibility', 'PUT', { demoMode: demo }, data.etag) })}>저장</button></section>
    {[true, false].map(included => <section className="card" key={String(included)}><h2>{included ? '편성 대상' : '편성 제외'} {current.items.filter(n => n.eligible === included).length}명</h2>{current.items.filter(n => n.eligible === included).map(n => <div className="menu-row" key={n.nurseId}><strong>{n.displayName}</strong><span>{eligibilityReason[n.reason]}</span></div>)}</section>)}</>
}

function Support({ data, store, ask }: { data: PolicyData; store: WardPolicyStore; ask: Ask }) {
  const [status, setStatus] = useState<'ACTIVE' | 'REVOKED'>('ACTIVE')
  const [nurseId, setNurse] = useState(''), [teamId, setTeam] = useState('')
  const [startDate, setStart] = useState(''), [endDate, setEnd] = useState('')
  const [shifts, setShifts] = useState<string[]>([])
  const nurse = data.staff.find(n => n.nurseId === nurseId)
  return <><section className="card"><p className="notice">다른 팀 근무에 배치할 수 있게 팀 규칙만 허용해요. 다른 필수 규칙은 그대로예요.</p><div className="segmented">{(['ACTIVE', 'REVOKED'] as const).map(s => <button key={s} className="secondary" aria-pressed={status === s} onClick={() => setStatus(s)}>{s === 'ACTIVE' ? '적용 중' : '해제됨'} {data.support.filter(a => a.status === s).length}</button>)}</div>
    {data.support.filter(a => a.status === status).map(a => <section className="policy-support-row" key={a.allowanceId}><h3>{data.staff.find(n => n.nurseId === a.nurseId)?.displayName ?? '현재 명단에 없는 간호사'} → {data.teams.find(t => t.teamId === a.teamId)?.name ?? '이전 팀'}</h3><p>{a.startDate} ~ {a.endDate} · {a.shiftTypeIds.length ? a.shiftTypeIds.map(id => data.shifts.find(s => s.shiftTypeId === id)?.code ?? '이전 근무').join(', ') : '모든 근무'}</p>{a.status === 'ACTIVE' && <button className="secondary" onClick={() => ask('지원 허용 해제', '이 허용으로 배치된 초안에 재검증 표시가 붙어요. 공개본은 바뀌지 않아요.', async () => { const result = await store.request<S['SupportAllowanceRevocation']>(`support-allowances/${encodeURIComponent(a.allowanceId)}/revoke`, 'POST'); return `해제했어요. 초안 ${result.flaggedDraftCount}개에 재검증 표시를 달았어요.` })}>허용 해제</button>}</section>)}
    {!data.support.some(a => a.status === status) && <p>표시할 지원 허용이 없어요.</p>}
  </section><form className="card" onSubmit={e => { e.preventDefault(); const input = { nurseId, teamId, startDate, endDate, shiftTypeIds: [...shifts] }; const key = crypto.randomUUID(); ask('지원 허용 추가', '기간과 대상 팀을 확인해 주세요. 허용은 다른 필수 근무 규칙을 완화하지 않아요.', async () => { await store.request('support-allowances', 'POST', input, undefined, key) }) }}><h2>지원 허용 추가</h2>
    <label className="field">간호사<select required value={nurseId} onChange={e => { setNurse(e.target.value); setTeam('') }}><option value="">선택해 주세요</option>{data.staff.filter(n => n.active).map(n => <option key={n.nurseId} value={n.nurseId}>{n.displayName} · {n.team?.name ?? '팀 미지정'}</option>)}</select></label>
    <label className="field">배치 팀<select required value={teamId} onChange={e => setTeam(e.target.value)}><option value="">선택해 주세요</option>{data.teams.filter(t => t.teamId !== nurse?.team?.teamId).map(t => <option key={t.teamId} value={t.teamId}>{t.name}</option>)}</select></label><div className="staff-grid"><label className="field">시작일<input required type="date" value={startDate} onChange={e => setStart(e.target.value)} /></label><label className="field">종료일<input required type="date" min={startDate} value={endDate} onChange={e => setEnd(e.target.value)} /></label></div><p className="notice">기간은 최대 366일이에요.</p><fieldset><legend>근무 유형 · 아무것도 고르지 않으면 모두 허용</legend>{data.shifts.map(s => <label className="check" key={s.shiftTypeId}><input type="checkbox" checked={shifts.includes(s.shiftTypeId)} onChange={e => setShifts(ids => e.target.checked ? [...ids, s.shiftTypeId] : ids.filter(id => id !== s.shiftTypeId))} />{s.code} · {s.displayName}</label>)}</fieldset><button disabled={!nurseId || !teamId || !startDate || !endDate || shifts.length > 20}>지원 허용 추가</button>
  </form></>
}
