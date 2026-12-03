import { createContext, useContext, useEffect, useState, type ReactNode } from 'react'
import { Link, NavLink, useLocation } from 'react-router'
import type { WardMembership } from '../api/types'
import { useSessionManager, useSessionState } from '../session/SessionContext'
import { rememberWard } from './lastWard'
import { Brand } from './Brand'
import { DEMO_WRITE_BLOCKED_EVENT, demoRole } from '../demo/demoMode'

export type WardSection = 'home' | 'roster' | 'requests' | 'members' | 'settings' | 'more'

export function wardPath(wardId: string, section: string): string {
  return `/wards/${encodeURIComponent(wardId)}${section === 'home' ? '' : `/${section}`}`
}

const ICONS: Record<WardSection, string> = {
  home: 'M3 10.5 12 3l9 7.5V20a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z',
  roster: 'M4 6a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v13a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zM4 10h16M8 2v4M16 2v4',
  requests: 'M4 6a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v13a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zM8 2v4M16 2v4M9 14l2 2 4-4',
  members: 'M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM2 21v-1a6 6 0 0 1 12 0v1M16 3.5a4 4 0 0 1 0 7M22 21v-1a6 6 0 0 0-4-5.6',
  settings: 'M4 7h10M18 7h2M4 17h4M12 17h8M14 4v6M8 14v6',
  more: 'M4 6h16M4 12h16M4 18h16',
}

/** Which menu item a ward URL belongs to, so every screen highlights its place in the menu. */
export function sectionOf(pathname: string): WardSection {
  const rest = pathname.split('/').slice(3)[0] ?? ''
  if (rest === '') return 'home'
  if (rest === 'published-roster' || rest === 'draft-roster' || rest === 'roster-check') return 'roster'
  if (rest === 'off-requests') return 'requests'
  if (rest === 'staff' || rest === 'invitations') return 'members'
  if (rest.endsWith('-settings') || rest === 'settings') return 'settings'
  return 'more'
}

interface Item { section: WardSection; label: string; to: string; desktopOnly?: boolean }

/**
 * Menu items per role (Figma J4·J5 tab bar, M1 web sidebar). Admins open the roster they build;
 * nurses open the published roster. Settings sits in the sidebar on desktop and under 더보기 on a phone.
 * Hiding items is only navigation: the server still rejects admin APIs for nurses.
 */
export function wardMenu(wardId: string, admin: boolean): Item[] {
  return [
    { section: 'home', label: '홈', to: wardPath(wardId, 'home') },
    { section: 'roster', label: admin ? '월간 근무표 관리' : '내 근무표', to: wardPath(wardId, admin ? 'draft-roster' : 'published-roster') },
    { section: 'requests', label: '신청', to: wardPath(wardId, 'off-requests') },
    ...(admin ? [
      { section: 'members' as const, label: '구성원', to: wardPath(wardId, 'staff') },
      { section: 'settings' as const, label: '설정', to: wardPath(wardId, 'settings'), desktopOnly: true },
    ] : []),
    { section: 'more', label: '더보기', to: wardPath(wardId, 'more') },
  ]
}

const WardContext = createContext<WardMembership | null>(null)
/** The current ward as the shell loaded it; null until loaded or when the user is not a member. */
export function useShellWard(): WardMembership | null { return useContext(WardContext) }

function Icon({ section }: { section: WardSection }) {
  return <svg viewBox="0 0 24 24" width="24" height="24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round"><path d={ICONS[section]} /></svg>
}

const SECTION_TITLES: Record<WardSection, string> = { home: '홈', roster: '근무표', requests: '희망 오프·신청', members: '구성원', settings: '병동 설정', more: '더보기' }

function todayLabel(now: Date): string {
  return `${now.getMonth() + 1}월 ${now.getDate()}일 (${'일월화수목금토'[now.getDay()]})`
}

/**
 * One frame for every ward screen: a dark left sidebar and a top bar on wide screens, a top bar and a
 * bottom tab bar on phones. Same items in the same order, so the way around never depends on the page.
 */
