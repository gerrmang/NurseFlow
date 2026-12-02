import { useEffect, useMemo, useState, useSyncExternalStore } from 'react'
import { Link, useSearchParams } from 'react-router'
import { MembersHeader } from '../ui/MembersHeader'
import { ReturnToDraft } from '../ui/ReturnToDraft'
import { Modal } from '../ui/Modal'
import { demoRole } from '../demo/demoMode'
import { usePanelNavigation } from './RosterSettingsPanel'
import { createStaffAdminApi, type StaffDetailState } from '../api/staffAdminApi'
import { asApiError } from '../api/http'
import type { StaffMember, Team, WardMember } from '../api/types'
import { useSessionManager } from '../session/SessionContext'
import { StaffAdminStore, type StaffData } from '../staff/StaffAdminStore'

type Confirm = (label: string, explanation: string, operation: () => Promise<unknown>) => void
type Run = (label: string, operation: () => Promise<unknown>) => Promise<boolean>
const stage = (value: number | null | undefined) => value == null ? '미설정' : `${value}단계`
/**
 * Local-test switch (who: a developer or the product owner on a local dev server; why: try 자동배치 with
 * nurses who have not accepted an invitation). Shown only in a Vite dev build, never in a production build.
 */
const TEST_SWITCH = () => import.meta.env.DEV && import.meta.env.MODE !== 'test' && !demoRole()
const profileStatus = { MISSING: '미입력', PENDING: '확인 대기', CONFIRMED: '확인 완료' }

export function StaffAdminPage({ wardId }: { wardId: string }) {
  const manager = useSessionManager()
  const api = useMemo(() => createStaffAdminApi((path, init) => manager.authorizedFetch(path, init), wardId), [manager, wardId])
  const store = useMemo(() => new StaffAdminStore(api, () => manager.api.getWards(), wardId), [api, manager, wardId])
  const state = useSyncExternalStore(store.subscribe, store.getSnapshot)
  // 권한 is a tab of the 구성원 header (`?view=roles`); a nurse's detail opens from the list.
  const [params] = useSearchParams()
  const [detail, setDetail] = useState(false)
  const tab = params.get('view') === 'roles' ? 'members' : detail ? 'detail' : 'staff'
  const [selected, setSelected] = useState('')
  const [confirmation, setConfirmation] = useState<{ label: string; explanation: string; operation: () => Promise<unknown> } | null>(null)
  useEffect(() => { store.activate(); void store.reload(); return () => store.dispose() }, [store])
  const run: Run = (label, op) => store.run(label, op)
  const confirm: Confirm = (label, explanation, operation) => setConfirmation({ label, explanation, operation })
  const locked = state.loading || state.busy || state.stale || state.uncertain || state.forbidden || confirmation !== null
  const data = state.data
  const nurse = data?.staff.find((item) => item.nurseId === selected)
  const session = manager.getState()
  return <main className="page staff-page">
    <ReturnToDraft wardId={wardId} />
    <MembersHeader wardId={wardId} current={tab === 'members' ? 'roles' : 'staff'} subtitle={data && `${data.wardName} · 간호사 ${data.staff.filter(item => item.active).length}명 · 관리자 ${data.members.filter(item => item.active && item.roles.includes('WARD_ADMIN')).length}명`}
      actions={<button className="icon-button" aria-label="최신 목록 불러오기" title="최신 목록 불러오기" disabled={state.busy || state.loading || !!confirmation} onClick={() => void store.reload()}><span aria-hidden="true">↻</span></button>} />
    {!state.forbidden && <p role="status" className={`staff-mode ${data?.eligibility?.demoMode && !state.stale ? 'error' : 'notice'}`}>
      {state.stale || !data ? '테스트 모드 상태를 확인하고 있어요. 최신 목록을 불러와 주세요.' : !data.eligibility
        ? '테스트 모드 확인 불가 · 새로고침해 다시 확인해 주세요.' : data.eligibility.demoMode
        ? '테스트 모드 · 계정이 연결되지 않은 간호사도 편성에 포함돼요. 실제 근무표로 사용하지 마세요.'
        : '일반 모드 · 초대를 수락한 활성 간호사만 편성에 포함돼요.'}
      {TEST_SWITCH() && data?.eligibility && !state.stale && <button type="button" className="secondary staff-mode-switch" disabled={state.busy || state.loading}
        onClick={() => { const e = data.eligibility!; void run(e.demoMode ? '테스트 모드 끄기' : '테스트 모드 켜기', () => api.setDemoMode(!e.demoMode, e.policyRevision)) }}>
        {data.eligibility.demoMode ? '테스트 모드 끄기' : '테스트 모드 켜기 (로컬 개발 전용)'}
      </button>}
    </p>}
    {state.loading && <p role="status">최신 정보를 불러오고 있어요…</p>}
    {state.busy && <p role="status">변경 결과를 확인하고 있어요…</p>}
    {state.notice && !state.forbidden && <p role={state.noticeTone === 'error' ? 'alert' : 'status'} className={state.noticeTone === 'error' ? 'error' : 'notice'}>{state.notice}</p>}
    {state.forbidden && <section className="card"><p role="alert">병동 관리 권한이 없거나 소속이 변경됐어요.</p><Link to="/wards">내 병동 목록 확인</Link></section>}
    {state.uncertain && !state.forbidden && <section className="card" aria-label="결과 확인">
      <p>이미 처리됐을 수 있으니 목록과 해당 기록을 확인해 주세요. 생성 요청을 다시 보내면 중복될 수 있어요.</p>
      <button disabled={state.stale || state.loading || state.busy} onClick={() => store.acknowledge()}>목록에서 결과를 확인했어요</button>
    </section>}
    {confirmation && !state.forbidden && <section className="card confirm" aria-label="변경 확인">
      <h2>{confirmation.label}</h2><p>{confirmation.explanation}</p>
      <div className="actions"><button onClick={() => { const action = confirmation; setConfirmation(null); void run(action.label, action.operation) }}>확인하고 실행</button><button className="secondary" onClick={() => setConfirmation(null)}>취소</button></div>
    </section>}
    {data && !state.forbidden && <>
      <fieldset className="admin-fields" disabled={locked}>
        <legend className="sr-only">병동 관리 입력</legend>
        {tab === 'staff' && <>
          <StaffList key={`list:${state.version}`} data={data} store={store} run={run} confirm={confirm} onSelect={(id) => { setSelected(id); setDetail(true) }} />
        </>}
        {tab === 'detail' && <>
          <button type="button" className="link page-back" disabled={!!confirmation} onClick={() => setDetail(false)}>‹ 간호사 목록</button>
          <label className="field">간호사 선택<select value={selected} onChange={(event) => setSelected(event.target.value)}><option value="">선택해 주세요</option>{data.staff.map((item) => <option value={item.nurseId} key={item.nurseId}>{item.displayName}{item.active ? '' : ' · 기록 비활성'}</option>)}</select></label>
          {nurse ? <StaffDetail key={`${nurse.nurseId}:${state.version}`} nurse={nurse} data={data} store={store} run={run} confirm={confirm} /> : <p>목록에서 간호사를 선택해 주세요.</p>}
        </>}
        {tab === 'members' && <Members data={data} selfId={session.status === 'signedIn' ? session.user.userId : ''} store={store} confirm={confirm} />}
      </fieldset>
    </>}
  </main>
}

