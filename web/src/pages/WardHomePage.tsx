import { useEffect, useState } from 'react'
import { Link } from 'react-router'
import { asApiError, ClientErrorCode } from '../api/http'
import { createOffRequestApi, type OffRequestList } from '../api/offRequestApi'
import { createPublishedRosterApi, type PersonalCalendar, type WardCalendar } from '../api/publishedRosterApi'
import type { Invitation, StaffMember, WardMembership } from '../api/types'
import { createDraftApi, type RosterSummary } from '../draft/draftApi'
import { errorMessage } from '../messages'
import { deadlineText, koreanDay, localDate, nextShift, shiftTime } from '../roster/calendar'
import { moveMonth } from '../roster/PublishedRosterStore'
import { useSessionManager } from '../session/SessionContext'
import { ShiftChip } from '../ui/ShiftChip'
import { wardPath } from '../ui/WardNav'

/** Settled value of one home card; a failed card never hides the others. */
type Part<T> = { ok: true; value: T } | { ok: false; code: string }

interface MonthStatus { month: string; roster: Part<RosterSummary | null>; offRequests: Part<OffRequestList> }
interface AdminHome { months: MonthStatus[]; invitations: Part<Invitation[]>; staff: Part<StaffMember[]>; today: Part<WardCalendar> | null }
interface NurseHome { calendar: Part<PersonalCalendar> }
type HomeState =
  | { status: 'loading' }
  | { status: 'error'; code: string; httpStatus: number }
  | { status: 'ready'; ward: WardMembership; admin: AdminHome | null; nurse: NurseHome | null }

const WEEKDAYS = ['일', '월', '화', '수', '목', '금', '토']

async function settle<T>(promise: Promise<T>): Promise<Part<T>> {
  try { return { ok: true, value: await promise } } catch (error) { return { ok: false, code: asApiError(error).code } }
}

/** Monday-start week that contains [today], as YYYY-MM-DD dates. */
export function weekOf(today: string): string[] {
  const base = new Date(`${today}T00:00:00Z`)
  const shift = (base.getUTCDay() + 6) % 7
  return Array.from({ length: 7 }, (_, i) => new Date(base.getTime() + (i - shift) * 86_400_000).toISOString().slice(0, 10))
}

/**
 * Ward home (Figma J4 nurse / J5 admin): the first screen after choosing a ward.
 * Admin cards combine existing APIs (rosters, off requests, invitations, staff, published ward calendar);
 * nurse cards read only the nurse's own published assignments. Work hours are never shown to nurses.
 */
