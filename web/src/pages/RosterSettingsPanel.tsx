import { RosterAdvancedSettings } from './RosterAdvancedSettings'
import { useEffect, useRef, useState, type ReactNode } from 'react'
import { StaffAdminPage } from './StaffAdminPage'
import { ScheduleSettingsPage } from './ScheduleSettingsPage'
import { HolidaySettingsPage } from './HolidaySettingsPage'
import { NightSettingsPage } from './NightSettingsPage'
import { OffRequestsPage } from './OffRequestsPage'
import { DraftMonthContext } from '../ui/ReturnToDraft'

export const SETTINGS_PANELS=['staff','schedule-settings','holiday-settings','night-settings','off-requests','rules'] as const
export function RosterSettingsPanel({ panel, wardId, month, onClose }: { panel: string; wardId: string; month: string; onClose: () => void }) {
 const ref=useRef<HTMLDialogElement>(null), [closing,setClosing]=useState(false)
 useEffect(()=>{ref.current?.showModal?.()},[])
 const pages:Record<string,ReactNode>={rules:<RosterAdvancedSettings wardId={wardId} month={month}/>, staff:<StaffAdminPage wardId={wardId}/>, 'schedule-settings':<ScheduleSettingsPage wardId={wardId}/>, 'holiday-settings':<HolidaySettingsPage wardId={wardId}/>, 'night-settings':<NightSettingsPage wardId={wardId}/>, 'off-requests':<OffRequestsPage wardId={wardId}/>}
 return <dialog className="roster-settings-panel" ref={ref} aria-label="근무표 세부 설정" onCancel={e=>{e.preventDefault();setClosing(true)}}>
  <header className="panel-toolbar"><strong>{month} 근무표 설정</strong><button className="secondary" onClick={()=>setClosing(true)}>닫기</button></header>
  {closing&&<section className="card" aria-label="설정 닫기 확인"><p>설정을 닫을까요? 저장하지 않은 입력은 사라져요.</p><button onClick={onClose}>설정 닫기</button><button className="secondary" onClick={()=>setClosing(false)}>계속 편집</button></section>}
  <DraftMonthContext.Provider value={month}>{pages[panel]}</DraftMonthContext.Provider>
 </dialog>
}