function Teams({ data, store, run, confirm }: { data: StaffData; store: StaffAdminStore; run: Run; confirm: Confirm }) {
  const [name, setName] = useState('')
  return <section aria-label="팀 설정" className="modal-stack">
    <form onSubmit={(event) => { event.preventDefault(); void run('팀 생성', () => store.api.createTeam({ name: name.trim() })) }}>
      <label className="field">새 팀 이름<input value={name} maxLength={50} onChange={(event) => setName(event.target.value)} /></label>
      <button disabled={!name.trim()}>팀 추가</button>
    </form>
    {data.teams.length === 0 && <p>아직 팀이 없어요. 팀을 먼저 추가해 주세요.</p>}
    {data.teams.map((team) => <TeamEditor key={team.teamId} team={team} store={store} run={run} confirm={confirm} />)}
  </section>
}

function TeamEditor({ team, store, run, confirm }: { team: Team; store: StaffAdminStore; run: Run; confirm: Confirm }) {
  const [name, setName] = useState(team.name)
  const [order, setOrder] = useState(String(team.sortOrder))
  return <section className="team-editor" aria-label={`${team.name} 팀 설정`}>
    <form onSubmit={(event) => { event.preventDefault(); void run('팀 수정', () => store.api.updateTeam(team.teamId, { name: name.trim(), sortOrder: Number(order) })) }}>
      <div className="staff-grid"><label className="field">팀 이름<input value={name} maxLength={50} onChange={(event) => setName(event.target.value)} /></label>
        <label className="field">팀 표시 순서<input type="number" min={1} max={1000} required value={order} onChange={(event) => setOrder(event.target.value)} /></label></div>
      <div className="actions"><button disabled={!name.trim() || !order || Number(order) < 1 || Number(order) > 1000}>팀 저장</button>
        <button className="secondary" type="button" onClick={() => confirm('팀 삭제', `${team.name} 팀을 삭제할까요? 활성 간호사가 있으면 서버에서 거절해요. 비활성 기록의 팀 지정도 해제돼요.`, () => store.api.deleteTeam(team.teamId))}>팀 삭제</button></div>
    </form>
  </section>
}

