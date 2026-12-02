import { useEffect, useState, type ReactNode } from 'react'
import { Link, useLocation, useNavigate } from 'react-router'
import { asApiError, ClientErrorCode } from '../api/http'
import type { WardMembership } from '../api/types'
import { usePendingInvite } from '../invite/InviteContext'
import { PasteInviteForm, PendingInviteBanner, RestoreNotice } from '../invite/InviteWidgets'
import { errorMessage, roleLabel } from '../messages'
import { useSessionManager } from '../session/SessionContext'
import type { SessionUser } from '../session/SessionManager'
import { Brand } from '../ui/Brand'
import { lastWardId } from '../ui/lastWard'

/**
 * Route state set by the entry points right after sign-in (`/`, `/login`, the Kakao callback).
 * With nothing else to finish here, the ward list opens a ward's home directly: the only ward,
 * or the ward opened last when there are several (Figma L1-5).
 */
export const AUTO_OPEN_WARD = { autoOpenWard: true } as const

type LoadState =
  | { status: 'loading' }
  | { status: 'error'; code: string; httpStatus: number }
  | { status: 'ready'; wards: WardMembership[] }

const wardHome = (wardId: string) => `/wards/${encodeURIComponent(wardId)}`

/**
 * Ward start (Figma L1-2, no ward yet) and ward choice (L1-5, two or more wards).
 * Rendered with key=userId:epoch, so a new session always starts from an empty screen state.
 */
export function WardsPage({ user }: { user: SessionUser }) {
  const manager = useSessionManager()
  const location = useLocation()
  const navigate = useNavigate()
  // Set by the invitation screen after a successful join; non-sensitive (ward id and name only).
  const [joined] = useState(() => location.state as { joinedWardId?: string; joinedWardName?: string } | null)
  const [autoOpen] = useState(() => (location.state as { autoOpenWard?: boolean } | null)?.autoOpenWard === true)
  const pendingInvite = usePendingInvite()
  useEffect(() => {
    if (location.state?.joinedWardName || location.state?.autoOpenWard) navigate(location.pathname, { replace: true, state: null })
  }, [location.state, location.pathname, navigate])
  const [load, setLoad] = useState<LoadState>({ status: 'loading' })
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    let active = true
    manager.api.getWards().then(
      (wards) => {
        if (active) setLoad({ status: 'ready', wards: wards.items })
      },
      (error: unknown) => {
        const apiError = asApiError(error)
        // Session ended or replaced: the router leaves this page, nothing to show here.
        if (!active || apiError.code === ClientErrorCode.ABORTED || apiError.code === ClientErrorCode.SESSION_EXPIRED) return
        setLoad({ status: 'error', code: apiError.code, httpStatus: apiError.status })
      },
    )
    return () => {
      active = false
    }
  }, [manager, attempt])

  const reload = () => {
    setLoad({ status: 'loading' })
    setAttempt((value) => value + 1)
  }

  const wards = load.status === 'ready' ? load.wards : null
  const target = wards && (wards.length === 1 ? wards[0] : wards.find(ward => ward.wardId === lastWardId(user.userId)))
  useEffect(() => {
    if (autoOpen && target && !pendingInvite) navigate(wardHome(target.wardId), { replace: true })
  }, [autoOpen, target, pendingInvite, navigate])

  const logout = <>{<p className="notice">{user.displayName}님으로 로그인했어요.</p>}<button type="button" className="link start-footer-link" onClick={() => void manager.logout()}>다른 카카오 계정으로 로그인</button></>

  return (
    <main className="page wards-page">
      <RestoreNotice />
      {joined?.joinedWardName && (
        <p role="status" className="notice">
          {joined.joinedWardName} 병동에 가입했어요.
        </p>
      )}
      <PendingInviteBanner />
      {load.status === 'loading' && <p role="status">병동 목록을 불러오고 있어요…</p>}
      {load.status === 'error' && (
        <section className="card">
          <p role="alert" className="error">
            {errorMessage(load.code, load.httpStatus)}
          </p>
          <div className="actions">
            <button type="button" onClick={reload}>
              다시 시도
            </button>
          </div>
          {logout}
        </section>
      )}
      {wards && wards.length === 0 && (
        <>
          <div className="start-brand"><Brand /></div>
          <header className="start-header">
            <h1>아직 소속된 병동이 없어요</h1>
            <p>초대를 받은 간호사라면 링크로, 병동을 처음 여는 관리자라면 병동 만들기로 시작해요.</p>
          </header>
          <section className="card start-option start-option-primary" aria-label="초대 링크로 들어가기">
            <h2>초대 링크로 들어가기</h2>
            <p className="notice">간호사·관리자에게 받은 카카오톡 링크</p>
            <PasteInviteForm />
          </section>
          <Link className="card start-option start-option-link" to="/wards/new">
            <span><strong>새 병동 만들기</strong><span className="notice">수간호사·병동 관리자용. 병원을 찾고 병동 이름을 정해요.</span></span>
            <span className="ward-chevron" aria-hidden="true" />
          </Link>
          <footer className="start-footer">{logout}</footer>
        </>
      )}
      {wards && wards.length > 0 && <WardChooser user={user} wards={wards} joinedWardId={joined?.joinedWardId} footer={<>
        <details className="start-paste">
          <summary>다른 병동 초대 링크 붙여넣기</summary>
          <PasteInviteForm />
        </details>
        <Link to="/wards/new">새 병동 만들기</Link>
        {logout}
      </>} />}
    </main>
  )
}

