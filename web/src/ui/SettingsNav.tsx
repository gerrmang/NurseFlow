import { NavLink } from 'react-router'
import { wardPath } from './WardNav'

/** Tabs between the ward settings screens (설정 menu), so none is reachable only through another page. */
export function SettingsNav({ wardId }: { wardId: string }) {
  const tabs: [string, string][] = [['schedule-settings', '근무 설정'], ['holiday-settings', '휴일·목표시간'], ['night-settings', 'Night 설정']]
  return <nav className="settings-nav" aria-label="설정 메뉴">
    <NavLink to={wardPath(wardId, 'settings')} end className="settings-home-link">‹ 병동 설정</NavLink>
    {tabs.map(([section, label]) => <NavLink key={section} to={wardPath(wardId, section)} end className={({ isActive }) => isActive ? 'active' : undefined}>{label}</NavLink>)}
  </nav>
}
