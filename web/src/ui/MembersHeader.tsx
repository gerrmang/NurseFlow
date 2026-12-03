import type { ReactNode } from 'react'
import { Link } from 'react-router'
import { wardPath } from './WardNav'
import { usePanelNavigation } from '../pages/RosterSettingsPanel'

export type MembersTab = 'staff' | 'invitations' | 'roles'

/**
 * One header for the 구성원 screens (Figma J8, L1-8): the title, a line about the ward, and tabs between
 * nurses and teams, invitations, and access rights.
 */
export function MembersHeader({ wardId, current, subtitle, actions }: { wardId: string; current: MembersTab; subtitle?: string | null; actions?: ReactNode }) {
  const tabs: [MembersTab, string, string][] = [['staff', '팀·간호사', wardPath(wardId, 'staff')], ['invitations', '초대', wardPath(wardId, 'invitations')], ['roles', '권한', `${wardPath(wardId, 'staff')}?view=roles`]]
  // Inside the month's settings panel the tabs switch the panel, so the admin stays on the monthly roster.
  const panelNav = usePanelNavigation()
  return <>
    <header className="members-header">
      <div><h1>구성원</h1>{subtitle && <p className="notice">{subtitle}</p>}</div>
      {actions && <div className="members-actions">{actions}</div>}
    </header>
    <nav className="segmented members-tabs" aria-label="구성원 화면">
      {tabs.map(([tab, label, to]) => panelNav
        ? <button key={tab} type="button" aria-current={tab === current ? 'page' : undefined} onClick={() => panelNav(tab === 'invitations' ? 'invitations' : 'staff', tab === 'roles' ? 'roles' : null)}>{label}</button>
        : <Link key={tab} to={to} aria-current={tab === current ? 'page' : undefined}>{label}</Link>)}
    </nav>
  </>
}
