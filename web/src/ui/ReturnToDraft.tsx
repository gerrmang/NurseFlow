import { createContext, useContext } from 'react'
import { Link, useLocation } from 'react-router'

/** Where a readiness link came from: the settings page shows a way back to the same month's roster. */
export interface FromDraft { from: 'draft-roster'; month: string }
export const fromDraft = (month: string): FromDraft => ({ from: 'draft-roster', month })

/** The draft's month when the admin came from the roster flow, so a monthly settings page opens on the same month. */
export const DraftMonthContext = createContext<string | null>(null)
export function useDraftMonth(): string | null {
  const month = useContext(DraftMonthContext)
  const state = useLocation().state as Partial<FromDraft> | null
  return month ?? (state?.from === 'draft-roster' && typeof state.month === 'string' && /^(?!0000)\d{4}-(0[1-9]|1[0-2])$/.test(state.month) ? state.month : null)
}

/** "Back to making the roster", shown only when the admin arrived here from the roster flow. */
export function ReturnToDraft({ wardId }: { wardId: string }) {
  const state = useLocation().state as Partial<FromDraft> | null
  if (state?.from !== 'draft-roster' || typeof state.month !== 'string') return null
  return <p className="return-to-draft"><Link to={`/wards/${encodeURIComponent(wardId)}/draft-roster?${new URLSearchParams({ month: state.month })}`}>‹ 근무표 만들기로 돌아가기</Link></p>
}
