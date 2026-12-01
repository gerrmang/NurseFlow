import { useEffect, useState, type ReactNode } from 'react'
import { NavLink } from 'react-router'
import { useSessionManager } from '../session/SessionContext'

export type WardSection = 'home' | 'published-roster' | 'off-requests' | 'staff' | 'more'

export function wardPath(wardId: string, section: string): string {
  return `/wards/${encodeURIComponent(wardId)}${section === 'home' ? '' : `/${section}`}`
}

const ICONS: Record<WardSection, string> = {
  home: 'M3 10.5 12 3l9 7.5V20a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z',
  'published-roster': 'M4 6a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v13a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zM4 10h16M8 2v4M16 2v4',
  'off-requests': 'M4 6a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v13a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zM8 2v4M16 2v4M9 14l2 2 4-4',
  staff: 'M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM2 21v-1a6 6 0 0 1 12 0v1M16 3.5a4 4 0 0 1 0 7M22 21v-1a6 6 0 0 0-4-5.6',
  more: 'M4 6h16M4 12h16M4 18h16',
}

/**
 * Ward bottom navigation (Figma J4·J5): 홈 · 근무표 · 신청 · 구성원(관리자만) · 더보기.
 * Nurses never see the staff tab; the server still rejects staff APIs for them.
 */
export function WardNav({ wardId, current }: { wardId: string; current: WardSection }) {
  const manager = useSessionManager()
  const [admin, setAdmin] = useState(false)
  useEffect(() => {
    let active = true
    manager.api.getWards().then(
      list => { if (active) setAdmin(list.items.some(item => item.wardId === wardId && item.roles.includes('WARD_ADMIN'))) },
      () => undefined,
    )
    return () => { active = false }
  }, [manager, wardId])
  const items: { section: WardSection; label: string }[] = [
    { section: 'home', label: '홈' },
    { section: 'published-roster', label: '근무표' },
    { section: 'off-requests', label: '신청' },
    ...(admin ? [{ section: 'staff' as const, label: '구성원' }] : []),
    { section: 'more', label: '더보기' },
  ]
  return (
    <nav className="ward-nav" aria-label="병동 메뉴">
      {items.map(item => (
        <NavLink key={item.section} to={wardPath(wardId, item.section)} end aria-current={item.section === current ? 'page' : undefined} className={item.section === current ? 'active' : undefined}>
          <svg viewBox="0 0 24 24" width="24" height="24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round"><path d={ICONS[item.section]} /></svg>
          <span>{item.label}</span>
        </NavLink>
      ))}
    </nav>
  )
}

/** A ward screen with the bottom navigation under it. */
export function WardShell({ wardId, current, children }: { wardId: string; current: WardSection; children: ReactNode }) {
  return <div className="ward-shell">{children}<WardNav wardId={wardId} current={current} /></div>
}