export function WardHomePage({ wardId }: { wardId: string }) {
  const manager = useSessionManager()
  const [state, setState] = useState<HomeState>({ status: 'loading' })
  const [attempt, setAttempt] = useState(0)
  const [now] = useState(() => new Date())

  useEffect(() => {
    let active = true
    const fetch = (path: string, init?: RequestInit) => manager.authorizedFetch(path, init)
    const today = localDate(now)
    const thisMonth = today.slice(0, 7)
    const load = async (): Promise<HomeState> => {
      const wards = await manager.api.getWards()
      const ward = wards.items.find(item => item.wardId === wardId)
      if (!ward) return { status: 'error', code: 'WARD_NOT_FOUND', httpStatus: 404 }
      const isAdmin = ward.roles.includes('WARD_ADMIN')
      const published = createPublishedRosterApi(fetch)
      const nursePart = settle(published.mine(wardId, thisMonth))
      let admin: AdminHome | null = null
      if (isAdmin) {
        const draft = createDraftApi(fetch, wardId)
        const off = createOffRequestApi(fetch, wardId)
        const monthStatus = async (month: string): Promise<MonthStatus> => {
          const [roster, offRequests] = await Promise.all([
            settle(draft.rosters(month).then(items => items[0] ?? null)),
            settle(off.list(month)),
          ])
          return { month, roster, offRequests }
        }
        const [months, invitations, staff, todayCalendar] = await Promise.all([
          Promise.all([thisMonth, moveMonth(thisMonth, 1)].map(monthStatus)),
          settle(manager.api.listInvitations(wardId).then(list => list.items)),
          settle(manager.api.listActiveStaff(wardId)),
          ward.canViewWardCalendar ? settle(published.ward(wardId, thisMonth)) : Promise.resolve(null),
        ])
        admin = { months, invitations, staff, today: todayCalendar }
      }
      const calendar = await nursePart
      // An admin without a nurse record has no personal schedule; show only the admin cards then.
      const nurse = !isAdmin || calendar.ok || calendar.code !== 'NURSE_IDENTITY_REQUIRED' ? { calendar } : null
      return { status: 'ready', ward, admin, nurse }
    }
    load().then(
      next => { if (active) setState(next) },
      (error: unknown) => {
        const apiError = asApiError(error)
        if (!active || apiError.code === ClientErrorCode.ABORTED || apiError.code === ClientErrorCode.SESSION_EXPIRED) return
        setState({ status: 'error', code: apiError.code, httpStatus: apiError.status })
      },
    )
    return () => { active = false }
  }, [manager, wardId, attempt, now])

  const reload = () => { setState({ status: 'loading' }); setAttempt(n => n + 1) }
  const ward = state.status === 'ready' ? state.ward : null
  const today = localDate(now)

  return (
    <>
      <main className="page ward-home">
        <header className="ward-home-header">
          <Link to="/wards" className="ward-switch" aria-label="병동 바꾸기">
            {ward?.hospitalName && <span className="ward-switch-hospital">{ward.hospitalName}</span>}
            <span className="ward-switch-name">{ward?.wardName ?? '병동'} <span aria-hidden="true">▾</span></span>
          </Link>
          {ward?.roles.includes('WARD_ADMIN') && <span className="badge">관리자</span>}
        </header>
        <h1 className="sr-only">병동 홈</h1>
        {state.status === 'loading' && <p role="status">병동 홈을 불러오고 있어요…</p>}
        {state.status === 'error' && (
          <section className="card">
            <p role="alert" className="error">{state.code === 'WARD_NOT_FOUND' ? '이 병동에 소속되어 있지 않아요. 병동 목록에서 다시 골라 주세요.' : errorMessage(state.code, state.httpStatus)}</p>
            <div className="actions">
              <button type="button" onClick={reload}>다시 시도</button>
              <Link className="button secondary" to="/wards">병동 목록</Link>
            </div>
          </section>
        )}
        {state.status === 'ready' && <HomeHero wardId={wardId} ward={state.ward} admin={state.admin !== null} today={today} />}
        {state.status === 'ready' && state.nurse && <div className="home-grid"><NurseCards wardId={wardId} calendar={state.nurse.calendar} today={today} now={now} /></div>}
        {state.status === 'ready' && state.admin && <div className="home-grid home-grid-admin"><AdminCards wardId={wardId} home={state.admin} today={today} /></div>}
      </main>
    </>
  )
}

/** Greeting strip with the role's two most common next steps (admin: build/publish; nurse: check/ask). */
function HomeHero({ wardId, ward, admin, today }: { wardId: string; ward: WardMembership; admin: boolean; today: string }) {
  const nextMonth = moveMonth(today.slice(0, 7), 1)
  return <section className="home-hero" aria-label="병동 요약">
    <p>{ward.hospitalName ? `${ward.hospitalName} · ` : ''}{koreanDay(today)}</p>
    <h1>{admin ? `${ward.wardName} 근무 현황` : `${ward.wardName}, 오늘도 안전한 근무 되세요`}</h1>
    <div className="home-hero-actions">
      {admin ? <>
        <Link className="button" to={`${wardPath(wardId, 'draft-roster')}?${new URLSearchParams({ month: nextMonth })}`}>{monthNumber(nextMonth)}월 근무표 만들기</Link>
        <Link className="button ghost" to={wardPath(wardId, 'off-requests')}>희망 오프 취합</Link>
        <Link className="button ghost" to={`${wardPath(wardId, 'roster-check')}?${new URLSearchParams({ month: today.slice(0, 7) })}`}>휴식일·근무시간 점검</Link>
        <Link className="button ghost" to={wardPath(wardId, 'staff')}>구성원 관리</Link>
      </> : <>
        <Link className="button" to={wardPath(wardId, 'published-roster')}>내 근무표 보기</Link>
        <Link className="button ghost" to={wardPath(wardId, 'off-requests')}>희망 오프 신청</Link>
      </>}
    </div>
  </section>
}

