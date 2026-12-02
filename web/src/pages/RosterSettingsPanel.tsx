import { RosterAdvancedSettings } from './RosterAdvancedSettings'
import { createContext, useContext, useEffect, useRef, type ReactNode } from 'react'
import { StaffAdminPage } from './StaffAdminPage'
import { ScheduleSettingsPage } from './ScheduleSettingsPage'
import { HolidaySettingsPage } from './HolidaySettingsPage'
import { NightSettingsPage } from './NightSettingsPage'
import { OffRequestsPage } from './OffRequestsPage'
import { InvitationAdminPage } from './InvitationAdminPage'
import { DraftMonthContext } from '../ui/ReturnToDraft'

export const SETTINGS_PANELS = ['staff', 'invitations', 'schedule-settings', 'absences', 'team-demand', 'demand', 'holiday-settings', 'night-settings', 'off-requests', 'rules'] as const
export type SettingsPanel = (typeof SETTINGS_PANELS)[number]

/** What each panel is for, shown as the panel title (who: the ward admin preparing one month). */
export const PANEL_TITLES: Record<SettingsPanel, string> = {
  staff: '구성원·팀', invitations: '초대', 'schedule-settings': '근무 유형·근무 형태', absences: '승인 휴가·반차',
  'team-demand': '팀별 필요 인원', demand: '날짜별 필요 인원', 'holiday-settings': '휴일·목표시간',
  'night-settings': 'Night 전담', 'off-requests': '희망 오프', rules: '근무 규칙·지원근무',
}

/**
 * Inside the settings panel, links between settings screens (구성원 → 초대·권한, etc.) switch the panel instead of
 * leaving the monthly roster page. Outside the panel this is null and those screens link as pages.
 */
export const PanelNavigation = createContext<((panel: SettingsPanel, view?: string | null) => void) | null>(null)
export const usePanelNavigation = () => useContext(PanelNavigation)

/**
 * The month's settings as a modal over the monthly roster. Closing never asks: unsaved input in an open form is
 * dropped, the same as leaving a page. Saving still happens per form, each with its own result message.
 */
export function RosterSettingsPanel({ panel, wardId, month, onClose, onNavigate, children }: {
  panel: string; wardId: string; month: string; onClose: () => void; onNavigate?: (panel: SettingsPanel, view?: string | null) => void; children?: ReactNode
}) {
  const ref = useRef<HTMLDialogElement>(null)
  useEffect(() => { ref.current?.showModal?.() }, [])
  const pages: Record<string, ReactNode> = {
    rules: <RosterAdvancedSettings wardId={wardId} month={month} />, staff: <StaffAdminPage wardId={wardId} />,
    invitations: <InvitationAdminPage wardId={wardId} />,
    'schedule-settings': <ScheduleSettingsPage wardId={wardId} />, absences: <ScheduleSettingsPage wardId={wardId} initialTab="absences" />,
    'team-demand': <ScheduleSettingsPage wardId={wardId} initialTab="demand" />,
    'holiday-settings': <HolidaySettingsPage wardId={wardId} />, 'night-settings': <NightSettingsPage wardId={wardId} />, 'off-requests': <OffRequestsPage wardId={wardId} />,
  }
  const title = PANEL_TITLES[panel as SettingsPanel] ?? '근무표 설정'
  return <dialog className="roster-settings-panel" ref={ref} aria-label={`${title} 설정`} onCancel={e => { e.preventDefault(); onClose() }} onClick={e => { if (e.target === e.currentTarget) onClose() }}>
    <header className="panel-toolbar">
      <div className="panel-toolbar-title"><span className="panel-eyebrow">{`${month.slice(0, 4)}년 ${Number(month.slice(5, 7))}월 근무표 설정`}</span><strong>{title}</strong></div>
      <button type="button" className="panel-close" onClick={onClose} aria-label="설정 닫기">닫기</button>
    </header>
    <div className="panel-body">
      <PanelNavigation.Provider value={onNavigate ?? null}>
        <DraftMonthContext.Provider value={month}>{children ?? pages[panel]}</DraftMonthContext.Provider>
      </PanelNavigation.Provider>
    </div>
  </dialog>
}
