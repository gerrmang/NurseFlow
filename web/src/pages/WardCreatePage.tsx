import { useState, useSyncExternalStore } from 'react'
import { Link } from 'react-router'
import { useSessionManager } from '../session/SessionContext'
import { getWardCreationFlow } from '../ward/WardCreationFlow'

export function WardCreatePage({ epoch }: { epoch: number }) {
  const manager = useSessionManager()
  const flow = getWardCreationFlow(manager, epoch)
  const state = useSyncExternalStore(flow.subscribe, flow.getSnapshot)
  const [confirmNew, setConfirmNew] = useState(false)
  const [changing, setChanging] = useState(false)
  const locked = state.busy || state.uncertain

  if (state.created) {
    const home = `/wards/${encodeURIComponent(state.created.wardId)}`
    return (
      <main className="page ward-create-page">
        <h1>병동을 만들었어요</h1>
        <section className="card" aria-label="생성한 병동">
          {state.created.hospitalName && <p className="notice">{state.created.hospitalName}</p>}
          <h2>{state.created.wardName}</h2>
          <p>이 병동의 관리자로 등록됐어요. 병원 선택은 재직 인증을 뜻하지 않아요.</p>
        </section>
        <section className="card" aria-label="설정 안내">
          <h2>근무표를 만들기 전에</h2>
          <p>아래 순서로 준비하면 근무표 만들기의 준비 확인을 바로 통과해요.</p>
          <ol className="create-next">
            <li><Link to={`${home}/schedule-settings`}>근무 유형 정하기</Link><span className="notice">D·E·N 기본값을 한 번에 만들 수 있어요</span></li>
            <li><Link to={`${home}/staff`}>팀 만들고 간호사 등록</Link><span className="notice">경력과 선임 자격도 여기서 정해요</span></li>
            <li><Link to={`${home}/invitations`}>초대 관리</Link><span className="notice">간호사에게 카카오톡으로 링크를 보내요</span></li>
          </ol>
          <div className="actions">
            <Link className="button" to={home}>병동 홈으로</Link>
            <button className="secondary" onClick={() => flow.startNew()}>다른 병동 만들기</button>
          </div>
        </section>
      </main>
    )
  }

  const results = state.results
  const chosen = state.selected !== null && !changing
  return (
    <main className="page ward-create-page">
      <Link className="page-back" to="/wards">‹ 병동 목록</Link>
      <header className="page-header"><h1>{chosen ? '병동 만들기' : '병원 찾기'}</h1><p className="notice">병동 만들기 {chosen ? 2 : 1}/2</p></header>
      {chosen && state.selected ? <section className="card create-hospital" aria-label="선택한 병원">
        <span><strong>{state.selected.name}</strong><span className="notice">{state.selected.address}</span>{results && <span className="notice">{results.attribution}</span>}</span>
        <button type="button" className="link" disabled={locked} onClick={() => setChanging(true)}>변경</button>
      </section> : <section className="card" aria-label="병원 검색">
        <h2>병원 선택</h2>
        <p className="notice">공식 목록에서 병원을 골라요. 병원 선택은 재직 인증이 아니에요.</p>
        <form onSubmit={(event) => { event.preventDefault(); void flow.search() }}>
          <label className="field">병원 이름
            <input value={state.query} onChange={(event) => flow.setQuery(event.target.value)} disabled={locked} />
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
                  onChange={() => { flow.select(hospital); setChanging(false) }} />
                <span><strong>{hospital.name}</strong><span>{hospital.address}</span>{hospital.category && <span className="notice">{hospital.category}</span>}</span>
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
      </section>}
      <section className="card" aria-label="병동 정보">
        <h2>병동 정보</h2>
        {!state.selected && <p className="notice">먼저 병원을 선택해 주세요.</p>}
        <form onSubmit={(event) => { event.preventDefault(); void flow.create() }}>
          <label className="field">병동 이름
            <input value={state.wardName} onChange={(event) => flow.setWardName(event.target.value)} disabled={locked} />
          </label>
          <p className={state.wardName.trim().length > 100 ? 'error' : 'notice'}>앞뒤 공백을 제외하고 1~100자로 입력해 주세요. ({state.wardName.trim().length}/100)</p>
          <p className="notice">병동 시간대: 한국 표준시. 근무·희망 오프 마감은 이 시간대 기준이에요.</p>
          <p className="create-role"><span className="badge">관리자</span> 병동을 만든 사람은 관리자가 돼요.</p>
          {state.error && <p role="alert" className="error">{state.error}</p>}
          {locked && <p className="notice">결과를 확인하기 전에 새로고침하거나 탭을 닫으면 다시 시도할 수 없어요. 먼저 병동 목록에서 만들어졌는지 확인해 주세요.</p>}
          <button disabled={state.busy || !state.selected || !state.wardName.trim() || state.wardName.trim().length > 100}>
            {state.busy ? '생성 결과 확인 중…' : state.uncertain ? '다시 시도' : '병동 만들기'}
          </button>
        </form>
        {state.uncertain && <div className="actions">
          <Link className="button secondary" to="/wards">내 병동 목록 확인</Link>
          <button className="secondary" onClick={() => setConfirmNew(true)}>입력을 바꿔 다시 만들기</button>
        </div>}
        {confirmNew && state.uncertain && <section className="card" aria-label="새로 만들기 확인">
          <p>앞에서 누른 병동 만들기로 이미 병동이 만들어졌을 수 있어요. 병동 목록을 먼저 확인해 주세요. 계속하면 앞의 시도는 다시 시도할 수 없어요.</p>
          <div className="actions"><button onClick={() => { flow.startNew(); setConfirmNew(false) }}>확인하고 새로 만들기</button>
            <button className="secondary" onClick={() => setConfirmNew(false)}>취소</button></div>
        </section>}
      </section>
    </main>
  )
}