type StaffTool = 'register' | 'order' | 'teams'

function StaffList({ data, store, run, confirm, onSelect }: { data: StaffData; store: StaffAdminStore; run: Run; confirm: Confirm; onSelect: (id: string) => void }) {
  const [tool, setTool] = useState<StaffTool | null>(null)
  const panelNav = usePanelNavigation()
  // A save closes its modal once the server accepted it; the page shows the result and the refreshed list.
  const runAndClose: Run = async (label, op) => { const ok = await run(label, op); if (ok) setTool(null); return ok }
  // An irreversible step (팀 삭제) is confirmed on the page, so the modal closes first.
  const confirmOnPage: Confirm = (label, explanation, operation) => { setTool(null); confirm(label, explanation, operation) }
  const [query, setQuery] = useState('')
  const [incomplete, setIncomplete] = useState(false)
  const [includeInactive, setIncludeInactive] = useState(false)
  const [name, setName] = useState('')
  const [teamId, setTeamId] = useState('')
  const visible = data.staff.filter((item) => (includeInactive || item.active) && item.displayName.includes(query.trim()) && (!incomplete || !item.team || item.rosterStage == null || item.profile.status !== 'CONFIRMED'))
  const groups = [...new Set(visible.map((item) => item.team?.teamId ?? ''))].sort((a, b) => {
    if (!a) return 1
    if (!b) return -1
    return (data.teams.find((team) => team.teamId === a)?.sortOrder ?? 0) - (data.teams.find((team) => team.teamId === b)?.sortOrder ?? 0)
  })
  return <section className="staff-directory" aria-label="간호사 목록"><h2 className="sr-only">간호사 기록</h2>
    <div className="staff-toolbar" role="toolbar" aria-label="팀·간호사 편집">
      <button type="button" onClick={() => setTool('register')}>+ 간호사 등록</button>
      <button type="button" className="secondary" disabled={data.teams.length === 0} onClick={() => setTool('order')}>팀 안 경력순 편집</button>
      <button type="button" className="secondary" onClick={() => setTool('teams')}>팀 설정 · {data.teams.length}개</button>
    </div>
    {data.teams.length === 0 && <p className="empty-state">아직 팀이 없어요. <button type="button" className="link" onClick={() => setTool('teams')}>팀 설정</button>에서 팀을 먼저 추가해 주세요.</p>}
    <div className="staff-grid"><label className="field"><span className="sr-only">간호사 이름 찾기</span><input placeholder="이름으로 찾기" value={query} onChange={(event) => setQuery(event.target.value)} /></label>
      <label className="check"><input type="checkbox" checked={includeInactive} onChange={(event) => setIncludeInactive(event.target.checked)} />비활성 기록 포함</label><label className="check"><input type="checkbox" checked={incomplete} onChange={e => setIncomplete(e.target.checked)} />미설정만</label></div>
    {visible.length === 0 && <p>표시할 간호사 기록이 없어요.</p>}
    {groups.map((teamId) => {
      const nurses = visible.filter((item) => (item.team?.teamId ?? '') === teamId)
      return <details className="staff-team" key={teamId} open>
        <summary>{nurses[0]?.team?.name ?? '팀 미지정'} · {nurses.length}명 · 선임 {nurses.filter((item) => item.seniorEligible).length}</summary>
        <ul className="staff-list">{nurses.map((item) => <li key={item.nurseId}>
          <button className="staff-row" aria-label={item.displayName} aria-describedby={`staff-info-${item.nurseId} staff-account-${item.nurseId}`} onClick={() => onSelect(item.nurseId)}>
            <span className="staff-order" aria-hidden="true">{item.teamOrder ?? '—'}</span>
            <span className="staff-row-copy"><strong>{item.displayName}{item.seniorEligible && <span className="senior-mark" aria-hidden="true"> ★</span>}</strong><span id={`staff-info-${item.nurseId}`}><span className="sr-only">{item.team?.name ?? '미배정'} · 팀 안 순서 {item.teamOrder ?? '미지정'} · </span>편성 {stage(item.rosterStage)}{item.active ? <span className="sr-only"> · 기록 활성</span> : ' · 기록 비활성'}{item.seniorEligible && <span className="sr-only"> · 선임 자격 있음</span>}</span></span>
            <span id={`staff-account-${item.nurseId}`} className={item.linkedAccount ? 'sr-only' : 'badge badge-muted'}>{item.linkedAccount ? '계정 연결됨' : '계정 미연결'}</span>
            <span className="row-chevron" aria-hidden="true">›</span>
          </button>
        </li>)}</ul>
      </details>
    })}
    {tool === 'register' && <Modal title="간호사 등록" description="계정이 없는 간호사도 먼저 기록을 만들고, 초대 링크로 계정을 연결할 수 있어요." onClose={() => setTool(null)}>
      <form className="modal-form" onSubmit={(event) => { event.preventDefault(); void runAndClose('간호사 기록 등록', () => store.api.createStaff({ displayName: name.trim(), qualifications: [], active: true, ...(teamId ? { teamId } : {}) })) }}>
        <label className="field">새 간호사 이름<input value={name} maxLength={100} autoFocus onChange={(event) => setName(event.target.value)} /></label>
        <TeamPicker label="등록할 팀" teams={data.teams} value={teamId} onChange={setTeamId} />
        <div className="modal-actions">
          {panelNav ? <button type="button" className="link" onClick={() => panelNav('invitations')}>초대 관리에서 기록과 계정 연결</button>
            : <Link to={`/wards/${encodeURIComponent(store.wardId)}/invitations`}>초대 관리에서 기록과 계정 연결</Link>}
          <button type="button" className="secondary" onClick={() => setTool(null)}>닫기</button>
          <button disabled={!name.trim()}>등록</button>
        </div>
      </form>
    </Modal>}
    {tool === 'order' && <Modal wide title="팀 안 경력순 편집" description="위가 더 선임이에요. 팀의 활성 간호사 전체를 정렬해요. 드래그하거나 위로·아래로 버튼을 쓴 뒤 팀마다 저장해 주세요." onClose={() => setTool(null)}>
      <div className="modal-stack">{data.teams.map((team) => <TeamOrder key={team.teamId} team={team} nurses={data.staff.filter((item) => item.active && item.team?.teamId === team.teamId)} store={store} run={runAndClose} />)}</div>
    </Modal>}
    {tool === 'teams' && <Modal title="팀 설정" description="팀 이름과 표시 순서를 정해요. 활성 간호사가 있는 팀은 삭제할 수 없어요." onClose={() => setTool(null)}>
      <Teams data={data} store={store} run={runAndClose} confirm={confirmOnPage} />
    </Modal>}
  </section>
}

