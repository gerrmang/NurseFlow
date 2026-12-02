import { useCallback, useEffect, useState } from 'react'
import { Link } from 'react-router'
import type { Decision, OffRequest, OffRequestApi } from '../api/offRequestApi'
import { dayLabel } from '../draft/flow'
import { pendingOffRequests, unmetOffRequests } from '../draft/offRequests'
import type { Slot } from '../draft/draftApi'
import { ShiftChip } from '../ui/ShiftChip'
import { fromDraft } from '../ui/ReturnToDraft'

export interface DraftOffRequests {
  requests: OffRequest[] | null
  names: Record<string, string>
  failed: boolean
  busy: string | null
  error: string | null
  retry: () => void
  decide: (requestId: string, action: Extract<Decision, 'confirm' | 'reject'>) => Promise<boolean>
}

/** The month's preferred days off and nurse names, loaded again with the page refresh or after a decision. */
export function useDraftOffRequests(api: OffRequestApi, month: string, reloadTick: number): DraftOffRequests {
  const [requests, setRequests] = useState<{ month: string; items: OffRequest[] } | null>(null)
  const [names, setNames] = useState<Record<string, string>>({})
  const [failed, setFailed] = useState(false)
  const [attempt, setAttempt] = useState(0)
  const [busy, setBusy] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  useEffect(() => {
    let live = true
    Promise.all([api.list(month), api.eligibility()])
      .then(([list, eligibility]) => {
        if (!live) return
        setRequests({ month, items: list.items })
        setNames(Object.fromEntries(eligibility.items.map(n => [n.nurseId, n.displayName])))
        setFailed(false)
      })
      .catch(() => { if (live) setFailed(true) })
    return () => { live = false }
  }, [api, month, reloadTick, attempt])
  const decide = useCallback(async (requestId: string, action: 'confirm' | 'reject') => {
    setBusy(requestId); setError(null)
    try {
      const value = await api.decide(requestId, action)
      setRequests(prev => prev && { ...prev, items: prev.items.map(r => r.requestId === requestId ? value : r) })
      return true
    } catch {
      setError('처리하지 못했어요. 다른 곳에서 먼저 바뀌었을 수 있어요. 새로고침해 주세요.')
      return false
    } finally { setBusy(null) }
  }, [api])
  // A list loaded for another month never shows here.
  return { requests: requests?.month === month ? requests.items : null, names, failed, busy, error, retry: () => setAttempt(a => a + 1), decide }
}

const nameOf = (names: Record<string, string>, nurseId: string) => names[nurseId] ?? '편성 대상이 아닌 간호사'

/** Readiness step: undecided preferred days off, confirmed or rejected right here before placing. */
export function PendingOffRequestsCard({ off, wardId, month, disabled }: {
  off: DraftOffRequests; wardId: string; month: string; disabled: boolean
}) {
  const pending = off.requests ? pendingOffRequests(off.requests) : []
  if (off.failed) return <section className="card" aria-label="검토할 희망 오프">
    <p role="alert" className="error">희망 오프를 불러오지 못했어요.</p>
    <button type="button" className="secondary" onClick={off.retry}>다시 불러오기</button>
  </section>
  if (pending.length === 0) return null
  const act = (id: string, action: 'confirm' | 'reject') => off.decide(id, action)
  return <section className="card draft-off-pending" aria-label="검토할 희망 오프">
    <h2>검토할 희망 오프 {pending.length}건</h2>
    <p className="notice">확정한 날은 배치하지 않고, 확정하지 않은 희망은 가능한 만큼만 지켜요. 자동배치 전에 정해 두면 결과가 더 정확해요.</p>
    {off.error && <p role="alert" className="error">{off.error}</p>}
    <details open={pending.length <= 5}><summary>희망 오프 목록 {pending.length}건</summary><ul className="draft-off-list">{pending.map(r => {
      const label = `${nameOf(off.names, r.nurseId)} ${dayLabel(r.date)}`
      return <li key={r.requestId}>
        <span>{nameOf(off.names, r.nurseId)} · {dayLabel(r.date)}{r.afterDeadline ? ' · 마감 뒤 요청' : ''}</span>
        <span className="actions">
          <button type="button" disabled={disabled || off.busy !== null} aria-label={`${label} 희망 오프 확정`} onClick={() => void act(r.requestId, 'confirm')}>확정</button>
          <button type="button" className="secondary" disabled={disabled || off.busy !== null} aria-label={`${label} 희망 오프 반려`} onClick={() => void act(r.requestId, 'reject')}>반려</button>
        </span>
      </li>
    })}</ul></details>
    <Link to={`/wards/${encodeURIComponent(wardId)}/off-requests`} state={fromDraft(month)}>희망 오프 화면에서 자세히 보기</Link>
  </section>
}

/** After placement: preferred days off the draft places the nurse against, each opening its slot. */
export function UnmetOffRequestsCard({ off, slots, disabled, onSelect }: {
  off: DraftOffRequests; slots: readonly Slot[]; disabled: boolean; onSelect: (slotId: string) => void
}) {
  // Without a list the admin cannot tell whether every request was kept: say so instead of showing nothing.
  if (!off.requests) return off.failed ? <section className="card draft-off-unmet" aria-label="반영하지 못한 희망 오프">
    <h2>반영하지 못한 희망 오프</h2>
    <p role="alert" className="error">희망 오프를 불러오지 못해 배치에 반영됐는지 확인할 수 없어요.</p>
    <button type="button" className="secondary" onClick={off.retry}>다시 불러오기</button>
  </section> : null
  const unmet = unmetOffRequests(off.requests, slots)
  // A failed refresh keeps the last list on screen, marked as possibly out of date.
  const stale = off.failed && <>
    <p role="alert" className="error">최신 희망 오프를 불러오지 못했어요. 아래는 이전에 불러온 목록이라 지금과 다를 수 있어요.</p>
    <button type="button" className="secondary" onClick={off.retry}>다시 불러오기</button>
  </>
  if (unmet.length === 0) return off.failed ? <section className="card draft-off-unmet" aria-label="반영하지 못한 희망 오프">
    <h2>반영하지 못한 희망 오프</h2>{stale}
  </section> : null
  const confirmed = unmet.filter(u => u.request.status === 'CONFIRMED').length
  return <section className="card draft-off-unmet" aria-label="반영하지 못한 희망 오프">
    <h2>반영하지 못한 희망 오프 {unmet.length}건</h2>
    {stale}
    <p className="notice">{confirmed > 0 ? `확정한 희망 오프와 겹친 배치 ${confirmed}건은 공개할 수 없어요. 배치를 바꿔 주세요.` : '희망한 날에 근무가 배치됐어요. 바꿀 수 있으면 칸을 눌러 다른 간호사로 바꿔 주세요.'}</p>
    <ol className="draft-problem-list" aria-label="희망 오프와 겹친 칸">{unmet.map(({ request, slot }) => <li key={request.requestId}>
      <button type="button" className="draft-problem" disabled={disabled} onClick={() => onSelect(slot.slotId)}>
        <span>{dayLabel(request.date)} · {nameOf(off.names, request.nurseId)} · <ShiftChip code={slot.shiftCode} /></span>
        <span className="draft-problem-kind">{request.status === 'CONFIRMED' ? '확정 희망 오프' : '희망 오프'}</span>
      </button>
    </li>)}</ol>
  </section>
}
