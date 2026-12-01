import { useEffect, useMemo, useState, useSyncExternalStore } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router'
import { createScheduleSettingsApi, type Pattern } from '../api/scheduleSettingsApi'
import { createStaffAdminApi } from '../api/staffAdminApi'
import type { StaffAdjustment, StaffMember, Team, WardMember } from '../api/types'
import { useSessionManager } from '../session/SessionContext'
import { StaffAdminStore, type StaffData } from '../staff/StaffAdminStore'
import { ConfirmDialog } from '../ui/ConfirmDialog'

type Confirm = (label: string, explanation: string, operation: () => Promise<unknown>) => void
type Run = (label: string, operation: () => Promise<unknown>) => Promise<boolean>
const stage = (value: number | null | undefined) => value == null ? '미설정' : `${value}단계`
const profileStatus = { MISSING: '미입력', PENDING: '확인 대기', CONFIRMED: '확인 완료' }

export function StaffAdminPage({ wardId }: { wardId: string }) {
  const manager = useSessionManager()
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const store = useMemo(() => new StaffAdminStore(createStaffAdminApi((path, init) => manager.authorizedFetch(path, init), wardId), () => manager.api.getWards(), wardId), [manager, wardId])
  const state = useSyncExternalStore(store.subscribe, store.getSnapshot)
  const [tab, setTab] = useState<'staff' | 'detail' | 'members'>(() => params.get('tab') === 'members' ? 'members' : 'staff')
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
    <header className="toolbar"><div><h1>구성원</h1>{data && <p className="notice">{data.wardName} · 간호사 {data.staff.length}명</p>}</div><div className="actions"><button className="secondary compact-button" aria-label="최신 목록 불러오기" title="최신 목록 불러오기" disabled={state.busy || state.loading || !!confirmation} onClick={() => void store.reload()}><span aria-hidden="true">↻</span></button><Link to="/wards">내 병동</Link></div></header>
    {!state.forbidden && <p role="status" className={data?.eligibility?.demoMode && !state.stale ? 'error' : 'notice'}>
      {state.stale || !data ? '시연 모드 상태를 확인하고 있어요. 최신 목록을 불러와 주세요.' : !data.eligibility
        ? '시연 모드 확인 불가 · 새로고침해 다시 확인해 주세요.' : data.eligibility.demoMode
        ? '시연 모드 · 계정이 연결되지 않은 가상 간호사도 편성에 포함돼요. 실제 근무표로 사용하지 마세요.'
        : '일반 모드 · 초대를 수락한 활성 간호사만 편성에 포함돼요.'}
    </p>}
    {state.loading && <p role="status">최신 정보를 불러오고 있어요…</p>}
    {state.busy && <p role="status">변경 결과를 확인하고 있어요…</p>}
    {state.notice && !state.forbidden && <p role={state.noticeTone === 'error' ? 'alert' : 'status'} className={state.noticeTone === 'error' ? 'error' : 'notice'}>{state.notice}</p>}
    {state.forbidden && <section className="card"><p role="alert">병동 관리 권한이 없거나 소속이 변경됐어요.</p><Link to="/wards">내 병동 목록 확인</Link></section>}
    {state.uncertain && !state.forbidden && <section className="card" aria-label="결과 확인">
      <p>이미 처리됐을 수 있으니 목록과 해당 기록을 확인해 주세요. 생성 요청을 다시 보내면 중복될 수 있어요.</p>
      <button disabled={state.stale || state.loading || state.busy} onClick={() => store.acknowledge()}>목록에서 결과를 확인했어요</button>
    </section>}
    {confirmation && !state.forbidden && <ConfirmDialog title="변경 확인" confirmLabel="확인하고 실행" busy={state.busy} confirmDisabled={state.loading || state.stale || state.uncertain} onClose={() => setConfirmation(null)} onConfirm={() => { const action = confirmation; setConfirmation(null); void run(action.label, action.operation) }}>
      <h2>{confirmation.label}</h2><p>{confirmation.explanation}</p>
    </ConfirmDialog>}
    {data && !state.forbidden && <>
      <div className="actions"><Link className="button secondary" to={`/wards/${encodeURIComponent(wardId)}/schedule-settings`}>근무 설정 · 근무 형태</Link></div>
      <nav className="actions segmented" aria-label="관리 화면">
        <button className={tab === 'staff' ? '' : 'secondary'} disabled={!!confirmation} aria-pressed={tab === 'staff'} onClick={() => setTab('staff')}>팀·간호사</button>
        <Link className="button secondary" to={`/wards/${encodeURIComponent(wardId)}/invitations`}>초대</Link>
        <button className={tab === 'members' ? '' : 'secondary'} disabled={!!confirmation} aria-pressed={tab === 'members'} onClick={() => setTab('members')}>권한</button>
      </nav>
      <fieldset className="admin-fields" disabled={locked}>
        <legend className="sr-only">병동 관리 입력</legend>
        {tab === 'staff' && <>
          <StaffList key={`list:${state.version}`} data={data} store={store} run={run} confirm={confirm} locked={locked} onRegistered={id => void navigate(`/wards/${encodeURIComponent(wardId)}/invitations?nurseId=${encodeURIComponent(id)}&create=1`)} onSelect={(id) => { setSelected(id); setTab('detail') }} />
          <Teams key={`teams:${state.version}`} data={data} store={store} run={run} confirm={confirm} />
        </>}
        {tab === 'detail' && <>
          <button type="button" className="link" onClick={() => setTab('staff')}>‹ 팀·간호사 목록</button>
          <label className="field">간호사 선택<select value={selected} onChange={(event) => setSelected(event.target.value)}><option value="">선택해 주세요</option>{data.staff.map((item) => <option value={item.nurseId} key={item.nurseId}>{item.displayName}{item.active ? '' : ' · 기록 비활성'}</option>)}</select></label>
          {nurse ? <StaffDetail key={`${nurse.nurseId}:${state.version}`} nurse={nurse} data={data} store={store} run={run} confirm={confirm} /> : <p>목록에서 간호사를 선택해 주세요.</p>}
        </>}
        {tab === 'members' && <Members data={data} selfId={session.status === 'signedIn' ? session.user.userId : ''} store={store} confirm={confirm} />}
      </fieldset>
      <p className="notice">팀 구성 변경은 서버에서 충돌을 확인해요. 일반 정보의 동시 수정은 마지막 저장이 반영될 수 있어요.</p>
      <p className="notice">저장 후 서버의 최신 목록을 다시 불러와요. 새로고침하면 미저장 입력과 순서는 초기화돼요.</p>
    </>}
  </main>
}