function TeamOrder({ team, nurses, store, run }: { team: Team; nurses: StaffMember[]; store: StaffAdminStore; run: Run }) {
  const [ids, setIds] = useState(nurses.map((item) => item.nurseId))
  const [dragging, setDragging] = useState<string | null>(null)
  const original = nurses.map((item) => item.nurseId)
  const dirty = ids.some((id, index) => id !== original[index])
  const move = (from: number, to: number) => {
    const state = store.getSnapshot()
    if (state.busy || state.loading || state.stale || state.uncertain || state.forbidden) return
    if (from < 0 || to < 0 || from >= ids.length || to >= ids.length) return
    const next = [...ids]; const [id] = next.splice(from, 1); next.splice(to, 0, id!); setIds(next)
  }
  return <section aria-label={`${team.name} 경력순`} className="team-editor"><h4>{team.name} · 활성 {ids.length}명</h4>
    {ids.length === 0 ? <p>활성 간호사가 없어요.</p> : <ol className="order-list">{ids.map((id, index) => {
      const item = nurses.find((nurse) => nurse.nurseId === id)!
      return <li key={id} draggable onDragStart={(event) => { setDragging(id); event.dataTransfer.setData('text/plain', id) }} onDragEnd={() => setDragging(null)}
        onDragOver={(event) => event.preventDefault()} onDrop={(event) => { event.preventDefault(); if (dragging) move(ids.indexOf(dragging), index); setDragging(null) }}>
        <span>{item.displayName}{item.teamOrder == null ? ' · 순서 미지정' : ''}</span>
        <div className="actions"><button className="secondary" aria-label={`${item.displayName} 위로`} disabled={index === 0} onClick={() => move(index, index - 1)}>위로</button>
          <button className="secondary" aria-label={`${item.displayName} 아래로`} disabled={index === ids.length - 1} onClick={() => move(index, index + 1)}>아래로</button></div>
      </li>
    })}</ol>}
    <button disabled={ids.length === 0 || ids.length > 200 || (!dirty && nurses.every((item) => item.teamOrder != null))} onClick={() => void run('팀 경력순 저장', () => store.api.order(team.teamId, ids))}>경력순 저장</button>
    {ids.length > 200 && <p className="error">현재 API는 팀당 200명까지 정렬할 수 있어요.</p>}
  </section>
}

