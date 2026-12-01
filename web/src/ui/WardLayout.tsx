import { createContext, useContext, useEffect, useState, type ReactNode } from 'react'
import { Link, NavLink, useLocation } from 'react-router'
import type { WardMembership } from '../api/types'
import { asApiError } from '../api/http'
import { errorMessage } from '../messages'
import { useSessionManager, useSessionState } from '../session/SessionContext'
import { Brand } from './Brand'
import home from '../assets/navigation/home.svg'
import calendar from '../assets/navigation/calendar.svg'
import schedule from '../assets/navigation/schedule.svg'
import users from '../assets/navigation/users.svg'
import menu from '../assets/navigation/menu.svg'
import './ward-layout.css'
import { rememberWard } from '../ward/recentWard'

type WardContextState = { ward?: WardMembership; loading: boolean; error?: string }
const WardContext = createContext<WardContextState>({ loading: true })
export const useWard = () => useContext(WardContext)

export function WardLayout({ children }: { children: ReactNode }) {
  const session = useSessionState()
  const location = useLocation()
  const match = /^\/wards\/([^/]+)\//.exec(location.pathname)
  const wardId = match ? decodeURIComponent(match[1]!) : null
  if (session.status !== 'signedIn' || !wardId) return children
  return <SelectedWard key={`${session.user.userId}:${session.epoch}:${wardId}`} wardId={wardId}>{children}</SelectedWard>
}

function SelectedWard({ wardId, children }: { wardId: string; children: ReactNode }) {
  const manager = useSessionManager()
  const session = useSessionState()
  const userId = session.status === 'signedIn' ? session.user.userId : ''
  const [state, setState] = useState<WardContextState>({ loading: true })
  useEffect(() => {
    let active = true
    manager.api.getWards().then(result => {
      if (!active) return
      const ward = result.items.find(item => item.wardId === wardId)
      if (ward && userId) rememberWard(userId, wardId)
      setState(ward ? { ward, loading: false } : { loading: false, error: '이 병동의 소속을 확인할 수 없어요. 병동을 다시 선택해 주세요.' })
    }, error => {
      const problem = asApiError(error)
      if (active) setState({ loading: false, error: errorMessage(problem.code, problem.status) })
    })
    return () => { active = false }
  }, [manager, wardId, userId])
  const admin = state.ward?.roles.includes('WARD_ADMIN') === true
  const base = `/wards/${encodeURIComponent(wardId)}`
  const entries = [
    { path: 'home', label: '홈', icon: home },
    { path: admin ? 'draft-roster' : 'published-roster', label: '근무표', icon: calendar },
    { path: 'off-requests', label: '신청', icon: schedule },
    ...(admin ? [{ path: 'staff', label: '구성원', icon: users }] : []),
    { path: 'more', label: '더보기', icon: menu },
  ]
  return <WardContext.Provider value={state}>
    <div className="ward-frame">
      <aside className="ward-navigation">
        <div className="ward-navigation-brand"><Brand /><Link className="ward-switch" to="/wards"><small>{state.ward?.hospitalName}</small><strong>{state.ward?.wardName ?? '병동 선택'} ▾</strong></Link></div>
        {state.ward && <nav aria-label="병동 탐색">{entries.map(item => <NavLink key={item.path} to={`${base}/${item.path}`} className={({ isActive }) => `ward-nav-item${isActive ? ' selected' : ''}`}><img src={item.icon} width="24" height="24" alt="" /><span>{item.label}</span></NavLink>)}</nav>}
      </aside>
      <div className="ward-content">{children}</div>
    </div>
  </WardContext.Provider>
}

export function WardPageStatus() {
  const state = useWard()
  if (state.loading) return <p role="status">병동 정보를 확인하고 있어요…</p>
  if (state.error) return <section className="card"><p role="alert">{state.error}</p><Link to="/wards">병동 다시 선택</Link></section>
  return null
}