/**
 * Ward choice (who: a nurse or admin who belongs to several wards; why: open the one to work on now).
 * Shows only what the ward list API gives: hospital, ward name, the user's roles and the ward opened last.
 */
function WardChooser({ user, wards, joinedWardId, footer }: { user: SessionUser; wards: WardMembership[]; joinedWardId?: string; footer: ReactNode }) {
  const hospitals = [...new Set(wards.map(ward => ward.hospitalName).filter((name): name is string => !!name))]
  const [hospital, setHospital] = useState(hospitals.length === 1 ? hospitals[0] : '')
  const [query, setQuery] = useState('')
  const recent = lastWardId(user.userId)
  const visible = wards
    .filter(ward => !hospital || ward.hospitalName === hospital)
    .filter(ward => `${ward.wardName} ${ward.hospitalName ?? ''}`.toLowerCase().includes(query.trim().toLowerCase()))
    .sort((a, b) => Number(b.wardId === recent) - Number(a.wardId === recent))
  return <div className="chooser">
    <div className="chooser-corner"><Brand /></div>
    <section className="chooser-main" aria-labelledby="chooser-title">
      <h1 id="chooser-title">{user.displayName} 님, 작업할 병동을 선택하세요</h1>
      <p className="chooser-lead">소속된 병동 {wards.length}곳 · 마지막으로 연 병동을 맨 위에 보여 드려요. 다른 병원의 병동은 그 병동의 초대 링크로 가입하면 여기에 나타나요.</p>
      <div className="chooser-filters">
        {hospitals.length > 0 && <label className="chooser-field"><span className="sr-only">병원</span>
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 21V5a1 1 0 0 1 1-1h9a1 1 0 0 1 1 1v16M15 9h4a1 1 0 0 1 1 1v11M3 21h18M8 8h3M8 12h3M8 16h3" /></svg>
          <select aria-label="병원" value={hospital} onChange={e => setHospital(e.target.value)}>{hospitals.length > 1 && <option value="">모든 병원</option>}{hospitals.map(name => <option key={name}>{name}</option>)}</select></label>}
        <label className="chooser-field"><span className="sr-only">병동·병원 검색</span>
          <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5" /></svg>
          <input type="search" placeholder="병동·병원 이름 검색" value={query} onChange={e => setQuery(e.target.value)} /></label>
      </div>
      {visible.length === 0 && <p className="empty-state">찾는 병동이 없어요. 병원이나 검색어를 바꿔 보세요.</p>}
      <ul className="chooser-list" aria-label="소속 병동">
        {visible.map(ward => {
          const admin = ward.roles.includes('WARD_ADMIN')
          const isRecent = ward.wardId === recent
          return <li key={ward.wardId}>
            <Link className="chooser-card" to={wardHome(ward.wardId)}>
              <span className="chooser-card-copy">
                <span className="chooser-card-title"><strong className="ward-name">{ward.wardName}</strong>
                  {isRecent && <span className="chooser-recent">최근 사용</span>}
                  {joinedWardId === ward.wardId && <span className="chooser-recent">방금 가입</span>}</span>
                <span className="chooser-card-meta">
                  {ward.roles.map(role => <span key={role} className={`chooser-role chooser-role-${role === 'WARD_ADMIN' ? 'admin' : 'member'}`}>
                    {role === 'WARD_ADMIN' ? '관리자 · 편집 가능' : `${roleLabel(role)} · 내 근무 보기`}</span>)}
                  {ward.hospitalName && <span>{ward.hospitalName}</span>}
                  {!admin && !ward.canViewWardCalendar && <span>병동 전체 근무표는 관리자가 공개하면 보여요</span>}
                </span>
              </span>
              <span className="chooser-chevron" aria-hidden="true">›</span>
            </Link>
          </li>
        })}
      </ul>
      <footer className="start-footer chooser-footer">{footer}</footer>
    </section>
  </div>
}