function TeamPicker({ label, teams, value, onChange }: { label: string; teams: Team[]; value: string; onChange: (value: string) => void }) {
  return <label className="field">{label}<select value={value} onChange={(event) => onChange(event.target.value)}><option value="">미배정</option>{teams.map((team) => <option key={team.teamId} value={team.teamId}>{team.name}</option>)}</select></label>
}

function StaffDetail({ nurse, data, store, run, confirm }: { nurse: StaffMember; data: StaffData; store: StaffAdminStore; run: Run; confirm: Confirm }) {
  const initial = (pattern: StaffDetailState['workPattern']): StaffDetailState => ({ displayName: nurse.displayName, qualifications: nurse.qualifications, teamId: nurse.team?.teamId ?? null,
    profile: nurse.profile.careerStartedOn ? { careerStartedOn: nurse.profile.careerStartedOn, rank: nurse.profile.rank ?? '' } : null,
    seniorEligible: nurse.seniorEligible, stageOverride: nurse.stageOverride ?? null, workPattern: pattern })
  const [expected, setExpected] = useState<StaffDetailState | null>(null)
  const [value, setValue] = useState<StaffDetailState>(() => initial('GENERAL'))
  const [error, setError] = useState('')
  useEffect(() => {
    let live = true
    store.api.workPattern(nurse.nurseId).then(p => { if (live) { const v = initial(p.workPattern); setExpected(v); setValue(v) } }, () => { if (live) setError('근무 형태를 불러오지 못했어요. 목록에서 다시 선택해 주세요.') })
    return () => { live = false }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [store, nurse.nurseId])
  const change = (patch: Partial<StaffDetailState>) => setValue(v => ({ ...v, ...patch }))
  const [qualifications, setQualifications] = useState(nurse.qualifications.join('\n'))
  const [career, setCareer] = useState(nurse.profile.careerStartedOn ?? '')
  const [rank, setRank] = useState(nurse.profile.rank ?? '')
  return <section className="staff-detail" aria-label="간호사 상세"><h2>{nurse.displayName}</h2>
    <form onSubmit={e => { e.preventDefault(); setError(''); const profile = career || rank ? { careerStartedOn: career, rank } : null;
      if (profile && (!/^\d{4}-(0[1-9]|1[0-2])$/.test(career) || !data.policy.ranks.includes(rank))) { setError('실제 경력 시작 연월과 직급을 함께 확인해 주세요.'); return }
      const next = { ...value, displayName: value.displayName.trim(), profile, qualifications: qualifications.split('\n').map(v => v.trim()).filter(Boolean) }
      if (next.qualifications.length > 50 || next.qualifications.some(q => q.length > 64)) { setError('보유 자격은 각 64자, 최대 50개까지 입력해 주세요.'); return }
      if (expected) void run('변경사항 저장', () => store.api.detail(nurse.nurseId, expected, next).catch(e => {
        const code = asApiError(e).code
        if (code === 'INVALID_CAREER_START' || code === 'RANK_NOT_IN_POLICY') setError('실제 경력 시작 연월과 직급을 확인해 주세요.')
        throw e
      }))
    }}>
      <label className="field">간호사 이름<input required maxLength={100} value={value.displayName} onChange={e => change({ displayName: e.target.value })} /></label>
      <TeamPicker label="소속 팀" teams={data.teams} value={value.teamId ?? ''} onChange={v => change({ teamId: v || null })} />
      <label className="field">근무 형태<select value={value.workPattern} onChange={e => change({ workPattern: e.target.value as StaffDetailState['workPattern'] })}><option value="GENERAL">일반</option><option value="DAY_EVENING_ONLY">D/E 전담</option><option value="NIGHT_ONLY">N 전담</option></select></label>
      <label className="field">편성 단계 조정<select value={value.stageOverride ?? ''} onChange={e => change({ stageOverride: e.target.value ? Number(e.target.value) : null })}><option value="">계산값 사용</option>{[1,2,3].map(n => <option key={n} value={n}>{n}단계</option>)}</select></label>
      <label className="check"><input type="checkbox" checked={value.seniorEligible} onChange={e => change({ seniorEligible: e.target.checked })} />선임 자격 있음</label>
      <details className="card" open={!!error}><summary>실제 경력·자격 · {profileStatus[nurse.profile.status]}</summary>
        <p>병원 입사 {nurse.profile.hospitalJoinedOn ?? '미입력'} · 현재 편성 {stage(nurse.rosterStage)}</p>
        <label className="field">실제 경력 시작 연월<input type="month" min="1950-01" aria-invalid={error.includes('경력') || undefined} aria-describedby={error ? 'staff-detail-error' : undefined} value={career} onChange={e => setCareer(e.target.value)} /></label>
        <label className="field">직급<select value={rank} onChange={e => setRank(e.target.value)}><option value="">선택해 주세요</option>{data.policy.ranks.map(r => <option key={r}>{r}</option>)}</select></label>
        <label className="field">보유 자격 · 한 줄에 하나<textarea aria-invalid={error.includes('자격') || undefined} aria-describedby={error ? 'staff-detail-error' : undefined} value={qualifications} onChange={e => setQualifications(e.target.value)} /></label>
      </details>
      {error && <p id="staff-detail-error" role="alert" className="error">{error}</p>}
      <div className="staff-save-bar"><button disabled={!expected || !value.displayName.trim()}>변경사항 저장</button></div>
    </form>
    <details className="card"><summary>기록 활성 상태 관리</summary><button className="secondary" onClick={() => confirm(nurse.active ? '간호사 기록 비활성화' : '간호사 기록 활성화', '간호사 기록의 활성 상태를 변경할까요?', () => store.api.updateStaff(nurse.nurseId, { displayName: nurse.displayName, qualifications: nurse.qualifications, active: !nurse.active }))}>{nurse.active ? '기록 비활성화' : '기록 활성화'}</button></details>
  </section>
}

function Members({ data, selfId, store, confirm }: { data: StaffData; selfId: string; store: StaffAdminStore; confirm: Confirm }) {
  const change = (member: WardMember, kind: 'admin' | 'active') => {
    const current = kind === 'admin' ? member.roles.includes('WARD_ADMIN') : member.active
    const label = kind === 'admin' ? current ? '관리자 해제' : '관리자 지정' : current ? '구성원 비활성화' : '구성원 재활성화'
    const impact = kind === 'admin' ? '관리자는 편성 대상에서 제외돼요. 활성 간호사 기록이 있으면 먼저 기록을 비활성화해 주세요.' : current ? '병동 접근을 즉시 차단하고 연결된 간호사 기록도 비활성화해요.' : '병동 접근만 복구해요. 간호사 기록 활성화는 상세 화면에서 별도로 진행해 주세요.'
    confirm(label, `${member.displayName}${member.userId === selfId ? ' (본인)' : ''}: ${impact}${member.userId === selfId && current ? ' 본인의 관리 권한을 잃으면 이 화면에서 나가게 돼요.' : ''}`, () => store.api.membership(member.userId, { [kind]: !current }))
  }
  return <section className="card" aria-label="구성원 목록"><h2>구성원 접근과 역할</h2><p className="notice">비활성 구성원도 포함해요. 계정 접근과 간호사 기록 상태는 서로 달라요.</p>
    {data.members.length === 0 && <p>표시할 구성원이 없어요.</p>}
    <ul className="staff-list">{data.members.map((member) => {
      const nurse = data.staff.find((item) => item.nurseId === member.nurseId)
      return <li key={member.userId}><strong>{member.displayName}{member.userId === selfId ? ' (본인)' : ''}</strong><span>{member.roles.map((role) => role === 'WARD_ADMIN' ? '관리자' : '간호사').join(' · ')} · 접근 {member.active ? '활성' : '비활성'} · {nurse ? `간호사 기록 ${nurse.active ? '활성' : '비활성'}` : '연결된 간호사 기록 없음'}</span>
        <div className="actions"><button className="secondary" onClick={() => change(member, 'admin')}>{member.roles.includes('WARD_ADMIN') ? '관리자 해제' : '관리자 지정'}</button><button className="secondary" onClick={() => change(member, 'active')}>{member.active ? '접근 비활성화' : '접근 재활성화'}</button></div>
      </li>
    })}</ul>
  </section>
}