function monthNumber(month: string) { return Number(month.slice(5, 7)) }

/** The server deadline is the instant exception handling starts; show its last minute as the off-request screen does. */
function offDeadlineText(deadline: string): string {
  if (Date.now() >= Date.parse(deadline)) return '희망 오프 일반 신청 마감됨'
  return `희망 오프 마감 ${deadlineText(deadline)}`
}

function AdminCards({ wardId, home, today }: { wardId: string; home: AdminHome; today: string }) {
  return <>
    {home.months.map(status => <MonthCard key={status.month} wardId={wardId} status={status} staffCount={home.staff.ok ? home.staff.value.length : null} />)}
    <TodoCard wardId={wardId} invitations={home.invitations} staff={home.staff} />
    {home.today && <TodayCard calendar={home.today} today={today} />}
  </>
}

function MonthCard({ wardId, status, staffCount }: { wardId: string; status: MonthStatus; staffCount: number | null }) {
  const title = `${monthNumber(status.month)}월 근무표`
  const draftLink = `${wardPath(wardId, 'draft-roster')}?${new URLSearchParams({ month: status.month })}`
  if (!status.roster.ok) return <section className="card home-card" aria-label={title}><h2>{title}</h2><p className="error">{errorMessage(status.roster.code)}</p></section>
  const roster = status.roster.value
  if (roster?.status === 'PUBLISHED') {
    return <section className="card home-card" aria-label={title}>
      <div className="home-card-title"><h2>{title}</h2><span className="badge">공개됨</span></div>
      <p className="home-card-meta">간호사에게 공개된 근무표예요. 고친 내용은 다시 확정하기 전까지 간호사에게 보이지 않아요.</p>
      <div className="actions"><Link className="button" to={draftLink}>근무표 수정</Link><Link className="button secondary" to={`${wardPath(wardId, 'published-roster')}?${new URLSearchParams({ month: status.month })}`}>공개 근무표 보기</Link></div>
    </section>
  }
  if (roster) {
    const { unfilled, hardRuleViolations } = roster.staffing
    return <section className="card home-card" aria-label={title}>
      <div className="home-card-title"><h2>{title}</h2><span className="badge badge-warning">초안</span></div>
      <p className="home-card-meta">미충원 {unfilled}칸 · 필수 규칙 위반 {hardRuleViolations}</p>
      <Link className="button" to={draftLink}>근무표 편집·확정</Link>
    </section>
  }
  const off = status.offRequests.ok ? status.offRequests.value : null
  const submitted = off ? new Set(off.items.filter(item => item.status === 'SUBMITTED' || item.status === 'CONFIRMED').map(item => item.nurseId)).size : null
  return <section className="card home-card" aria-label={title}>
    <div className="home-card-title"><h2>{title}</h2><span className="badge badge-muted">시작 전</span></div>
    {off && <p className="home-card-meta">{offDeadlineText(off.deadline)}{submitted !== null && staffCount !== null ? ` · 제출 ${submitted}/${staffCount}명` : ''}</p>}
    <Link className="button secondary" to={draftLink}>근무표 만들기</Link>
  </section>
}

function TodoCard({ wardId, invitations, staff }: { wardId: string; invitations: Part<Invitation[]>; staff: Part<StaffMember[]> }) {
  const rows: { label: string; count: number | null; to: string }[] = [
    { label: '대기 중인 초대', count: invitations.ok ? invitations.value.filter(item => item.status === 'PENDING').length : null, to: wardPath(wardId, 'invitations') },
    { label: '팀 미지정 간호사', count: staff.ok ? staff.value.filter(item => !item.team).length : null, to: wardPath(wardId, 'staff') },
    { label: '경력 확인 필요', count: staff.ok ? staff.value.filter(item => item.profile.status === 'PENDING').length : null, to: wardPath(wardId, 'staff') },
  ]
  return <section className="card home-card" aria-label="할 일">
    <h2>할 일</h2>
    <ul className="todo-list">
      {rows.map(row => <li key={row.label}><Link to={row.to}>
        <span>{row.label}</span>
        <span className={`todo-count${row.count ? ' todo-count-active' : ''}`}>{row.count ?? '–'}</span>
        <span className="ward-chevron" aria-hidden="true" />
      </Link></li>)}
    </ul>
  </section>
}

