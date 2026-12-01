import { useState, useSyncExternalStore } from 'react'
import { Link } from 'react-router'
import { useSessionManager } from '../session/SessionContext'
import { getWardCreationFlow } from '../ward/WardCreationFlow'
import homeIcon from '../assets/navigation/hospital-home.svg'
import searchIcon from '../assets/navigation/search.svg'
import chevronIcon from '../assets/navigation/chevron-right.svg'
import infoIcon from '../assets/navigation/info.svg'

export function WardCreatePage({ epoch }: { epoch: number }) {
  const manager = useSessionManager()
  const flow = getWardCreationFlow(manager, epoch)
  const state = useSyncExternalStore(flow.subscribe, flow.getSnapshot)
  const [confirmNew, setConfirmNew] = useState(false)
  const locked = state.busy || state.uncertain

  if (state.created) return (
    <main className="page ward-create-page">
      <h1>병동을 만들었어요</h1>
      <section className="card" aria-label="생성한 병동">
        <h2>{state.created.wardName}</h2>
        {state.created.hospitalName && <p>{state.created.hospitalName}</p>}
        <p>이 병동의 관리자로 등록됐어요. 병원 선택은 재직 인증을 뜻하지 않아요.</p>
      </section>
      <section className="card" aria-label="설정 안내">
        <h2>근무표를 만들기 전에</h2>
        <p>아래 항목을 차례로 준비해 주세요. 설정 완료 여부는 아직 확인하지 않아요.</p>
        <ul className="hints">
          <li>구성원 초대: 초대 관리에서 진행할 수 있어요.</li>
          <li>팀 구성·간호사 경력·선임 자격: 구성원에서 관리해요.</li>
          <li>근무 유형·필요 인원: 근무 설정에서 입력해요.</li>
          <li>초안 생성 전 점검: 설정 안내에서 준비 상태를 확인해요.</li>
        </ul>
        <div className="actions">
          <Link className="button" to={`/wards/${encodeURIComponent(state.created.wardId)}/setup`}>병동 설정 시작</Link>
          <Link className="button" to={`/wards/${encodeURIComponent(state.created.wardId)}/invitations`}>초대 관리</Link>
          <Link className="button secondary" to="/wards">내 병동 목록 확인</Link>
          <button className="secondary" onClick={() => flow.startNew()}>다른 병동 만들기</button>
        </div>
      </section>
    </main>
  )

  const results = state.results
  return (
    <main className="page ward-create-page">
      <header className="toolbar"><div><h1>{state.selected ? '병동 만들기' : '병원 찾기'}</h1><p className="notice">병동 만들기 {state.selected ? '2' : '1'}/2</p></div><Link to="/wards">내 병동 목록 확인</Link></header>
      {!state.selected && <><p>공식 목록에서 병원을 골라 주세요. 병원 선택은 재직 인증이 아니에요.</p>
      <section className="card" aria-label="병원 검색">
        <h2>1. 병원 선택</h2>
        <form onSubmit={(event) => { event.preventDefault(); void flow.search() }}>
          <label className="field">병원 이름
            <span className="hospital-search-input"><img src={searchIcon} alt="" width={20} height={20} /><input value={state.query} onChange={(event) => flow.setQuery(event.target.value)} disabled={locked} /></span>
          </label>
          <p className="notice">문자·숫자 2자 이상, 전체 2~50자로 입력하고 검색해 주세요.</p>
          <button disabled={locked || state.searching}>검색</button>
        </form>
        {state.searching && <p role="status">병원을 검색하고 있어요…</p>}
        {state.searchError && <p role="alert" className="error">{state.searchError}</p>}
        {results && <>
          <p className="notice">{results.attribution}</p>
          {results.items.length === 0 ? <p role="status">검색 결과가 없어요. 병원 이름을 바꿔 검색해 주세요.</p> : <>
            <fieldset className="hospital-results" disabled={locked}>
              <legend>병원 검색 결과</legend>
              {results.items.map((hospital) => <label className="hospital-option" key={`${hospital.source}:${hospital.externalId}`}>
                <input type="radio" name="hospital" checked={state.selected?.externalId === hospital.externalId && state.selected.source === hospital.source}
                  onChange={() => flow.select(hospital)} />
                <span><strong>{hospital.name}</strong><span>{hospital.address}</span>{hospital.category && <span className="notice">{hospital.category}</span>}</span><img src={chevronIcon} alt="" width={20} height={20} />
              </label>)}
            </fieldset>
            <nav className="actions" aria-label="검색 결과 페이지">
              <button className="secondary" disabled={locked || results.page <= 1} onClick={() => void flow.search(results.page - 1)}>이전 결과</button>
              <span>{results.page} 페이지 · 전체 {results.totalCount}곳</span>
              <button className="secondary" disabled={locked || results.page >= 100 || results.page * results.size >= results.totalCount}
                onClick={() => void flow.search(results.page + 1)}>다음 결과</button>
            </nav>
            {results.page >= 100 && <p className="notice">100페이지까지 볼 수 있어요. 병원 이름을 더 구체적으로 검색해 주세요.</p>}
          </>}
        </>}
      </section></>}
      {state.selected && <section className="card" aria-label="병동 정보">
        <div className="selected-hospital"><img src={homeIcon} width={20} height={20} alt="" /><div><strong>{state.selected.name}</strong><p className="notice">{state.selected.address}</p></div><button className="link" disabled={locked} onClick={() => flow.changeHospital()}>변경</button></div>
        {results?.attribution && <p className="notice">{results.attribution}</p>}
        <form onSubmit={(event) => { event.preventDefault(); void flow.create() }}>
          <label className="field">병동 이름
            <input value={state.wardName} onChange={(event) => flow.setWardName(event.target.value)} disabled={locked} />
          </label>
          <p className={state.wardName.trim().length > 100 ? 'error' : 'notice'}>앞뒤 공백을 제외하고 1~100자로 입력해 주세요. ({state.wardName.trim().length}/100)</p>
          <label className="field">병동 시간대<input readOnly value="한국 표준시 (Asia/Seoul)" /></label>
          <p className="notice">근무 마감·희망 오프 마감은 이 시간대 기준이에요.</p>
          <section className="card ward-create-role"><h2>내 역할</h2><span className="badge">관리자</span><p>병동을 만든 사람은 관리자가 돼요.</p></section>
          <p className="notice ward-create-guide"><img src={infoIcon} alt="" width={18} height={18} />다음 단계: 근무 유형 → 필요 인원 → 간호사 초대 순서로 안내해요.</p>
          {state.error && <p role="alert" className="error">{state.error}</p>}
          {locked && <p className="notice">재시도 정보는 이 탭의 현재 로그인 동안만 유지돼요. 새로고침·탭 닫기·로그아웃 전에 결과를 확인해 주세요.</p>}
          <button disabled={state.busy || !state.selected || !state.wardName.trim() || state.wardName.trim().length > 100}>
            {state.busy ? '생성 결과 확인 중…' : state.uncertain ? '같은 요청 재시도' : '병동 만들기'}
          </button>
        </form>
        {state.uncertain && <div className="actions">
          <Link className="button secondary" to="/wards">내 병동 목록 확인</Link>
          <button className="secondary" onClick={() => setConfirmNew(true)}>입력을 바꿔 새 요청</button>
        </div>}
        {confirmNew && state.uncertain && <section className="card" aria-label="새 요청 확인">
          <p>이전 요청으로 이미 병동이 만들어졌을 수 있어요. 목록을 먼저 확인해 주세요. 계속하면 이전 요청의 재시도 정보가 사라져요.</p>
          <div className="actions"><button onClick={() => { flow.startNew(); setConfirmNew(false) }}>확인하고 새 요청 시작</button>
            <button className="secondary" onClick={() => setConfirmNew(false)}>취소</button></div>
        </section>}
      </section>}
    </main>
  )
}
