import { useEffect, useState } from 'react'
import { Link } from 'react-router'
import type { OffRequest } from '../api/offRequestApi'
import { koreanDay } from '../roster/calendar'

type OffList = { list: (month: string) => Promise<{ items: OffRequest[] }> }

/** What the nurse sees for each of their own requests; a withdrawn request is gone from their point of view. */
export const myOffStatus: Partial<Record<OffRequest['status'], string>> = { SUBMITTED: '검토 중', CONFIRMED: '확정됨', REJECTED: '반려됨' }

/** Own requests for [month] that still mean something to the nurse, by date. */
export function myOffRequests(items: readonly OffRequest[]): OffRequest[] {
  return items.filter(item => myOffStatus[item.status] !== undefined).sort((a, b) => a.date.localeCompare(b.date) || a.requestId.localeCompare(b.requestId))
}

/** A nurse's own preferred days off for the month on screen and whether each was confirmed, still in review, or rejected. */
export function MyOffRequestsCard({ api, wardId, month, reloadKey = 0 }: { api: OffList; wardId: string; month: string; reloadKey?: number }) {
  const [loaded, setLoaded] = useState<{ month: string; items: OffRequest[] } | null>(null)
  const [failed, setFailed] = useState<string | null>(null)
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    let live = true
    api.list(month)
      .then(value => { if (live) { setLoaded({ month, items: value.items }); setFailed(null) } })
      .catch(() => { if (live) setFailed(month) })
    return () => { live = false }
  // [reloadKey] changes when the page refreshes, so a decision made since the last read shows up.
  }, [api, month, attempt, reloadKey])
  // A list loaded for another month never shows here.
  const items = loaded?.month === month ? myOffRequests(loaded.items) : null
  // The server answers an admin with the whole ward: more than one nurse means the role changed after the page
  // loaded, so nothing is shown as the nurse's own.
  if (loaded?.month === month && new Set(loaded.items.map(item => item.nurseId)).size > 1) return null
  const m = Number(month.slice(5))
  return <section className="card roster-my-off" aria-label="내 희망 오프">
    <h2>{m}월 내 희망 오프</h2>
    {/* A failed reload is shown even with an earlier list on screen, which may no longer be current. */}
    {failed === month && <>
      <p role="alert" className="error">{items === null ? '희망 오프 상태를 불러오지 못했어요.' : '최신 희망 오프 상태를 불러오지 못했어요. 아래는 이전에 불러온 상태라 지금과 다를 수 있어요.'}</p>
      <button type="button" className="secondary" onClick={() => setAttempt(a => a + 1)}>다시 불러오기</button>
    </>}
    {failed === month && items === null ? null : items === null ? <p role="status">불러오고 있어요…</p>
      : items.length === 0 ? <p>{m}월에 낸 희망 오프가 없어요.</p>
      : <ul className="roster-my-off-list">{items.map(item => <li key={item.requestId}>
        <span>{koreanDay(item.date)}</span>
        <span className={`off-state off-state-${item.status.toLowerCase()}`}>{myOffStatus[item.status]}</span>
      </li>)}</ul>}
    {items !== null && items.some(item => item.status === 'SUBMITTED') && <p className="notice">검토 중인 날은 관리자가 확정해야 근무에서 빠져요.</p>}
    <Link to={`/wards/${encodeURIComponent(wardId)}/off-requests?month=${month}`}>희망 오프 화면에서 보기</Link>
  </section>
}