function TodayCard({ calendar, today }: { calendar: Part<WardCalendar>; today: string }) {
  const title = `오늘 근무 · ${koreanDay(today)}`
  if (!calendar.ok) {
    const text = calendar.code === 'PUBLISHED_ROSTER_NOT_FOUND' ? '이번 달 근무표가 아직 공개되지 않았어요.' : errorMessage(calendar.code)
    return <section className="card home-card" aria-label="오늘 근무"><h2>{title}</h2><p className="home-card-meta">{text}</p></section>
  }
  const counts = new Map<string, number>()
  for (const slot of calendar.value.slots) if (slot.date === today && slot.status === 'FILLED') counts.set(slot.shiftCode, (counts.get(slot.shiftCode) ?? 0) + 1)
  return <section className="card home-card" aria-label="오늘 근무">
    <h2>{title}</h2>
    {counts.size === 0 ? <p className="home-card-meta">오늘 배정된 근무가 없어요.</p> : <p className="shift-counts">{[...counts].map(([code, count]) => <span key={code}><ShiftChip code={code} /> {count}명</span>)}</p>}
  </section>
}

function NurseCards({ wardId, calendar, today, now }: { wardId: string; calendar: Part<PersonalCalendar>; today: string; now: Date }) {
  if (!calendar.ok) {
    const notPublished = calendar.code === 'PUBLISHED_ROSTER_NOT_FOUND'
    return <section className="card home-card" aria-label="내 근무">
      <h2>내 근무</h2>
      <p className="home-card-meta">{notPublished ? '이번 달 근무표가 아직 공개되지 않았어요. 희망 오프는 지금 낼 수 있어요.' : errorMessage(calendar.code)}</p>
      {notPublished && <Link className="button secondary" to={wardPath(wardId, 'off-requests')}>희망 오프 내기</Link>}
    </section>
  }
  const { assignments, timeZone, month } = calendar.value
  const next = nextShift(assignments.map(item => ({ ...item, start: item.startsAt, end: item.endsAt })), now)
  const byDate = new Map<string, string[]>()
  for (const item of assignments) byDate.set(item.date, [...(byDate.get(item.date) ?? []), item.shiftType])
  const totals = new Map<string, number>()
  for (const item of assignments) totals.set(item.shiftType, (totals.get(item.shiftType) ?? 0) + 1)
  return <>
    <section className="home-next" aria-label="다음 근무">
      <p className="home-next-label">{next?.inProgress ? '지금 근무' : '다음 근무'}</p>
      {next
        ? <><p className="home-next-title">{koreanDay(next.item.date)} · {next.item.shiftType}</p><p className="home-next-time">{shiftTime(next.item.startsAt, next.item.endsAt, timeZone)}</p></>
        : <p className="home-next-title">이번 달 남은 근무가 없어요</p>}
    </section>
    <section className="card home-card" aria-label="이번 주">
      <h2>이번 주</h2>
      <ol className="week-strip">
        {weekOf(today).map(date => {
          const day = new Date(`${date}T00:00:00Z`).getUTCDay()
          return <li key={date} className={date === today ? 'week-today' : undefined} aria-current={date === today ? 'date' : undefined}>
            <span className={`week-day${day === 0 ? ' sunday' : day === 6 ? ' saturday' : ''}`}>{WEEKDAYS[day]}</span>
            <span className="week-date">{Number(date.slice(8))}</span>
            {date.startsWith(month) ? (byDate.get(date) ?? []).map((code, i) => <ShiftChip key={i} code={code} />) : <span className="week-empty" aria-label="다른 달">·</span>}
          </li>
        })}
      </ol>
    </section>
    <section className="card home-card" aria-label="월 합계">
      <h2>{monthNumber(month)}월 합계</h2>
      {totals.size === 0 ? <p className="home-card-meta">이번 달 배정된 근무가 없어요.</p> : <p className="shift-counts">{[...totals].map(([code, count]) => <span key={code}><ShiftChip code={code} /> {count}</span>)}</p>}
      <Link to={wardPath(wardId, 'published-roster')}>근무표 전체 보기</Link>
    </section>
  </>
}
