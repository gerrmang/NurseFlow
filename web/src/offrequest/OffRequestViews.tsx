import { useId } from 'react'
import type { OffRequest } from '../api/offRequestApi'
import { monthDates } from '../roster/calendar'

const statusLabel = { SUBMITTED: '신청', CONFIRMED: '확정', REJECTED: '반려', WITHDRAWN: '철회' }

const CLOCK = 'M12 7v5l3 2M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0z'
const LOCK = 'M7 11V8a5 5 0 0 1 10 0v3M5 11h14v10H5z'
function Mark({ path }: { path: string }) {
  return <svg viewBox="0 0 24 24" width="14" height="14" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"><path d={path} /></svg>
}

/**
 * Month calendar for choosing a preferred day off (Figma L2-1): in review shows a clock, confirmed a lock,
 * and the day being chosen a dashed outline. Status words stay in the description for screen readers.
 */
export function OffCalendar({ month, items, selected, disabled, onSelect }: { month: string; items: OffRequest[]; selected: string; disabled: boolean; onSelect: (date: string) => void }) {
  const descriptionId = useId()
  return <div className="off-calendar-wrap">
    <div className="off-calendar" aria-label={`${month} 희망 날짜 선택`}>
      {['일', '월', '화', '수', '목', '금', '토'].map(day => <span className="off-weekday" key={day}>{day}</span>)}
      {monthDates(month).map((date, index) => {
        if (!date) return <span key={`blank-${index}`} />
        const requests = items.filter(item => item.date === date)
        const open = requests.find(item => item.status === 'CONFIRMED') ?? requests.find(item => item.status === 'SUBMITTED')
        return <button type="button" className={`off-calendar-day weekday-${new Date(`${date}T00:00:00Z`).getUTCDay()}${open ? ` off-day-${open.status.toLowerCase()}` : ''}`} key={date} disabled={disabled} aria-label={`${date} 선택`} aria-describedby={`${descriptionId}-${date}`} aria-pressed={selected === date} onClick={() => onSelect(date)}>
          <span>{Number(date.slice(-2))}</span>
          {open && <span className="off-day-mark"><Mark path={open.status === 'CONFIRMED' ? LOCK : CLOCK} /></span>}
          {!open && selected === date && <span className="off-day-mark" aria-hidden="true">선택</span>}
          <span id={`${descriptionId}-${date}`} className="sr-only">{requests.length === 0 ? '등록된 요청 없음' : requests.map(item => statusLabel[item.status]).join(', ')}</span>
        </button>
      })}
    </div>
    <p className="off-legend notice"><span><Mark path={CLOCK} /> 검토 중</span><span><Mark path={LOCK} /> 확정</span><span>점선 = 지금 고른 날</span></p>
  </div>
}

export function OffRequestGrid({ month, items, name }: { month: string; items: OffRequest[]; name: (id: string) => string }) {
  const dates = monthDates(month).filter(date => date !== null)
  const nurses = new Map<string, Map<string, OffRequest[]>>()
  for (const item of items) {
    const days = nurses.get(item.nurseId) ?? new Map<string, OffRequest[]>()
    days.set(item.date, [...(days.get(item.date) ?? []), item])
    nurses.set(item.nurseId, days)
  }
  return <div className="off-grid-scroll" tabIndex={0} role="region" aria-label="병동 희망 오프 월간 표">
    <table className="off-grid">
      <caption className="sr-only">날짜별 희망 오프. 요청을 선택하면 아래 처리 카드로 이동합니다.</caption>
      <thead><tr><th scope="col">간호사</th>{dates.map(date => <th scope="col" key={date}>{Number(date.slice(-2))}</th>)}</tr></thead>
      <tbody>{[...nurses].map(([id, days]) => <tr key={id}><th scope="row">{name(id)}</th>{dates.map(date => <td key={date}>
        {days.get(date)?.map(item => <a key={item.requestId} className={`off-grid-request off-status-${item.status.toLowerCase()}`} href={`#off-request-${item.requestId}`} aria-label={`${name(id)} ${date} ${statusLabel[item.status]} 상세`}>{statusLabel[item.status]}</a>)}
      </td>)}</tr>)}</tbody>
    </table>
  </div>
}