function Teams({ data, store, run, confirm }: { data: StaffData; store: StaffAdminStore; run: Run; confirm: Confirm }) {
  const [name, setName] = useState('')
  return <section className="card" aria-label="팀 설정"><h2>팀 설정 · {data.teams.length}개</h2>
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

function StaffList({ data, store, run, confirm, locked, onSelect, onRegistered }: { data: StaffData; store: StaffAdminStore; run: Run; confirm: Confirm; locked: boolean; onSelect: (id: string) => void; onRegistered: (id: string) => void }) {
  const [query, setQuery] = useState('')
  const [includeInactive, setIncludeInactive] = useState(false)
  const [name, setName] = useState('')
  const [teamId, setTeamId] = useState('')
  const [pattern, setPattern] = useState<'GENERAL' | 'DAY_EVENING_ONLY' | 'NIGHT_ONLY'>('GENERAL')
  const [senior, setSenior] = useState(false)
  const [inviteAfter, setInviteAfter] = useState(true)
  const transfer = (id: string, target: string) => {
    const nurse = data.staff.find(n => n.nurseId === id && n.active)
    if (locked || !nurse || (nurse.team?.teamId ?? '') === target || target && !data.teams.some(t => t.teamId === target)) return
    confirm('팀 이동', `${nurse.displayName}을 ${data.teams.find(t => t.teamId === target)?.name ?? '팀 미지정'}으로 옮길까요? 관련 초안은 재검증 대상이며 공개본은 유지해요. 미저장 팀 순서는 새 목록으로 초기화돼요.`, () => store.api.assignTeam(id, target || null))
  }
  const visible = data.staff.filter((item) => (includeInactive || item.active) && item.displayName.includes(query.trim()))
  const groups = [...new Set(visible.map((item) => item.team?.teamId ?? ''))].sort((a, b) => {
    if (!a) return 1
    if (!b) return -1
    return (data.teams.find((team) => team.teamId === a)?.sortOrder ?? 0) - (data.teams.find((team) => team.teamId === b)?.sortOrder ?? 0)
  })
  return <section className="staff-directory" aria-label="간호사 목록"><h2 className="sr-only">간호사 기록</h2>
    <div className="staff-grid"><label className="field"><span className="sr-only">간호사 이름 찾기</span><input placeholder="이름으로 찾기" value={query} onChange={(event) => setQuery(event.target.value)} /></label>
      <label className="check"><input type="checkbox" checked={includeInactive} onChange={(event) => setIncludeInactive(event.target.checked)} />비활성 기록 포함</label></div>
    {visible.length === 0 && <p>표시할 간호사 기록이 없어요.</p>}
    {groups.map((teamId) => {
      const nurses = visible.filter((item) => (item.team?.teamId ?? '') === teamId)
      return <section className="staff-team" key={teamId} onDragOver={e => { if (!locked && e.dataTransfer.types.includes('application/x-nurseflow-staff')) e.preventDefault() }} onDrop={e => { e.preventDefault(); transfer(e.dataTransfer.getData('application/x-nurseflow-staff'), teamId) }}>
        <h3>{nurses[0]?.team?.name ?? '팀 미지정'} · {nurses.length}명 · 선임 {nurses.filter((item) => item.seniorEligible).length}</h3>
        <ul className="staff-list">{nurses.map((item) => <li key={item.nurseId}>
          <button className="staff-row" draggable={!locked && item.active} onDragStart={e => e.dataTransfer.setData('application/x-nurseflow-staff', item.nurseId)} aria-label={item.displayName} aria-describedby={`staff-info-${item.nurseId} staff-account-${item.nurseId}`} onClick={() => onSelect(item.nurseId)}>
            <span className="staff-order" aria-hidden="true">{item.teamOrder ?? '—'}</span>
            <span className="staff-row-copy"><strong>{item.displayName}{item.seniorEligible && <span className="senior-mark" aria-hidden="true"> ★</span>}</strong><span id={`staff-info-${item.nurseId}`}>{item.team?.name ?? '미배정'} · 팀 안 순서 {item.teamOrder ?? '미지정'} · 편성 {stage(item.rosterStage)} · {item.active ? '기록 활성' : '기록 비활성'}{item.seniorEligible && <span className="sr-only"> · 선임 자격 있음</span>}</span></span>
            <span className="staff-row-badges">{(item.profile.confirmedRank || item.profile.rank) && <span className="badge badge-muted">{item.profile.confirmedRank ?? `제출 직급 ${item.profile.rank}`}</span>}{item.profile.status === 'PENDING' && <span className="badge badge-warning">경력 확인 필요</span>}<span id={`staff-account-${item.nurseId}`} className={`badge ${item.linkedAccount ? '' : 'badge-muted'}`}>{item.linkedAccount ? '계정 연결됨' : '계정 미연결'}</span></span>
            <span className="row-chevron" aria-hidden="true">›</span>
          </button>
        </li>)}</ul>
      </section>
    })}
    {store.getSnapshot().registeredNurseId && data.staff.some(n => n.nurseId === store.getSnapshot().registeredNurseId) && <button type="button" className="secondary" onClick={() => onSelect(store.getSnapshot().registeredNurseId!)}>최근 등록 기록 확인</button>}
    <form onSubmit={(event) => { event.preventDefault(); void store.register({ displayName: name.trim(), qualifications: [], active: true, ...(teamId ? { teamId } : {}) }, pattern, senior).then(id => { if (id) { if (inviteAfter) onRegistered(id); else onSelect(id) } }) }}>
      <div className="staff-grid"><label className="field">새 간호사 이름<input value={name} maxLength={100} onChange={(event) => setName(event.target.value)} /></label>
        <TeamPicker label="등록할 팀" teams={data.teams} value={teamId} onChange={setTeamId} /></div>
      <label className="field">등록할 근무 형태<select value={pattern} onChange={e => setPattern(e.target.value as typeof pattern)}><option value="GENERAL">일반 3교대</option><option value="DAY_EVENING_ONLY">D/E 전담</option><option value="NIGHT_ONLY">N 전담</option></select></label>
      <label className="check"><input type="checkbox" checked={senior} onChange={e => setSenior(e.target.checked)} />등록할 선임 자격</label><label className="check"><input type="checkbox" checked={inviteAfter} onChange={e => setInviteAfter(e.target.checked)} />등록 후 초대 링크 만들기</label>
      <p className="notice">기록·근무 형태·선임 자격을 순서대로 저장해요. 첫 실패에서 멈추며 이미 저장된 기록은 유지해요. 병원 입사 연월은 본인이 초대를 수락할 때 입력해요.</p>
      <button disabled={!name.trim()}>계정 연결 전 기록 등록</button>
    </form>
    <Link to={`/wards/${encodeURIComponent(store.wardId)}/invitations`}>초대 관리에서 기록과 계정 연결</Link>
    <h3>팀 안 경력순</h3><p className="notice">위가 더 선임이에요. 검색과 관계없이 팀의 활성 간호사 전체를 정렬해요. 드래그하거나 위로·아래로 버튼을 사용한 뒤 저장해 주세요.</p>
    <p className="notice">간호사 행을 다른 팀 카드로 끌면 이동 확인이 열려요. 키보드로는 간호사 상세의 팀 선택을 이용할 수 있어요.</p>
    {data.teams.map((team) => <TeamOrder key={team.teamId} team={team} nurses={data.staff.filter((item) => item.active && item.team?.teamId === team.teamId)} store={store} run={run} transfer={transfer} locked={locked} />)}
  </section>
}

function TeamOrder({ team, nurses, store, run, transfer, locked }: { team: Team; nurses: StaffMember[]; store: StaffAdminStore; run: Run; transfer: (id: string, target: string) => void; locked: boolean }) {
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
  return <section aria-label={`${team.name} 경력순`} className="team-editor" onDragOver={e => { if (!locked) e.preventDefault() }} onDrop={e => { e.preventDefault(); transfer(e.dataTransfer.getData('application/x-nurseflow-staff'), team.teamId) }}><h4>{team.name} · 활성 {ids.length}명</h4>
    {ids.length === 0 ? <p>활성 간호사가 없어요.</p> : <ol className="order-list">{ids.map((id, index) => {
      const item = nurses.find((nurse) => nurse.nurseId === id)!
      return <li key={id} draggable={!locked} onDragStart={(event) => { setDragging(id); event.dataTransfer.setData('application/x-nurseflow-staff', id) }} onDragEnd={() => setDragging(null)}
        onDragOver={(event) => event.preventDefault()} onDrop={(event) => { event.preventDefault(); if (dragging) { event.stopPropagation(); move(ids.indexOf(dragging), index) }; setDragging(null) }}>
        <span aria-hidden="true">≡</span><span>{item.displayName}{item.teamOrder == null ? ' · 순서 미지정' : ''}</span>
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

function StaffWorkPattern({ wardId, nurseId, confirm }: { wardId: string; nurseId: string; confirm: Confirm }) {
  const manager = useSessionManager()
  const api = useMemo(() => createScheduleSettingsApi(manager.authorizedFetch.bind(manager), wardId), [manager, wardId])
  const [current, setCurrent] = useState<Pattern['workPattern']>()
  const [selected, setSelected] = useState<Pattern['workPattern']>()
  const [error, setError] = useState(false)
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    let active = true
    api.pattern(nurseId).then(value => { if (active) { setCurrent(value.workPattern); setSelected(value.workPattern); setError(false) } }, () => { if (active) setError(true) })
    return () => { active = false }
  }, [api, nurseId, attempt])
  return <section className="card" aria-label="간호사 근무 형태"><h3>근무 형태</h3><p className="notice">변경하면 이 간호사가 들어간 초안을 다시 검증해요.</p>
    {error ? <p role="alert">근무 형태를 불러오지 못했어요. <button type="button" className="link" onClick={() => setAttempt(v => v + 1)}>다시 조회</button></p> : current ? <><div className="actions segmented">{([['GENERAL', '일반 3교대'], ['DAY_EVENING_ONLY', 'D · E 전담'], ['NIGHT_ONLY', 'Night 전담']] as const).map(([value, label]) => <button type="button" className={selected === value ? '' : 'secondary'} key={value} aria-pressed={selected === value} onClick={() => setSelected(value)}>{label}</button>)}</div><button type="button" disabled={!selected || selected === current} onClick={() => confirm('근무 형태 변경', '허용 근무가 바뀌며 관련 초안은 재검증 대상이 돼요. Night 전담 기간 기록은 별도로 관리해요.', () => api.savePattern(nurseId, { workPattern: selected! }))}>근무 형태 저장</button></> : <p role="status">근무 형태 조회 중…</p>}
  </section>
}

function StaffDetail({ nurse, data, store, run, confirm }: { nurse: StaffMember; data: StaffData; store: StaffAdminStore; run: Run; confirm: Confirm }) {
  const [name, setName] = useState(nurse.displayName)
  const [qualifications, setQualifications] = useState(nurse.qualifications.join('\n'))
  const [teamId, setTeamId] = useState(nurse.team?.teamId ?? '')
  const [career, setCareer] = useState(nurse.profile.careerStartedOn ?? '')
  const [rank, setRank] = useState(nurse.profile.rank ?? '')
  const [senior, setSenior] = useState(nurse.seniorEligible)
  const [override, setOverride] = useState(nurse.stageOverride == null ? '' : String(nurse.stageOverride))
  const [history, setHistory] = useState<StaffAdjustment[] | null>(null)
  const [historyError, setHistoryError] = useState(false)
  const [attempt, setAttempt] = useState(0)
  const values = qualifications.split('\n').map((value) => value.trim()).filter(Boolean)
  useEffect(() => {
    let active = true
    store.api.adjustments(nurse.nurseId).then((items) => { if (active) setHistory(items) }, () => { if (active) setHistoryError(true) })
    return () => { active = false }
  }, [store, nurse.nurseId, attempt])
  return <section className="staff-detail" aria-label="간호사 상세"><header className="staff-detail-summary"><span className="staff-avatar" aria-hidden="true">{nurse.displayName.slice(0, 1)}</span><h2>{nurse.displayName}</h2></header>
    <p>{nurse.active ? '간호사 기록 활성' : '간호사 기록 비활성'} · {nurse.linkedAccount ? '계정 연결됨' : '계정 미연결'}</p>
    {!nurse.linkedAccount && nurse.active && <Link className="button secondary" to={`/wards/${encodeURIComponent(store.wardId)}/invitations?nurseId=${encodeURIComponent(nurse.nurseId)}&create=1`}>이 기록으로 초대 만들기</Link>}
    <StaffWorkPattern wardId={store.wardId} nurseId={nurse.nurseId} confirm={confirm} />
    <details className="profile-summary"><summary>경력·편성 정보 요약</summary><dl className="summary"><dt>병원 입사 연월</dt><dd>{nurse.profile.hospitalJoinedOn ?? '미입력'}</dd><dt>실제 경력 상태</dt><dd>{profileStatus[nurse.profile.status]}</dd>
      <dt>확정 경력 시작</dt><dd>{nurse.profile.confirmedCareerStartedOn ?? '미입력'}</dd><dt>확정 직급</dt><dd>{nurse.profile.confirmedRank ?? '미입력'}</dd>
      <dt>경력 개월 수</dt><dd>{nurse.profile.experienceMonths == null ? '미설정' : `${nurse.profile.experienceMonths}개월`}</dd><dt>서버 계산 단계</dt><dd>{stage(nurse.profile.scoringStage)}</dd>
      <dt>관리자 조정 단계</dt><dd>{nurse.stageOverride == null ? '계산값 사용' : stage(nurse.stageOverride)}</dd><dt>최종 편성 단계</dt><dd>{stage(nurse.rosterStage)}</dd></dl></details>
    <form onSubmit={(event) => { event.preventDefault(); void run('간호사 정보 저장', () => store.api.updateStaff(nurse.nurseId, { displayName: name.trim(), qualifications: values, active: nurse.active })) }}>
      <label className="field">간호사 이름<input maxLength={100} value={name} onChange={(event) => setName(event.target.value)} /></label>
      <label className="field">보유 자격 · 한 줄에 하나<textarea value={qualifications} onChange={(event) => setQualifications(event.target.value)} /></label>
      <p className="notice">자격은 최대 50개, 각 64자까지 입력해요.</p><button disabled={!name.trim() || values.length > 50 || values.some((value) => value.length > 64)}>기본 정보 저장</button>
    </form>
    <form onSubmit={(event) => { event.preventDefault(); void run('팀 이동', () => store.api.assignTeam(nurse.nurseId, teamId || null)) }}><TeamPicker label="소속 팀" teams={data.teams} value={teamId} onChange={setTeamId} /><p className="notice">팀을 옮기면 기존 팀 내 순서가 지워져요.</p><button disabled={teamId === (nurse.team?.teamId ?? '')}>팀 배치 저장</button></form>
    <form onSubmit={(event) => { event.preventDefault(); void run('실제 경력 저장', () => store.api.setProfile(nurse.nurseId, { careerStartedOn: career, rank })) }}>
      <h3>실제 경력 정보</h3><p className="notice">병원 입사 연월과 별도로 관리해요. 저장 즉시 확인 상태가 돼요.</p>
      <label className="field">실제 경력 시작 연월<input type="month" min="1950-01" required value={career} onChange={(event) => setCareer(event.target.value)} /></label>
      <label className="field">직급<select value={rank} onChange={(event) => setRank(event.target.value)}><option value="">선택해 주세요</option>{data.policy.ranks.map((value) => <option key={value}>{value}</option>)}</select></label>
      <p className="notice">현재 단계 기준(개월): {data.policy.stageThresholdMonths.join(' / ')}. 미래 연월 판단은 서버 병동 시간대를 따라요.</p>
      <div className="actions"><button disabled={!/^\d{4}-(0[1-9]|1[0-2])$/.test(career) || career < '1950-01' || !data.policy.ranks.includes(rank)}>실제 경력 저장</button>
        <button className="secondary" type="button" disabled={nurse.profile.status !== 'PENDING'} onClick={() => confirm('기존 경력 확인', `${nurse.displayName}의 현재 제출된 실제 경력과 직급을 확인할까요? 입력 중인 수정값은 이 작업에 포함되지 않아요.`, () => store.api.confirmProfile(nurse.nurseId))}>기존 경력 확인</button></div>
    </form>
    <form onSubmit={(event) => { event.preventDefault(); void run('편성 정보 저장', () => store.api.settings(nurse.nurseId, { seniorEligible: senior, stageOverride: override === '' ? null : Number(override) })) }}>
      <h3>편성 정보</h3><label className="check"><input type="checkbox" checked={senior} onChange={(event) => setSenior(event.target.checked)} />선임 자격 있음</label>
      <label className="field">편성 단계 조정<select value={override} onChange={(event) => setOverride(event.target.value)}><option value="">계산값 사용</option>{[1, 2, 3, 4, 5].map((value) => <option key={value} value={value}>{value}단계</option>)}</select></label><button>편성 정보 저장</button>
    </form>
    <section><h3>간호사 기록 활성 상태</h3><p className="notice">기록 비활성화는 계정의 병동 접근 권한을 없애지 않아요. 접근 차단은 구성원 탭에서 관리해요.</p>
      <button className="secondary" onClick={() => confirm(nurse.active ? '간호사 기록 비활성화' : '간호사 기록 활성화', `${nurse.displayName}의 간호사 기록을 ${nurse.active ? '비활성화' : '활성화'}할까요? 구성원 접근 상태는 별도로 유지돼요.`, () => store.api.updateStaff(nurse.nurseId, { displayName: nurse.displayName, qualifications: nurse.qualifications, active: !nurse.active }))}>{nurse.active ? '기록 비활성화' : '기록 활성화'}</button>
    </section>
    <section aria-label="조정 이력"><h3>조정 이력</h3>
      {historyError ? <><p role="alert">이력을 불러오지 못했어요.</p><button className="secondary" onClick={() => { setHistoryError(false); setHistory(null); setAttempt((value) => value + 1) }}>이력 다시 불러오기</button></> : history === null ? <p role="status">이력을 불러오고 있어요…</p> : history.length === 0 ? <p>아직 조정 이력이 없어요.</p> : <ul className="history-list">{history.map((item) => <li key={item.adjustmentId}><strong>{adjustmentLabel[item.kind]}</strong><span>{adjustmentValue(item.kind, item.before)} → {adjustmentValue(item.kind, item.after)}</span><span>{item.actorName ?? '이름 미확인'} · {new Intl.DateTimeFormat('ko-KR', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Seoul' }).format(new Date(item.at))} (한국 시간)</span></li>)}</ul>}
    </section>
  </section>
}

const adjustmentLabel: Record<StaffAdjustment['kind'], string> = { TEAM_ORDER: '팀 안 순서', SENIOR_ELIGIBLE: '선임 자격', STAGE_OVERRIDE: '편성 단계', TEAM_ASSIGNED: '팀 배치', PROFILE_SET_BY_ADMIN: '관리자 경력 입력', PROFILE_CONFIRMED: '경력 확인', WORK_PATTERN: '근무 형태' }
function adjustmentValue(kind: StaffAdjustment['kind'], value: string | null | undefined) {
  if (value == null) return kind === 'STAGE_OVERRIDE' ? '계산값 사용' : '없음'
  if (kind === 'SENIOR_ELIGIBLE') return value === 'true' ? '있음' : '없음'
  if (kind === 'WORK_PATTERN') return ({ GENERAL: '일반 3교대', DAY_EVENING_ONLY: 'D/E 전담', NIGHT_ONLY: 'N 전담' } as Record<string, string>)[value] ?? '확인 필요'
  return value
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