export function WardShell({ wardId, children }: { wardId: string; children: ReactNode }) {
  const manager = useSessionManager()
  const { pathname } = useLocation()
  const session = useSessionState()
  const userId = session.status === 'signedIn' ? session.user.userId : null
  const displayName = session.status === 'signedIn' ? session.user.displayName : ''
  const [ward, setWard] = useState<WardMembership | null>(null)
  const [now] = useState(() => new Date())
  useEffect(() => {
    let active = true
    manager.api.getWards().then(list => {
      const found = list.items.find(item => item.wardId === wardId) ?? null
      if (!active) return
      setWard(found)
      if (found && userId) rememberWard(userId, found.wardId)
    }, () => undefined)
    return () => { active = false }
  }, [manager, wardId, userId])
  const [writeBlocked, setWriteBlocked] = useState(false)
  useEffect(() => {
    let timer: ReturnType<typeof setTimeout> | undefined
    const show = () => {
      setWriteBlocked(true)
      clearTimeout(timer)
      timer = setTimeout(() => setWriteBlocked(false), 4000)
    }
    window.addEventListener(DEMO_WRITE_BLOCKED_EVENT, show)
    return () => { window.removeEventListener(DEMO_WRITE_BLOCKED_EVENT, show); clearTimeout(timer) }
  }, [])
  const current = sectionOf(pathname)
  const admin = ward?.roles.includes('WARD_ADMIN') ?? false
  const items = wardMenu(wardId, admin)
  const link = (item: Item, className: string) => (
    <NavLink key={item.section} to={item.to} end className={`${className}${item.section === current ? ' active' : ''}${item.desktopOnly ? ' desktop-only' : ''}`} aria-current={item.section === current ? 'page' : undefined}>
      <Icon section={item.section} /><span>{item.label}</span>
    </NavLink>
  )
  const initial = displayName.replace(/^가상\s*/, '').slice(0, 1) || 'N'
  return (
    <WardContext.Provider value={ward}>
      <div className="ward-shell">
        <aside className="shell-sidebar">
          <div className="shell-brand"><Brand light /></div>
          <Link className="shell-ward" to="/wards" aria-label={`병동 바꾸기${ward ? ` (현재 ${ward.wardName})` : ''}`}>
            <span className="shell-ward-icon" aria-hidden="true">{(ward?.wardName ?? '병').slice(0, 1)}</span>
            <span className="shell-ward-copy">
              {ward?.hospitalName && <span>{ward.hospitalName}</span>}
              <strong>{ward?.wardName ?? '병동'}</strong>
            </span>
            <span className="shell-ward-caret" aria-hidden="true">⇅</span>
          </Link>
          <p className="shell-nav-label">메뉴</p>
          <nav className="ward-nav" aria-label="병동 메뉴">{items.map(item => link(item, 'ward-nav-link'))}</nav>
          <div className="shell-user">
            <span className="shell-avatar" aria-hidden="true">{initial}</span>
            <span className="shell-user-copy"><strong>{displayName}</strong><span>{admin ? '병동 관리자' : '간호사'}</span></span>
            <button type="button" className="shell-logout" onClick={() => void manager.logout()} aria-label="계정 로그아웃" title="로그아웃">
              <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round"><path d="M15 4h3a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-3M10 17l5-5-5-5M15 12H3" /></svg>
            </button>
          </div>
        </aside>
        <header className="shell-topbar">
          <div className="shell-topbar-title">
            <span className="shell-crumb">{ward?.wardName ?? '병동'}</span>
            <strong>{SECTION_TITLES[current]}</strong>
          </div>
          <div className="shell-topbar-tools">
            {demoRole() && <span className="shell-demo" title="서버 없이 가상 병동 자료로 보여 주는 화면이에요. 바꾼 내용은 이 브라우저에만 잠시 반영되고, 새로고침하면 처음 상태로 돌아가요.">데모 모드 · 서버에 저장 안 됨</span>}
            <span className="shell-today">{todayLabel(now)}</span>
            <span className={`shell-role${admin ? ' shell-role-admin' : ''}`}>{admin ? '관리자' : '간호사'}</span>
            <span className="shell-avatar shell-avatar-sm" aria-hidden="true">{initial}</span>
          </div>
        </header>
        <div className="shell-content">{children}</div>
        {writeBlocked && <p role="status" className="shell-demo-toast">데모 모드라 저장되지 않았어요. 실제 병동 계정으로 로그인하면 저장할 수 있어요.</p>}
      </div>
    </WardContext.Provider>
  )
}
