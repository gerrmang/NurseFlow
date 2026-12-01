import { Link, useLocation } from 'react-router'

/** Where a readiness link came from: the settings page shows a way back to the same month's roster. */
export interface FromDraft { from: 'draft-roster'; month: string }
export const fromDraft = (month: string): FromDraft => ({ from: 'draft-roster', month })

/** "Back to making the roster", shown only when the admin arrived here from the roster flow. */
export function ReturnToDraft({ wardId }: { wardId: string }) {
  const state = useLocation().state as Partial<FromDraft> | null
  if (state?.from !== 'draft-roster' || typeof state.month !== 'string') return null
  return <p className="return-to-draft"><Link to={`/wards/${encodeURIComponent(wardId)}/draft-roster?${new URLSearchParams({ month: state.month })}`}>‹ 근무표 만들기로 돌아가기</Link></p>
}
