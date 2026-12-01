import { useEffect, useState } from 'react'
import { Link } from 'react-router'
import { asApiError } from '../api/http'
import { createPublishedRosterApi, type PersonalCalendar, type WardCalendar } from '../api/publishedRosterApi'
import { createDraftApi, type RosterSummary } from '../draft/draftApi'
import { moveMonth } from '../roster/PublishedRosterStore'
import { shiftTime } from '../roster/calendar'
import { useSessionManager } from '../session/SessionContext'
import { ShiftChip } from '../ui/ShiftChip'
import { useWard, WardPageStatus } from '../ui/WardLayout'

type HomeData = { personal?: PersonalCalendar; today?: WardCalendar; rosters?: RosterSummary[][]; tasks?: [number, number, number]; notices: string[] }
export function WardHomePage({ wardId }: { wardId: string }) {
  const manager = useSessionManager()
  const { ward } = useWard()
  const [data, setData] = useState<HomeData>()
  const [attempt, setAttempt] = useState(0)
  const [now, setNow] = useState(Date.now)
  useEffect(() => { const timer = setInterval(() => setNow(Date.now()), 60_000); return () => clearInterval(timer) }, [])
  const today = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Seoul' }).format(new Date(now))
  const month = today.slice(0, 7)
  const base = `/wards/${encodeURIComponent(wardId)}`
  const admin = ward?.roles.includes('WARD_ADMIN') === true
  useEffect(() => {
    if (!ward) return
    let active = true
    const fetch = manager.authorizedFetch.bind(manager)
    const published = createPublishedRosterApi(fetch)
    const draft = createDraftApi(fetch, wardId)
    const result: HomeData = { notices: [] }
    const capture = async (operation: () => Promise<void>, fallback: string) => {
      try { await operation() } catch (error) {
        const e = asApiError(error)
        if (e.code === 'PUBLISHED_ROSTER_NOT_FOUND') result.notices.push('이번 달은 아직 공개된 근무표가 없어요.')
        else if (e.code === 'NURSE_IDENTITY_REQUIRED') result.notices.push('계정에 연결된 간호사 기록을 관리자에게 확인해 주세요.')
        else result.notices.push(fallback)
      }
    }
    void Promise.all([
      admin ? capture(async () => { result.rosters = await Promise.all([draft.rosters(month), draft.rosters(moveMonth(month, 1))]) }, '근무표 상태를 불러오지 못했어요.')
        : capture(async () => { result.personal = await published.mine(wardId, month) }, '내 근무를 불러오지 못했어요.'),
      ...(admin ? [capture(async () => {
        const [staff, invites] = await Promise.all([manager.api.listActiveStaff(wardId), manager.api.listInvitations(wardId)])
        result.tasks = [invites.items.filter(i => i.status === 'PENDING').length, staff.filter(n => !n.team).length, staff.filter(n => n.profile.status !== 'CONFIRMED').length]
      }, '할 일을 불러오지 못했어요.')] : []),
      ...(ward.canViewWardCalendar ? [capture(async () => { result.today = await published.ward(wardId, month) }, '병동 근무를 불러오지 못했어요.')] : []),
    ]).then(() => { if (active) setData(result) })
    return () => { active = false }
  }, [manager, ward, wardId, month, attempt, admin])
  const assignments = data?.personal?.assignments ?? []
  const next = assignments.filter(a => Date.parse(a.endsAt) > now).sort((a, b) => a.startsAt.localeCompare(b.startsAt))[0]
  const start = new Date(`${today}T12:00:00Z`)
  start.setUTCDate(start.getUTCDate() - (start.getUTCDay() + 6) % 7)
  return <main className="page home-page">
    <WardPageStatus />
    {ward && <>
      <header className="home-heading"><div><small>{ward.hospitalName}</small><Link to="/wards"><h1>{ward.wardName} ▾</h1></Link></div><span className="badge">{admin ? '관리자' : '간호사'}</span></header>
      {!data && <p role="status">병동 홈을 불러오고 있어요…</p>}
      {data?.notices.map(text => <p className="notice" role="status" key={text}>{text}</p>)}
      {admin ? <>
        {data?.rosters?.map((items, index) => {
          const target = moveMonth(month, index)
          const draft = items.find(r => r.status === 'DRAFT')
          const published = items.find(r => r.status === 'PUBLISHED')
          return <section className="card home-card" key={target}><h2>{Number(target.slice(5))}월 근무표 <span className="badge">{draft ? '초안' : published ? '공개됨' : '시작 전'}</span></h2>
            {draft && <p className="notice">미충원 {draft.staffing.unfilled}칸 · 필수 규칙 위반 {draft.staffing.hardRuleViolations}건{draft.needsRevalidation ? ' · 재검증 필요' : ''}</p>}
            <Link className={`button${index ? ' secondary' : ''}`} to={`${base}/draft-roster?month=${target}`}>{draft ? '검토하고 확정' : published ? '공개본 확인 · 수정 초안' : '초안 만들기'}</Link>
          </section>
        })}
        {data?.tasks && <section className="card"><h2>할 일</h2>{[['대기 중인 초대', 'invitations'], ['팀 미지정 간호사', 'staff'], ['경력 확인 필요', 'staff']].map(([label, path], i) => <Link key={label} className="menu-row" to={`${base}/${path}`}><span>{label}</span><span><span className="badge">{data.tasks![i]}</span> ›</span></Link>)}</section>}
        {data?.today && <section className="card"><h2>오늘 근무 · {today.slice(5).replace('-', '월 ')}일</h2><div className="home-counts">{[...new Set(data.today.slots.filter(s => s.date === today).map(s => s.shiftCode))].map(code => <span key={code}><ShiftChip code={code} />{data.today!.slots.filter(s => s.date === today && s.shiftCode === code && s.assignment).length}명</span>)}</div><Link className="menu-row" to={`${base}/published-roster`}>공개 근무표 보기 <span>›</span></Link></section>}
      </> : <>
        {data?.personal && <>
          <section className="card next-shift"><p>다음 근무</p>{next ? <><h2>{Number(next.date.slice(5, 7))}월 {Number(next.date.slice(8))}일 · {next.shiftType}</h2><p>{shiftTime(next.startsAt, next.endsAt, data.personal.timeZone)}</p></> : <p>이번 달에 남은 배정이 없어요.</p>}</section>
          <section className="card"><h2>이번 주</h2><div className="home-week">{Array.from({ length: 7 }, (_, i) => {
            const d = new Date(start); d.setUTCDate(d.getUTCDate() + i)
            const date = d.toISOString().slice(0, 10)
            return <Link key={date} className={date === today ? 'today' : ''} to={`${base}/published-roster?month=${date.slice(0, 7)}`}><small>{['월', '화', '수', '목', '금', '토', '일'][i]}</small><strong>{d.getUTCDate()}</strong>{assignments.filter(a => a.date === date).map((a, j) => <ShiftChip key={j} code={a.shiftType} />)}</Link>
          })}</div></section>
          <section className="card"><h2>{Number(month.slice(5))}월 합계</h2><div className="home-counts">{[...new Set(assignments.map(a => a.shiftType))].map(code => <span key={code}><ShiftChip code={code} />{assignments.filter(a => a.shiftType === code).length}</span>)}</div></section>
        </>}
      </>}
      <button className="secondary compact-button" onClick={() => { setData(undefined); setAttempt(a => a + 1) }}>새로고침</button>
    </>}
  </main>
}
